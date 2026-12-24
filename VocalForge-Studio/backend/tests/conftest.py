"""Every test run uses its own empty data folder. The models come from the real installation, if they are there."""
import os
import sys
import tempfile
import time
from pathlib import Path

import numpy as np
import pytest

PROJECT = Path(__file__).resolve().parents[2]
_home = tempfile.TemporaryDirectory(prefix="vocalforge-test-", ignore_cleanup_errors=True)
os.environ["VOCALFORGE_HOME"] = _home.name
sys.path.insert(0, str(PROJECT / "backend"))

from fastapi.testclient import TestClient  # noqa: E402

from app import config  # noqa: E402
from app.engines import ENGINES  # noqa: E402
from app.models.catalog import MODELS  # noqa: E402

REAL_MODELS = PROJECT / "models"


def link_models(ids=tuple(MODELS)):
    for m in ids:
        for name in MODELS[m].files:
            source, target = REAL_MODELS / m / name, config.MODELS_DIR / m / name
            if source.exists() and not target.exists():
                target.parent.mkdir(parents=True, exist_ok=True)
                try:
                    os.link(source, target)
                except OSError:
                    target.write_bytes(source.read_bytes())


@pytest.fixture
def client():
    from app.main import app
    with TestClient(app, base_url="http://127.0.0.1:8765") as c:
        yield c


@pytest.fixture
def fake_engine(client, monkeypatch):
    """Replaces speech with a quiet tone, one tenth of a second per word, so that job handling is tested quickly."""
    control = {"delay": 0.0, "fail": lambda text: False, "texts": [], "loads": 0}
    cls = ENGINES["kokoro"]

    def synthesize(self, text, voice, speed=1.0, variation=0.5):
        time.sleep(control["delay"])
        control["texts"].append(text)
        if control["fail"](text):
            raise RuntimeError("broken")
        n = int(0.1 * len(text.split()) / speed * self.sample_rate)
        return (0.2 * np.sin(np.arange(n) * 0.06)).astype(np.float32)

    def load(self, *_):
        control["loads"] += 1
    monkeypatch.setattr(cls, "synthesize", synthesize)
    monkeypatch.setattr(cls, "load", load)
    monkeypatch.setattr(client.app.state.models, "installed", lambda _: True)
    return control


def wait(client, job_id, seconds=60, until=("done", "failed", "cancelled")):
    end = time.time() + seconds
    while time.time() < end:
        job = client.get(f"/api/generate/{job_id}/status").json()
        if job["state"] in until:
            return job
        time.sleep(0.03)
    raise AssertionError(f"still {job['state']}")
