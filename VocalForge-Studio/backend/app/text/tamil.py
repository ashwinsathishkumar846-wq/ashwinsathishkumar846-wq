"""Turns a Tamil script into plain Tamil letters: numbers, dates, money, abbreviations and English words become Tamil words."""
from __future__ import annotations

import re
from functools import lru_cache

from . import tunglish

TAMIL = "\u0b80-\u0bff"
PULLI, U, AA = "்", "ு", "ா"

ONES = "பூஜ்ஜியம் ஒன்று இரண்டு மூன்று நான்கு ஐந்து ஆறு ஏழு எட்டு ஒன்பது பத்து பதினொன்று பன்னிரண்டு பதிமூன்று பதினான்கு பதினைந்து பதினாறு பதினேழு பதினெட்டு பத்தொன்பது".split()
TENS = "_ _ இருபது முப்பது நாற்பது ஐம்பது அறுபது எழுபது எண்பது தொண்ணூறு".split()
TENS_JOINED = "_ _ இருபத்து முப்பத்து நாற்பத்து ஐம்பத்து அறுபத்து எழுபத்து எண்பத்து தொண்ணூற்று".split()  # before another number
HUNDREDS = "_ நூறு இருநூறு முந்நூறு நானூறு ஐந்நூறு அறுநூறு எழுநூறு எண்ணூறு தொள்ளாயிரம்".split()
HUNDREDS_JOINED = "_ நூற்று இருநூற்று முந்நூற்று நானூற்று ஐந்நூற்று அறுநூற்று எழுநூற்று எண்ணூற்று தொள்ளாயிரத்து".split()
MONTHS = "ஜனவரி பிப்ரவரி மார்ச் ஏப்ரல் மே ஜூன் ஜூலை ஆகஸ்ட் செப்டம்பர் அக்டோபர் நவம்பர் டிசம்பர்".split()

