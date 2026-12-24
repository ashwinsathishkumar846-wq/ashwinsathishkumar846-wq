"""Numbers as English words. British style says "one hundred and five", American "one hundred five"."""
from __future__ import annotations

ONES = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".split()
TENS = "_ _ twenty thirty forty fifty sixty seventy eighty ninety".split()
SCALES = ["", "thousand", "million", "billion", "trillion", "quadrillion", "quintillion"]
IRREGULAR = {"one": "first", "two": "second", "three": "third", "five": "fifth", "eight": "eighth", "nine": "ninth", "twelve": "twelfth"}


def _below_thousand(n: int, british: bool) -> str:
    out = []
    if n >= 100:
        out += [ONES[n // 100], "hundred"]
        n %= 100
        if n and british:
            out.append("and")
    if n >= 20:
        out.append(TENS[n // 10] + (f"-{ONES[n % 10]}" if n % 10 else ""))
    elif n or not out:
        out.append(ONES[n])
    return " ".join(out)


def cardinal(n: int, british: bool = False) -> str:
    if n < 0:
        return "minus " + cardinal(-n, british)
    if n >= 1000 ** len(SCALES):
        return digits(str(n))
    if n < 1000:
        return _below_thousand(n, british)
    groups = []
    while n:
        n, r = divmod(n, 1000)
        groups.append(r)
    out = []
    for i in range(len(groups) - 1, -1, -1):
        if groups[i]:
            words = _below_thousand(groups[i], british)
            if british and i == 0 and groups[i] < 100:
                words = "and " + words
            out.append(f"{words} {SCALES[i]}".strip())
    return " ".join(out)


def ordinal(n: int, british: bool = False) -> str:
    head, sep, last = cardinal(n, british).rpartition(" ")
    tens, dash, one = last.rpartition("-")
    if one in IRREGULAR:
        one = IRREGULAR[one]
    elif one.endswith("y"):
        one = one[:-1] + "ieth"
    else:
        one += "th"
    return head + sep + tens + dash + one


def digits(s: str) -> str:
    return " ".join(ONES[int(c)] for c in s if c.isdigit())


def decimal(s: str, british: bool = False) -> str:
    whole, _, frac = s.replace(",", "").partition(".")
    words = cardinal(int(whole or 0), british)
    return f"{words} point {digits(frac)}" if frac else words


def year(n: int, british: bool = False) -> str:
    """1984 -> nineteen eighty-four, 1905 -> nineteen oh five, 2005 -> two thousand five, 2024 -> twenty twenty-four."""
    if 2000 <= n <= 2009 or n % 1000 == 0:
        return cardinal(n, british)
    hi, lo = divmod(n, 100)
    if lo == 0:
        return f"{cardinal(hi)} hundred"
    return f"{cardinal(hi)} {'oh ' + ONES[lo] if lo < 10 else cardinal(lo)}"
