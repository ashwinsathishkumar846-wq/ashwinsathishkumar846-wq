"""Splits a script into pieces an engine can speak in one go, and decides how long to pause after each."""
from __future__ import annotations

import re
from dataclasses import dataclass

from . import tamil
from .normalize import clean, to_words

PAUSE_TAG = re.compile(r"\[\s*pause(?:\s*:?\s*(\d+(?:\.\d+)?)\s*(ms|s)?)?\s*\]", re.I)
# A sentence ends at . ! ? or … (with closing quotes) before a space, but not after an initial or inside "J. K. Rowling".
SENTENCE_END = re.compile(r"""(?<![\s."'(][A-Z]\.)(?<!^[A-Z]\.)(?<=[.!?…])(["')\]]*)\s+(?=["'(\[]*[^\sa-z])""")
CLAUSE_END = (r"(?<=[;:])\s+|\s+(?=—)", r"(?<=,)\s+", r"\s+(?=(?:and|but|or|because|which|while|that|when|where|so|although)\s)", r"\s+")


@dataclass(frozen=True)
class Chunk:
    text: str
    pause_ms: int  # silence after this piece
    paragraph: int


@dataclass(frozen=True)
class Pauses:
    sentence_ms: int = 350
    paragraph_ms: int = 800
    clause_ms: int = 120  # only where one very long sentence had to be split


def sentences(text: str) -> list[str]:
    out, start = [], 0
    for m in SENTENCE_END.finditer(text):
        out.append(text[start:m.end(1)].strip())
        start = m.end()
    out.append(text[start:].strip())
    return [s for s in out if re.search(r"\w", s)]


def split_long(sentence: str, limit: int, level: int = 0) -> list[str]:
    """Divides a sentence that exceeds the engine's limit at the strongest boundary available, never inside a word."""
    if len(sentence) <= limit:
        return [sentence]
    if level >= len(CLAUSE_END):
        return [sentence[i:i + limit] for i in range(0, len(sentence), limit)]
    out: list[str] = []
    for part in re.split(CLAUSE_END[level], sentence):
        for piece in split_long(part, limit, level + 1):
            if out and len(out[-1]) + 1 + len(piece) <= limit:
                out[-1] += " " + piece
            else:
                out.append(piece)
    return out


def chunk_script(script: str, max_chars: int, min_chars: int = 24, pauses: Pauses = Pauses(), british: bool = False, language: str = "en", style: str = "", marks: bool = False) -> list[Chunk]:
    """
    One chunk per sentence. This costs nothing in speed, because these models take time in proportion to
    the length, and it keeps the melody of each sentence and question intact. Very short sentences are
    joined with a neighbour in the same paragraph: models read two or three isolated words badly.
    """
    chunks: list[Chunk] = []
    for p, paragraph in enumerate(re.split(r"\n\s*\n", clean(script))):
        pieces: list[tuple[str, int]] = []
        position = 0
        spans = [(m.start(), m.end(), min(10_000, int(float(m[1] or 0.8) * (1 if m[2] and m[2].lower() == "ms" else 1000)))) for m in PAUSE_TAG.finditer(paragraph)]
        for start, end, pause in [*spans, (len(paragraph), len(paragraph), -1)]:
            # A line break inside a paragraph ends a sentence when punctuation is missing (titles, lists, verse).
            lines = [x.strip() for x in paragraph[position:start].split("\n") if x.strip()]
            # Tamil has no capital letters, so there a short line counts as complete.
            complete = lambda i: i + 1 < len(lines) and (len(lines[i]) < 50 if language == "ta" else lines[i + 1][:1].isupper())
            text = " ".join(x + "." if complete(i) and not re.search(r"""[.!?…,;:—-]["')]*$""", x) else x for i, x in enumerate(lines))
            position = end
            group: list[str] = []
            for s in sentences(tamil.to_words(text, style, marks) if language == "ta" else to_words(text, british)):
                if group and (len(s) < min_chars or len(group[-1]) < min_chars) and len(group[-1]) + 1 + len(s) <= max_chars:
                    group[-1] += " " + s
                else:
                    group.append(s)
            for i, s in enumerate(group):
                parts = split_long(s, max_chars)
                pieces += [(x, pauses.clause_ms) for x in parts[:-1]] + [(parts[-1], pauses.sentence_ms)]
            if pause >= 0:
                if pieces:
                    pieces[-1] = (pieces[-1][0], pause)
                elif chunks:
                    chunks[-1] = Chunk(chunks[-1].text, chunks[-1].pause_ms + pause, chunks[-1].paragraph)
        if pieces:
            if pieces[-1][1] in (pauses.sentence_ms, pauses.clause_ms):
                pieces[-1] = (pieces[-1][0], pauses.paragraph_ms)
            chunks += [Chunk(t, ms, p) for t, ms in pieces]
    if chunks:
        chunks[-1] = Chunk(chunks[-1].text, 0, chunks[-1].paragraph)
    return chunks
