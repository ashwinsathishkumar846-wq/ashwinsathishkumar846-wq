"""
Developer tool: checks how well each voice can be understood. A speech recogniser (Whisper base.en through sherpa-onnx)
writes down what it hears, and the word error rate compares that with the script. Not needed to use VocalForge.

    python scripts/evaluate_voices.py WHISPER_FOLDER [voice id or engine id ...]
"""
import re
import sys
import time
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "backend"))
from app.audio.assemble import trim_silence  # noqa: E402
from app.config import MODELS_DIR  # noqa: E402
from app.engines import ENGINES  # noqa: E402
from app.text.chunker import chunk_script  # noqa: E402

SCRIPT = (ROOT / "benchmarks" / "scripts" / "150_words.txt").read_text(encoding="utf-8")


def words(text):
    text = text.lower().replace("neighborhood", "neighbourhood").replace("-", " ").replace("’", "'")
    return re.findall(r"[a-z']+", text)


def error_rate(expected, heard):
    a, b = words(expected), words(heard)
    row = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        last, row[0] = row[0], i
        for j, y in enumerate(b, 1):
            last, row[j] = row[j], min(row[j] + 1, row[j - 1] + 1, last + (x != y))
    return row[-1] / len(a)


def recogniser(folder):
    import sherpa_onnx
    f = Path(folder)
    find = lambda s: str(next(p for p in sorted(f.glob(f"*{s}*")) if "int8" in p.name or s == "tokens"))
    return sherpa_onnx.OfflineRecognizer.from_whisper(encoder=find("encoder"), decoder=find("decoder"), tokens=find("tokens"), num_threads=2)


def main():
    r, wanted = recogniser(sys.argv[1]), sys.argv[2:]
    for cls in ENGINES.values():
        voices = [v for v in cls.voices() if not wanted or v.id in wanted or v.engine in wanted]
        if not voices:
            continue
        engine = cls(MODELS_DIR / cls.ID)
        engine.load("cpu", 2)
        for v in voices:
            t, heard, seconds = time.time(), [], 0.0
            for c in chunk_script(SCRIPT, engine.max_chars, british=v.british_spelling):
                audio = trim_silence(engine.synthesize(c.text, v), engine.sample_rate)
                seconds += len(audio) / engine.sample_rate
                s = r.create_stream()
                n = int(len(audio) * 16000 / engine.sample_rate)
                s.accept_waveform(16000, np.interp(np.linspace(0, len(audio) - 1, n), np.arange(len(audio)), audio).astype(np.float32))
                r.decode_stream(s)
                heard.append(s.result.text.strip())
            print(f"{v.id:24s} {v.name:10s} {v.accent:15s} {v.gender:7s} word errors {100 * error_rate(SCRIPT, ' '.join(heard)):5.1f} %  speech {seconds:5.1f} s  took {time.time() - t:5.1f} s", flush=True)


if __name__ == "__main__":
    main()
