"""VocalForge Studio: the local server. It answers on this computer only."""
from __future__ import annotations

import logging
import logging.handlers
import os
from contextlib import asynccontextmanager
from urllib.parse import urlsplit

from .engines.runtime import prepare_windows_dlls

prepare_windows_dlls()

from fastapi import FastAPI, Request  # noqa: E402
from fastapi.exceptions import RequestValidationError  # noqa: E402
from fastapi.responses import FileResponse, JSONResponse  # noqa: E402

from .api.routes import router  # noqa: E402
from .config import DATA_DIR, FRONTEND_DIR, HOST, VERSION, ensure_dirs  # noqa: E402
from .database import db  # noqa: E402
from .errors import VocalForgeError  # noqa: E402
from .services.engine_manager import EngineManager  # noqa: E402
from .services.jobs import JobService  # noqa: E402
from .services.model_manager import ModelManager  # noqa: E402

LOCAL = {"127.0.0.1", "localhost", "[::1]", "::1"}
log = logging.getLogger("vocalforge")


def _setup_logging() -> None:
    if not log.handlers:
        handler = logging.handlers.RotatingFileHandler(DATA_DIR / "vocalforge.log", maxBytes=1_000_000, backupCount=2, encoding="utf-8")
        handler.setFormatter(logging.Formatter("%(asctime)s %(levelname)s %(message)s"))
        log.addHandler(handler)
        log.setLevel(logging.INFO)


@asynccontextmanager
async def lifespan(app: FastAPI):
    ensure_dirs()
    _setup_logging()
    db.init()
    app.state.models = ModelManager()
    app.state.engines = EngineManager(app.state.models)
    app.state.jobs = JobService(app.state.engines)
    log.info("VocalForge %s started, process %d", VERSION, os.getpid())
    yield
    app.state.jobs.close()
    app.state.engines.close()
    app.state.engines.unload()
    log.info("VocalForge stopped")


app = FastAPI(title="VocalForge Studio", version=VERSION, lifespan=lifespan, docs_url="/api/docs", redoc_url=None, openapi_url="/api/openapi.json")
app.state.request_shutdown = lambda: None


@app.middleware("http")
async def local_only(request: Request, call_next):
    """Refuses requests that other websites send through the browser, so that only VocalForge's own page can use the API."""
    host = urlsplit("//" + request.headers.get("host", "")).hostname
    origin = request.headers.get("origin")
    if host not in LOCAL or (origin and urlsplit(origin).netloc != request.headers.get("host")) or request.headers.get("sec-fetch-site") == "cross-site" and request.url.path.startswith("/api/"):
        return JSONResponse({"error": {"code": "forbidden", "message": "VocalForge accepts requests from this computer only."}}, 403)
    response = await call_next(request)
    response.headers["X-Content-Type-Options"] = "nosniff"
    response.headers["X-Frame-Options"] = "DENY"
    response.headers["Referrer-Policy"] = "no-referrer"
    if not request.url.path.startswith("/api/docs"):  # the page may load and contact nothing but this server
        response.headers["Content-Security-Policy"] = "default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; media-src 'self' blob:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'"
    return response


@app.exception_handler(VocalForgeError)
async def known_error(_: Request, e: VocalForgeError):
    return JSONResponse({"error": {"code": e.code, "message": e.message}}, e.status)


@app.exception_handler(RequestValidationError)
async def invalid(_: Request, e: RequestValidationError):
    first = e.errors()[0]
    name = ".".join(str(x) for x in first["loc"] if x != "body")
    message = "Write some text first." if name == "script" and first["type"] in ("string_too_short", "missing") else f"{name}: {first['msg']}" if name else first["msg"]
    return JSONResponse({"error": {"code": "invalid", "message": message}}, 422)


@app.exception_handler(Exception)
async def unexpected(_: Request, e: Exception):
    log.error("Unexpected problem", exc_info=e)
    return JSONResponse({"error": {"code": "internal", "message": f"Unexpected problem: {type(e).__name__}. Details are in data/vocalforge.log."}}, 500)


app.include_router(router)


@app.api_route("/{path:path}", methods=["GET", "HEAD"], include_in_schema=False)
async def page(path: str):
    if path.startswith("api/"):
        return JSONResponse({"error": {"code": "not_found", "message": "Unknown address."}}, 404)
    root = FRONTEND_DIR.resolve()
    for candidate in (path, f"{path}.html", f"{path.rstrip('/')}/index.html".lstrip("/")):
        file = (root / candidate).resolve()
        if candidate and file.is_relative_to(root) and file.is_file():
            return FileResponse(file, headers={"Cache-Control": "public, max-age=31536000, immutable" if path.startswith("_next/static/") else "no-cache"})
    if not (root / "index.html").is_file():
        return JSONResponse({"error": {"code": "frontend_missing", "message": "The interface files are missing (frontend/out). Extract the VocalForge folder again."}}, 500)
    return FileResponse(root / "404.html", 404) if (root / "404.html").is_file() else JSONResponse({"error": {"code": "not_found", "message": "Unknown address."}}, 404)


def serve(port: int) -> None:
    import uvicorn
    server = uvicorn.Server(uvicorn.Config(app, host=HOST, port=port, log_config=None, access_log=False, timeout_graceful_shutdown=5))
    app.state.request_shutdown = lambda: setattr(server, "should_exit", True)
    server.run()
