from __future__ import annotations

from typing import Literal

from pydantic import BaseModel, ConfigDict, Field

from ..config import MAX_SCRIPT_CHARS


class _Strict(BaseModel):
    model_config = ConfigDict(extra="forbid")


class GenerateRequest(_Strict):
    script: str = Field(min_length=1, max_length=MAX_SCRIPT_CHARS)
    title: str = Field("", max_length=200)
    voice: str = Field(max_length=80)
    speed: float = Field(1.0, ge=0.5, le=2.0)
    variation: float = Field(0.5, ge=0, le=1)
    sentence_pause_ms: int = Field(350, ge=0, le=3000)
    paragraph_pause_ms: int = Field(800, ge=0, le=5000)
    format: Literal["mp3", "wav"] = "mp3"
    bitrate: Literal[128, 192, 256, 320] = 192
    sample_rate: Literal[0, 22050, 24000, 44100, 48000] = 0
    channels: Literal[1, 2] = 1
    normalize: bool = True


class ScriptText(_Strict):
    text: str = Field(max_length=MAX_SCRIPT_CHARS)


class PreviewRequest(_Strict):
    voice: str = Field(max_length=80)
    text: str = Field("", max_length=300)
    speed: float = Field(1.0, ge=0.5, le=2.0)
    variation: float = Field(0.5, ge=0, le=1)


class StudioSettings(_Strict):
    voice: str | None = Field(None, max_length=80)
    speed: float | None = Field(None, ge=0.5, le=2.0)
    variation: float | None = Field(None, ge=0, le=1)
    sentence_pause_ms: int | None = Field(None, ge=0, le=3000)
    paragraph_pause_ms: int | None = Field(None, ge=0, le=5000)
    format: Literal["mp3", "wav"] | None = None
    bitrate: Literal[128, 192, 256, 320] | None = None
    sample_rate: Literal[0, 22050, 24000, 44100, 48000] | None = None
    channels: Literal[1, 2] | None = None
    normalize: bool | None = None


class SettingsUpdate(_Strict):
    default_engine: str | None = Field(None, max_length=40)
    backend: Literal["auto", "cpu", "openvino-cpu", "openvino-gpu"] | None = None
    threads: int | None = Field(None, ge=0, le=64)
    idle_unload_minutes: int | None = Field(None, ge=0, le=240)
    favourites: list[str] | None = Field(None, max_length=200)
    studio: StudioSettings | None = None
