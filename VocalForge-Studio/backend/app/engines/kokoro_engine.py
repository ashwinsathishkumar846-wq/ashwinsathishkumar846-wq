"""Kokoro-82M, the main narration engine. Pronunciation comes from Misaki, the phonemizer its authors made for it."""
from __future__ import annotations

import json
import re
import sys
import threading
from functools import lru_cache

import numpy as np

from ..config import APP_ROOT
from . import espeak
from .base import Capabilities, Engine, Licence, Voice
from .runtime import Model

VOICES_URL = "https://github.com/hexgrad/kokoro/blob/main/kokoro.js/src/voices.js"
# id, name, grade: from the voice table published with Kokoro
_TABLE = {
    "a": ("American", "en-US", "f:heart=A bella=A- nicole=B- aoede=C+ kore=C+ sarah=C+ alloy=C nova=C sky=C- jessica=D river=D|m:fenrir=C+ michael=C+ puck=C+ echo=D eric=D liam=D onyx=D santa=D- adam=F+"),
    "b": ("British", "en-GB", "f:emma=B- isabella=C alice=D lily=D|m:fable=C george=C lewis=D+ daniel=D"),
}
MAX_TOKENS = 510


class _Fallback:
    """Pronounces words that Misaki's dictionaries do not contain, mapped to Kokoro's phonemes as Misaki does it."""
    _MAP = sorted({
        "ʔˌn\u0329": "ʔn", "ʔn\u0329": "ʔn", "a^ɪ": "I", "a^ʊ": "W", "d^ʒ": "ʤ", "e^ɪ": "A", "e": "A", "t^ʃ": "ʧ", "ɔ^ɪ": "Y", "ə^l": "ᵊl",
        "ʲo": "jo", "ʲə": "jə", "ʲ": "", "ɚ": "əɹ", "r": "ɹ", "x": "k", "ç": "k", "ɐ": "ə", "ɬ": "l", "\u0303": "",
    }.items(), key=lambda kv: -len(kv[0]))

    def __init__(self, british: bool):
        self.british = british

    def __call__(self, token):
        ps = espeak.phonemize(token.text, "en" if self.british else "en-us", tie="^")
        if not ps:
            return None, None
        for old, new in self._MAP:
            ps = ps.replace(old, new)
        ps = re.sub(r"(\S)\u0329", r"ᵊ\1", ps).replace("\u0329", "")
        pairs = (("e^ə", "ɛː"), ("iə", "ɪə"), ("ə^ʊ", "Q")) if self.british else (("o^ʊ", "O"), ("ɜːɹ", "ɜɹ"), ("ɜː", "ɜɹ"), ("ɪə", "iə"), ("ː", ""))
        for old, new in (*pairs, ("o", "ɔ"), ("ɾ", "T"), ("ʔ", "t"), ("^", "")):
            ps = ps.replace(old, new)
        return ps, 2


_g2p_lock = threading.Lock()


@lru_cache(1)
def _nlp():
    import spacy
    return spacy.load("en_core_web_sm", enable=["tok2vec", "tagger"])


@lru_cache(2)
def _g2p(british: bool):
    folder = str(APP_ROOT / "backend" / "third_party")
    if folder not in sys.path:
        sys.path.append(folder)
    from misaki_en.en import G2P
    return G2P(british=british, fallback=_Fallback(british), unk="", nlp=_nlp())


def phonemes(text: str, british: bool) -> str:
    with _g2p_lock:
        return _g2p(british)(text)[0]


class KokoroEngine(Engine):
    ID = "kokoro"

    def __init__(self, model_dir):
        super().__init__(model_dir)
        self.id, self.name = self.ID, "Kokoro"
        self.description = "Natural narration with steady rhythm. The best quality here, for American and British English."
        self.sample_rate, self.max_chars = 24000, 320
        self.capabilities = Capabilities(speed=(0.5, 2.0))
        self.licence = Licence("Apache 2.0", "https://github.com/hexgrad/kokoro/blob/main/LICENSE", "yes")
        self._styles: dict[str, np.ndarray] = {}
        self._vocab: dict[str, int] = {}

    @classmethod
    def voices(cls) -> list[Voice]:
        out = []
        for prefix, (accent, locale, table) in _TABLE.items():
            for group in table.split("|"):
                g, names = group.split(":")
                for item in names.split():
                    name, grade = item.split("=")
                    native = f"{prefix}{g}_{name}"
                    out.append(Voice(f"kokoro:{native}", name.capitalize(), cls.ID, accent, locale, "Female" if g == "f" else "Male", VOICES_URL, native, grade,
                                     "Whispered, close to the microphone" if name == "nicole" else ""))
        return out

    @staticmethod
    def read_vocab() -> dict[str, int]:
        return json.loads((APP_ROOT / "backend" / "app" / "engines" / "kokoro_vocab.json").read_text(encoding="utf-8"))

    def load(self, backend: str, threads: int) -> None:
        self._vocab = self.read_vocab()
        self.model = Model(self.model_dir / "kokoro-v1.0.onnx", backend, threads)
        with np.load(self.model_dir / "voices-v1.0.bin") as z:
            wanted = {v.native_id for v in self.voices()}
            self._styles = {k: z[k] for k in z.files if k in wanted}
        for british in (False, True):
            phonemes("Ready.", british)

    def unload(self) -> None:
        super().unload()
        self._styles = {}

    def _ids(self, text: str, voice: Voice) -> list[int]:
        return [self._vocab[c] for c in phonemes(text, voice.locale == "en-GB") if c in self._vocab]

    def synthesize(self, text, voice, speed=1.0, variation=0.5):
        ids = self._ids(text, voice)
        if not ids:
            return np.zeros(0, np.float32)
        return np.concatenate([self._speak(part, voice, speed) for part in self._split(ids)])

    def _split(self, ids: list[int]) -> list[list[int]]:
        """Normally one part. Text with unusually long pronunciations is divided at a space so nothing gets cut off."""
        space, parts = self._vocab[" "], []
        while len(ids) > MAX_TOKENS:
            cut = max((i for i in range(MAX_TOKENS // 2, MAX_TOKENS) if ids[i] == space), default=MAX_TOKENS)
            parts.append(ids[:cut])
            ids = ids[cut:]
        return [*parts, ids]

    def _speak(self, ids, voice, speed):
        style = self._styles[voice.native_id][len(ids) - 1].reshape(1, 256)
        return self.model.run({"tokens": np.array([[0, *ids, 0]], np.int64), "style": style.astype(np.float32), "speed": np.array([speed], np.float32)}).reshape(-1).astype(np.float32)
