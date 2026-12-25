import hashlib
import http.server
import io
import json
import subprocess
import tarfile
import threading
import wave

import numpy as np
import pytest
from conftest import wait

from app import config
from app.audio import ffmpeg
from app.audio.assemble import prepare_piece, trim_silence
from app.engines import ENGINES, VOICES
from app.engines import runtime
from app.models import catalog
from app.services.model_manager import ModelManager

HEART = "kokoro:af_heart"


def probe(data: bytes, tmp_path, name="a.mp3") -> str:
    (tmp_path / name).write_bytes(data)
    return subprocess.run([ffmpeg.require(), "-hide_banner", "-i", str(tmp_path / name), "-f", "null", "-"], capture_output=True, text=True).stderr


def make(client, script="One two three four five. Six seven eight nine ten.", **options):
    r = client.post("/api/generate", json={"script": script, "voice": HEART, **options})
    assert r.status_code == 202, r.text
    return r.json()


def test_health_engines_voices_and_licences(client):
    assert client.get("/api/health").json()["status"] == "ok"
    engines = client.get("/api/engines").json()
    assert {e["id"] for e in engines} == set(ENGINES) and all(e["licence"]["name"] and e["licence"]["url"].startswith("https://") for e in engines)
    voices = client.get("/api/voices").json()
    have = {(v["accent"], v["gender"]) for v in voices}
    assert {(a, g) for a in ("American", "British", "Australian") for g in ("Male", "Female")} <= have
    assert all(v["source"].startswith("https://") and v["licence"]["commercial"] for v in voices) and len({v["id"] for v in voices}) == len(voices)


def test_every_voice_has_a_playable_sample(client):
    for v in client.get("/api/voices").json():
        r = client.get(f"/api/voices/{v['id']}/sample")
        assert r.status_code == 200 and len(r.content) > 10_000, v["id"]


def test_only_this_computer_may_call_the_api(client):
    assert client.get("/api/health", headers={"host": "example.com"}).status_code == 403
    assert client.post("/api/shutdown", headers={"origin": "https://example.com"}).status_code == 403
    assert client.post("/api/shutdown", headers={"sec-fetch-site": "cross-site"}).status_code == 403


def test_pages_are_served_and_paths_cannot_escape(client):
    assert "VocalForge" in client.get("/").text and client.get("/voices/").status_code == 200
    for path in ("/..%2f..%2fbackend/app/main.py", "/%2e%2e/%2e%2e/README.md", "/nothing"):
        assert client.get(path).status_code == 404
    assert client.get("/api/nothing").json()["error"]["code"] == "not_found"


@pytest.mark.parametrize("changes, status", [({"script": ""}, 422), ({"script": "   "}, 422), ({"script": "Привет мир, как дела"}, 422), ({"voice": "nobody"}, 404), ({"speed": 9}, 422), ({"bitrate": 100}, 422), ({"extra": 1}, 422)])
def test_bad_requests_get_a_clear_message(client, fake_engine, changes, status):
    r = client.post("/api/generate", json={"script": "Hello there.", "voice": HEART, **changes})
    assert r.status_code == status and len(r.json()["error"]["message"]) > 10


@pytest.mark.parametrize("kbps", [128, 192, 256, 320])
def test_mp3_has_the_chosen_bitrate(client, fake_engine, tmp_path, kbps):
    job = wait(client, make(client, bitrate=kbps)["job_id"])
    assert job["state"] == "done", job["error"]
    r = client.get(f"/api/audio/{job['job_id']}?format=mp3&download=true")
    info = probe(r.content, tmp_path)
    assert "Audio: mp3" in info and f"{kbps} kb/s" in info and "mono" in info and ("48000 Hz" if kbps > 160 else "24000 Hz") in info
    assert "attachment" in r.headers["content-disposition"] and r.content[:3] == b"ID3"


def test_wav_stereo_and_sample_rate(client, fake_engine, tmp_path):
    job = wait(client, make(client, format="wav", channels=2, sample_rate=44100)["job_id"])
    with wave.open(io.BytesIO(client.get(f"/api/audio/{job['job_id']}?format=wav").content)) as w:
        assert (w.getnchannels(), w.getframerate(), w.getsampwidth()) == (2, 44100, 2)
    assert client.get(f"/api/audio/{job['job_id']}?format=mp3&download=true").status_code == 404


def test_loudness_is_brought_to_the_target(client, fake_engine):
    job = wait(client, make(client, "word " * 60)["job_id"])
    path = job["result"]["wav"]["path"]
    with wave.open(path) as w:
        raw = config.DATA_DIR / "check.f32"
        (np.frombuffer(w.readframes(w.getnframes()), "<i2") / 32768).astype("<f4").tofile(raw)
        assert abs(ffmpeg.loudness(raw, w.getframerate())[0] + 16) < 1


