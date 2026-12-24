"""Piper with the VCTK voice: many speakers whose accents the University of Edinburgh recorded and documented."""
from __future__ import annotations

import json
import re
import unicodedata

import numpy as np

from . import espeak
from .base import Capabilities, Engine, Licence, Voice
from .runtime import Model

SOURCE = "https://doi.org/10.7488/ds/2645"
# VCTK speaker, shown name, accent, locale, gender, region: from speaker-info.txt of the VCTK corpus. The names are ours.
_SPEAKERS = [
    ("p374", "Angus", "Australian", "en-AU", "Male", ""),
    ("p326", "Lachlan", "Australian", "en-AU", "Male", "Sydney"),
    ("p335", "Tessa", "New Zealand", "en-NZ", "Female", ""),
    ("p317", "Claire", "Canadian", "en-CA", "Female", "Hamilton"),
    ("p316", "Owen", "Canadian", "en-CA", "Male", "Alberta"),
    ("p288", "Niamh", "Irish", "en-IE", "Female", "Dublin"),
    ("p245", "Cian", "Irish", "en-IE", "Male", "Dublin"),
    ("p249", "Isla", "Scottish", "en-GB-scotland", "Female", "Aberdeen"),
    ("p271", "Fraser", "Scottish", "en-GB-scotland", "Male", "Fife"),
    ("p253", "Carys", "Welsh", "en-GB-wales", "Female", "Cardiff"),
    ("p238", "Orla", "Northern Irish", "en-GB-nireland", "Female", "Belfast"),
    ("p304", "Declan", "Northern Irish", "en-GB-nireland", "Male", "Belfast"),
    ("p323", "Karen", "South African", "en-ZA", "Female", "Pretoria"),
    ("p347", "Peter", "South African", "en-ZA", "Male", "Johannesburg"),
    ("p248", "Priya", "Indian", "en-IN", "Female", ""),
    ("p376", "Arjun", "Indian", "en-IN", "Male", ""),
]


class PiperEngine(Engine):
    ID = "piper-vctk"

    def __init__(self, model_dir):
        super().__init__(model_dir)
        self.id, self.name = self.ID, "Piper VCTK"
        self.description = "Very fast, with the widest choice of accents. Sounds plainer than Kokoro."
        self.sample_rate, self.max_chars = 22050, 400
        self.capabilities = Capabilities(speed=(0.5, 2.0), variation=True)
        self.licence = Licence("CC BY 4.0", "https://creativecommons.org/licenses/by/4.0/", "yes, with attribution",
                               "Credit the CSTR VCTK Corpus, University of Edinburgh, when you publish audio made with these voices.")
        self._config: dict = {}

    @classmethod
    def voices(cls) -> list[Voice]:
        return [Voice(f"{cls.ID}:{sid}", name, cls.ID, accent, locale, gender, SOURCE, sid, "", f"VCTK speaker {sid}" + (f", from {region}" if region else "")) for sid, name, accent, locale, gender, region in _SPEAKERS]

    def load(self, backend, threads):
        self._config = json.loads((self.model_dir / "en_GB-vctk-medium.onnx.json").read_text(encoding="utf-8"))
        self.model = Model(self.model_dir / "en_GB-vctk-medium.onnx", backend, threads)
        espeak.phonemize("Ready.", self._config["espeak"]["voice"])

    def _ids(self, text: str) -> list[int]:
        """Piper expects each phoneme and mark as its own symbol, a blank between all of them, and a start and an end sign."""
        table, out = self._config["phoneme_id_map"], []
        # eSpeak drops punctuation, but the model needs it for the melody and pauses, so each part is pronounced on its own.
        for part in re.findall(r"[^,.;:!?…—]+|[,.;:!?…—]", text):
            mark = {"…": ".", "—": ","}.get(part, part)
            if mark in ",.;:!?":
                out += [mark, " "]
            elif re.search(r"\w", part):
                out += unicodedata.normalize("NFD", espeak.phonemize(part, self._config["espeak"]["voice"]))
        while out and out[-1] == " ":
            out.pop()
        symbols, last = [], ""
        for s in out:  # no space before a mark, no double spaces
            if s == " " and last in (" ", ""):
                continue
            if s in ",.;:!?" and last == " ":
                symbols.pop()
            if s in table:
                symbols.append(s)
                last = s
        if not any(s.isalpha() for s in symbols):
            return []
        pad, ids = table["_"], [*table["^"], *table["_"]]
        for s in symbols:
            ids += [*table[s], *pad]
        return ids + table["$"]

    def synthesize(self, text, voice, speed=1.0, variation=0.5):
        ids = self._ids(text)
        if not ids:
            return np.zeros(0, np.float32)
        i, k = self._config["inference"], 0.4 + 1.2 * variation  # 0.5 gives the values the voice was published with
        return self.model.run({
            "input": np.array([ids], np.int64), "input_lengths": np.array([len(ids)], np.int64),
            "scales": np.array([i["noise_scale"] * k, i["length_scale"] / speed, i["noise_w"] * k], np.float32),
            "sid": np.array([self._config["speaker_id_map"][voice.native_id]], np.int64),
        }).reshape(-1).astype(np.float32)
