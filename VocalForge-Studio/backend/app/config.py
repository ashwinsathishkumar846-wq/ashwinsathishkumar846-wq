"""Folders and constants. Everything VocalForge writes stays inside its own folder."""
from __future__ import annotations

import os
from pathlib import Path

VERSION = "1.2.0"
ROOT = Path(os.environ.get("VOCALFORGE_HOME") or Path(__file__).resolve().parents[2])
APP_ROOT = Path(__file__).resolve().parents[2]
MODELS_DIR = ROOT / "models"
OUTPUT_DIR = ROOT / "output"
DATA_DIR = ROOT / "data"
DB_PATH = DATA_DIR / "vocalforge.db"
FRONTEND_DIR = APP_ROOT / "frontend" / "out"
SAMPLES_DIR = Path(__file__).parent / "samples"
HOST = "127.0.0.1"
DEFAULT_PORT = 8765
MAX_SCRIPT_CHARS = 200_000


def ensure_dirs() -> None:
    for d in (MODELS_DIR, OUTPUT_DIR, DATA_DIR):
        d.mkdir(parents=True, exist_ok=True)
