#!/usr/bin/env python3
"""Print the text of a DOCX, TXT or MD resume. PDFs: Claude's Read tool opens them directly."""
import sys
import zipfile
import xml.etree.ElementTree as ET
from pathlib import Path

W = "{http://schemas.openxmlformats.org/wordprocessingml/2006/main}"


def docx(path):
    with zipfile.ZipFile(path) as z:
        parts = [n for n in z.namelist() if n == "word/document.xml" or n.startswith(("word/header", "word/footer"))]
        parts.sort(key=lambda n: (not n.startswith("word/header"), n))
        for n in parts:
            info = z.getinfo(n)
            if info.file_size > 20_000_000:
                sys.exit("error: document part is implausibly large")
            data = z.read(n)
            if b"<!DOCTYPE" in data[:2000]:
                sys.exit("error: refusing XML with a DOCTYPE")
            for p in ET.fromstring(data).iter(W + "p"):
                yield "".join(e.text or "" if e.tag == W + "t" else "\t" if e.tag == W + "tab"
                              else "\n" if e.tag == W + "br" else "" for e in p.iter())


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    f = Path(sys.argv[1])
    ext = f.suffix.lower()
    if ext == ".docx":
        print("\n".join(docx(f)))
    elif ext in (".txt", ".md"):
        print(f.read_text(encoding="utf-8", errors="replace"))
    elif ext == ".pdf":
        sys.exit("PDF: open it with Claude's Read tool instead")
    else:
        sys.exit(f"error: unsupported resume format {ext or '(none)'}; use PDF, DOCX, TXT or MD")
