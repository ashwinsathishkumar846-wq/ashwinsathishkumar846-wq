from __future__ import annotations

import io
import os
import subprocess
import sys
import threading
import wave
from typing import Literal

import numpy as np
from fastapi import APIRouter, Query, Request, Response
from fastapi.responses import FileResponse

from ..audio import ffmpeg
from ..audio.assemble import prepare_piece, silence
from ..config import OUTPUT_DIR, SAMPLES_DIR, VERSION
from ..database import db
from ..engines import DEFAULT_ENGINE, ENGINES, VOICES
from ..engines.base import as_dict
from ..engines.runtime import BACKENDS, available_backends
from ..errors import VocalForgeError
from ..models.catalog import MODELS
from ..services import system_info
from ..services.engine_manager import tune
from ..services.jobs import Options, check_script, history_entry
from ..text import tamil
from ..text.chunker import chunk_script
from .schemas import GenerateRequest, PreviewRequest, ScriptText, SettingsUpdate

router = APIRouter(prefix="/api")
_tuning = {"running": False, "message": "", "error": ""}


@router.get("/health")
def health(request: Request):
    s = request.app.state
    return {"status": "ok", "app": "VocalForge Studio", "version": VERSION, "pid": os.getpid(), "ffmpeg": ffmpeg.locate() is not None,
            "default_model_installed": s.models.installed(DEFAULT_ENGINE), "loaded": s.engines.loaded(), "active_jobs": [j.id for j in s.jobs.active()]}


@router.get("/engines")
def engines(request: Request):
    s, loaded, default = request.app.state, request.app.state.engines.loaded(), db.get_settings()["default_engine"]
    out = []
    for cls in ENGINES.values():
        e = cls(s.models.folder(cls.ID))
        out.append({"id": e.id, "name": e.name, "description": e.description, "sample_rate": e.sample_rate, "capabilities": as_dict(e.capabilities), "licence": as_dict(e.licence),
                    "voices": len(cls.voices()), "installed": s.models.installed(e.id), "loaded": bool(loaded and loaded["engine"] == e.id), "default": e.id == default})
    return out


@router.get("/voices")
def voices(request: Request):
    favourites, licences = set(db.get_settings()["favourites"]), {c.ID: c(request.app.state.models.folder(c.ID)) for c in ENGINES.values()}
    return [{**as_dict(v), "engine_name": licences[v.engine].name, "licence": as_dict(licences[v.engine].licence), "installed": request.app.state.models.installed(v.engine),
             "favourite": v.id in favourites, "sample": (SAMPLES_DIR / f"{v.id.replace(':', '_')}.mp3").is_file()} for v in VOICES.values()]


@router.get("/voices/{voice_id}/sample")
def voice_sample(voice_id: str):
    if voice_id not in VOICES:
        raise VocalForgeError("This voice does not exist.", 404, "not_found")
    path = SAMPLES_DIR / f"{voice_id.replace(':', '_')}.mp3"
    if not path.is_file():
        raise VocalForgeError("There is no sample of this voice. Use Preview in the studio.", 404, "not_found")
    return FileResponse(path, media_type="audio/mpeg")


@router.post("/tamil-script")
def tamil_script(body: ScriptText):
    """Tunglish in Tamil letters, so that the user can see and correct what the Tamil voices will read."""
    return {"text": tamil.from_latin(body.text)}


@router.post("/preview")
def preview(body: PreviewRequest, request: Request):
    """Speaks a short text at once, without saving it."""
    manager = request.app.state.engines
    voice = manager.voice(body.voice)
    text = body.text.strip() or voice.hello or f"Hello, my name is {voice.name}. This is how I sound when I read your script."
    check_script(text, voice)
    with manager.use(voice.engine, wait=False) as e:
        rate, out = e.sample_rate, []
        for c in chunk_script(text, e.max_chars, british=voice.british_spelling, language=voice.language, style=voice.style, marks=voice.marks):
            out += [prepare_piece(e.synthesize(c.text, voice, body.speed, body.variation), rate), silence(c.pause_ms, rate)]
    if not out or not sum(map(len, out)):
        raise VocalForgeError("There is nothing to speak in this text.", 422, "empty_script")
    audio = np.concatenate(out)
    audio = audio * min(4.0, 0.7 / max(1e-3, float(np.abs(audio).max())))
    data = io.BytesIO()
    with wave.open(data, "wb") as w:
        w.setnchannels(1), w.setsampwidth(2), w.setframerate(rate)
        w.writeframes((audio * 32767).astype("<i2").tobytes())
    return Response(data.getvalue(), media_type="audio/wav", headers={"Cache-Control": "no-store"})