NUM = r"\d+(?:,\d{2,3})*,\d{3}(?:\.\d+)?|\d+(?:\.\d+)?"  # 1,50,000 and 150,000
SCALE = "ஆயிரம்|லட்சம்|இலட்சம்|கோடி|மில்லியன்|பில்லியன்"
CURRENCY = {"₹": ("ரூபாய்", "பைசா"), "$": ("டாலர்", "சென்ட்"), "£": ("பவுண்டு", "பென்ஸ்"), "€": ("யூரோ", "சென்ட்")}
UNITS = {
    "km/h": "கிலோமீட்டர் வேகம்", "kmph": "கிலோமீட்டர் வேகம்", "km": "கிலோமீட்டர்", "கிமீ": "கிலோமீட்டர்", "cm": "சென்டிமீட்டர்", "mm": "மில்லிமீட்டர்", "m": "மீட்டர்",
    "kg": "கிலோ", "mg": "மில்லிகிராம்", "g": "கிராம்", "ml": "மில்லிலிட்டர்", "l": "லிட்டர்", "L": "லிட்டர்", "°C": "டிகிரி செல்சியஸ்", "°F": "டிகிரி ஃபாரன்ஹீட்", "°": "டிகிரி",
    "KB": "கேபி", "MB": "எம்பி", "GB": "ஜிபி", "TB": "டிபி", "%": "சதவீதம்",
}
DOTTED_UNITS = {"கி.மீ": "கிலோமீட்டர்", "செ.மீ": "சென்டிமீட்டர்", "மி.மீ": "மில்லிமீட்டர்", "கி.கி": "கிலோ", "மி.லி": "மில்லிலிட்டர்", "மி.கி": "மில்லிகிராம்"}
ABBREVIATIONS = [
    (r"எ\s?\.\s?கா\s?\.?(?=[\s:,]|$):?", "எடுத்துக்காட்டாக,"), (r"கி\.\s?பி\.?(?=\s|$)", "கிறிஸ்துவுக்குப் பின்"), (r"கி\.\s?மு\.?(?=\s|$)", "கிறிஸ்துவுக்கு முன்"),
    (r"(?<!\S)(திரு|திருமதி|செல்வி|டாக்டர்|பேராசிரியர்)\.(?=\s*\S)", r"\1 "), (r"(?<!\S)பேரா\.(?=\s*\S)", "பேராசிரியர் "), (r"(?<!\S)மரு\.(?=\s*\S)", "மருத்துவர் "),
    (r"\bDr\.?(?=\s)", "டாக்டர்"), (r"\bMr\.?(?=\s)", "மிஸ்டர்"), (r"\bMrs\.?(?=\s)", "மிஸ்ஸஸ்"), (r"\betc\.?(?=\W|$)", "முதலியன"), (r"\bvs\.?(?=\s)", "வெர்சஸ்"),
]
LETTERS = dict(zip("ABCDEFGHIJKLMNOPQRSTUVWXYZ", "ஏ பி சி டி இ எஃப் ஜி ஹெச் ஐ ஜே கே எல் எம் என் ஓ பி க்யூ ஆர் எஸ் டி யூ வி டபிள்யூ எக்ஸ் ஒய் இசட்".split()))
# English words with a usual Tamil spelling that the rules below would miss.
WORDS = {
    "youtube": "யூடியூப்", "google": "கூகுள்", "whatsapp": "வாட்ஸ்அப்", "facebook": "ஃபேஸ்புக்", "instagram": "இன்ஸ்டாகிராம்", "twitter": "ட்விட்டர்", "chatgpt": "சாட் ஜிபிடி", "claude": "கிளாட்", "python": "பைத்தான்", "windows": "விண்டோஸ்",
    "video": "வீடியோ", "computer": "கம்ப்யூட்டர்", "laptop": "லேப்டாப்", "mobile": "மொபைல்", "phone": "ஃபோன்", "internet": "இன்டர்நெட்", "online": "ஆன்லைன்", "app": "ஆப்", "email": "இமெயில்", "software": "சாஃப்ட்வேர்", "website": "வெப்சைட்",
    "music": "மியூசிக்", "camera": "கேமரா", "manager": "மேனேஜர்", "engineer": "இன்ஜினியர்", "engineering": "இன்ஜினியரிங்", "science": "சயின்ஸ்", "technology": "டெக்னாலஜி", "business": "பிசினஸ்", "market": "மார்க்கெட்", "marketing": "மார்க்கெட்டிங்", "company": "கம்பெனி", "project": "ப்ராஜெக்ட்", "report": "ரிப்போர்ட்",
    "artificial": "ஆர்ட்டிஃபிஷியல்", "intelligence": "இன்டெலிஜென்ஸ்", "advanced": "அட்வான்ஸ்ட்", "student": "ஸ்டூடன்ட்", "teacher": "டீச்சர்", "university": "யுனிவர்சிட்டி", "government": "கவர்ன்மென்ட்", "minister": "மினிஸ்டர்", "cricket": "கிரிக்கெட்", "cinema": "சினிமா", "film": "ஃபிலிம்", "movie": "மூவி", "hotel": "ஹோட்டல்", "super": "சூப்பர்",
    "time": "டைம்", "file": "ஃபைல்", "digital": "டிஜிட்டல்", "system": "சிஸ்டம்", "service": "சர்வீஸ்", "good": "குட்", "morning": "மார்னிங்", "welcome": "வெல்கம்", "please": "ப்ளீஸ்", "sorry": "சாரி", "very": "வெரி", "audio": "ஆடியோ", "voice": "வாய்ஸ்", "studio": "ஸ்டூடியோ", "script": "ஸ்கிரிப்ட்",
    "hospital": "ஹாஸ்பிடல்", "doctor": "டாக்டர்", "office": "ஆபீஸ்", "college": "காலேஜ்", "school": "ஸ்கூல்", "class": "கிளாஸ்", "bus": "பஸ்", "train": "ட்ரெயின்", "car": "கார்", "bank": "பேங்க்", "police": "போலீஸ்", "india": "இந்தியா", "tamil": "தமிழ்", "chennai": "சென்னை",
    "ok": "ஓகே", "okay": "ஓகே", "hello": "ஹலோ", "hi": "ஹாய்", "thank": "தேங்க்", "thanks": "தேங்க்ஸ்", "you": "யூ", "the": "தி", "a": "எ", "and": "அண்ட்", "of": "ஆஃப்", "to": "டு", "i": "ஐ", "sir": "சார்", "madam": "மேடம்", "subscribe": "சப்ஸ்கிரைப்", "channel": "சேனல்", "like": "லைக்", "share": "ஷேர்",
    "mr": "மிஸ்டர்", "mrs": "மிஸ்ஸஸ்", "dr": "டாக்டர்", "vs": "வெர்சஸ்", "theater": "தியேட்டர்", "theatre": "தியேட்டர்", "bike": "பைக்", "late": "லேட்", "sunday": "சண்டே", "life": "லைஃப்", "friend": "ஃப்ரெண்ட்", "friends": "ஃப்ரெண்ட்ஸ்", "work": "வொர்க்", "ticket": "டிக்கெட்", "enjoy": "என்ஜாய்", "try": "ட்ரை", "busy": "பிஸி", "mass": "மாஸ்", "trailer": "ட்ரெய்லர்", "scene": "சீன்", "message": "மெசேஜ்", "social": "சோஷியல்", "dialogue": "டயலாக்", "dialog": "டயலாக்", "action": "ஆக்ஷன்", "climax": "க்ளைமாக்ஸ்", "story": "ஸ்டோரி", "hero": "ஹீரோ", "heroine": "ஹீரோயின்", "sure": "ஷ்யூர்", "sad": "சேட்", "song": "சாங்", "photo": "ஃபோட்டோ", "news": "நியூஸ்", "road": "ரோடு", "shop": "ஷாப்", "money": "மணி", "glass": "க்ளாஸ்", "simple": "சிம்பிள்", "save": "சேவ்", "use": "யூஸ்", "full": "ஃபுல்", "plan": "ப்ளான்", "beach": "பீச்", "mins": "மினிட்ஸ்", "min": "மினிட்", "minutes": "மினிட்ஸ்", "hr": "ஹவர்", "hrs": "ஹவர்ஸ்", "sec": "செகண்ட்", "rs": "ரூ", "chance": "சான்ஸ்", "problem": "ப்ராப்ளம்", "traffic": "ட்ராஃபிக்", "mind": "மைண்ட்", "team": "டீம்", "tension": "டென்ஷன்", "happy": "ஹேப்பி",
}


