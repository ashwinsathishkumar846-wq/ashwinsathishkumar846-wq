"""Puts the spoken pieces together: even pauses, no clicks, one steady loudness."""
from __future__ import annotations

import numpy as np


def trim_silence(audio: np.ndarray, rate: int, keep_ms: int = 25, tail_ms: int = 60, threshold_db: float = -42) -> np.ndarray:
    """Removes the silence engines add around each sentence, so that the pauses you set are the pauses you hear."""
    if audio.size == 0:
        return audio
    hop = max(1, rate // 200)
    frames = audio[: len(audio) // hop * hop].reshape(-1, hop)
    if len(frames) == 0:
        return audio
    level = np.sqrt((frames.astype(np.float64) ** 2).mean(1))
    peak = level.max()
    if peak < 1e-4:
        return audio[:0]
    loud = np.flatnonzero(level > peak * 10 ** (threshold_db / 20))
    start = max(0, loud[0] * hop - rate * keep_ms // 1000)
    end = min(len(audio), (loud[-1] + 1) * hop + rate * tail_ms // 1000)
    return audio[start:end]


def fade_edges(audio: np.ndarray, rate: int, ms: int = 6) -> np.ndarray:
    n = min(len(audio) // 2, rate * ms // 1000)
    if n < 2:
        return audio
    audio, ramp = audio.copy(), 0.5 - 0.5 * np.cos(np.linspace(0, np.pi, n, dtype=np.float32))
    audio[:n] *= ramp
    audio[-n:] *= ramp[::-1]
    return audio


def prepare_piece(audio: np.ndarray, rate: int) -> np.ndarray:
    audio = np.nan_to_num(np.asarray(audio, np.float32).reshape(-1))
    audio = audio - audio.mean() if audio.size else audio  # an offset would click at the joins
    return fade_edges(trim_silence(audio, rate), rate)


def silence(ms: int, rate: int) -> np.ndarray:
    return np.zeros(max(0, rate * ms // 1000), np.float32)
