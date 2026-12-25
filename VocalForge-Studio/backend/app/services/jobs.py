"""Turns scripts into audio files in the background, one after another."""
from __future__ import annotations

import json
import logging
import queue
import re
import threading
import time
import unicodedata
import uuid
import wave
from collections import OrderedDict
from dataclasses import dataclass, field
from datetime import datetime, timezone
from pathlib import Path

import numpy as np

from ..audio import ffmpeg
from ..audio.assemble import prepare_piece, silence
from ..config import DATA_DIR, OUTPUT_DIR
from ..database import db
from ..engines import ENGINES, VOICES
from ..engines.base import Voice
from ..errors import Cancelled, VocalForgeError
from ..text import tamil
from ..text.chunker import Pauses, chunk_script, split_long
from .engine_manager import EngineManager

log = logging.getLogger("vocalforge")
TARGET_LUFS = -16.0
WORDS_PER_MINUTE = 155


@dataclass
class Options:
    voice: str
    speed: float = 1.0
    variation: float = 0.5
    sentence_pause_ms: int = 350
    paragraph_pause_ms: int = 800
    format: str = "mp3"
    bitrate: int = 192
    sample_rate: int = 0  # 0 chooses what suits the engine and the bitrate
    channels: int = 1
    normalize: bool = True


@dataclass
class Job:
    id: str
    title: str
    script: str
    options: Options
    state: str = "queued"  # queued, loading, generating, exporting, done, failed, cancelled
    progress: float = 0.0
    message: str = "Waiting"
    error: str = ""
    error_code: str = ""
    chunks_done: int = 0
    chunks_total: int = 0
    created: float = field(default_factory=time.time)
    started: float | None = None
    finished: float | None = None
    generation_started: float | None = None
    timings: dict = field(default_factory=dict)
    result: dict | None = None
    cancel: threading.Event = field(default_factory=threading.Event)

    @property
    def active(self) -> bool:
        return self.state in ("queued", "loading", "generating", "exporting")

    def as_dict(self) -> dict:
        now = self.finished or time.time()
        elapsed = now - self.started if self.started else 0.0
        eta = None
        if self.state == "generating" and self.generation_started and self.progress > 0.02:
            spent = now - self.generation_started
            eta = max(0.0, spent / self.progress - spent) + 1.0
        elif self.state == "exporting":
            eta = 1.0
        return {
            "job_id": self.id, "title": self.title, "state": self.state, "progress": round(self.progress, 4), "message": self.message, "error": self.error, "error_code": self.error_code,
            "chunks_done": self.chunks_done, "chunks_total": self.chunks_total, "elapsed_seconds": round(elapsed, 1), "eta_seconds": None if eta is None else round(eta, 1),
            "voice": self.options.voice, "timings": self.timings, "result": self.result,
        }


def slug(text: str, limit: int = 40) -> str:
    """A part of a file name that is valid on Windows."""
    text = "".join(c if tamil.is_tamil(c) else unicodedata.normalize("NFKD", c).encode("ascii", "ignore").decode() for c in unicodedata.normalize("NFC", text))
    return re.sub(rf"[^A-Za-z0-9{tamil.TAMIL}]+", "-", text).strip("-")[:limit].strip("-") or "speech"


def auto_title(script: str) -> str:
    words = re.sub(r"\[\s*pause[^\]]*\]|[#*_]", " ", script).split()
    title = " ".join(words[:8])
    return (title[:57] + "…") if len(title) > 58 else title + ("…" if len(words) > 8 else "")


def check_script(script: str, voice: Voice) -> None:
    letters = [c for c in script if c.isalpha()]
    if not letters and not any(c.isdigit() for c in script):
        raise VocalForgeError("Write some text first.", 422, "empty_script")
    latin, in_tamil = sum(ord(c) < 0x250 for c in letters), sum(map(tamil.is_tamil, letters))
    if letters and voice.language == "en" and in_tamil > 0.4 * len(letters):
        names = " or ".join(v.name for v in VOICES.values() if v.marks)
        raise VocalForgeError(f"This script is written in Tamil, but {voice.name} speaks English. Choose a Tamil voice: {names}.", 422, "language")
    if letters and latin + (in_tamil if voice.language == "ta" else 0) < 0.6 * len(letters):
        raise VocalForgeError("VocalForge speaks English and Tamil. Most of this script is written in another alphabet.", 422, "language")


def write_wav(raw: Path, rate: int, target: Path, gain_db: float = 0.0) -> None:
    """Plain WAV without FFmpeg, used when FFmpeg is missing."""
    samples, gain = np.memmap(raw, "<f4", "r"), 10 ** (gain_db / 20)
    with wave.open(str(target), "wb") as w:
        w.setnchannels(1), w.setsampwidth(2), w.setframerate(rate)
        for i in range(0, len(samples), rate * 10):
            w.writeframes((np.clip(samples[i:i + rate * 10] * gain, -1, 1) * 32767).astype("<i2").tobytes())