def cardinal(n: int, joined: bool = False) -> str:
    """The number as words. `joined` gives the form that stands before a smaller number."""
    if n < 20:
        return ONES[n]
    if n < 100:
        t, r = divmod(n, 10)
        return f"{TENS_JOINED[t]} {ONES[r]}" if r else TENS[t]
    if n < 1000:
        h, r = divmod(n, 100)
        return f"{HUNDREDS_JOINED[h]} {cardinal(r)}" if r else HUNDREDS[h]
    if n < 100_000:
        k, r = divmod(n, 1000)
        many = "" if k == 1 else cardinal(k)
        many = {3: "மூவ", 5: "ஐய"}.get(k, many[:-1])  # the final u of the multiplier gives way: இரண்டு + ஆயிரம் = இரண்டாயிரம்
        word = "ஆயிரம்" if k == 1 else many + AA + "யிரம்"
        return f"{word[:-2]}த்து {cardinal(r)}" if r else word
    if n < 10_000_000:
        k, r = divmod(n, 100_000)
        word = ("ஒரு" if k == 1 else cardinal(k)) + " லட்சம்"
        return f"{word[:-2]}த்து {cardinal(r)}" if r else word
    k, r = divmod(n, 10_000_000)
    word = ("ஒரு" if k == 1 else cardinal(k)) + " கோடி"
    return f"{word}யே {cardinal(r)}" if r else word


def digits(s: str) -> str:
    return " ".join(ONES[int(c)] for c in s if c.isdigit())


def number(s: str) -> str:
    whole, _, frac = s.replace(",", "").partition(".")
    if len(whole) > 15:
        return digits(whole)
    return cardinal(int(whole or 0)) + (f" புள்ளி {digits(frac)}" if frac else "")


def inflect(word: str, ending: str, loan: bool = False) -> str:
    """Joins a case or ordinal ending to a word: ஐந்து + ஆம் = ஐந்தாம், ஆயிரம் + இல் = ஆயிரத்தில். Loan words keep their m."""
    signs = {"அ": "", "ஆ": "ா", "இ": "ி", "உ": "ு", "ஐ": "ை", "ஏ": "ே", "ஓ": "ோ"}
    if ending[0] not in signs:  # an ending that begins with a consonant, such as க்கு
        return (word[:-2] + "த்து" if word.endswith("ம்") and not loan else word[:-1] + U if word.endswith(PULLI) and not word.endswith("ய்") else word) + ending
    sign, rest = signs[ending[0]], ending[1:]
    if word.endswith(U):
        return word[:-1] + sign + rest
    if word.endswith("ம்") and not loan:
        return (word[:-1] if ending[0] in "ஆஉ" and ending != "ஆல்" else word[:-2] + "த்த") + sign + rest
    if word.endswith(PULLI):
        return word[:-1] + sign + rest
    return word + ("வ" if word[-1] in "ாூோொௌ" else "ய") + sign + rest  # வீடியோ + ஐ = வீடியோவை, கோடி + இல் = கோடியில்


ENDINGS = {"ம்": "ஆம்", "வது": "ஆவது", "வதாக": "ஆவதாக", "ல்": "இல்", "லிருந்து": "இலிருந்து", "ன்": "இன்"}
CASE = "இலிருந்து|லிருந்து|இல்|ல்|இன்|ன்|ஆல்|உம்|ஐ|க்கும்|க்குள்|க்கு"


# English words. eSpeak NG gives their sound, and these tables write the sound in Tamil letters.
_VOWELS = {  # sound: (at the start of a word, after a consonant)
    "iː": ("ஈ", "ீ"), "i": ("இ", "ி"), "ɪ": ("இ", "ி"), "ᵻ": ("இ", "ி"), "eɪ": ("ஏ", "ே"), "ɛ": ("எ", "ெ"), "e": ("எ", "ெ"), "æ": ("ஆ", "ே"), "ɑː": ("ஆ", "ா"), "ɑ": ("ஆ", "ா"), "ɔː": ("ஆ", "ா"), "ɔ": ("ஆ", "ா"), "oː": ("ஓ", "ோ"),
    "oʊ": ("ஓ", "ோ"), "ʊ": ("உ", "ு"), "uː": ("ஊ", "ூ"), "u": ("உ", "ு"), "ʌ": ("அ", ""), "ə": ("அ", ""), "ɐ": ("அ", ""), "ɜː": ("எர்", "ெர்"), "ɚ": ("அர்", "ர்"), "aɪ": ("ஐ", "ை"), "aʊ": ("அவு", "வு"), "ɔɪ": ("ஆய்", "ாய்"), "a": ("அ", ""),
}
_CONSONANTS = {
    "p": "ப", "b": "ப", "t": "ட", "d": "ட", "ɾ": "ட", "ʔ": "ட", "k": "க", "ɡ": "க", "g": "க", "f": "ஃப", "v": "வ", "θ": "த", "ð": "த", "s": "ஸ", "z": "ஸ", "ʃ": "ஷ", "ʒ": "ஷ", "h": "ஹ",
    "tʃ": "ச", "dʒ": "ஜ", "m": "ம", "n": "ன", "ŋ": "ங", "l": "ல", "ɹ": "ர", "r": "ர", "j": "ய", "w": "வ", "x": "க",
}
_SOUND = re.compile("|".join(sorted(map(re.escape, [*_VOWELS, *_CONSONANTS, "əl"]), key=len, reverse=True)))
_HARD = {"p": "ப", "t": "ட", "k": "க", "tʃ": "ச"}  # Tamil reads a single one of these between vowels as b, d, g or s, so it is doubled


