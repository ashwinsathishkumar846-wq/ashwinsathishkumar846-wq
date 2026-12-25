"""Runs ONNX models, with ONNX Runtime on the CPU or, when it is installed, with Intel OpenVINO."""
from __future__ import annotations

import ctypes
import os
import sys
import threading
from functools import lru_cache
from pathlib import Path

import numpy as np

from ..errors import Cancelled, VocalForgeError

BACKENDS = {
    "cpu": "ONNX Runtime (CPU)",
    "openvino-cpu": "OpenVINO (CPU)",
    "openvino-gpu": "OpenVINO (Intel GPU)",
}


def prepare_windows_dlls() -> None:
    """ONNX Runtime and spaCy need the Visual C++ runtime. Fresh PCs may lack it, so the copy from the msvc-runtime package is used."""
    if sys.platform != "win32":
        return
    folders = {Path(sys.prefix), Path(sys.prefix) / "Scripts", Path(sys.executable).parent}
    for name in ("vcruntime140.dll", "vcruntime140_1.dll", "msvcp140.dll", "msvcp140_1.dll", "msvcp140_2.dll"):
        try:
            ctypes.WinDLL(name)
        except OSError:
            for folder in folders:
                if (folder / name).exists():
                    try:
                        ctypes.WinDLL(str(folder / name))
                        break
                    except OSError:
                        pass


def physical_cores() -> int:
    try:
        import psutil
        return psutil.cpu_count(logical=False) or os.cpu_count() or 4
    except Exception:
        return os.cpu_count() or 4


def default_threads() -> int:
    # More threads than this rarely helps models of this size, and on hybrid CPUs the extra ones land on slow cores.
    return max(1, min(8, physical_cores()))


@lru_cache(1)
def _openvino_core():
    try:
        import openvino
        return openvino, openvino.Core()
    except Exception:
        return None


def available_backends() -> list[str]:
    out = ["cpu"]
    if (ov := _openvino_core()):
        devices = ov[1].available_devices
        out += [b for b, d in (("openvino-cpu", "CPU"), ("openvino-gpu", "GPU")) if any(x == d or x.startswith(d + ".") for x in devices)]
    return out


class Model:
    """One loaded network. `run` returns the first output; `cancel` stops a running call where the backend can."""

    def __init__(self, path: Path, backend: str, threads: int):
        if not path.exists():
            raise VocalForgeError(f"The model file {path.name} is missing. Download the model again on the Models page.", 409, "model_missing")
        self.backend, self._options, self._lock = backend, None, threading.Lock()
        if backend == "cpu":
            import onnxruntime as ort
            o = ort.SessionOptions()
            o.intra_op_num_threads, o.inter_op_num_threads = threads, 1
            o.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_ALL
            o.log_severity_level = 3
            o.add_session_config_entry("session.force_spinning_stop", "1")  # idle threads must not use the CPU after a run
            self._ort = ort
            self._session = ort.InferenceSession(str(path), o, providers=["CPUExecutionProvider"])
            self._names = {i.name for i in self._session.get_inputs()}
        elif backend in available_backends():
            _, core = _openvino_core()
            config = {"PERFORMANCE_HINT": "LATENCY", "INFERENCE_PRECISION_HINT": "f32"}
            if backend == "openvino-cpu":
                config["INFERENCE_NUM_THREADS"] = threads
                config["DYNAMIC_QUANTIZATION_GROUP_SIZE"] = 0  # no 8-bit calculations: they change the rhythm of the speech
            self._session = core.compile_model(core.read_model(str(path)), "CPU" if backend == "openvino-cpu" else "GPU", config)
            self._names = {n for i in self._session.inputs for n in i.get_names()}
        else:
            raise VocalForgeError(f"{BACKENDS.get(backend, backend)} is not available on this computer.", 409, "backend_missing")

    def run(self, inputs: dict[str, np.ndarray]) -> np.ndarray:
        inputs = {k: v for k, v in inputs.items() if k in self._names}
        if self.backend != "cpu":
            return np.array(self._session(inputs)[0])
        options = self._ort.RunOptions()
        options.log_severity_level = 4
        with self._lock:
            self._options = options
        try:
            return self._session.run(None, inputs, options)[0]
        except Exception as e:
            if options.terminate:
                raise Cancelled from e
            raise
        finally:
            with self._lock:
                self._options = None

    def cancel(self) -> None:
        with self._lock:
            if self._options is not None:
                self._options.terminate = True

    @property
    def input_names(self) -> set[str]:
        return self._names
