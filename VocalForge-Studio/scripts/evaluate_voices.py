"""
Developer tool: checks how well each voice can be understood. A speech recogniser (Whisper base.en through sherpa-onnx)
writes down what it hears, and the word error rate compares that with the script. Not needed to use VocalForge.

    python scripts/evaluate_voices.py WHISPER_FOLDER [voice id or engine id ...]
    python scripts/evaluate_voices.py OMNILINGUAL_FOLDER indic-tamil

Tamil needs the omnilingual-asr-1600-languages package of sherpa-onnx. It is scored by letters, because Tamil joins words freely.
"""
import re
import sys
import time
import unicodedata
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "backend"))
from app.audio.assemble import trim_silence  # noqa: E402
from app.config import MODELS_DIR  # noqa: E402
from app.engines import ENGINES  # noqa: E402
from app.text.chunker import chunk_script  # noqa: E402

SCRIPT = (ROOT / "benchmarks" / "scripts" / "150_words.txt").read_text(encoding="utf-8")
TAMIL_SCRIPTS = {style: (ROOT / "benchmarks" / "scripts" / name).read_text(encoding="utf-8") for style, name in (("traditional", "tamil_150_words.txt"), ("modern", "tunglish_120_words.txt"))}


def words(text):
    text = text.lower().replace("neighborhood", "neighbourhood").replace("-", " ").replace("’", "'")
    return re.findall(r"[a-z']+", text)


def error_rate(expected, heard, split=words):
    a, b = split(expected), split(heard)
    row = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        last, row[0] = row[0], i
        for j, y in enumerate(b, 1):
            last, row[j] = row[j], min(row[j] + 1, row[j - 1] + 1, last + (x != y))
    return row[-1] / len(a)


def letters(text):
    """Tamil letters only. The recogniser sometimes writes Tamil sounds in the Malayalam script, whose table has the same order."""
    chillu = {"ൺ": "ண്", "ൻ": "ന്", "ർ": "ര്", "ൽ": "ല്", "ൾ": "ള്"}
    text = "".join(chillu.get(c, c) for c in text)
    out = []
    for c in unicodedata.normalize("NFC", text):
        n = ord(c)
        if 0x0D00 <= n < 0x0D80:
            n -= 0x0180
            if 0x0B95 <= n <= 0x0BAE and chr(n) not in "கஙசஜஞடணதநனபம":  # Tamil writes k, kh, g and gh with one letter
                n = next(ord(t) for t in reversed("கசடதப") if ord(t) <= n)
        if 0x0B80 <= n < 0x0C00:
            out.append(chr(n))
    return out


def recogniser(folder):
    import sherpa_onnx
    f = Path(folder)
    if (f / "model.int8.onnx").exists():
        return sherpa_onnx.OfflineRecognizer.from_omnilingual_asr_ctc(model=str(f / "model.int8.onnx"), tokens=str(f / "tokens.txt"), num_threads=2)
    find = lambda s: str(next(p for p in sorted(f.glob(f"*{s}*")) if "int8" in p.name or s == "tokens"))
    return sherpa_onnx.OfflineRecognizer.from_whisper(encoder=find("encoder"), decoder=find("decoder"), tokens=find("tokens"), num_threads=2)


def main():
    r, wanted = recogniser(sys.argv[1]), sys.argv[2:]
    for cls in ENGINES.values():
        voices = [v for v in cls.voices() if v.id in wanted or v.engine in wanted or (not wanted and v.language == "en")]
        if not voices:
            continue
        engine = cls(MODELS_DIR / cls.ID)
        engine.load("cpu", 2)
        for v in voices:
            t, heard, seconds, tamil = time.time(), [], 0.0, v.language == "ta"
            chunks = chunk_script(TAMIL_SCRIPTS[v.style] if tamil else SCRIPT, engine.max_chars, british=v.british_spelling, language=v.language, style=v.style, marks=v.marks)
            for c in chunks:
                audio = trim_silence(engine.synthesize(c.text, v), engine.sample_rate)
                seconds += len(audio) / engine.sample_rate
                s = r.create_stream()
                n = int(len(audio) * 16000 / engine.sample_rate)
                s.accept_waveform(16000, np.interp(np.linspace(0, len(audio) - 1, n), np.arange(len(audio)), audio).astype(np.float32))
                r.decode_stream(s)
                heard.append(s.result.text.strip())
            rate = error_rate(" ".join(c.text for c in chunks), " ".join(heard), letters) if tamil else error_rate(SCRIPT, " ".join(heard))
            print(f"{v.id:24s} {v.name:10s} {v.accent:15s} {v.gender:7s} {'letter' if tamil else 'word'} errors {100 * rate:5.1f} %  speech {seconds:5.1f} s  took {time.time() - t:5.1f} s", flush=True)


if __name__ == "__main__":
    main()