def _spell(ipa: str, word: str) -> str:
    ipa = re.sub(r"[ˈˌ]", "", ipa).replace("ɔːɹ", "oːɹ").replace("ɔɹ", "oːɹ").replace("ɚɹ", "əɹ").replace("ɾ", "t" if "t" in word else "d")
    ipa = re.sub("mənt", "mɛnt", re.sub("[əɐ]$", "ɑː", ipa))  # a final a is long in Tamil spelling: டேட்டா
    sounds = _SOUND.findall(ipa)
    out, open_ = "", False  # open_: the last letter is a consonant that still waits for its vowel
    for i, s in enumerate(sounds):
        after = sounds[i + 1] if i + 1 < len(sounds) else ""
        if s == "əl":
            out, open_ = out + ("" if open_ else "ய" if out else "அ") + "ல", True
        elif s in _VOWELS:
            first, sign = _VOWELS[s]
            if open_:
                out += sign
            elif not out:
                out += first
            else:  # a vowel after a vowel needs a glide
                out += "ய" + sign
            open_ = False
        else:
            if open_:
                out += PULLI
            letter = _CONSONANTS[s]
            if s == "n":
                letter = "ந" if not out else "ஞ" if after in ("tʃ", "dʒ") else "ண" if after in ("t", "d", "ɾ") else "ன"
            if s == "l" and open_ and sounds[i - 1] in ("p", "b", "k", "ɡ", "g", "f"):
                letter = "ள"  # ப்ளே, க்ளிக்
            if s == "tʃ" and "tch" in word and i and sounds[i - 1] in _VOWELS:
                letter = "ட்ச"  # மேட்ச்
            elif s in _HARD and i and sounds[i - 1] in _VOWELS and (after in _VOWELS or after == "əl"):
                letter = letter + PULLI + letter
            out, open_ = out + letter, True
    return out + (PULLI if open_ else "")


@lru_cache(4096)
def english_word(word: str) -> str:
    if word.lower() in WORDS:
        return WORDS[word.lower()]
    if word[-1:] == "s" and len(word) > 4 and word[:-1].lower() in WORDS:
        return WORDS[word[:-1].lower()] + "ஸ்"
    if len(word) == 1 or (word.isupper() and (len(word) <= 3 or not re.search("[AEIOU]", word))):
        return " ".join(LETTERS[c] for c in word.upper() if c in LETTERS)
    from ..engines.espeak import phonemize
    return _spell(phonemize(word, "en-us"), word.lower()) or " ".join(LETTERS[c] for c in word.upper() if c in LETTERS)


LATIN = r"[A-Za-zÀ-ÿ]+(?:['’][a-z]+)?"
_ENDING = {"ku": "க்கு", "kku": "க்கு", "ukku": "க்கு", "kum": "க்கும்", "la": "ல", "le": "ல", "nu": "னு", "oda": "ஓட", "ode": "ஓட", "um": "உம்", "ah": "ஆ", "aa": "ஆ", "a": "ஆ", "eh": "ஏ", "ae": "ஏ", "na": "னா"}


def _attach(word: str, typed: str) -> str:
    """A spoken ending on a loan word: ஆபீஸ் + ku = ஆபீஸுக்கு, லேட் + ah = லேட்டா."""
    e = _ENDING[typed]
    if e in ("ல", "னு", "னா"):
        return word + ("" if e == "ல" or word.endswith(PULLI) else "ன்") + e  # இல்ல + na = இல்லன்னா
    if word[-3:-2] != PULLI and (word[-2:] in ("ட்", "க்", "ப்", "ச்") or re.fullmatch(r"ஃ?[க-ஹ][ிுெொ]?ல்", word)):
        word += word[-2] + PULLI  # லேட்டா, ஃபுல்லா, பீச்சுக்கு
    return inflect(word, e, loan=True)


def _number_endings(text: str) -> str:
    text = re.sub(r"\b(\d{1,3})[kK]\b", r"\g<1>000", text)  # 10k views
    text = re.sub(r"(?<=\d)(?:st|nd|rd|th)\b", "-வது", text)
    return re.sub(r"(?<=\d)[ -]?(ku|kku|ukku|la)(?![A-Za-z])", lambda m: "-ல்" if m[1] == "la" else "-க்கு", text)


