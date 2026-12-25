"""What every speech engine provides."""
from __future__ import annotations

from abc import ABC, abstractmethod
from dataclasses import asdict, dataclass, field
from pathlib import Path

import numpy as np

from .runtime import Model


TEST_SENTENCE = {"en": "This is a short test of the installation.", "ta": "இது நிறுவலுக்கான ஒரு சிறிய சோதனை."}


@dataclass(frozen=True)
class Licence:
    name: str
    url: str
    commercial: str  # "yes", "yes, with attribution", "no" or "unclear"
    note: str = ""


@dataclass(frozen=True)
class Voice:
    id: str
    name: str
    engine: str
    accent: str  # as documented by the source, never guessed
    locale: str
    gender: str
    source: str  # where accent and gender are documented
    native_id: str | int = 0
    quality: str = ""  # a grade published by the model's authors, or empty
    note: str = ""
    style: str = ""  # Tamil only: "traditional" (written, Thooya) or "modern" (as people talk)
    hello: str = ""  # what the voice says when it is tried without a text
    marks: bool = False  # Tamil only: the model also learned ! and ?, not just the comma and the full stop

    @property
    def language(self) -> str:
        return self.locale.partition("-")[0]

    @property
    def british_spelling(self) -> bool:
        return self.locale != "en-US" and self.locale != "en-CA"


@dataclass(frozen=True)
class Capabilities:
    speed: tuple[float, float] = (0.5, 2.0)
    variation: bool = False  # how much the delivery varies; only some engines have such an input
    pitch: bool = False
    emotion: bool = False


@dataclass
class Engine(ABC):
    model_dir: Path
    id: str = field(init=False, default="")
    name: str = field(init=False, default="")
    description: str = field(init=False, default="")
    sample_rate: int = field(init=False, default=24000)
    max_chars: int = field(init=False, default=300)
    capabilities: Capabilities = field(init=False, default=Capabilities())
    licence: Licence = field(init=False, default=Licence("", "", "unclear"))
    model: Model | None = field(init=False, default=None)

    @classmethod
    @abstractmethod
    def voices(cls) -> list[Voice]: ...

    @abstractmethod
    def load(self, backend: str, threads: int) -> None: ...

    @abstractmethod
    def synthesize(self, text: str, voice: Voice, speed: float = 1.0, variation: float = 0.5) -> np.ndarray:
        """Speaks one piece of text and returns mono float32 samples."""

    def cancel(self) -> None:
        if self.model:
            self.model.cancel()

    def unload(self) -> None:
        self.model = None


def as_dict(x) -> dict:
    return asdict(x)
