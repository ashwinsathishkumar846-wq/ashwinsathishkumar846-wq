"""MeloTTS English. Used for its Australian female voice, which no other suitable local model offers."""
from __future__ import annotations

import re

import numpy as np

from ..audio.assemble import fade_edges, trim_silence
from . import espeak
from .base import Capabilities, Engine, Licence, Voice
from .runtime import Model

SOURCE = "https://github.com/myshell-ai/MeloTTS"
START, TONE = "_", 7  # English tones start at 7 in the shared table of all languages
# eSpeak's phonemes in the model's own symbols, for words the dictionary does not contain
_IPA = sorted({
    "a^ɪ": "ay", "a^ʊ": "aw", "e^ɪ": "ey", "o^ʊ": "ow", "ə^ʊ": "ow", "ɔ^ɪ": "oy", "t^ʃ": "ch", "d^ʒ": "jh", "ɪ^ə": "ih r", "e^ə": "eh r", "ʊ^ə": "uh r",
    "iː": "iy", "i": "iy", "ɪ": "ih", "ᵻ": "ih", "ɛ": "eh", "e": "eh", "æ": "ae", "a": "ae", "ɑː": "aa", "ɑ": "aa", "ɒ": "aa", "ɔː": "ao", "ɔ": "ao", "ʌ": "ah", "ə": "ah", "ɐ": "ah",
    "ʊ": "uh", "uː": "uw", "u": "uw", "ɜː": "er", "ɚ": "er", "ə^l": "ah l", "p": "p", "b": "b", "t": "t", "d": "d", "k": "k", "ɡ": "g", "g": "g", "f": "f", "v": "V", "θ": "th", "ð": "dh",
    "s": "s", "z": "z", "ʃ": "sh", "ʒ": "zh", "h": "hh", "m": "m", "n": "n", "ŋ": "ng", "l": "l", "r": "r", "ɹ": "r", "ɾ": "t", "j": "y", "w": "w",
}.items(), key=lambda kv: -len(kv[0]))
_VOWELS = set("aa ae ah ao aw ay eh er ey ih iy ow oy uh uw".split())


class MeloEngine(Engine):
    ID = "melo-en"

    def __init__(self, model_dir):
        super().__init__(model_dir)
        self.id, self.name = self.ID, "MeloTTS English"
        self.description = "Adds an Australian female voice. Less even than Kokoro, so listen through the result before you publish it."
        self.sample_rate, self.max_chars = 44100, 250
        self.capabilities = Capabilities(speed=(0.5, 2.0), variation=True)
        self.licence = Licence("MIT", "https://github.com/myshell-ai/MeloTTS/blob/main/LICENSE", "yes")
        self._tokens: dict[str, int] = {}
        self._words: dict[str, tuple[list[str], list[int]]] = {}

    @classmethod
    def voices(cls) -> list[Voice]:
        return [Voice(f"{cls.ID}:au", "Matilda", cls.ID, "Australian", "en-AU", "Female", SOURCE, 3, "", "MeloTTS speaker EN-AU")]

    def load(self, backend, threads):
        lines = (self.model_dir / "tokens.txt").read_text(encoding="utf-8").split("\n")
        self._tokens = {k: int(v) for k, v in (x.rsplit(" ", 1) for x in lines if x.strip())}
        self._words = {}
        with open(self.model_dir / "lexicon.txt", encoding="utf-8") as f:
            for line in f:
                word, *rest = line.split()
                n = len(rest) // 2
                # The packaged dictionary writes "v", but the model was trained with "V" (post_replace_ph in MeloTTS).
                self._words.setdefault(word, (["V" if p == "v" else p for p in rest[:n]], [int(t) for t in rest[n:]]))
        self.model = Model(self.model_dir / "model.onnx", backend, threads)

    def unload(self):
        super().unload()
        self._words = {}

    def _spell(self, word: str) -> tuple[list[str], list[int]]:
        ipa, phones, tones, stress = espeak.phonemize(word, "en-us", tie="^"), [], [], 0
        while ipa:
            if ipa[0] in "ˈˌ":
                stress, ipa = (2 if ipa[0] == "ˈ" else 3), ipa[1:]
                continue
            match = next(((k, v) for k, v in _IPA if ipa.startswith(k)), None)
            if match is None:
                ipa = ipa[1:]
                continue
            for p in match[1].split():
                phones.append(p)
                tones.append(TONE + (stress or 1) if p in _VOWELS else TONE)
                stress = 0 if p in _VOWELS else stress
            ipa = ipa[len(match[0]):]
        return phones, tones

    def _phones(self, text: str) -> tuple[list[str], list[int]]:
        phones, tones = [START], [TONE]
        for word in re.findall(r"[A-Za-zÀ-ɏ]+(?:'[A-Za-z]+)?|[,.!?…;:—-]", text):
            mark = {";": ",", ":": ",", "—": ","}.get(word, word)
            if mark in self._tokens and not word[0].isalnum():
                p, t = [mark], [TONE]
            else:
                p, t = self._words.get(word.lower()) or self._spell(word)
            phones += p
            tones += t
        return [*phones, START], [*tones, TONE]

    def synthesize(self, text, voice, speed=1.0, variation=0.5):
        """
        Speaks clause by clause. This ONNX version has no BERT text features, and without them the model runs words together
        across commas ("patience, and" became "patience stand"). Separate clauses with a short pause avoid that.
        """
        out = []
        for clause in re.split(r"(?<=[,;:—])\s*", text):
            audio = fade_edges(trim_silence(self._speak(clause, voice, speed, variation), self.sample_rate), self.sample_rate)
            if audio.size:
                out += [audio, np.zeros(int(self.sample_rate * CLAUSE_PAUSE / speed), np.float32)]
        return np.concatenate(out[:-1]) if out else np.zeros(0, np.float32)

    def _speak(self, text, voice, speed, variation):
        phones, tones = self._phones(text)
        if len(phones) <= 3:
            return np.zeros(0, np.float32)
        x, t = np.zeros((1, 2 * len(phones) + 1), np.int64), np.zeros((1, 2 * len(phones) + 1), np.int64)
        x[0, 1::2], t[0, 1::2] = [self._tokens.get(p, self._tokens["UNK"]) for p in phones], tones
        k = 0.4 + 1.2 * variation
        return self.model.run({
            "x": x, "x_lengths": np.array([x.shape[1]], np.int64), "tones": t, "sid": np.array([voice.native_id], np.int64),
            "noise_scale": np.array([NOISE * k], np.float32), "noise_scale_w": np.array([NOISE_W * k], np.float32), "length_scale": np.array([LENGTH / speed], np.float32),
        }).reshape(-1).astype(np.float32)


NOISE, NOISE_W, LENGTH, CLAUSE_PAUSE = 0.3, 0.3, 1.1, 0.09