def from_latin(text: str) -> str:
    """Writes everything in English letters with Tamil letters: Tunglish by meaning, English words by sound. The rest stays as it is."""
    text = _number_endings(text)
    capitals = sum(len(w) > 3 and bool(re.search("[AEIOU]", w)) for w in re.findall(r"\b[A-Z]+\b", text)) > 1 and not re.search(r"\b[a-z]{3}", text)  # a script typed in capitals

    def word(w: str) -> tuple[str, bool]:
        short = not capitals and len(w) > 1 and w.isupper() and (len(w) <= 3 or not re.search("[AEIOUY]", w))
        tamil = None if short or (w.lower() in WORDS and w.lower() not in tunglish.FIXED) else tunglish.to_tamil(w)
        if tamil:
            return tamil, False
        loan = None if short or w.lower() in WORDS or w.lower() in tunglish.words().english else tunglish.loan_with_ending(w)
        return (_attach(english_word(loan[0]), loan[1]) if loan else english_word(w.lower() if capitals else w)), True

    def pair(m: re.Match) -> str:
        first, loan = word(m[1])
        if not m[2]:
            return first
        if not loan and m[2].lower() not in ("na", "ah", "aa", "eh", "ae"):  # "mani ku" is மணிக்கு if that is a word
            joined = tunglish.candidates((m[1] + m[2]).lower())
            if joined:
                return joined[0][1]
        return _attach(first, m[2].lower())
    text = re.sub(rf"({LATIN})(?:[ -](ku|kku|ukku|kum|la|le|nu|oda|ode|um|ah|aa|eh|ae|na(?=\s*[,.?!]|\s+(?:oru|naan|nee))|(?<=\benna )na|(?<=\billa )na|(?<=\bapdi )na)(?![A-Za-z]))?", pair, text)
    return re.sub(rf"(?<![{TAMIL}])நல்ல(?= (?:இரு|பண்|தெரி|சொல்|தூங்|சாப்|பாடு|பேசு|படி|பாரு|பாத்|பாக்|வரு|விளை|தான்|தா |இல்ல|கேளு|போகு|போச்))", "நல்லா", text)  # typed alike: a good film, sleep well


