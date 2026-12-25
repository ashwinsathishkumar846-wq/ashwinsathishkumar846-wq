"""
Developer tool: makes backend/app/text/tamil_words.txt.gz and english_words.txt.gz, the word frequencies that text/tunglish.py uses.

    python scripts/build_tamil_words.py ta_word_prob_dict.json frequency_dictionary_en_82_765.txt

The first file is in word_prob_dicts.zip of https://github.com/AI4Bharat/IndicXlit/releases/tag/v1.0 (MIT licence),
the second in https://github.com/wolfgarbe/SymSpell (MIT licence).
"""
import codecs
import gzip
import heapq
import json
import math
import re
import sys
from pathlib import Path

TARGET = Path(__file__).resolve().parents[1] / "backend" / "app" / "text"
TAMIL_WORDS, ENGLISH_WORDS = 120_000, 30_000


def write(name: str, rows: list[tuple[str, float]]) -> None:
    """One word and its logarithmic probability in tenths on each line."""
    text = "".join(f"{w} {round(-10 * math.log(p))}\n" for w, p in rows)
    (TARGET / name).write_bytes(gzip.compress(text.encode(), 9, mtime=0))
    print(name, len(rows), (TARGET / name).stat().st_size)


def main(tamil: Path, english: Path) -> None:
    pattern, best, rest, decoder = re.compile(r'("(?:[^"\\]|\\.)*"):\s*([0-9.eE+-]+)(?=[,}])'), [], "", codecs.getincrementaldecoder("utf-8")()
    with tamil.open("rb") as f:
        while block := f.read(1 << 24):
            rest, end = rest + decoder.decode(block), 0
            for m in pattern.finditer(rest):
                end, p = m.end(), float(m[2])
                if len(best) < TAMIL_WORDS * 5 // 4:
                    heapq.heappush(best, (p, m[1]))
                elif p > best[0][0]:
                    heapq.heapreplace(best, (p, m[1]))
            rest = rest[end:]
    rows = [(json.loads(w), p) for p, w in sorted(best, reverse=True)]
    write("tamil_words.txt.gz", [(w, p) for w, p in rows if re.fullmatch(r"[அ-ஹஃ][\u0b80-\u0bcd\u0bd7]*", w)][:TAMIL_WORDS])
    counts = [line.split() for line in english.read_text(encoding="utf-8-sig").splitlines()]
    total = sum(int(n) for _, n in counts)
    write("english_words.txt.gz", [(w, int(n) / total) for w, n in counts if w.isalpha()][:ENGLISH_WORDS])


if __name__ == "__main__":
    main(Path(sys.argv[1]), Path(sys.argv[2]))
