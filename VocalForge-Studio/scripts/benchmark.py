"""
Measures VocalForge on this computer and writes benchmarks/benchmark_report.md.

    python scripts/benchmark.py            all installed engines, 30, 150, 180 and 500 words
    python scripts/benchmark.py --quick    only the main engine with 30 and 180 words

Every case runs in its own process, so load time and peak memory are not influenced by the case before. "Cold" is the
first generation of a fresh process, including loading the model; "warm" is the next one with the model in memory.
"""
from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
import tempfile
import threading
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "backend"))
VOICES = {"kokoro": "kokoro:af_heart", "piper-vctk": "piper-vctk:p374", "melo-en": "melo-en:au", "kokoro-tamil": "kokoro-tamil:female", "indic-tamil": "indic-tamil:female"}
WORDS = (30, 150, 180, 500)
SCRIPTS = dict.fromkeys(("kokoro-tamil", "indic-tamil"), ("tamil_", (30, 150)))  # Tamil words are longer: 150 of them take about as long to say as 180 English ones
TARGET = 300


def peak_memory() -> float:
    """Peak physical memory of this process in MB."""
    import psutil
    info = psutil.Process().memory_info()
    if hasattr(info, "peak_wset"):
        return info.peak_wset / 2**20
    import resource
    return resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / (1024 if sys.platform != "darwin" else 2**20)


def ffmpeg_memory(stop: threading.Event, exporting, out: list) -> None:
    """Looks at child processes only during export: listing processes is costly and would slow the speech down."""
    import psutil
    me = psutil.Process()
    while not stop.wait(0.02):
        if not exporting():
            continue
        for c in me.children():
            try:
                out[0] = max(out[0], c.memory_info().rss / 2**20)
            except psutil.Error:
                pass


def case(voice: str, words: int, backend: str, threads: int) -> dict:
    """One script in this process: the same steps as in the app, first cold, then warm."""
    started = time.perf_counter()
    from app.engines.runtime import prepare_windows_dlls
    prepare_windows_dlls()
    from app.config import ensure_dirs
    from app.database import db
    ensure_dirs()
    db.init()
    from app.services.engine_manager import EngineManager
    from app.services.jobs import JobService, Options
    from app.services.model_manager import ModelManager
    db.save_settings({"backend": backend, "threads": threads})
    from app.config import APP_ROOT
    jobs = JobService(EngineManager(ModelManager(APP_ROOT / "models")))
    imports, script = time.perf_counter() - started, (ROOT / "benchmarks" / "scripts" / f"{SCRIPTS.get(voice.partition(':')[0], ('',))[0]}{words}_words.txt").read_text(encoding="utf-8")
    child, stop, current = [0.0], threading.Event(), []
    threading.Thread(target=ffmpeg_memory, args=(stop, lambda: current and current[-1].state == "exporting", child), daemon=True).start()
    out = {"voice": voice, "script_words": len(script.split()), "app_start": imports}
    for name in ("cold", "warm"):
        job = jobs.submit(script, f"Benchmark {words}", Options(voice=voice))
        current.append(job)
        while job.active:
            time.sleep(0.05)
        if job.state != "done":
            raise RuntimeError(job.error or job.state)
        seconds, t = job.result["audio_seconds"], job.timings
        out[name] = {"load": t["load_seconds"], "generation": t["generation_seconds"], "mp3": t["export_seconds"], "total": t["total_seconds"], "audio": seconds, "rtf": t["generation_seconds"] / seconds,
                     "mp3_bytes": job.result["mp3"]["bytes"], "chunks": job.chunks_total}
        out["sample_rate"] = job.result["sample_rate"]
    stop.set()
    out["peak_ram"], out["ffmpeg_ram"] = peak_memory(), child[0]
    jobs.close()
    return out


def run_case(voice: str, words: int, backend: str, threads: int) -> dict:
    with tempfile.TemporaryDirectory(prefix="vocalforge-bench-", ignore_cleanup_errors=True) as home:  # keeps the user's history clean
        r = subprocess.run([sys.executable, __file__, "--case", voice, str(words), backend, str(threads)], capture_output=True, text=True, encoding="utf-8", env={**os.environ, "VOCALFORGE_HOME": home, "PYTHONIOENCODING": "utf-8"})
    if r.returncode:
        return {"error": (r.stderr.strip().splitlines() or ["unknown"])[-1]}
    return json.loads(r.stdout.strip().splitlines()[-1])


def power_state() -> str:
    try:
        import psutil
        b = psutil.sensors_battery()
        return "no battery" if b is None else f"{'plugged in' if b.power_plugged else 'on battery'}, {b.percent:.0f} %"
    except Exception:
        return "unknown"