# Generation

@router.post("/generate", status_code=202)
def generate(body: GenerateRequest, request: Request):
    options = Options(**body.model_dump(exclude={"script", "title"}))
    job = request.app.state.jobs.submit(body.script, body.title, options)
    db.save_settings({"studio": {**options.__dict__}})
    return job.as_dict()


@router.get("/generate/{job_id}/status")
def generate_status(job_id: str, request: Request):
    try:
        return request.app.state.jobs.get(job_id).as_dict()
    except VocalForgeError:
        row = db.get_history(job_id)
        if not row:
            raise
        return {"job_id": job_id, "title": row["title"], "state": "done", "progress": 1.0, "message": "Finished", "error": "", "error_code": "", "chunks_done": 0, "chunks_total": 0,
                "elapsed_seconds": row["generation_seconds"], "eta_seconds": None, "voice": row["voice_id"], "timings": {}, "result": history_entry(row)}


@router.post("/generate/{job_id}/cancel")
def generate_cancel(job_id: str, request: Request):
    return request.app.state.jobs.cancel(job_id).as_dict()


@router.get("/audio/{job_id}")
def audio(job_id: str, format: Literal["mp3", "wav"] = "mp3", download: bool = False):
    row = db.get_history(job_id)
    if not row:
        raise VocalForgeError("This recording does not exist.", 404, "not_found")
    entry = history_entry(row)
    file = entry[format] or (entry["wav"] if not download else None)
    if not file:
        raise VocalForgeError(f"There is no {format.upper()} file of this recording any more.", 404, "file_missing")
    kind = "audio/mpeg" if file["name"].endswith(".mp3") else "audio/wav"
    return FileResponse(OUTPUT_DIR / file["name"], media_type=kind, filename=file["name"], content_disposition_type="attachment" if download else "inline")


# History

@router.get("/history")
def history(search: str = Query("", max_length=200), limit: int = Query(50, ge=1, le=200), offset: int = Query(0, ge=0)):
    rows, total = db.list_history(search, limit, offset)
    return {"items": [history_entry(r) for r in rows], "total": total}


@router.delete("/history/{job_id}")
def history_delete(job_id: str):
    row = db.get_history(job_id)
    if not row:
        raise VocalForgeError("This recording does not exist.", 404, "not_found")
    for name in (row["mp3_file"], row["wav_file"]):
        if name and (OUTPUT_DIR / name).resolve().parent == OUTPUT_DIR.resolve():
            try:
                (OUTPUT_DIR / name).unlink(missing_ok=True)
            except OSError as e:
                raise VocalForgeError(f"{name} is open in another program. Close it and try again.", 409, "file_in_use") from e
    db.delete_history(job_id)
    return {"deleted": job_id}


@router.post("/output/open")
def open_output():
    """Shows the folder with the recordings in the file manager."""
    if sys.platform == "win32":
        os.startfile(OUTPUT_DIR)  # noqa: S606
    elif sys.platform == "darwin":
        subprocess.Popen(["open", str(OUTPUT_DIR)])
    else:
        raise VocalForgeError(f"The recordings are in {OUTPUT_DIR}.", 501, "unsupported")
    return {"path": str(OUTPUT_DIR)}


# Models

def _model(request: Request, model_id: str) -> dict:
    m, manager, loaded = MODELS[model_id], request.app.state.models, request.app.state.engines.loaded()
    e = ENGINES[model_id](manager.folder(model_id))
    return {"id": m.id, "name": m.name, "version": m.version, "publisher": m.publisher, "homepage": m.homepage, "summary": m.summary, "recommended": m.recommended, "bundled": m.bundled,
            "download_bytes": m.download_size, "disk_bytes": m.disk_size, "sources": [{"url": d.url, "sha256": d.sha256, "bytes": d.size} for d in m.downloads],
            "licence": as_dict(e.licence), "voices": len(e.voices()), "default": db.get_settings()["default_engine"] == m.id, "loaded": bool(loaded and loaded["engine"] == m.id), **manager.status(m.id)}