# Spoken Tamil. Numbers and everyday words that are said differently from how they are written.
SPOKEN = {k: v for k, v in (pair.split("=") for pair in """
    ஒன்று=ஒண்ணு இரண்டு=ரெண்டு மூன்று=மூணு நான்கு=நாலு ஐந்து=அஞ்சு ஒன்பது=ஒம்பது பதினொன்று=பதினொண்ணு பன்னிரண்டு=பன்னெண்டு பதிமூன்று=பதிமூணு பதினான்கு=பதினாலு பதினைந்து=பதினஞ்சு பத்தொன்பது=பத்தொம்பது இருபது=இருவது நாற்பது=நாப்பது ஐம்பது=அம்பது அறுபது=அறுவது எழுபது=எழுவது எண்பது=எம்பது
    இருபத்து=இருவத்தி முப்பத்து=முப்பத்தி நாற்பத்து=நாப்பத்தி ஐம்பத்து=அம்பத்தி அறுபத்து=அறுவத்தி எழுபத்து=எழுவத்தி எண்பத்து=எம்பத்தி தொண்ணூற்று=தொண்ணூத்தி முந்நூறு=முன்னூறு ஐந்நூறு=ஐநூறு நூற்று=நூத்தி இருநூற்று=இருநூத்தி முந்நூற்று=முன்னூத்தி நானூற்று=நானூத்தி ஐந்நூற்று=ஐநூத்தி அறுநூற்று=அறுநூத்தி எழுநூற்று=எழுநூத்தி எண்ணூற்று=எண்ணூத்தி
    ஆயிரத்து=ஆயிரத்தி தொள்ளாயிரத்து=தொள்ளாயிரத்தி இரண்டாயிரம்=ரெண்டாயிரம் இரண்டாயிரத்து=ரெண்டாயிரத்தி நான்காயிரம்=நாலாயிரம் நான்காயிரத்து=நாலாயிரத்தி ஐயாயிரத்து=ஐயாயிரத்தி மூவாயிரத்து=மூவாயிரத்தி லட்சத்து=லட்சத்தி ஐம்பதாயிரம்=அம்பதாயிரம் இருபதாயிரம்=இருவதாயிரம் இரண்டாவது=ரெண்டாவது மூன்றாவது=மூணாவது நான்காவது=நாலாவது ஐந்தாவது=அஞ்சாவது இரண்டாம்=ரெண்டாம் மூன்றாம்=மூணாம் நான்காம்=நாலாம் ஐந்தாம்=அஞ்சாம்
    நாம்=நாம நாங்கள்=நாங்க நீங்கள்=நீங்க அவர்கள்=அவங்க இவர்கள்=இவங்க அவர்களுக்கு=அவங்களுக்கு அவர்களின்=அவங்க எங்கள்=எங்க உங்கள்=உங்க அவர்=அவரு இவர்=இவரு யார்=யாரு எங்கே=எங்க இங்கே=இங்க அங்கே=அங்க இன்று=இன்னைக்கு நேற்று=நேத்து நாளை=நாளைக்கு இப்பொழுது=இப்போ இப்போது=இப்போ எப்பொழுது=எப்போ எப்போது=எப்போ அப்பொழுது=அப்போ அப்போது=அப்போ பிறகு=அப்புறம் மிகவும்=ரொம்ப
    வேண்டும்=வேணும் வேண்டாம்=வேணாம் இல்லை=இல்ல இருக்கிறது=இருக்கு இருக்கிறேன்=இருக்கேன் இருக்கிறாய்=இருக்க இருக்கிறீர்கள்=இருக்கீங்க இருக்கிறார்கள்=இருக்காங்க இருக்கிறார்=இருக்காரு இருக்கிறான்=இருக்கான் இருக்கிறாள்=இருக்கா இருக்கின்றன=இருக்கு இருக்கிறோம்=இருக்கோம் இருந்தது=இருந்துச்சு வந்தது=வந்துச்சு போனது=போச்சு ஆனது=ஆச்சு
    வாருங்கள்=வாங்க தாருங்கள்=தாங்க செய்து=செஞ்சு பார்த்து=பாத்து பார்த்தேன்=பாத்தேன் பார்த்தால்=பாத்தா பார்க்க=பாக்க பார்க்கலாம்=பாக்கலாம் கேட்க=கேக்க கேட்கலாம்=கேக்கலாம் வைத்து=வச்சு படித்து=படிச்சு நினைத்து=நெனச்சு நினைத்தேன்=நெனச்சேன் முடிந்தது=முடிஞ்சது தெரியவில்லை=தெரியல முடியவில்லை=முடியல வீட்டில்=வீட்டுல வீட்டிற்கு=வீட்டுக்கு பணத்தை=பணத்த தண்ணீர்=தண்ணி
    செல்கிறேன்=போறேன் செல்கிறோம்=போறோம் செல்கிறார்கள்=போறாங்க செல்கிறீர்கள்=போறீங்க செல்கிறார்=போறாரு செல்கிறது=போகுது செல்ல=போக செல்லலாம்=போலாம் சென்றேன்=போனேன் சென்றார்=போனாரு சென்றார்கள்=போனாங்க வருகிறது=வருது வருகிறீர்கள்=வர்றீங்க வருகிறாய்=வர்ற உள்ளது=இருக்கு உள்ளன=இருக்கு போகிறது=போகுது எல்லோரும்=எல்லாரும் சிறிய=சின்ன எவ்வளவு=எவ்ளோ அவ்வளவு=அவ்ளோ இவ்வளவு=இவ்ளோ என்றால்=னா என்று=னு
""".split())}
_SPOKEN_ENDINGS = [  # each result must itself be a known word
    ("க்கிறார்கள்", ("க்கிறாங்க", "க்குறாங்க")), ("கிறார்கள்", ("றாங்க", "குறாங்க")), ("க்கிறேன்", ("க்கிறேன்", "க்குறேன்")), ("கிறேன்", ("றேன்", "குறேன்")), ("கிறோம்", ("றோம்", "குறோம்")), ("கிறீர்கள்", ("றீங்க", "குறீங்க")), ("கிறார்", ("றாரு", "குறாரு")), ("கிறான்", ("றான்", "குறான்")),
    ("கிறாள்", ("றா", "குறா")), ("கிறாய்", ("ற", "குற")), ("க்கிறது", ("க்குது",)), ("கிறது", ("து", "யுது")), ("ினார்கள்", ("ினாங்க", "னாங்க")), ("வார்கள்", ("வாங்க",)), ("ார்கள்", ("ாங்க",)), ("ீர்கள்", ("ீங்க",)), ("ுங்கள்", ("ுங்க",)), ("ியுள்ளது", ("ியிருக்கு",)),
    ("வில்லை", ("ல",)), ("களுக்கு", ("ங்களுக்கு",)), ("த்தில்", ("த்துல",)), ("ட்டில்", ("ட்டுல",)), ("யில்", ("யில", "ல")), ("த்திற்கு", ("த்துக்கு",)), ("ிற்கு", ("ுக்கு",)), ("ினார்", ("ினாரு",)), ("ன்னார்", ("ன்னாரு",)), ("ந்தார்", ("ந்தாரு",)), ("ட்டார்", ("ட்டாரு",)), ("வேண்டும்", ("ணும்",)), ("ங்கள்", ("ங்க",)),
]