def test_order_pauses_and_one_model_load(client, fake_engine):
    script = "\n\n".join(f"Sentence number {n} has these words in it. And a second one follows right after it." for n in ("alpha", "bravo", "charlie"))
    a = wait(client, make(client, script, sentence_pause_ms=0, paragraph_pause_ms=0)["job_id"])
    spoken = [t for t in fake_engine["texts"]]
    assert [w for t in spoken for w in t.split() if w in ("alpha", "bravo", "charlie")] == ["alpha", "bravo", "charlie"]
    b = wait(client, make(client, script, sentence_pause_ms=500, paragraph_pause_ms=1000)["job_id"])
    assert b["result"]["audio_seconds"] - a["result"]["audio_seconds"] == pytest.approx(3 * 0.5 + 2 * 1.0, abs=0.05)
    assert fake_engine["loads"] == 1


def test_cancel_stops_quickly_and_leaves_no_files(client, fake_engine):
    fake_engine["delay"] = 0.05
    before = set(config.OUTPUT_DIR.iterdir())
    job = make(client, "This is one of many sentences here. " * 200)
    second = make(client)
    wait(client, job["job_id"], until=("generating",))
    assert client.post(f"/api/generate/{second['job_id']}/cancel").json()["state"] == "cancelled"
    client.post(f"/api/generate/{job['job_id']}/cancel")
    assert wait(client, job["job_id"], 3)["state"] == "cancelled"
    assert set(config.OUTPUT_DIR.iterdir()) == before and not list((config.DATA_DIR / "tmp").iterdir())
    assert client.get(f"/api/audio/{job['job_id']}").status_code == 404
    fake_engine["delay"] = 0
    assert wait(client, make(client)["job_id"])["state"] == "done"


def test_progress_and_eta_are_real(client, fake_engine):
    fake_engine["delay"] = 0.04
    job, seen = make(client, "This is one of many sentences here. " * 40), []
    while (s := client.get(f"/api/generate/{job['job_id']}/status").json())["state"] != "done":
        seen.append((s["progress"], s["chunks_done"], s["eta_seconds"]))
    assert len({p for p, *_ in seen}) > 10 and seen == sorted(seen, key=lambda x: x[0]) and any(e for *_, e in seen)


def test_a_failed_piece_is_retried_then_split_then_reported(client, fake_engine):
    fake_engine["fail"] = lambda t: len(t) > 60
    long = "This single sentence is longer than sixty characters, so the engine refuses it at first."
    done = wait(client, make(client, long)["job_id"])
    assert done["state"] == "done" and " ".join(t for t in fake_engine["texts"] if len(t) <= 60) == long
    fake_engine["fail"] = lambda t: True
    failed = wait(client, make(client, "This will never work at all.")["job_id"])
    assert failed["state"] == "failed" and "could not be spoken" in failed["error"]


def test_history_search_delete_and_restart(client, fake_engine):
    job = wait(client, make(client, title="A 100% special title")["job_id"])
    found = client.get("/api/history", params={"search": "100%"}).json()
    assert found["total"] == 1 and found["items"][0]["title"] == "A 100% special title" and client.get("/api/history", params={"search": "100_"}).json()["total"] == 0
    from fastapi.testclient import TestClient
    client.app.state.jobs._jobs.clear()  # as after a restart
    assert client.get(f"/api/generate/{job['job_id']}/status").json()["state"] == "done"
    files = [job["result"][k]["path"] for k in ("mp3", "wav")]
    assert client.delete(f"/api/history/{job['job_id']}").status_code == 200
    assert not any(__import__("os").path.exists(f) for f in files) and client.delete(f"/api/history/{job['job_id']}").status_code == 404


def test_missing_ffmpeg_blocks_mp3_with_advice_but_wav_works(client, fake_engine, monkeypatch):
    def gone():
        return None
    gone.cache_clear = lambda: None
    monkeypatch.setattr(ffmpeg, "locate", gone)
    r = client.post("/api/generate", json={"script": "Hello there.", "voice": HEART})
    assert r.status_code == 503 and "SETUP.bat" in r.json()["error"]["message"]
    assert client.get("/api/health").json()["ffmpeg"] is False
    job = wait(client, make(client, format="wav")["job_id"])
    assert job["state"] == "done" and job["result"]["mp3"] is None and job["result"]["wav"]["bytes"] > 1000


def test_missing_model_is_explained(client, monkeypatch):
    monkeypatch.setattr(client.app.state.models, "installed", lambda _: False)
    r = client.post("/api/generate", json={"script": "Hello there.", "voice": HEART})
    assert r.status_code == 409 and "Models page" in r.json()["error"]["message"]


