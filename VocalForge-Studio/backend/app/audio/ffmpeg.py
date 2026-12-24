"""Finds FFmpeg and uses it for loudness, resampling and MP3."""
from __future__ import annotations

import re
import shutil
import subprocess
import sys
from functools import lru_cache
from pathlib import Path

import numpy as np

from ..errors import Cancelled, VocalForgeError

_NO_WINDOW = {"creationflags": 0x08000000} if sys.platform == "win32" else {}
BITRATES = (128, 192, 256, 320)
MISSING = "FFmpeg was not found, so MP3 export is not possible. Run SETUP.bat again to repair the installation."


def _probe(path: str) -> tuple[str, bool] | None:
    try:
        r = subprocess.run([path, "-hide_banner", "-encoders"], capture_output=True, text=True, errors="replace", timeout=20, **_NO_WINDOW)
        v = subprocess.run([path, "-version"], capture_output=True, text=True, errors="replace", timeout=20, **_NO_WINDOW)
        return v.stdout.split("\n")[0].strip(), "libmp3lame" in r.stdout
    except (OSError, subprocess.SubprocessError):
        return None


@lru_cache(1)
def locate() -> dict | None:
    """The FFmpeg installed with VocalForge comes first, because its version is known; otherwise one from the PATH."""
    candidates = []
    try:
        import imageio_ffmpeg
        candidates += [str(p) for p in Path(imageio_ffmpeg.__file__).parent.joinpath("binaries").glob("ffmpeg*") if p.suffix in ("", ".exe") or "linux" in p.name or "macos" in p.name]
    except ImportError:
        pass
    if (system := shutil.which("ffmpeg")):
        candidates.append(system)
    for path in candidates:
        found = _probe(path)
        if found and found[1]:
            return {"path": path, "version": found[0]}
    return None


def require() -> str:
    found = locate()
    if not found:
        locate.cache_clear()  # it may be repaired while the app is running
        raise VocalForgeError(MISSING, 503, "ffmpeg_missing")
    return found["path"]


def _run(args: list[str], cancelled=lambda: False) -> str:
    process = subprocess.Popen([require(), "-hide_banner", "-nostdin", *args], stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, **_NO_WINDOW)
    while True:
        try:
            _, err = process.communicate(timeout=0.2)
            break
        except subprocess.TimeoutExpired:
            if cancelled():
                process.kill()
                process.communicate()
                raise Cancelled
    text = err.decode("utf-8", "replace")
    if process.returncode:
        raise VocalForgeError("FFmpeg could not write the audio file: " + (text.strip().split("\n") or ["unknown error"])[-1], 500, "ffmpeg")
    return text


def mp3_sample_rate(rate: int, kbps: int, wanted: int | None = None) -> int:
    """
    MP3 allows more than 160 kbit/s only from 32 kHz upwards. Speech engines work at 22.05 or 24 kHz, so the audio is doubled to
    44.1 or 48 kHz where the bitrate needs it. Doubling is the cleanest step and changes nothing you can hear.
    """
    rate = wanted or rate
    if kbps > 160 and rate < 32000:
        return 48000 if rate % 8000 == 0 else 44100
    return rate


def loudness(raw: Path, rate: int, cancelled=lambda: False) -> tuple[float, float]:
    """Integrated loudness (LUFS) and true peak (dBFS) of raw 32-bit float samples, measured as in EBU R128."""
    text = _run(["-f", "f32le", "-ar", str(rate), "-ac", "1", "-i", str(raw), "-af", "ebur128=peak=true:framelog=quiet", "-f", "null", "-"], cancelled)
    i, p = re.findall(r"I:\s*(-?[\d.]+|-inf) LUFS", text), re.findall(r"Peak:\s*(-?[\d.]+|-inf) dBFS", text)
    return (float(i[-1]) if i else -70.0), (float(p[-1]) if p else -70.0)


def encode(raw: Path, rate: int, target: Path, *, kind: str, kbps: int = 192, out_rate: int | None = None, channels: int = 1,
           gain_db: float = 0.0, limit: bool = False, title: str = "", cancelled=lambda: False) -> None:
    """Writes an MP3 or a 16-bit WAV. The file appears under its name only when it is complete."""
    filters = ([f"volume={gain_db:.2f}dB:precision=float"] if abs(gain_db) > 0.05 else []) + (["alimiter=limit=0.89:level=false:attack=3:release=60"] if limit else [])
    final_rate = mp3_sample_rate(rate, kbps, out_rate) if kind == "mp3" else out_rate or rate
    codec = ["-c:a", "libmp3lame", "-b:a", f"{kbps}k", "-id3v2_version", "3", "-metadata", f"title={title}", "-metadata", "encoded_by=VocalForge Studio"] if kind == "mp3" else ["-c:a", "pcm_s16le"]
    partial = target.with_name(target.name + ".part")
    try:
        _run(["-y", "-f", "f32le", "-ar", str(rate), "-ac", "1", "-i", str(raw), *(["-af", ",".join(filters)] if filters else []), "-ar", str(final_rate), "-ac", str(channels), *codec, "-f", kind, str(partial)], cancelled)
        partial.replace(target)
    finally:
        partial.unlink(missing_ok=True)


def mastering(raw: Path, rate: int, target_lufs: float, cancelled=lambda: False) -> tuple[float, bool]:
    """One gain for the whole recording, so the natural dynamics stay. A limiter only catches peaks above -1 dB."""
    lufs, peak = loudness(raw, rate, cancelled)
    if lufs <= -60:
        return 0.0, False
    gain = float(np.clip(target_lufs - lufs, -20, 20))
    return gain, peak + gain > -1.0