def main() -> int:
    p = argparse.ArgumentParser(description="Measures VocalForge on this computer.")
    p.add_argument("--quick", action="store_true")
    p.add_argument("--engine", action="append", help="only this engine; may be repeated")
    p.add_argument("--output", type=Path, default=ROOT / "benchmarks" / "benchmark_report.md")
    p.add_argument("--case", nargs=4, help=argparse.SUPPRESS)
    a = p.parse_args()
    if a.case:
        print(json.dumps(case(a.case[0], int(a.case[1]), a.case[2], int(a.case[3]))))
        return 0

    from app.config import ensure_dirs
    from app.database import db
    from app.engines import ENGINES, VOICES as ALL
    from app.engines.runtime import BACKENDS
    from app.models.catalog import MODELS
    from app.services import system_info
    from app.services.engine_manager import EngineManager
    from app.services.model_manager import ModelManager
    ensure_dirs()
    db.init()
    sys.path.insert(0, str(Path(__file__).parent))
    import control
    if control.running():
        print("Note: VocalForge is running. Generate nothing during the test, or the numbers will be too high.\n")
    models, info, (backend, threads) = ModelManager(), system_info.collect(), EngineManager.configuration()
    engines = [e for e in ENGINES if models.installed(e) and (not a.engine or e in a.engine) and (not a.quick or e == "kokoro")]
    if not engines:
        print("No model is installed. Run SETUP.bat first.")
        return 1
    power, rows = power_state(), []
    print(f"{info['cpu']}, {info['ram_gb']} GB, {BACKENDS[backend]}, {threads} threads, {power}\n")
    for e in engines:
        for words in (30, 180) if a.quick else SCRIPTS.get(e, ("", WORDS))[1]:
            r = run_case(VOICES[e], words, backend, threads)
            rows.append((e, words, r))
            print(f"{ENGINES[e](Path()).name:16s} {words:4d} words  " + (f"FAILED: {r['error']}" if "error" in r else f"cold {r['cold']['total']:6.1f} s  warm {r['warm']['total']:6.1f} s  audio {r['warm']['audio']:6.1f} s  RTF {r['warm']['rtf']:.3f}  peak {r['peak_ram']:.0f} MB"), flush=True)

    good = [(e, w, r) for e, w, r in rows if "error" not in r]
    target = [(e, r) for e, w, r in good if w in (150, 180) and w == max(x for y, x, _ in good if y == e and x <= 180)]
    out = ["# VocalForge benchmark", "", f"Measured on {time.strftime('%Y-%m-%d %H:%M')} by `python scripts/benchmark.py`" + (" --quick" if a.quick else "") + ". **These numbers belong to the computer below and to no other.**", "",
           "## Computer", "", "| | |", "|---|---|"]
    out += [f"| {k} | {v} |" for k, v in (
        ("Computer", info["computer"] or "not reported by the system"), ("Processor", f"{info['cpu']}, {info['physical_cores']} cores, {info['logical_cores']} threads"), ("Memory", f"{info['ram_gb']} GB, {info['ram_free_gb']} GB free at the start"),
        ("System", info["os"]), ("Power", power), ("Execution provider", BACKENDS[backend]), ("Threads", threads), ("Python", info["python"]), ("ONNX Runtime", info["onnxruntime"]), *([("OpenVINO", info["openvino"])] if info["openvino"] else []),
        ("FFmpeg", (info["ffmpeg"] or {}).get("version", "missing").split(" Copyright")[0]), ("Models", "; ".join(f"{MODELS[e].name} {MODELS[e].version}" for e in engines)))]
    out += ["", "## Target: 150 to 180 words with finished MP3 in under 5 minutes", ""]
    for e, r in target:
        t = r["cold"]["total"]
        out.append(f"- {ENGINES[e](Path()).name}: {r['script_words']} words took **{t:.1f} s** from a cold start, {r['warm']['total']:.1f} s with the model in memory. Target **{'reached' if t < TARGET else 'NOT reached'}** on this computer.")
    for state, title, note in (("cold", "Cold start", "First generation of a new process. The total includes loading the model."), ("warm", "Warm", "The model is already in memory, as for every further script in the app.")):
        out += ["", f"## {title}", "", note, "", "| Engine | Voice | Script words | Model load | Generation | MP3 export | Total | RTF | Peak RAM | Audio |", "|---|---|---:|---:|---:|---:|---:|---:|---:|---:|"]
        for e, w, r in rows:
            v = ALL[VOICES[e]]
            who = f"| {ENGINES[e](Path()).name} | {v.name} ({v.accent}) "
            if "error" in r:
                out.append(who + f"| {w} | failed: {r['error']} | | | | | | |")
            else:
                x = r[state]
                out.append(who + f"| {r['script_words']} | {x['load']:.2f} s | {x['generation']:.2f} s | {x['mp3']:.2f} s | {x['total']:.2f} s | {x['rtf']:.3f} | {r['peak_ram']:.0f} MB | {x['audio']:.1f} s |")
    if good:
        out += ["", "RTF (real-time factor) is generation time divided by audio length; 0.30 means 18 seconds of work for one minute of speech. MP3 export includes the loudness measurement, the WAV file and the MP3 file (192 kbps mono). "
                f"Peak RAM is that of the VocalForge process over both runs; FFmpeg needs up to {max(r['ffmpeg_ram'] for _, _, r in good):.0f} MB more for a moment during export."]
    out += ["", "## Limitations", "", "- One cold and one warm run per case. Repeated runs differ by some percent.", "- On a laptop, battery operation, the Windows power mode and heat change the speed considerably. Measure while plugged in.", "- Speed says nothing about how natural a voice sounds."]
    a.output.parent.mkdir(parents=True, exist_ok=True)
    a.output.write_text("\n".join(out) + "\n", encoding="utf-8")
    print(f"\nReport: {a.output}")
    return 0 if len(good) == len(rows) else 1


if __name__ == "__main__":
    sys.exit(main())
