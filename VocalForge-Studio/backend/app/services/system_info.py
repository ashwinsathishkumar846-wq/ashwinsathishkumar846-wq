from __future__ import annotations

import os
import platform
import shutil
import sys
from functools import lru_cache
from importlib import metadata

from ..audio import ffmpeg
from ..config import MODELS_DIR, OUTPUT_DIR, ROOT, VERSION
from ..engines.runtime import BACKENDS, available_backends, physical_cores


@lru_cache(1)
def cpu_name() -> str:
    try:
        if sys.platform == "win32":
            import winreg
            with winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE, r"HARDWARE\DESCRIPTION\System\CentralProcessor\0") as k:
                return winreg.QueryValueEx(k, "ProcessorNameString")[0].strip()
        with open("/proc/cpuinfo", encoding="utf-8") as f:
            return next(x.split(":", 1)[1].strip() for x in f if x.startswith("model name"))
    except (OSError, StopIteration):
        return platform.processor() or "Unknown processor"


@lru_cache(1)
def computer_model() -> str:
    if sys.platform != "win32":
        return ""
    try:
        import winreg
        with winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE, r"HARDWARE\DESCRIPTION\System\BIOS") as k:
            return " ".join(winreg.QueryValueEx(k, n)[0].strip() for n in ("SystemManufacturer", "SystemProductName"))
    except OSError:
        return ""


def os_name() -> str:
    if sys.platform == "win32":
        v = sys.getwindowsversion()
        name = platform.release() if v.product_type == 3 else "11" if v.build >= 22000 else "10"  # 3 is a server edition
        return f"Windows {name if 'erver' in name or v.product_type != 3 else 'Server ' + name} (build {v.build})"
    return f"{platform.system()} {platform.release()}"


def package_version(name: str) -> str | None:
    try:
        return metadata.version(name)
    except metadata.PackageNotFoundError:
        return None


def collect() -> dict:
    import psutil
    memory, process = psutil.virtual_memory(), psutil.Process()
    return {
        "version": VERSION, "os": os_name(), "computer": computer_model(), "cpu": cpu_name(), "physical_cores": physical_cores(), "logical_cores": os.cpu_count(),
        "ram_gb": round(memory.total / 2**30, 1), "ram_free_gb": round(memory.available / 2**30, 1), "process_memory_mb": process.memory_info().rss >> 20,
        "disk_free_gb": round(shutil.disk_usage(ROOT).free / 2**30, 1), "python": platform.python_version(), "onnxruntime": package_version("onnxruntime"), "openvino": package_version("openvino"),
        "ffmpeg": ffmpeg.locate(), "backends": [{"id": b, "name": BACKENDS[b], "available": b in available_backends()} for b in BACKENDS],
        "models_dir": str(MODELS_DIR), "output_dir": str(OUTPUT_DIR),
    }
