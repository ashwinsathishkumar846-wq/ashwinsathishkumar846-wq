"""Tamil: AI4Bharat's Indic-TTS (FastPitch and HiFi-GAN), trained on a woman and a man. scripts/convert_tamil.py made the ONNX file."""
from __future__ import annotations

import json

import numpy as np

from .base import Capabilities, Engine, Licence, Voice
from .runtime import Model

SOURCE = "https://github.com/AI4Bharat/Indic-TTS"
STYLES = (  # both styles use the same two speakers; they differ in how text/tamil.py prepares the words
    ("traditional", "Thooya", "Tamil, traditional", "Reads written Tamil exactly as it stands, with formal numbers.", "வணக்கம், என் பெயர் {}. உங்கள் கதையைத் தூய தமிழில் நான் வாசிக்கிறேன்."),
    ("modern", "Modern", "Tamil, modern", "Reads Tamil or Tunglish the way people talk, with spoken numbers and endings.", "ஹலோ, நான் {}. உங்க கதைய குடுங்க, நான் சூப்பரா பேசி காட்டுறேன். ஆரம்பிக்கலாமா?"),
)


class TamilEngine(Engine):
    ID = "indic-tamil"

    def __init__(self, model_dir):
        super().__init__(model_dir)
        self.id, self.name = self.ID, "Indic-TTS Tamil"
        self.description = "The Tamil voices of version 1.1: clear, but plainer than Kokoro Tamil. One female and one male speaker, each in traditional (Thooya) and modern spoken style. Accepts Tamil script and Tunglish; English words are read with Tamil sounds."
        self.sample_rate, self.max_chars = 22050, 180
        self.capabilities = Capabilities(speed=(0.5, 2.0))
        self.licence = Licence("MIT", "https://github.com/AI4Bharat/Indic-TTS/blob/master/LICENSE.txt", "yes", "Copyright (c) 2023 AI4Bharat. The authors trained the voices on the IndicTTS recordings of IIT Madras.")
        self._table: dict[str, int] = {}
        self._speakers: dict[str, int] = {}

    @classmethod
    def voices(cls) -> list[Voice]:
        out = []
        for style, title, accent, note, hello in STYLES:
            for name, tamil_name, gender in (("Meena", "மீனா", "Female"), ("Kathir", "கதிர்", "Male")):
                suffix = "" if style == "traditional" else "-modern"
                out.append(Voice(f"{cls.ID}:{gender.lower()}{suffix}", f"{name} ({title})", cls.ID, accent, "ta-IN", gender, SOURCE, gender.lower(), "", f"{note} The recordings are those of the {gender.lower()} IndicTTS speaker.", style, hello.format(tamil_name)))
        return out

    def load(self, backend, threads):
        config = json.loads((self.model_dir / "tamil.json").read_text(encoding="utf-8"))
        self._table, self._speakers = config["symbols"], config["speakers"]
        self.model = Model(self.model_dir / "tamil.onnx", backend, threads)

    def synthesize(self, text, voice, speed=1.0, variation=0.5):
        """`text` comes from text/tamil.py, which leaves only letters, commas and full stops: nothing else was in the training texts."""
        text = text.strip()
        ids = [self._table[c] for c in text + ("" if text[-1:] in (".", ",") else ".") if c in self._table]
        if len(ids) < 2:
            return np.zeros(0, np.float32)
        return self.model.run({"ids": np.array([ids], np.int64), "sid": np.array([self._speakers[voice.native_id]], np.int64), "length_scale": np.array([1 / speed], np.float32)}).reshape(-1).astype(np.float32)
