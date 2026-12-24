"""Turns a written script into text that every engine can read aloud: symbols, numbers and abbreviations become words."""
from __future__ import annotations

import re
import unicodedata

from .numbers import cardinal, decimal, digits, ordinal, year

NUM = r"\d{1,3}(?:,\d{3})+(?:\.\d+)?|\d+(?:\.\d+)?"
MONTHS = "January February March April May June July August September October November December".split()
MONTH = "|".join(MONTHS) + "|Jan|Feb|Mar|Apr|Jun|Jul|Aug|Sept|Sep|Oct|Nov|Dec"
CURRENCY = {  # symbol: (one, many, one of the small unit, many)
    "$": ("dollar", "dollars", "cent", "cents"), "£": ("pound", "pounds", "penny", "pence"), "€": ("euro", "euros", "cent", "cents"),
    "₹": ("rupee", "rupees", "paisa", "paise"), "¥": ("yen", "yen", "sen", "sen"),
    "A$": ("Australian dollar", "Australian dollars", "cent", "cents"), "US$": ("US dollar", "US dollars", "cent", "cents"),
}
SCALE = {"k": "thousand", "K": "thousand", "m": "million", "M": "million", "bn": "billion", "B": "billion", "b": "billion", "tn": "trillion", "T": "trillion"}
UNITS = {
    "km/h": ("kilometre per hour", "kilometres per hour"), "kph": ("kilometre per hour", "kilometres per hour"), "mph": ("mile per hour", "miles per hour"),
    "km": ("kilometre", "kilometres"), "cm": ("centimetre", "centimetres"), "mm": ("millimetre", "millimetres"), "m": ("metre", "metres"),
    "kg": ("kilogram", "kilograms"), "mg": ("milligram", "milligrams"), "g": ("gram", "grams"), "lb": ("pound", "pounds"), "lbs": ("pound", "pounds"), "oz": ("ounce", "ounces"),
    "ft": ("foot", "feet"), "ml": ("millilitre", "millilitres"), "l": ("litre", "litres"), "L": ("litre", "litres"),
    "kHz": ("kilohertz", "kilohertz"), "MHz": ("megahertz", "megahertz"), "GHz": ("gigahertz", "gigahertz"), "Hz": ("hertz", "hertz"),
    "KB": ("kilobyte", "kilobytes"), "MB": ("megabyte", "megabytes"), "GB": ("gigabyte", "gigabytes"), "TB": ("terabyte", "terabytes"),
    "kW": ("kilowatt", "kilowatts"), "kWh": ("kilowatt hour", "kilowatt hours"), "W": ("watt", "watts"), "V": ("volt", "volts"),
    "ms": ("millisecond", "milliseconds"), "hrs": ("hour", "hours"), "hr": ("hour", "hours"), "mins": ("minute", "minutes"), "min": ("minute", "minutes"), "secs": ("second", "seconds"), "sec": ("second", "seconds"),
    "°C": ("degree Celsius", "degrees Celsius"), "°F": ("degree Fahrenheit", "degrees Fahrenheit"), "°": ("degree", "degrees"),
}
TITLES = {"Mr": "Mister", "Mrs": "Missus", "Ms": "Miz", "Dr": "Doctor", "Prof": "Professor", "Capt": "Captain", "Lt": "Lieutenant", "Sgt": "Sergeant", "Gen": "General", "Col": "Colonel", "Rev": "Reverend", "Hon": "Honourable", "Sen": "Senator", "Gov": "Governor"}
ABBREVIATIONS = [
    (r"\be\.\s?g\.,?", "for example,"), (r"\bi\.\s?e\.,?", "that is,"), (r"\betc\.(?=\s+[A-Z]|\s*$)", "et cetera."), (r"\betc\.", "et cetera"),
    (r"\bvs?\.(?=\s)", "versus"), (r"\bvs\b", "versus"), (r"\bapprox\.", "approximately"), (r"\bdept\.", "department"), (r"\bDept\.", "Department"), (r"\best\.(?=\s\d)", "established"),
    (r"\bInc\.", "Incorporated"), (r"\bLtd\b\.?", "Limited"), (r"\bCorp\.", "Corporation"), (r"\bJr\b\.?", "Junior"), (r"\bSr\.", "Senior"), (r"\bet al\.", "and others"),
    (r"\bNo\.(?=\s?\d)", "number"), (r"\bno\.(?=\s?\d)", "number"), (r"\bFig\.(?=\s?\d)", "Figure"), (r"\bVol\.(?=\s?\d)", "Volume"), (r"\bpp?\.(?=\s?\d)", "page"), (r"\bCh\.(?=\s?\d)", "Chapter"),
    (r"\bPh\.?\s?D\b\.?", "P H D"), (r"\bU\.S\.A\.?(?=\W|$)", "U S A"), (r"\bU\.S\.(?=\W|$)", "U S"), (r"\bU\.K\.(?=\W|$)", "U K"), (r"\bw/o\b", "without"), (r"\bw/(?=\s)", "with"),
    (r"\bSt\.(?=\s+[A-Z][a-z])", "Saint"), (r"(?<=[a-z])\s+St\b\.", " Street"), (r"(?<=[a-z])\s+Ave\b\.?", " Avenue"), (r"(?<=[a-z])\s+Rd\b\.?", " Road"), (r"\bBlvd\b\.?", "Boulevard"), (r"\bMt\.(?=\s[A-Z])", "Mount"),
]
FRACTIONS = {"½": "1/2", "⅓": "1/3", "⅔": "2/3", "¼": "1/4", "¾": "3/4", "⅛": "1/8"}
FRACTION_WORDS = {2: ("half", "halves"), 3: ("third", "thirds"), 4: ("quarter", "quarters"), 5: ("fifth", "fifths"), 8: ("eighth", "eighths"), 10: ("tenth", "tenths")}
MONARCHS = "Henry|Louis|George|Edward|Elizabeth|Charles|William|Richard|James|Philip|Francis|Frederick|Napoleon|Pius|Benedict|John Paul|Ramesses|Catherine|Alexander|Nicholas"
ROMAN = {"I": 1, "V": 5, "X": 10, "L": 50}
EMOJI = re.compile("[\U0001F000-\U0001FAFF\u2600-\u27BF\uFE0F\u200D\u20E3\U0001F1E6-\U0001F1FF]+")


