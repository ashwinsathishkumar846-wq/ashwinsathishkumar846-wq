"""Tamil with Kokoro-82M-Tamil: the Kokoro network, trained further on 50 hours of expressive Tamil speech. scripts/convert_kokoro_tamil.py made the files."""
from __future__ import annotations

import re

import numpy as np

from . import espeak
from .base import Capabilities, Licence, Voice
from .kokoro_engine import KokoroEngine
from .runtime import Model

SOURCE = "https://huggingface.co/ragunath-ravi/Kokoro-82M-Tamil"
STYLES = (  # both styles use the same two speakers; they differ in how text/tamil.py prepares the words
    ("modern", "Modern", "Tamil, modern", "Reads Tamil or Tunglish the way people talk, with spoken numbers and endings.", "ஹலோ மக்களே! நான் {}. உங்க கதைய குடுங்க, நான் சூப்பரா பேசி காட்டுறேன். ஆரம்பிக்கலாமா?"),
    ("traditional", "Thooya", "Tamil, traditional", "Reads written Tamil exactly as it stands, with formal numbers.", "வணக்கம்! என் பெயர் {}. உங்கள் கதையைத் தூய தமிழில் நான் வாசிக்கிறேன். தொடங்கலாமா?"),
)


def phonemes(text: str) -> str:
    """eSpeak NG gives the sounds. It drops the signs, which carry the melody, so they are put back. Two sounds are replaced as in the training."""
    parts = re.findall(r"[^,.!?]+|[,.!?]", text)
    said = "".join(p + " " if p in ",.!?" else " " + espeak.phonemize(p.strip(), "ta") for p in parts if p.strip())
    return re.sub(r"\s+(?=[,.!?])", "", re.sub(r"\s+", " ", said.replace("ɭ", "l").replace("ʉ", "u"))).strip()


class KokoroTamilEngine(KokoroEngine):
    ID = "kokoro-tamil"

    def __init__(self, model_dir):
        super().__init__(model_dir)
        self.name = "Kokoro Tamil"
        self.description = "The most natural Tamil here. Livelier melody than Indic-TTS, and questions sound like questions. Accepts Tamil script and Tunglish; English words are read with Tamil sounds."
        self.max_chars = 200
        self.capabilities = Capabilities(speed=(0.5, 2.0))
        self.licence = Licence("Apache 2.0", SOURCE, "yes", "By ragunath-ravi, from Kokoro-82M by hexgrad. Trained on the Rasa recordings of AI4Bharat, IIT Madras (CC BY 4.0).")

    @classmethod
    def voices(cls) -> list[Voice]:
        out = []
        for style, title, accent, note, hello in STYLES:
            for name, tamil_name, gender in (("Nila", "நிலா", "Female"), ("Arun", "அருண்", "Male")):
                suffix = "" if style == "traditional" else "-modern"
                out.append(Voice(f"{cls.ID}:{gender.lower()}{suffix}", f"{name} ({title})", cls.ID, accent, "ta-IN", gender, SOURCE, gender.lower(), "", f"{note} The recordings are those of the {gender.lower()} Rasa speaker.", style, hello.format(tamil_name), True))
        return out

    def load(self, backend, threads):
        self._vocab = self.read_vocab()
        self.model = Model(self.model_dir / "kokoro-tamil.onnx", backend, threads)
        with np.load(self.model_dir / "voices.npz") as z:
            self._styles = {k: z[k] for k in z.files}
        phonemes("தயார்.")

    def _ids(self, text, voice):
        text = text.strip()
        return [self._vocab[c] for c in phonemes(text + ("" if text[-1:] in ",.!?" else ".")) if c in self._vocab]