def spoken(text: str) -> str:
    """Written Tamil as people say it. Forms that are spoken already stay as they are."""
    common = tunglish.words().common

    def say(w: str) -> str:
        if w in SPOKEN:
            return SPOKEN[w]
        w = w.replace("வருகிற", "வர்ற") if w.startswith("வருகிற") else w
        for ending, choices in _SPOKEN_ENDINGS:
            if w.endswith(ending) and len(w) > len(ending):
                if ending == "கிறது":
                    return w[: -len(ending)] + ("து" if w[: -len(ending)][-1] == U else "யுது" if w[: -len(ending)].endswith("ய்") else "குது")  # பாடுது, செய்யுது
                known = [w[: -len(ending)] + c for c in choices if w[: -len(ending)] + c in common]
                if known:
                    return min(known, key=common.get)
                return w[: -len(ending)] + choices[0] if ending.startswith("கிற") and w[: -len(ending)][-1] in (U, PULLI) else w  # this ending is regular: பாடுகிறாள் = பாடுறா
        return w

    def word(m: re.Match) -> str:
        w = m[0]
        if w.endswith(AA) and w not in SPOKEN:  # a question: வருகிறீர்களா = வர்றீங்களா
            for base in (w[:-1] + PULLI, w[:-1] + U):
                said = say(base)
                if said != base:
                    return said + "ளா" if said.endswith("ங்க") else (said[:-1] if said[-1] in (U, PULLI) else said) + AA
        return say(w)
    text = re.sub(rf"([{TAMIL}]+?)(?:க்)?\s?(?:கொண்டிருக்|கொண்டு\s?இருக்)கிற", lambda m: re.sub("ித்து$", "ிச்சு", m[1]) + "ட்டு இருக்கிற", text)  # படித்துக்கொண்டிருக்கிறேன்
    text = re.sub(rf"([{TAMIL}]+)([கசதப]){PULLI}(?= \2)", lambda m: m[1] if m[1] in common or m[1] in SPOKEN else m[0], text)  # எனக்குத் தெரியும்
    text = re.sub(rf"[{TAMIL}]+", word, text)
    text = re.sub(rf"([{TAMIL}]*க்க|[{TAMIL}]*[லயரகடவண]) வேணும்", lambda m: m[1] + "ணும்" if m[1] + "ணும்" in common else m[0], text)  # செய்ய வேண்டும் = செய்யணும்
    return re.sub(rf"(?<=([{TAMIL}])) (?=(?:னு|னா)(?![{TAMIL}]))", lambda m: "" if m[1] == PULLI else "ன்", text)


def is_tamil(c: str) -> bool:
    return "\u0b80" <= c <= "\u0bff"