def _roman(s: str) -> int:
    values = [ROMAN[c] for c in s]
    return sum(-v if i + 1 < len(values) and v < values[i + 1] else v for i, v in enumerate(values))


def clean(text: str) -> str:
    """Removes what is not spoken (markup, emoji, invisible characters) and unifies punctuation. Keeps paragraphs."""
    text = text.replace("\r\n", "\n").replace("\r", "\n")
    for a, b in FRACTIONS.items():
        text = re.sub(rf"(?<=\d){a}", f" and {b}", text).replace(a, b)
    text = unicodedata.normalize("NFC", text)
    text = EMOJI.sub("", re.sub(r"[\u200b-\u200f\u2060\ufeff\u00ad]", "", text))
    text = re.sub(r"[\u00a0\u2000-\u200a\u202f\t]", " ", text)
    text = re.sub(r"[‘’‚‛′`´]", "'", text)
    text = re.sub(r"[“”„‟«»″]", '"', text)
    text = re.sub(r"\[([^\]\n]+)\]\((?:https?://|www\.)[^)\s]+\)", r"\1", text)  # Markdown links
    text = re.sub(r"(?m)^ {0,3}#{1,6} +(.+?)[ #]*$", lambda m: m[1] + ("" if m[1][-1] in ".!?:" else "."), text)
    text = re.sub(r"(?m)^[ \t]*(?:[-*•▪◦–]|\d{1,2}[.)])[ \t]+(\S.*?)[ \t]*$", lambda m: m[1] + ("" if m[1][-1] in ".!?:;," else "."), text)
    text = re.sub(r"(\*\*|__)(?=\S)(.+?)(?<=\S)\1", r"\2", text)
    text = re.sub(r"(?<!\w)([*_])(?=\S)([^*_\n]+?)(?<=\S)\1(?!\w)", r"\2", text)
    text = re.sub(r"\s*(?:—|―|--+|(?<=[^\d\s])\s*–\s*(?=[^\d\s])|\s–\s)\s*", " — ", text)
    text = re.sub(r"\.{3,}", "…", text)
    text = re.sub(r"([!?]){2,}", lambda m: "?" if "?" in m[0] else "!", text)
    text = re.sub(r"[ ]{2,}", " ", text)
    return re.sub(r"\n[ \t]*\n\s*", "\n\n", text).strip()