@router.get("/models")
def models(request: Request):
    return [_model(request, m) for m in MODELS]


@router.post("/models/{model_id}/download", status_code=202)
def model_download(model_id: str, request: Request):
    s = request.app.state
    s.models.info(model_id)
    if (loaded := s.engines.loaded()) and loaded["engine"] == model_id:
        if s.jobs.active():
            raise VocalForgeError("This model is in use. Try again when the generation has finished.", 409, "busy")
        s.engines.unload()
    s.models.start_download(model_id)
    return _model(request, model_id)


@router.post("/models/{model_id}/cancel")
def model_cancel(model_id: str, request: Request):
    request.app.state.models.info(model_id)
    request.app.state.models.cancel_download(model_id)
    return _model(request, model_id)


@router.post("/models/{model_id}/verify")
def model_verify(model_id: str, request: Request):
    return request.app.state.models.verify(model_id)


@router.delete("/models/{model_id}")
def model_delete(model_id: str, request: Request):
    s = request.app.state
    s.models.info(model_id)
    if any(VOICES[j.options.voice].engine == model_id for j in s.jobs.active()):
        raise VocalForgeError("This model is in use. Try again when the generation has finished.", 409, "busy")
    if (loaded := s.engines.loaded()) and loaded["engine"] == model_id:
        s.engines.unload()  # Windows cannot delete a file that is open
    s.models.delete(model_id)
    return _model(request, model_id)


# Settings and system

@router.get("/settings")
def settings():
    return db.get_settings()


@router.put("/settings")
def settings_update(body: SettingsUpdate, request: Request):
    changes = body.model_dump(exclude_none=True)
    if changes.get("default_engine", DEFAULT_ENGINE) not in ENGINES:
        raise VocalForgeError("This engine does not exist.", 422, "not_found")
    if any(v not in VOICES for v in changes.get("favourites", [])) or changes.get("studio", {}).get("voice", "kokoro:af_heart") not in VOICES:
        raise VocalForgeError("This voice does not exist.", 422, "not_found")
    if changes.get("backend", "auto") not in ("auto", *available_backends()):
        raise VocalForgeError(f"{BACKENDS[changes['backend']]} is not available on this computer.", 409, "backend_missing")
    if "studio" in changes:
        changes["studio"] = {**db.get_settings()["studio"], **changes["studio"]}
    if "default_engine" in changes and VOICES[db.get_settings()["studio"]["voice"]].engine != changes["default_engine"]:
        changes["studio"] = {**db.get_settings()["studio"], **changes.get("studio", {}), "voice": ENGINES[changes["default_engine"]].voices()[0].id}
    return db.save_settings(changes)


@router.get("/system-info")
def system(request: Request):
    backend, threads = request.app.state.engines.configuration()
    return {**system_info.collect(), "active_backend": BACKENDS[backend], "active_threads": threads, "loaded": request.app.state.engines.loaded(), "tuning": {**_tuning, "result": db.get_settings()["tuning"]}}


@router.post("/tune", status_code=202)
def tune_start(request: Request):
    """Measures which backend and thread count is fastest on this computer."""
    s = request.app.state
    if s.jobs.active() or _tuning["running"]:
        raise VocalForgeError("VocalForge is busy. Try again when it has finished.", 409, "busy")
    s.models.require(DEFAULT_ENGINE)
    _tuning.update(running=True, message="Starting", error="")

    def work():
        try:
            tune(s.engines, report=lambda m: _tuning.update(message=m))
        except Exception as e:
            _tuning["error"] = getattr(e, "message", str(e))
        finally:
            _tuning.update(running=False, message="")
    threading.Thread(target=work, daemon=True, name="tuning").start()
    return _tuning


@router.post("/shutdown")
def shutdown(request: Request):
    request.app.state.request_shutdown()
    return {"status": "stopping"}
