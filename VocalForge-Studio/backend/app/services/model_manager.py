"""Downloads, checks and removes models."""
from __future__ import annotations

import hashlib
import shutil
import tarfile
import threading
import time
import urllib.error
import urllib.request
from pathlib import Path, PurePosixPath

from ..config import MODELS_DIR, VERSION
from ..errors import Cancelled, VocalForgeError
from ..models.catalog import MODELS, Download, ModelInfo

_CHUNK = 1 << 18
_BUNDLED = "{} comes with VocalForge, but its files are missing or damaged. Extract the VocalForge ZIP file into this folder again."


def _hash(path: Path, tick=lambda n: None) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        while block := f.read(1 << 20):
            h.update(block)
            tick(len(block))
    return h.hexdigest()


class ModelManager:
    def __init__(self, root: Path = MODELS_DIR):
        self.root = root
        self._lock = threading.Lock()
        self._tasks: dict[str, dict] = {}  # progress of running and finished downloads

    def info(self, model_id: str) -> ModelInfo:
        if model_id not in MODELS:
            raise VocalForgeError("This model does not exist.", 404, "not_found")
        return MODELS[model_id]

    def folder(self, model_id: str) -> Path:
        return self.root / self.info(model_id).id

    def installed(self, model_id: str) -> bool:
        """Quick check by name and size. `verify` compares the content."""
        folder = self.folder(model_id)
        return all((folder / n).is_file() and (folder / n).stat().st_size == size for n, (size, _) in self.info(model_id).files.items())

    def status(self, model_id: str) -> dict:
        folder, task = self.folder(model_id), dict(self._tasks.get(model_id) or {})
        task.pop("cancel", None)
        present = self.installed(model_id)
        damaged = not present and folder.is_dir() and any((folder / n).exists() for n in self.info(model_id).files)
        return {"installed": present, "damaged": damaged, "task": task or None}

    def require(self, model_id: str) -> Path:
        if not self.installed(model_id):
            if self.info(model_id).bundled:
                raise VocalForgeError(_BUNDLED.format(self.info(model_id).name), 409, "model_missing")
            raise VocalForgeError(f"The model {self.info(model_id).name} is not installed. Download it on the Models page.", 409, "model_missing")
        return self.folder(model_id)

    def verify(self, model_id: str) -> dict:
        folder, bad = self.folder(model_id), []
        for name, (_, digest) in self.info(model_id).files.items():
            if not (folder / name).is_file():
                bad.append(f"{name} is missing")
            elif _hash(folder / name) != digest:
                bad.append(f"{name} is damaged")
        return {"ok": not bad, "problems": bad}

    def start_download(self, model_id: str) -> None:
        info = self.info(model_id)
        if info.bundled:
            raise VocalForgeError(_BUNDLED.format(info.name) if not self.installed(model_id) else f"{info.name} is already part of VocalForge.", 409, "bundled")
        with self._lock:
            if (self._tasks.get(model_id) or {}).get("state") in ("downloading", "installing"):
                return
            task = {"state": "downloading", "done": 0, "total": info.download_size, "message": "", "speed": 0.0, "cancel": threading.Event()}
            self._tasks[model_id] = task
        threading.Thread(target=self._run, args=(info, task), daemon=True, name=f"download-{model_id}").start()

    def cancel_download(self, model_id: str) -> None:
        if (task := self._tasks.get(model_id)):
            task["cancel"].set()

    def download_now(self, model_id: str, on_progress=lambda task: None) -> None:
        """For the command line: downloads in this thread and raises on failure."""
        info = self.info(model_id)
        task = {"state": "downloading", "done": 0, "total": info.download_size, "message": "", "speed": 0.0, "cancel": threading.Event()}
        self._tasks[model_id] = task
        self._run(info, task, on_progress)
        if task["state"] != "done":
            raise VocalForgeError(task["message"] or "The download failed.", 502, "download")

    def _run(self, info: ModelInfo, task: dict, on_progress=lambda task: None) -> None:
        folder, staging = self.root / info.id, self.root / f".{info.id}.partial"
        try:
            staging.mkdir(parents=True, exist_ok=True)
            needed = info.download_size + info.disk_size + (100 << 20)
            if shutil.disk_usage(self.root).free < needed:
                raise VocalForgeError(f"Not enough disk space: {needed >> 20} MB must be free for this model.", 507, "disk_full")
            before = 0
            for d in info.downloads:
                self._fetch(d, staging / d.url.rsplit("/", 1)[1], task, before, on_progress)
                before += d.size
            task["state"], task["message"] = "installing", "Checking and unpacking"
            on_progress(task)
            ready = staging / "ready"
            shutil.rmtree(ready, ignore_errors=True)
            ready.mkdir()
            for d in info.downloads:
                source = staging / d.url.rsplit("/", 1)[1]
                if d.archive_folder:
                    self._extract(source, d.archive_folder, ready, info)
                else:
                    source.replace(ready / source.name)
            for name, (_, digest) in info.files.items():
                if not (ready / name).is_file() or _hash(ready / name) != digest:
                    raise VocalForgeError(f"{name} did not pass the check after unpacking. Try the download again.", 502, "checksum")
            if folder.exists():
                shutil.rmtree(folder)
            ready.replace(folder)
            shutil.rmtree(staging, ignore_errors=True)
            task.update(state="done", message="", done=task["total"])
        except Cancelled:
            task.update(state="cancelled", message="The download was stopped. It continues where it left off when you start it again.")
        except VocalForgeError as e:
            task.update(state="failed", message=e.message)
        except (urllib.error.URLError, OSError, tarfile.TarError) as e:
            task.update(state="failed", message=f"The download failed: {getattr(e, 'reason', None) or e}. Check the internet connection and try again.")
        on_progress(task)

    def _fetch(self, d: Download, target: Path, task: dict, before: int, on_progress) -> None:
        """Downloads one file. A part that is already there is continued, and the result must match the pinned checksum."""
        part = target.with_name(target.name + ".part")
        if target.is_file() and target.stat().st_size == d.size and _hash(target) == d.sha256:
            task["done"] = before + d.size
            return
        for attempt in range(4):
            have = part.stat().st_size if part.exists() else 0
            if have > d.size:
                part.unlink()
                have = 0
            try:
                if have < d.size:
                    headers = {"User-Agent": f"VocalForge/{VERSION}", **({"Range": f"bytes={have}-"} if have else {})}
                    with urllib.request.urlopen(urllib.request.Request(d.url, headers=headers), timeout=30) as r:
                        if have and r.status != 206:
                            have = 0
                        started, received = time.monotonic(), 0
                        with open(part, "ab" if have else "wb") as f:
                            while block := r.read(_CHUNK):
                                if task["cancel"].is_set():
                                    raise Cancelled
                                f.write(block)
                                received += len(block)
                                if have + received > d.size:
                                    raise VocalForgeError("The file on the server is larger than expected, so it was refused.", 502, "checksum")
                                task["done"] = before + have + received
                                task["speed"] = received / max(0.1, time.monotonic() - started)
                                on_progress(task)
                if part.stat().st_size == d.size:
                    break
            except (urllib.error.URLError, TimeoutError, ConnectionError, OSError) as e:
                if attempt == 3 or (isinstance(e, urllib.error.HTTPError) and e.code in (401, 403, 404)):
                    raise
            if task["cancel"].wait(2 ** attempt):
                raise Cancelled
        if part.stat().st_size != d.size or _hash(part) != d.sha256:
            part.unlink(missing_ok=True)
            raise VocalForgeError("The downloaded file does not match its checksum and was deleted. Try again.", 502, "checksum")
        part.replace(target)

    @staticmethod
    def _extract(archive: Path, folder: str, target: Path, info: ModelInfo) -> None:
        """Takes only the listed files from the archive; paths inside the archive are never used."""
        with tarfile.open(archive, "r:bz2") as tar:
            for member in tar:
                path = PurePosixPath(member.name)
                if member.isfile() and len(path.parts) == 2 and path.parts[0] == folder and path.name in info.files:
                    with tar.extractfile(member) as src, open(target / path.name, "wb") as dst:
                        shutil.copyfileobj(src, dst, 1 << 20)

    def delete(self, model_id: str) -> None:
        folder = self.folder(model_id)
        if self.info(model_id).bundled:
            raise VocalForgeError(f"{self.info(model_id).name} is part of VocalForge and cannot be deleted here.", 409, "bundled")
        if (self._tasks.get(model_id) or {}).get("state") in ("downloading", "installing"):
            raise VocalForgeError("This model is being downloaded. Stop the download first.", 409, "busy")
        shutil.rmtree(self.root / f".{model_id}.partial", ignore_errors=True)
        if folder.exists():
            try:
                shutil.rmtree(folder)
            except OSError as e:
                raise VocalForgeError(f"The model could not be deleted: {e.strerror}.", 500, "delete") from e
        self._tasks.pop(model_id, None)
