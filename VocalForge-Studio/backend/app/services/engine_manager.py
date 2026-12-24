"""Keeps at most one engine in memory, loads it when it is needed and releases it when it has been idle."""
from __future__ import annotations

import gc
import threading
import time
from contextlib import contextmanager

import numpy as np

from ..database import db
from ..engines import ENGINES, VOICES
from ..engines.base import Engine, Voice
from ..engines.runtime import available_backends, default_threads
from ..errors import VocalForgeError
from .model_manager import ModelManager


class EngineManager:
    def __init__(self, models: ModelManager):
        self.models = models
        self._lock = threading.RLock()  # one synthesis at a time: two would only slow each other down
        self._engine: Engine | None = None
        self._key: tuple | None = None
        self._last_used = time.monotonic()
        self.load_seconds = 0.0
        self._stop = threading.Event()
        threading.Thread(target=self._watch_idle, daemon=True, name="idle-unload").start()

    @staticmethod
    def voice(voice_id: str) -> Voice:
        if voice_id not in VOICES:
            raise VocalForgeError("This voice does not exist.", 404, "not_found")
        return VOICES[voice_id]

    @staticmethod
    def configuration() -> tuple[str, int]:
        """Backend and threads: the user's choice, else the result of the speed test on this PC, else ONNX Runtime."""
        s = db.get_settings()
        tuning = s["tuning"] or {}
        backend = s["backend"] if s["backend"] != "auto" else tuning.get("backend", "cpu")
        if backend not in available_backends():
            backend = "cpu"
        return backend, s["threads"] or tuning.get("threads") or default_threads()

    @contextmanager
    def use(self, engine_id: str, configuration: tuple[str, int] | None = None, wait: bool = True):
        """Gives exclusive use of a loaded engine. With wait=False it refuses at once when another task is running."""
        if engine_id not in ENGINES:
            raise VocalForgeError("This engine does not exist.", 404, "not_found")
        if not self._lock.acquire(blocking=wait):
            raise VocalForgeError("VocalForge is generating right now. Try again when it has finished.", 409, "busy")
        try:
            folder = self.models.require(engine_id)
            key = (engine_id, *(configuration or self.configuration()))
            self.load_seconds = 0.0
            if self._key != key:
                self.unload()
                started = time.perf_counter()
                engine = ENGINES[engine_id](folder)
                engine.load(*key[1:])
                self._engine, self._key, self.load_seconds = engine, key, time.perf_counter() - started
            yield self._engine
        finally:
            self._last_used = time.monotonic()
            self._lock.release()

    def cancel(self) -> None:
        if (engine := self._engine):
            engine.cancel()

    def unload(self) -> None:
        with self._lock:
            if self._engine:
                self._engine.unload()
            self._engine = self._key = None
            gc.collect()

    def loaded(self) -> dict | None:
        key = self._key
        return {"engine": key[0], "backend": key[1], "threads": key[2]} if key else None

    def _watch_idle(self) -> None:
        while not self._stop.wait(15):
            try:
                minutes = db.get_settings()["idle_unload_minutes"]
            except Exception:
                continue
            if self._engine and minutes and time.monotonic() - self._last_used > minutes * 60 and self._lock.acquire(blocking=False):
                try:
                    self.unload()
                finally:
                    self._lock.release()

    def close(self) -> None:
        self._stop.set()


_TUNE_TEXT = "The old lighthouse keeper climbed the stairs every evening, long after the last ship had passed."


def tune(engines: EngineManager, engine_id: str = "kokoro", report=lambda text: None) -> dict:
    """Times each backend and a few thread counts on this PC. A backend counts only if its speech matches the reference."""
    import os

    from ..engines.runtime import BACKENDS, physical_cores
    voice = next(v for v in VOICES.values() if v.engine == engine_id)
    cores, results, reference = physical_cores(), [], None
    counts = sorted({default_threads(), min(4, cores), cores, *([6] if cores > 6 else [])} - {0})
    if len(counts) == 1 and (os.cpu_count() or 1) > cores:
        counts.append(os.cpu_count())
    for backend in available_backends():
        for threads in counts if backend != "openvino-gpu" else [1]:
            name = BACKENDS[backend] + (f", {threads} threads" if backend != "openvino-gpu" else "")
            report(f"Testing {name}")
            try:
                with engines.use(engine_id, (backend, threads)) as e:
                    times = []
                    for i in range(3):  # the first run includes one-time preparation
                        started = time.perf_counter()
                        audio = e.synthesize(_TUNE_TEXT, voice)
                        times.append(time.perf_counter() - started)
                    seconds = len(audio) / e.sample_rate
                envelope = _envelope(audio)
                if reference is None:
                    reference = envelope
                ok = len(envelope) == len(reference) and float(np.corrcoef(envelope, reference)[0, 1]) > 0.95
                results.append({"backend": backend, "threads": threads, "name": name, "rtf": round(min(times[1:]) / seconds, 3), "ok": ok, "error": "" if ok else "The speech differs from the reference"})
            except Exception as err:
                results.append({"backend": backend, "threads": threads, "name": name, "rtf": None, "ok": False, "error": str(err).split("\n")[0][:200]})
    good = [r for r in results if r["ok"]]
    if not good:
        raise VocalForgeError("No backend passed the speed test.", 500, "tuning")
    best = min(good, key=lambda r: r["rtf"])
    plain = min((r for r in good if r["backend"] == "cpu"), key=lambda r: r["rtf"], default=best)
    if best["rtf"] > plain["rtf"] * 0.93:
        best = plain  # a tiny gain is within the noise of the measurement, and ONNX Runtime uses less memory
    engines.unload()
    result = {"backend": best["backend"], "threads": best["threads"], "rtf": best["rtf"], "results": results, "measured_at": time.strftime("%Y-%m-%d %H:%M")}
    db.save_settings({"tuning": result})
    return result


def _envelope(audio: np.ndarray, hop: int = 600) -> np.ndarray:
    return np.sqrt((audio[: len(audio) // hop * hop].reshape(-1, hop).astype(np.float64) ** 2).mean(1))
