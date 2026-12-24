"""Stops VocalForge."""
import sys

import control

if __name__ == "__main__":
    try:
        stopped = control.stop()
    except Exception as e:
        print(f" {e}")
        sys.exit(1)
    if "--quiet" not in sys.argv:
        print(" VocalForge has been stopped." if stopped else " VocalForge is not running.")
