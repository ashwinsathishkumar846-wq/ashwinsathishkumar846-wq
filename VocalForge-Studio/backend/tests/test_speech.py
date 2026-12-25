"""Real speech with the installed models. Skipped for models that are not installed."""
import re
import socket

import numpy as np
import pytest
from conftest import PROJECT, link_models, wait

from app.engines import ENGINES, VOICES
from app.services.model_manager import ModelManager

INSTALLED = [m for m in ENGINES if ModelManager(PROJECT / "models").installed(m)]
pytestmark = pytest.mark.skipif(not INSTALLED, reason="no models installed")


@pytest.fixture(autouse=True, scope="module")
def models():
    from app.config import ensure_dirs
    ensure_dirs()
    link_models()


def speak(client, voice, script, **options):
    if VOICES[voice].engine not in INSTALLED:
        pytest.skip("model not installed")
    r = client.post("/api/generate", json={"script": script, "voice": voice, **options})
    assert r.status_code == 202, r.text
    job = wait(client, r.json()["job_id"], 170)
    assert job["state"] == "done", job["error"]
    return job


@pytest.mark.parametrize("voice", ["kokoro:af_heart", "kokoro:am_michael", "kokoro:bf_emma", "kokoro:bm_george", "piper-vctk:p374", "piper-vctk:p326", "melo-en:au"])
def test_required_accents_speak_to_mp3(client, voice):
    job = speak(client, voice, "Good morning. The train to the coast leaves at nine, doesn't it?")
    audio = client.get(f"/api/audio/{job['job_id']}?format=mp3").content
    assert 2.5 < job["result"]["audio_seconds"] < 8 and audio[:3] == b"ID3" and len(audio) > 40_000


def test_generation_needs_no_network(client, monkeypatch):
    real = socket.socket.connect

    def refuse(self, address):
        if isinstance(address, tuple) and address[0] not in ("127.0.0.1", "::1", "localhost"):
            raise AssertionError(f"tried to reach {address}")
        return real(self, address)
    monkeypatch.setattr(socket.socket, "connect", refuse)
    monkeypatch.setattr(socket, "getaddrinfo", lambda *a, **k: (_ for _ in ()).throw(AssertionError(f"looked up {a[0]}")))
    speak(client, "kokoro:af_bella", "This sentence is made without any connection.")


def test_real_cancel_interrupts_a_running_sentence(client):
    if "kokoro" not in INSTALLED:
        pytest.skip("model not installed")
    import time
    script = (PROJECT / "benchmarks/scripts/150_words.txt").read_text(encoding="utf-8") * 4
    job = client.post("/api/generate", json={"script": script, "voice": "kokoro:af_heart"}).json()
    wait(client, job["job_id"], until=("generating",))
    time.sleep(1)
    started = time.time()
    client.post(f"/api/generate/{job['job_id']}/cancel")
    assert wait(client, job["job_id"], 10)["state"] == "cancelled" and time.time() - started < 2


def test_speed_changes_the_length(client):
    # Piper varies its rhythm at random. A longer text without added variation keeps chance out of the result.
    text = "The speed of these sentences should change their length a lot. " * 4
    slow, fast = (speak(client, "piper-vctk:p335", text, speed=s, variation=0)["result"]["audio_seconds"] for s in (0.7, 1.4))
    assert 1.6 < slow / fast < 2.4


def test_preview(client):
    r = client.post("/api/preview", json={"voice": INSTALLED[0] + (":af_heart" if INSTALLED[0] == "kokoro" else ""), "text": "Short preview."})
    assert r.status_code == 200 and r.content[:4] == b"RIFF" and len(r.content) > 20_000


def test_kokoro_phonemes_for_numbers_accents_and_unknown_words():
    from app.engines.kokoro_engine import phonemes
    assert phonemes("tomato", False) != phonemes("tomato", True)
    assert re.search(r"\w", phonemes("Zyntherra", False)) and "❓" not in phonemes("Zyntherra and Qwoxly", True)
    assert phonemes("I read it yesterday. I will read it.", False).count("ɹˈɛd") == 1, "read must sound different in the past"


def test_long_text_without_punctuation_is_not_cut(client):
    if "piper-vctk" not in INSTALLED:
        pytest.skip("model not installed")
    n = 120
    job = speak(client, "piper-vctk:p335", " ".join(["seventeen elephants"] * n))
    assert job["result"]["audio_seconds"] > n * 0.6 and np.isfinite(job["result"]["audio_seconds"])