class JobService:
    def __init__(self, engines: EngineManager):
        self.engines = engines
        self._jobs: OrderedDict[str, Job] = OrderedDict()
        self._queue: queue.Queue[Job | None] = queue.Queue()
        self._current: Job | None = None
        self._tmp = DATA_DIR / "tmp"
        self._tmp.mkdir(parents=True, exist_ok=True)
        for old in self._tmp.glob("*.f32"):
            old.unlink(missing_ok=True)
        self._thread = threading.Thread(target=self._work, daemon=True, name="generator")
        self._thread.start()

    def submit(self, script: str, title: str, options: Options) -> Job:
        voice = self.engines.voice(options.voice)
        check_script(script, voice)
        self.engines.models.require(voice.engine)
        if options.format == "mp3" or options.sample_rate or options.channels != 1:
            ffmpeg.require()
        if sum(j.active for j in self._jobs.values()) >= 20:
            raise VocalForgeError("There are already 20 scripts waiting.", 429, "busy")
        job = Job(uuid.uuid4().hex[:16], title.strip()[:120] or auto_title(script), script, options)
        self._jobs[job.id] = job
        while len(self._jobs) > 200 and not next(iter(self._jobs.values())).active:
            self._jobs.popitem(last=False)
        self._queue.put(job)
        return job

    def get(self, job_id: str) -> Job:
        if job_id not in self._jobs:
            raise VocalForgeError("This job does not exist.", 404, "not_found")
        return self._jobs[job_id]

    def active(self) -> list[Job]:
        return [j for j in self._jobs.values() if j.active]

    def cancel(self, job_id: str) -> Job:
        job = self.get(job_id)
        if job.active:
            job.cancel.set()
            job.message = "Cancelling"
            if job is self._current:
                self.engines.cancel()
            elif job.state == "queued":
                job.state, job.message, job.finished = "cancelled", "Cancelled", time.time()
        return job

    def close(self) -> None:
        for j in self.active():
            self.cancel(j.id)
        self._queue.put(None)
        self._thread.join(timeout=10)

    def _work(self) -> None:
        while (job := self._queue.get()) is not None:
            if not job.active:
                continue
            self._current, job.started = job, time.time()
            try:
                self._generate(job)
            except Cancelled:
                job.state, job.message = "cancelled", "Cancelled"
            except VocalForgeError as e:
                job.state, job.error, job.error_code, job.message = "failed", e.message, e.code, "Failed"
            except MemoryError:
                job.state, job.error, job.error_code, job.message = "failed", "Not enough memory. Close other programs or use fewer threads in Settings.", "memory", "Failed"
            except Exception as e:  # the worker must survive anything; the script itself is never logged
                log.exception("Job %s failed", job.id)
                job.state, job.error, job.error_code, job.message = "failed", f"Unexpected problem: {type(e).__name__}. Details are in data/vocalforge.log.", "internal", "Failed"
            finally:
                job.finished = time.time()
                self._current = None

    def _speak(self, engine, text: str, voice, o: Options, job: Job) -> np.ndarray:
        """Speaks one piece. A failure is tried once more, then in smaller parts, and never skipped silently."""
        for attempt in range(2):
            if job.cancel.is_set():
                raise Cancelled
            try:
                return prepare_piece(engine.synthesize(text, voice, o.speed, o.variation), engine.sample_rate)
            except Cancelled:
                raise
            except Exception as e:
                if job.cancel.is_set():
                    raise Cancelled from e
                log.warning("Job %s: a piece failed (attempt %d): %s", job.id, attempt + 1, type(e).__name__)
        parts = split_long(text, max(40, len(text) // 2))
        if len(parts) < 2:
            raise VocalForgeError(f"This part could not be spoken: “{text[:80]}”. Change the wording and try again.", 500, "chunk")
        gap = silence(60, engine.sample_rate)
        return np.concatenate([x for p in parts for x in (self._speak(engine, p, voice, o, job), gap)][:-1])

    def _generate(self, job: Job) -> None:
        o, voice = job.options, self.engines.voice(job.options.voice)
        max_chars = ENGINES[voice.engine](Path()).max_chars
        chunks = chunk_script(job.script, max_chars, pauses=Pauses(o.sentence_pause_ms, o.paragraph_pause_ms), british=voice.british_spelling, language=voice.language, style=voice.style, marks=voice.marks)
        if not chunks:
            raise VocalForgeError("There is nothing to speak in this script.", 422, "empty_script")
        job.chunks_total, total = len(chunks), sum(len(c.text) for c in chunks)
        raw = self._tmp / f"{job.id}.f32"
        try:
            job.state, job.message = "loading", "Loading the voice model"
            with self.engines.use(voice.engine) as engine:
                job.timings["load_seconds"] = round(self.engines.load_seconds, 3)
                rate = engine.sample_rate
                job.state, job.generation_started, done, samples = "generating", time.time(), 0, 0
                with open(raw, "wb") as f:
                    for i, c in enumerate(chunks):
                        job.message = f"Speaking part {i + 1} of {len(chunks)}"
                        audio = self._speak(engine, c.text, voice, o, job)
                        for block in (audio, silence(c.pause_ms, rate) if i + 1 < len(chunks) else audio[:0]):
                            f.write(block.astype("<f4").tobytes())
                            samples += len(block)
                        done += len(c.text)
                        job.chunks_done, job.progress = i + 1, 0.97 * done / total
                job.timings["generation_seconds"] = round(time.time() - job.generation_started, 3)
            if samples < rate // 20:
                raise VocalForgeError("The voice produced no sound for this script.", 500, "no_audio")
            job.state, job.message, exporting = "exporting", "Saving the audio", time.time()
            self._export(job, raw, rate, samples, voice, exporting)
        finally:
            raw.unlink(missing_ok=True)

    def _export(self, job: Job, raw: Path, rate: int, samples: int, voice, exporting: float) -> None:
        o, files = job.options, []
        OUTPUT_DIR.mkdir(parents=True, exist_ok=True)
        stem = f"{datetime.now():%Y-%m-%d_%H%M%S}_{slug(job.title)}_{slug(voice.name)}"
        while (OUTPUT_DIR / f"{stem}.wav").exists() or (OUTPUT_DIR / f"{stem}.mp3").exists():
            stem += "-" + job.id[:4]
        wav, mp3 = OUTPUT_DIR / f"{stem}.wav", OUTPUT_DIR / f"{stem}.mp3"
        stop = job.cancel.is_set
        try:
            if ffmpeg.locate():
                gain, limit = ffmpeg.mastering(raw, rate, TARGET_LUFS, stop) if o.normalize else (0.0, False)
                common = {"out_rate": o.sample_rate or None, "channels": o.channels, "gain_db": gain, "limit": limit, "title": job.title, "cancelled": stop}
                files.append(wav)
                ffmpeg.encode(raw, rate, wav, kind="wav", **common)
                if o.format == "mp3":
                    started = time.time()
                    files.append(mp3)
                    ffmpeg.encode(raw, rate, mp3, kind="mp3", kbps=o.bitrate, **common)
                    job.timings["mp3_seconds"] = round(time.time() - started, 3)
            else:
                files.append(wav)
                write_wav(raw, rate, wav)
            if stop():
                raise Cancelled
            job.timings["export_seconds"] = round(time.time() - exporting, 3)
            seconds, total = samples / rate, time.time() - job.started
            has_mp3 = mp3.exists()
            row = {
                "job_id": job.id, "title": job.title, "script": job.script, "voice_id": voice.id, "voice_name": voice.name, "engine": voice.engine, "options": json.dumps(o.__dict__),
                "created_at": datetime.now(timezone.utc).isoformat(timespec="seconds"), "words": len(job.script.split()), "audio_seconds": round(seconds, 2), "generation_seconds": round(total, 2),
                "mp3_file": mp3.name if has_mp3 else None, "wav_file": wav.name, "mp3_bytes": mp3.stat().st_size if has_mp3 else 0, "wav_bytes": wav.stat().st_size,
                "sample_rate": ffmpeg.mp3_sample_rate(rate, o.bitrate, o.sample_rate or None) if has_mp3 else o.sample_rate or rate,
            }
            db.add_history(row)
        except BaseException:
            for f in files:
                f.unlink(missing_ok=True)
            raise
        job.timings["total_seconds"] = round(total, 3)
        job.result = history_entry(row)
        job.progress, job.state, job.message = 1.0, "done", "Finished"


def history_entry(row: dict) -> dict:
    """A history row as the interface needs it, with the state of the files on disk."""
    out = {k: row[k] for k in ("job_id", "title", "script", "voice_id", "voice_name", "engine", "created_at", "words", "audio_seconds", "generation_seconds", "sample_rate")}
    out["options"] = json.loads(row["options"])
    for kind in ("mp3", "wav"):
        name = row[f"{kind}_file"]
        out[kind] = {"name": name, "bytes": row[f"{kind}_bytes"], "path": str(OUTPUT_DIR / name)} if name and (OUTPUT_DIR / name).is_file() else None
    return out
