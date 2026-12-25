"""Developer tool: makes the short MP3 samples of the Voice Library. All models must be installed."""
import sys
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "backend"))
from app.audio import ffmpeg  # noqa: E402
from app.audio.assemble import prepare_piece, silence  # noqa: E402
from app.config import DATA_DIR, MODELS_DIR, SAMPLES_DIR, ensure_dirs  # noqa: E402
from app.engines import ENGINES  # noqa: E402
from app.text.chunker import chunk_script  # noqa: E402

TEXT = "Hello, I'm {name}. Good stories deserve a clear voice. Shall we begin with yours?"


def main():
    ensure_dirs()
    SAMPLES_DIR.mkdir(exist_ok=True)
    raw = DATA_DIR / "sample.f32"
    for cls in ENGINES.values():
        wanted = [v for v in cls.voices() if len(sys.argv) < 2 or v.id in sys.argv[1:]]
        if not wanted:
            continue
        engine = cls(MODELS_DIR / cls.ID)
        engine.load("cpu", 4)
        for v in wanted:
            pieces = [x for c in chunk_script(v.hello or TEXT.format(name=v.name), engine.max_chars, british=v.british_spelling, language=v.language, style=v.style, marks=v.marks) for x in (prepare_piece(engine.synthesize(c.text, v), engine.sample_rate), silence(c.pause_ms, engine.sample_rate))]
            np.concatenate(pieces).astype("<f4").tofile(raw)
            gain, limit = ffmpeg.mastering(raw, engine.sample_rate, -16)
            ffmpeg.encode(raw, engine.sample_rate, SAMPLES_DIR / f"{v.id.replace(':', '_')}.mp3", kind="mp3", kbps=64, out_rate=24000, gain_db=gain, limit=limit, title=f"VocalForge sample: {v.name}")
            print(v.id)
    raw.unlink(missing_ok=True)


if __name__ == "__main__":
    main()