def test_settings_are_checked_and_kept(client):
    assert client.put("/api/settings", json={"threads": 2, "favourites": [HEART]}).json()["threads"] == 2
    assert next(v for v in client.get("/api/voices").json() if v["id"] == HEART)["favourite"]
    assert client.put("/api/settings", json={"favourites": ["x"]}).status_code == 422 and client.put("/api/settings", json={"threads": -1}).status_code == 422
    assert client.put("/api/settings", json={"default_engine": "piper-vctk"}).json()["studio"]["voice"].startswith("piper-vctk:")
    client.put("/api/settings", json={"threads": 0, "favourites": [], "default_engine": "kokoro"})


def test_cpu_backend_needs_no_gpu(client):
    info = client.get("/api/system-info").json()
    assert "cpu" in runtime.available_backends() and info["ram_gb"] > 1 and info["cpu"] and info["active_threads"] >= 1


def test_trimming_and_joins():
    rate = 24000
    tone = np.sin(np.arange(rate) * 0.05).astype(np.float32) * 0.5
    padded = np.concatenate([np.zeros(rate), tone, np.zeros(rate)]).astype(np.float32)
    assert abs(len(trim_silence(padded, rate)) / rate - 1.085) < 0.02
    piece = prepare_piece(padded, rate)
    assert abs(piece[0]) < 1e-3 and abs(piece[-1]) < 1e-3 and prepare_piece(np.zeros(4800), rate).size == 0


# Downloads, against a small server on this computer

@pytest.fixture
def server(tmp_path):
    data = {"a.bin": bytes(range(256)) * 4000}
    buffer = io.BytesIO()
    with tarfile.open(fileobj=buffer, mode="w:bz2") as t:
        for name, content in (("pack/b.txt", b"hello"), ("pack/other.txt", b"unwanted"), ("../evil.txt", b"evil")):
            info = tarfile.TarInfo(name)
            info.size = len(content)
            t.addfile(info, io.BytesIO(content))
    data["pack.tar.bz2"] = buffer.getvalue()
    state = {"data": data, "ranges": [], "cut": 0}

    class Handler(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            body, start = state["data"].get(self.path[1:]), 0
            if body is None:
                self.send_error(404)
                return
            if (r := self.headers.get("Range")):
                start = int(r[6:-1])
                state["ranges"].append(start)
            self.send_response(206 if start else 200)
            self.send_header("Content-Length", str(len(body) - start))
            self.end_headers()
            if state["cut"]:
                n, state["cut"] = state["cut"], 0
                self.wfile.write(body[start:start + n])
                return
            self.wfile.write(body[start:])

        def log_message(self, *_):
            pass
    s = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    threading.Thread(target=s.serve_forever, daemon=True).start()
    base = f"http://127.0.0.1:{s.server_port}/"
    sha = lambda b: hashlib.sha256(b).hexdigest()
    info = catalog.ModelInfo("demo", "Demo", "1", "", "", "", (catalog.Download(base + "a.bin", sha(data["a.bin"]), len(data["a.bin"])), catalog.Download(base + "pack.tar.bz2", sha(data["pack.tar.bz2"]), len(data["pack.tar.bz2"]), "pack")),
                             {"a.bin": (len(data["a.bin"]), sha(data["a.bin"])), "b.txt": (5, sha(b"hello"))})
    catalog.MODELS["demo"] = info
    yield state, ModelManager(tmp_path / "models")
    del catalog.MODELS["demo"]
    s.shutdown()


def test_download_continues_verifies_and_repairs(server, tmp_path):
    state, m = server
    state["cut"] = 300_000
    m.download_now("demo")
    assert state["ranges"] and state["ranges"][0] > 0, "an interrupted download must continue, not start again"
    assert m.installed("demo") and m.verify("demo")["ok"] and sorted(p.name for p in m.folder("demo").iterdir()) == ["a.bin", "b.txt"]
    assert not list(tmp_path.rglob("evil.txt")) and not list(tmp_path.rglob("*.partial"))
    (m.folder("demo") / "b.txt").write_bytes(b"hexxo")
    assert m.verify("demo")["problems"] == ["b.txt is damaged"]
    m.download_now("demo")
    assert m.verify("demo")["ok"]
    m.delete("demo")
    assert not m.installed("demo") and not m.folder("demo").exists()


def test_a_changed_download_is_refused(server):
    state, m = server
    state["data"]["a.bin"] = b"x" * len(state["data"]["a.bin"])
    with pytest.raises(Exception, match="checksum"):
        m.download_now("demo")
    assert not m.installed("demo")


def test_catalogue_uses_https_and_pinned_hashes():
    for m in catalog.MODELS.values():
        assert m.bundled == (not m.downloads) and m.id in ENGINES and all(d.url.startswith("https://github.com/") and len(d.sha256) == 64 for d in m.downloads) and all(len(h) == 64 for _, h in m.files.values())
    assert json.dumps([v.id for v in VOICES.values()])
