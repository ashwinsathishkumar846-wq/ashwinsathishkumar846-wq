"""Developer tool: tests an installed copy from the outside, through the batch files, as a user would. Run it with the .venv Python."""
from __future__ import annotations

import json
import os
import subprocess
import sys
import time
import urllib.error
from pathlib import Path

import control

ROOT, CI, failed = control.ROOT, os.environ.get("GITHUB_ACTIONS") == "true", 0


def check(name: str, ok: bool, extra: str = "") -> None:
    global failed
    failed += not ok
    print(f"{'pass' if ok else 'FAIL'}  {name}" + (f"  ({extra})" if extra else ""), flush=True)
    if CI:
        print(f"::{'notice' if ok else 'error'} title={'pass' if ok else 'FAIL'}::{name}" + (f" ({extra})" if extra else ""), flush=True)


def script(name: str, *args: str) -> subprocess.CompletedProcess:
    command = ["cmd", "/d", "/c", "call", f"{name}.bat", *args] if sys.platform == "win32" else [sys.executable, str(ROOT / "scripts" / {"START_VOCALFORGE": "launch.py", "STOP_VOCALFORGE": "stop.py"}[name]), *args]
    log = control.DATA / "acceptance.log"  # a pipe would stay open as long as the server lives
    with open(log, "wb") as f:
        r = subprocess.run(command, cwd=ROOT, stdin=subprocess.DEVNULL, stdout=f, stderr=f, timeout=150)
    r.stdout = log.read_text(encoding="utf-8", errors="replace")
    return r


def api(port, path, method="GET", body=None):
    import urllib.request
    q = urllib.request.Request(f"http://127.0.0.1:{port}/api{path}", method=method, data=json.dumps(body).encode() if body is not None else (b"" if method == "POST" else None), headers={"Content-Type": "application/json"})
    with control._open(q, timeout=60) as r:
        data = r.read()
        return json.loads(data) if "json" in r.headers["Content-Type"] else data


def generate(port, voice, text):
    job = api(port, "/generate", "POST", {"script": text, "voice": voice})
    while job["state"] not in ("done", "failed", "cancelled"):
        time.sleep(0.2)
        job = api(port, f"/generate/{job['job_id']}/status")
    return job


def main() -> int:
    control.DATA.mkdir(exist_ok=True)
    r = script("START_VOCALFORGE", "--no-browser")
    found = control.running()
    check("START_VOCALFORGE starts the app", r.returncode == 0 and found is not None, " ".join(r.stdout.split())[:300])
    if not found:
        return 1
    port, info = found
    page = control.call(port, "/")[1]
    check("The page is delivered", b"VocalForge" in page and control.call(port, "/voices/")[0] == 200)
    check("FFmpeg and the main model are ready", info["ffmpeg"] and info["default_model_installed"])
    system = api(port, "/system-info")
    check("Computer is recognised", system["ram_gb"] > 1, f"{system['os']}, {system['cpu']}, {system['physical_cores']} cores, {system['ram_gb']} GB, {system['active_backend']}, {system['active_threads']} threads")
    made = []
    text = (ROOT / "benchmarks/scripts/180_words.txt").read_text(encoding="utf-8")
    tamil = {"indic-tamil:female": "வணக்கம். இன்று 25 பேர் வந்தார்கள்.", "indic-tamil:male": "வணக்கம். இன்று 25 பேர் வந்தார்கள்.",
             "indic-tamil:female-modern": "Vanakkam makkale! Office ku late ah ponen, romba tension.", "indic-tamil:male-modern": "Vanakkam makkale! Office ku late ah ponen, romba tension."}
    for voice in ("kokoro:af_heart", "kokoro:am_michael", "kokoro:bf_emma", "kokoro:bm_george", "piper-vctk:p374", "melo-en:au", *tamil):
        job = generate(port, voice, text if voice == "kokoro:af_heart" else tamil.get(voice) or "Good morning. The train to the coast leaves at nine, doesn't it?")
        made.append(job["job_id"])
        ok = job["state"] == "done" and api(port, f"/audio/{job['job_id']}?format=mp3")[:3] == b"ID3" and Path(job["result"]["mp3"]["path"]).is_file()
        check(f"{voice} speaks to MP3", ok, job["error"] or f"{job['result']['words']} words, {job['result']['audio_seconds']} s audio in {job['timings']['total_seconds']} s")
    last = job["job_id"]
    try:
        api(port, "/generate", "POST", {"script": "Hi there.", "voice": "nobody"})
        check("Bad requests are refused", False)
    except urllib.error.HTTPError as e:
        check("Bad requests are refused", e.code == 404)
    again = script("START_VOCALFORGE", "--no-browser")
    check("A second start uses the running app", "already running" in again.stdout and control.running()[1]["pid"] == info["pid"])
    script("STOP_VOCALFORGE")
    check("STOP_VOCALFORGE ends the app", control.health(port) is None)
    script("START_VOCALFORGE", "--no-browser")
    port = control.running()[0]
    check("The history is there after a restart", any(i["job_id"] == last for i in api(port, "/history")["items"]))
    mine = [i for i in api(port, "/history?limit=200")["items"] if i["job_id"] in made]  # never touches the user's recordings
    for i in mine:
        api(port, f"/history/{i['job_id']}", "DELETE")
    check("Recordings can be deleted", len(mine) == len(made) and not any(Path(i["mp3"]["path"]).exists() for i in mine))
    script("STOP_VOCALFORGE")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
