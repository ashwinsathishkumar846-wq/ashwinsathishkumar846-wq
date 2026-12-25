"""Second half of the setup: downloads the models, checks every part and measures the fastest setting."""
from __future__ import annotations

import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "backend"))


def step(text: str) -> None:
    print(f"\n== {text}", flush=True)


def main() -> int:
    from app.engines.runtime import prepare_windows_dlls
    prepare_windows_dlls()
    from app.audio import ffmpeg
    from app.config import DATA_DIR, ensure_dirs
    from app.database import db
    from app.engines import ENGINES, VOICES
    from app.engines.base import TEST_SENTENCE
    from app.errors import VocalForgeError
    from app.models.catalog import MODELS
    from app.services.engine_manager import EngineManager, tune
    from app.services.model_manager import ModelManager

    ensure_dirs()
    db.init()
    step("Checking FFmpeg")
    found = ffmpeg.locate()
    if not found:
        print("FFmpeg with MP3 support was not found. A virus scanner may have removed it. Run SETUP.bat again.")
        return 1
    print(found["version"])

    models = ModelManager()
    if "--no-models" not in sys.argv:
        for m in MODELS.values():
            if "--minimal" in sys.argv and not (m.recommended or m.bundled):
                continue
            if m.bundled:
                step(f"Voice model {m.name} (included, licence: {ENGINES[m.id](Path()).licence.name})")
                print("Intact." if models.installed(m.id) and models.verify(m.id)["ok"] else "Its files are missing or damaged. Extract the VocalForge ZIP file into this folder again to use it.")
                continue
            step(f"Voice model {m.name} ({m.download_size / 1e6:.0f} MB, licence: {ENGINES[m.id](Path()).licence.name})")
            if models.installed(m.id) and models.verify(m.id)["ok"]:
                print("Already installed and intact.")
                continue
            last = [0.0]

            def show(task):
                if time.monotonic() - last[0] > 1 or task["state"] != "downloading":
                    last[0] = time.monotonic()
                    text = f"{task['done'] / 1e6:6.0f} of {task['total'] / 1e6:.0f} MB  {task['speed'] / 1e6:5.1f} MB/s" if task["state"] == "downloading" else {"installing": "Checking and unpacking", "done": "Installed and verified"}.get(task["state"], "")
                    print(f"\r{text:50s}", end="", flush=True)
            try:
                models.download_now(m.id, show)
                print()
            except VocalForgeError as e:
                print(f"\n{e.message}")
                if m.recommended:
                    return 1
                print("VocalForge works without this model. You can download it later on the Models page.")

    engines = EngineManager(models)
    installed = [m for m in MODELS if models.installed(m)]
    step("Testing the voices")
    for m in installed:
        voice = next(v for v in VOICES.values() if v.engine == m)
        with engines.use(m) as e:
            started = time.perf_counter()
            audio = e.synthesize(TEST_SENTENCE[voice.language], voice)
            print(f"{e.name}: {len(audio) / e.sample_rate:.1f} s of speech in {time.perf_counter() - started:.1f} s")
            if len(audio) < e.sample_rate:
                print("The voice produced no usable sound.")
                return 1
            raw, mp3 = DATA_DIR / "setup-test.f32", DATA_DIR / "setup-test.mp3"
            audio.astype("<f4").tofile(raw)
            ffmpeg.encode(raw, e.sample_rate, mp3, kind="mp3")
            ok = mp3.stat().st_size > 1000
            raw.unlink(), mp3.unlink()
            if not ok:
                print("The MP3 test failed.")
                return 1
    if "kokoro" in installed:
        step("Finding the fastest setting for this computer (about a minute)")
        result = tune(engines, report=print)
        for r in result["results"]:
            print(f"  {r['name']:36s} " + (f"{r['rtf']:.3f}" if r["ok"] else f"not used: {r['error']}"))
        print(f"Chosen: {result['backend']}, {result['threads']} threads. One minute of speech takes about {result['rtf'] * 60:.0f} s.")
    engines.close()
    print("\nEverything works.")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as e:
        print(f"\nSETUP STOPPED: {type(e).__name__}: {e}")
        sys.exit(1)
