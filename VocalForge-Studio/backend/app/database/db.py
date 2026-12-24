"""History and settings in SQLite."""
from __future__ import annotations

import json
import sqlite3
import threading
from contextlib import closing

from ..config import DB_PATH

_SCHEMA = """
CREATE TABLE IF NOT EXISTS history (
    job_id TEXT PRIMARY KEY, title TEXT NOT NULL, script TEXT NOT NULL, voice_id TEXT NOT NULL, voice_name TEXT NOT NULL, engine TEXT NOT NULL,
    options TEXT NOT NULL, created_at TEXT NOT NULL, words INTEGER NOT NULL, audio_seconds REAL NOT NULL, generation_seconds REAL NOT NULL,
    mp3_file TEXT, wav_file TEXT, mp3_bytes INTEGER NOT NULL DEFAULT 0, wav_bytes INTEGER NOT NULL DEFAULT 0, sample_rate INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS history_date ON history(created_at DESC);
CREATE TABLE IF NOT EXISTS settings (key TEXT PRIMARY KEY, value TEXT NOT NULL);
"""
DEFAULTS = {
    "default_engine": "kokoro", "backend": "auto", "threads": 0, "idle_unload_minutes": 10, "favourites": [], "tuning": None,
    "studio": {"voice": "kokoro:af_heart", "speed": 1.0, "variation": 0.5, "sentence_pause_ms": 350, "paragraph_pause_ms": 800, "format": "mp3", "bitrate": 192, "sample_rate": 0, "channels": 1, "normalize": True},
}
_lock = threading.Lock()


def _connect() -> sqlite3.Connection:
    c = sqlite3.connect(DB_PATH, timeout=10)
    c.row_factory = sqlite3.Row
    return c


def init() -> None:
    DB_PATH.parent.mkdir(parents=True, exist_ok=True)
    with closing(_connect()) as c, c:
        c.execute("PRAGMA journal_mode=WAL")
        c.executescript(_SCHEMA)


def get_settings() -> dict:
    with closing(_connect()) as c:
        stored = {r["key"]: json.loads(r["value"]) for r in c.execute("SELECT key, value FROM settings")}
    out = {**DEFAULTS, **{k: v for k, v in stored.items() if k in DEFAULTS}}
    out["studio"] = {**DEFAULTS["studio"], **(out["studio"] or {})}
    return out


def save_settings(changes: dict) -> dict:
    with _lock, closing(_connect()) as c, c:
        c.executemany("INSERT INTO settings VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value", [(k, json.dumps(v)) for k, v in changes.items() if k in DEFAULTS])
    return get_settings()


def add_history(row: dict) -> None:
    keys = list(row)
    with _lock, closing(_connect()) as c, c:
        c.execute(f"INSERT INTO history ({', '.join(keys)}) VALUES ({', '.join('?' * len(keys))})", [row[k] for k in keys])


def list_history(search: str = "", limit: int = 50, offset: int = 0) -> tuple[list[dict], int]:
    like = "%" + search.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
    where = "WHERE title LIKE ? ESCAPE '\\' OR script LIKE ? ESCAPE '\\' OR voice_name LIKE ? ESCAPE '\\'"
    with closing(_connect()) as c:
        rows = c.execute(f"SELECT * FROM history {where} ORDER BY created_at DESC, rowid DESC LIMIT ? OFFSET ?", (like, like, like, limit, offset)).fetchall()
        total = c.execute(f"SELECT COUNT(*) FROM history {where}", (like, like, like)).fetchone()[0]
    return [dict(r) for r in rows], total


def get_history(job_id: str) -> dict | None:
    with closing(_connect()) as c:
        r = c.execute("SELECT * FROM history WHERE job_id = ?", (job_id,)).fetchone()
    return dict(r) if r else None


def delete_history(job_id: str) -> None:
    with _lock, closing(_connect()) as c, c:
        c.execute("DELETE FROM history WHERE job_id = ?", (job_id,))