def to_words(text: str, style: str = "traditional", marks: bool = False) -> str:
    """Leaves only Tamil letters, spaces, commas and full stops, and with `marks` also ! and ?. Style "modern" gives the spoken form of numbers and of written endings."""
    text = text.translate({0x0BE6 + i: str(i) for i in range(10)}).replace("ஶ", "ஷ").replace("ௐ", "ஓம்").replace("ஂ", "ம்").replace("௹", "₹")
    text = _number_endings(text)
    for pattern, long in ABBREVIATIONS:
        text = re.sub(pattern, long, text)
    for short, long in DOTTED_UNITS.items():
        text = re.sub(rf"(?<![{TAMIL}]){short.replace('.', chr(92) + '.' + chr(92) + 's?')}(?:\.(?=\s*\S))?", f" {long}", text)
    text = re.sub(r"(?:ரூ|Rs|INR)\s?\.?\s?(?=\d)", "₹", text)

    halves = {"1/2": "அரை", "1/4": "கால்", "3/4": "முக்கால்"}
    text = re.sub(r"\b(\d+) and 1/2\b", lambda m: re.sub(f"{U}$", "", cardinal(int(m[1]))) + "ரை", text)  # 2½ = இரண்டரை
    text = re.sub(r"\b(?:(\d+) and )?(1/2|1/4|3/4)(?![\d/])", lambda m: (cardinal(int(m[1])) + " " if m[1] else "") + halves[m[2]], text)

    # Initials: "மு.க.", "எம்.ஜி.ஆர்." and one initial before a name at the start of a sentence
    part = rf"(?:[அ-ஹ][ா-ௌ{PULLI}]?(?:[க-ஹ]{PULLI})?|[A-Z])"
    text = re.sub(rf"(?<![{TAMIL}A-Za-z.])(?:{part}\.\s?){{2,}}", lambda m: re.sub(r"\.\s?", " ", m[0]), text)
    text = re.sub(rf"((?:^|[.!?]\s)\s*)({part})\.\s?(?=[{TAMIL}A-Z]{{3,}})", r"\1\2 ", text)

    # Dates (day first, as in India) and times
    def date(d: str, mo: str, y: str, original: str) -> str:
        return f"{MONTHS[int(mo) - 1]} {cardinal(int(d))}, {cardinal(int(y))}" if 1 <= int(mo) <= 12 and 1 <= int(d) <= 31 else original
    text = re.sub(r"\b(\d{4})-(\d{2})-(\d{2})\b", lambda m: date(m[3], m[2], m[1], m[0]), text)
    text = re.sub(r"\b(\d{1,2})([/.-])(\d{1,2})\2(\d{4})\b", lambda m: date(m[1], m[3], m[4], m[0]), text)

    def clock(m: re.Match) -> str:
        h, mi, half = int(m[1]), int(m[2] or 0), re.sub(r"\W", "", m[3] or "").upper()
        if h > 24 or mi > 59:
            return m[0]
        words = cardinal(h) + (f" {cardinal(mi)}" if mi else "")
        if not half:
            return words
        of_day = ("அதிகாலை" if h % 12 < 5 else "காலை") if half == "AM" else "மதியம்" if h % 12 < 4 else "மாலை" if h % 12 < 7 else "இரவு"
        return f"{of_day} {words}" + ("" if re.match(r"\s*மணி", m.string[m.end():]) else " மணி")
    text = re.sub(r"\b(\d{1,2})(?:[:.](\d{2}))?\s?([aApP]\.?[mM]\b\.?)", clock, text)
    text = re.sub(r"\b(\d{1,2}):(\d{2})\b()", clock, text)
    text = re.sub(r"\b(\d{1,2})\.(\d{2})()(?=\s?-?மணி)", clock, text)

    # Money, telephone numbers, ranges
    def money(m: re.Match) -> str:
        unit, small = CURRENCY[m[1]]
        if m[3]:
            return f"{number(m[2])} {m[3]} {unit}"
        whole, _, frac = m[2].replace(",", "").partition(".")
        paise = int(frac.ljust(2, "0")[:2]) if frac else 0
        return " ".join(x for x in (f"{cardinal(int(whole))} {unit}" if int(whole) or not paise else "", f"{cardinal(paise)} {small}" if paise else "") if x)
    text = re.sub(rf"([₹$£€])\s?({NUM})(?:\s?({SCALE}))?(?:\s?/-)?", money, text)
    text = re.sub(r"(?<![\w.])\+?\d[\d -]{8,}\d(?![\d,.]\d)", lambda m: ", ".join(digits(p) for p in re.split(r"[ -]+", m[0]) if p.strip("+")) if len(re.sub(r"\D", "", m[0])) >= 10 else m[0], text)
    text = re.sub(rf"(?<![\d.-])({NUM})(?:\s[-–]\s|[-–])({NUM})(?![\d-])", r"\1 முதல் \2", text)

    # Units, then numbers with an ending (5-வது, 10-ம், 2024-ல், 500-க்கு), then the rest
    unit = "|".join(sorted(map(re.escape, UNITS), key=len, reverse=True))
    text = re.sub(rf"({NUM})\s?({unit})(?![A-Za-z{TAMIL}/])", lambda m: f"{number(m[1])} {UNITS[m[2]]}", text)

    def ending(m: re.Match) -> str:
        e = ENDINGS.get(m[2], m[2])
        if m[1] == "1" and e in ("ஆம்", "ஆவது"):
            return "ஒன்றாம்" if e == "ஆம்" else "முதலாவது"
        return inflect(number(m[1]), e)
    text = re.sub(rf"({NUM})\s?[-–]?\s?(ஆவதாக|வதாக|ஆவது|வது|ஆம்|ம்|{CASE})(?![{TAMIL}])", ending, text)
    text = re.sub(rf"(?<=\d)[-–](?=[{TAMIL}])", " ", text)
    text = re.sub(rf"(?<=[A-Za-z])(?=(?:{CASE})(?![{TAMIL}]))", "-", text)
    text = re.sub(r"(?<!\d)0\d+\b(?![.,]\d)", lambda m: digits(m[0]), text)
    text = re.sub(rf"(?<![\w.])-(?=\d)", "மைனஸ் ", text)
    text = re.sub(NUM, lambda m: f" {number(m[0])} ", text)

    # English words, then symbols
    text = re.sub(r"(?:https?://|www\.)\S+", lambda m: re.sub(r"^(?:https?://)?(?:www\.)?", "", m[0]).rstrip("/").replace(".", " dot ").replace("/", " "), text)
    text = re.sub(r"\b((?:[A-Z]\.){2,})", lambda m: m[0].replace(".", ""), text)
    text = from_latin(text)
    text = re.sub(rf"([{TAMIL}]+)[-–]({CASE})(?![{TAMIL}])", lambda m: inflect(m[1], ENDINGS.get(m[2], m[2]), loan=True), text)  # ரூபாய்-க்கு, channel-ஐ
    text = re.sub(rf"(?<=[{TAMIL}])[-–](?=[{TAMIL}])", " ", text)
    for a, b in (("&", " மற்றும் "), ("+", " பிளஸ் "), ("=", " சமம் "), ("@", " அட் "), ("%", " சதவீதம் "), ("#", " ")):
        text = text.replace(a, b)
    text = re.sub(r"[…।]" if marks else r"[!?…।]", ".", text)
    text = re.sub(r"[;:—()\[\]]", ", ", text)
    text = re.sub(rf"[^{TAMIL},.!?\s]", " ", text)
    text = re.sub(r"\s+([,.!?])", r"\1", text)
    text = re.sub(r"[,.!?]+", lambda m: next(c for c in "?!.," if c in m[0]), text)  # one sign is enough
    text = re.sub(r"\s{2,}", " ", text).strip(" ,")
    return spoken(text) if style == "modern" else text
