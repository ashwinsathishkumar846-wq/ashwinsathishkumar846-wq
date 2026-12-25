"""Finds, starts and stops the VocalForge server. Uses only the standard library."""
from __future__ import annotations

import json
import os
import re
import socket
import subprocess
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(os.environ.get("VOCALFORGE_HOME") or Path(__file__).resolve().parents[1])
DATA = ROOT / "data"
STATE = DATA / "server.json"
SERVER_LOG = DATA / "server.log"
HOST, FIRST_PORT = "127.0.0.1", 8765
# A proxy configured in Windows must not get requests that are meant for this computer.
_open = urllib.request.build_opener(urllib.request.ProxyHandler({})).open


def call(port: int, path: str, method: str = "GET", timeout: float = 3) -> tuple[int, bytes]:
    request = urllib.request.Request(f"http://{HOST}:{port}{path}", method=method, data=b"" if method == "POST" else None)
    with _open(request, timeout=timeout) as r:
        return r.status, r.read()


def health(port: int) -> dict | None:
    try:
        status, body = call(port, "/api/health")
        info = json.loads(body)
        return info if status == 200 and info.get("app") == "VocalForge Studio" else None
    except (OSError, ValueError, urllib.error.URLError):
        return None


def running() -> tuple[int, dict] | None:
    """The server started from this folder, if it is alive."""
    try:
        state = json.loads(STATE.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return None
    info = health(state["port"])
    return (state["port"], info) if info and info["pid"] == state["pid"] else None


def installed_version() -> str:
    text = (Path(__file__).resolve().parents[1] / "backend" / "app" / "config.py").read_text(encoding="utf-8")
    return re.search(r'^VERSION = "(.+?)"', text, re.M)[1]


def free_port() -> int:
    for port in range(FIRST_PORT, FIRST_PORT + 20):
        with socket.socket() as s:
            if sys.platform == "win32":
                s.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
            else:
                s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            try:
                s.bind((HOST, port))
                return port
            except OSError:
                continue
    raise RuntimeError("No free port was found between 8765 and 8784. Restart Windows and try again.")


def start(wait: float = 90) -> int:
    DATA.mkdir(parents=True, exist_ok=True)
    port = free_port()
    with open(SERVER_LOG, "wb") as log:
        flags = {"creationflags": 0x08000000 | 0x00000200} if sys.platform == "win32" else {"start_new_session": True}  # no window, own group
        process = subprocess.Popen([sys.executable, str(Path(__file__).with_name("server.py")), str(port)], stdin=subprocess.DEVNULL, stdout=log, stderr=log, cwd=ROOT, **flags)
    end = time.monotonic() + wait
    while time.monotonic() < end:
        if (info := health(port)):
            STATE.write_text(json.dumps({"port": port, "pid": info["pid"]}), encoding="utf-8")
            return port
        if process.poll() is not None:
            break
        time.sleep(0.25)
    else:
        process.kill()
    lines = SERVER_LOG.read_text(encoding="utf-8", errors="replace").strip().splitlines()
    raise RuntimeError("The VocalForge server did not start. " + (f"Last message: {lines[-1]}" if lines else "It gave no message.") + f"\nThe full log is in {SERVER_LOG}.\nRunning SETUP.bat again repairs most problems.")


def stop(wait: float = 15) -> bool:
    found = running()
    if not found:
        STATE.unlink(missing_ok=True)
        return False
    port, _ = found
    try:
        call(port, "/api/shutdown", "POST")
    except (OSError, urllib.error.URLError):
        pass
    end = time.monotonic() + wait
    while time.monotonic() < end and health(port):
        time.sleep(0.2)
    if health(port):
        raise RuntimeError("VocalForge is still finishing its work. Try again in a moment.")
    STATE.unlink(missing_ok=True)
    return True
