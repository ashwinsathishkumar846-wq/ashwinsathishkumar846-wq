"""Runs the VocalForge server in this process. START_VOCALFORGE.bat uses launch.py, which starts this in the background."""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "backend"))
from app.config import DEFAULT_PORT  # noqa: E402
from app.main import serve  # noqa: E402

if __name__ == "__main__":
    serve(int(sys.argv[1]) if len(sys.argv) > 1 else DEFAULT_PORT)