def to_words(text: str, british: bool = False) -> str:
    """Expands abbreviations, dates, times, money, units and numbers in one paragraph."""
    card = lambda s: decimal(s, british)

    def link(m: re.Match) -> str:
        host = re.sub(r"^(?:https?://)?(?:www\.)?", "", m[0]).rstrip("/.,")
        tail = m[0][len(m[0].rstrip(".,")):]
        return re.sub(r"\s+", " ", host.replace(".", " dot ").replace("/", " slash ").replace("-", " dash ").replace("_", " underscore ")) + tail
    text = re.sub(r"\b[\w.+-]+@[\w-]+\.[\w.-]*\w", lambda m: m[0].replace("@", " at ").replace(".", " dot ").replace("_", " underscore ").replace("-", " dash "), text)
    text = re.sub(r"(?:https?://|www\.)\S+|\b[\w-]+\.(?:com|org|net|io|ai|edu|gov|co\.uk|com\.au)(?:/\S*)?\b", link, text)

    for short, long in TITLES.items():
        text = re.sub(rf"\b{short}\.?(?=\s+[A-Z])" if short in ("Mr", "Mrs", "Ms", "Dr", "Prof") else rf"\b{short}\.(?=\s+[A-Z])", long, text)
    for pattern, long in ABBREVIATIONS:
        text = re.sub(pattern, long, text)
    text = re.sub(rf"\b({MONTH})\.(?=\s?\d)", r"\1", text)
    full = lambda m: next(x for x in MONTHS if x.startswith(m[:3]))

    # Dates
    def iso(m: re.Match) -> str:
        y, mo, d = int(m[1]), int(m[2]), int(m[3])
        if not (1 <= mo <= 12 and 1 <= d <= 31):
            return m[0]
        return f"the {ordinal(d)} of {MONTHS[mo - 1]}, {year(y, british)}" if british else f"{MONTHS[mo - 1]} {ordinal(d)}, {year(y, british)}"
    text = re.sub(r"\b(\d{4})-(\d{2})-(\d{2})\b", iso, text)
    text = re.sub(rf"\b({MONTH})\s+(\d{{1,2}})(?:st|nd|rd|th)?,?\s+(\d{{4}})\b(,?)", lambda m: f"{full(m[1])} {ordinal(int(m[2]))}, {year(int(m[3]), british)}{m[4]}", text)
    text = re.sub(rf"\b(the\s+)?(\d{{1,2}})(?:st|nd|rd|th)?\s+(?:of\s+)?({MONTH})(?:,?\s+(\d{{4}}))?\b", lambda m: f"the {ordinal(int(m[2]))} of {full(m[3])}" + (f" {year(int(m[4]), british)}" if m[4] else ""), text)
    text = re.sub(rf"\b({MONTH})\s+(\d{{1,2}})(?:st|nd|rd|th)?\b(?!\s*(?:%|:|\.\d))", lambda m: f"{full(m[1])} {ordinal(int(m[2]))}", text)

    # Times
    def clock(m: re.Match) -> str:
        h, mi, half = int(m[1]), int(m[2] or 0), (m[3] or "").replace(".", "").replace(" ", "").upper()
        if h > 24 or mi > 59 or (m[2] is None and not half):
            return m[0]
        words = cardinal(h) + ("" if mi == 0 and half else " o'clock" if mi == 0 and h <= 12 else " hundred" if mi == 0 else f" oh {cardinal(mi)}" if mi < 10 else f" {cardinal(mi)}")
        end = "." if (m[3] or "").endswith(".") and re.match(r"\s+[A-Z]|\s*$", m.string[m.end():]) else ""
        return words + (f" {half[0]} M" if half else "") + end
    text = re.sub(r"\b(\d{1,2})(?::(\d{2}))?\s?([aApP]\.?\s?[mM]\b\.?)", clock, text)
    text = re.sub(r"\b(\d{1,2}):(\d{2})\b(?!:)()", clock, text)
    text = re.sub(r"\b24/7\b", "twenty-four seven", text)

    # Money
    def money(m: re.Match) -> str:
        one, many, cent, cents = CURRENCY[m[1]]
        if re.search(r"\b[Aa]n? $", m.string[:m.start()]) and re.match(r" (?!and\b|or\b|a\b|per\b|to\b|for\b|in\b|on\b)[a-z]", m.string[m.end():]):
            many = one  # "a five dollar coffee"
        value, scale = m[2].replace(",", ""), m[3] or m[4]
        if scale:
            return f"{card(value)} {SCALE.get(scale, scale)} {many}"
        whole, _, frac = value.partition(".")
        frac = int(frac.ljust(2, "0")[:2]) if frac else 0
        parts = [f"{cardinal(int(whole), british)} {one if int(whole) == 1 else many}"] if int(whole) or not frac else []
        if frac:
            parts.append(f"{cardinal(frac)} {cent if frac == 1 else cents}")
        return " and ".join(parts)
    text = re.sub(rf"(US\$|A\$|[$£€₹¥])\s?({NUM})(?:\s?(thousand|million|billion|trillion)\b|(k|K|m|M|bn|B|b|tn|T)\b)?", money, text)

    # Ranges, percentages, units
    text = re.sub(r"\b(\d{4})\s?[-–]\s?(\d{4})\b", lambda m: f"{year(int(m[1]), british)} to {year(int(m[2]), british)}" if 1000 <= int(m[1]) < int(m[2]) < 2100 else m[0], text)
    text = re.sub(rf"(?<![\d.-])({NUM})\s?[-–]\s?({NUM})(?![\d-]|\.\d)", lambda m: f"{m[1]} to {m[2]}" if float(m[1].replace(",", "")) < float(m[2].replace(",", "")) else m[0], text)
    text = re.sub(rf"({NUM})\s?%", lambda m: f"{card(m[1])} percent", text)
    text = re.sub(r"(\d)\s?[x×]\s?(?=\d)", r"\1 by ", text)
    unit = "|".join(sorted(map(re.escape, UNITS), key=len, reverse=True))
    text = re.sub(rf"(?<![\w.])(-?)({NUM})\s?({unit})(?![\w/°])", lambda m: f"{'minus ' if m[1] else ''}{card(m[2])} {UNITS[m[3]][m[2] != '1']}", text)
    text = re.sub(rf"\b({NUM})(k|K|M|bn|B)\b", lambda m: f"{card(m[1])} {SCALE[m[2]]}", text)

    # Fractions, ordinals, decades, years, other numbers
    def fraction(m: re.Match) -> str:
        a, b = int(m[1]), int(m[2])
        if b not in FRACTION_WORDS or a >= b:
            return f"{cardinal(a, british)} over {cardinal(b, british)}"
        return f"{'a' if a == 1 and m.string[:m.start()].endswith('and ') else cardinal(a)} {FRACTION_WORDS[b][a > 1]}"
    text = re.sub(r"(?<![\d/])(\d{1,2})/(\d{1,2})(?![\d/])", fraction, text)
    text = re.sub(r"\b(\d+)(?:st|nd|rd|th)\b", lambda m: ordinal(int(m[1]), british), text)

    def decade(m: re.Match) -> str:
        n = int(m[2])
        word = year(n, british) if n >= 100 else cardinal(n)
        return word[:-1] + "ies" if word.endswith("y") else word + "s"
    text = re.sub(r"(')?\b(\d{2}|\d{3}0)'?s\b", lambda m: decade(m) if int(m[2]) % 10 == 0 else m[0], text)
    text = re.sub(rf"\b({MONARCHS})\s+([IVXL]+)\b(?!')", lambda m: f"{m[1]} the {ordinal(_roman(m[2]))}", text)
    text = re.sub(r"\b(War|Chapter|Part|Act|Volume|Phase|Section|Book|Type|Rocky|Apollo)\s+([IVXL]+)\b(?!')", lambda m: f"{m[1]} {cardinal(_roman(m[2]))}", text)
    text = re.sub(r"(?<!\w)\+?\d[\d ()-]{8,}\d", lambda m: ", ".join(digits(p) for p in re.split(r"[ ()-]+", m[0]) if p.strip("+")) if len(re.sub(r"\D", "", m[0])) >= 9 else m[0], text)
    text = re.sub(r"\b\d+(?:\.\d+){2,}\b", lambda m: " point ".join(cardinal(int(p)) for p in m[0].split(".")), text)
    text = re.sub(r"(?<![\d,.])(1[1-9]\d{2}|20\d{2})(?!\d|,\d|\.\d)", lambda m: year(int(m[1]), british), text)
    text = re.sub(r"(?<![\w.,])0\d+\b(?![.,]\d)", lambda m: digits(m[0]), text)
    text = re.sub(r"(?<=[A-Za-z])(?=\d)|(?<=\d)(?=[A-Za-z])", " ", text)
    text = re.sub(rf"(?<![\w.])-(?=\d)", "minus ", text)
    text = re.sub(NUM, lambda m: card(m[0]), text)

    # Symbols
    for a, b in (("&", " and "), ("@", " at "), ("+", " plus "), ("=", " equals "), ("%", " percent "), ("~", " about "), ("°", " degrees "), ("#", " number "), ("©", ""), ("®", ""), ("™", ""), ("§", " section "), ("×", " times ")):
        text = text.replace(a, b)
    text = re.sub(r"(?<=\w)/(?=\w)", " or ", text)
    text = re.sub(r"[\[\]{}<>|\\^*_~]", " ", text)
    text = re.sub(r"\s+([,.!?;:…])", r"\1", text)
    return re.sub(r"\s{2,}", " ", text).strip()
