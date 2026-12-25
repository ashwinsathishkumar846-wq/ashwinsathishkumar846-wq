"""
Tunglish: Tamil typed with English letters ("naan nalla iruken"), mixed with real English words.

People spell Tamil words in many ways, so there is no fixed table. For each word this module
  1. looks for Tamil words that could be written that way, and weighs how well the spelling fits against how common the word is,
  2. compares the best of them with the English word of the same spelling, if there is one,
  3. asks IndicXlit, a small neural model by AI4Bharat, when neither is found (names and rare forms).
The word frequencies come from IndicXlit's word tables and contain spoken as well as written Tamil. scripts/build_tamil_words.py made the files.
"""
from __future__ import annotations

import gzip
import json
import logging
import re
import threading
from collections import defaultdict
from functools import lru_cache
from pathlib import Path

import numpy as np

log = logging.getLogger("vocalforge")
HERE = Path(__file__).parent
PULLI = "்"
SIGNS = dict(zip("ாிீுூெேைொோௌ", "ஆஇஈஉஊஎஏஐஒஓஔ"))
VOWELS = set("அஆஇஈஉஊஎஏஐஒஓஔ")

# How each Tamil letter is typed, with a cost for each unusual spelling.
_VOWEL = {
    "அ": {"a": 0, "u": 1.2, "e": 1.2, "aa": 1.6}, "ஆ": {"aa": 0, "a": .3, "ah": .8, "aah": .8}, "இ": {"i": 0, "e": .8, "y": 1, "ee": 1.6}, "ஈ": {"ee": 0, "ii": 0, "i": .4, "ea": .6, "ie": .8, "e": .9},
    "உ": {"u": 0, "o": 1.1, "oo": 1.4}, "ஊ": {"oo": 0, "uu": 0, "u": .3}, "எ": {"e": 0, "a": 1.4, "ye": .4, "i": 1.4}, "ஏ": {"e": .1, "ae": .2, "ea": .3, "ay": .7, "ee": .5, "ye": .4, "aye": .6, "eh": .5, "a": 1.3},
    "ஐ": {"ai": 0, "ei": .3, "ay": .3, "e": .8, "i": 1, "a": .9, "y": .6}, "ஒ": {"o": 0, "u": .9}, "ஓ": {"o": .1, "oo": .1, "oh": .4, "oa": .4}, "ஔ": {"au": 0, "ow": .1, "ou": .2, "av": .5},
}
_CONSONANT = {  # letter: at the start, doubled, after its nasal, elsewhere
    "க": ({"k": 0, "g": .4, "kh": .6, "c": 1, "q": 1}, {"kk": 0, "k": .25, "ck": .5, "gg": 1.2, "g": 1.3}, {"g": 0, "k": .4, "gh": .6, "h": .8}, {"g": 0, "k": .3, "h": .4, "gh": .6, "kh": .9}),
    "ச": ({"s": 0, "ch": .2, "c": .8, "sh": .5}, {"ch": 0, "cch": 0, "chch": 0, "tch": .3, "c": .7, "s": 1.2, "ss": .8}, {"j": 0, "ch": .2, "s": .8, "g": 1}, {"s": 0, "ch": .5, "sh": .6, "c": 1, "ss": .5}),
    "ட": ({"t": 0, "d": .2}, {"tt": 0, "t": .25, "td": .8, "dt": .8, "dd": 1, "th": 1.4}, {"d": 0, "t": .4, "dd": .5}, {"d": 0, "t": .4, "dh": 1.2}),
    "த": ({"th": 0, "t": .3, "dh": .2, "d": .4}, {"tth": 0, "th": .1, "thth": 0, "t": .7, "tt": .5, "dh": .9}, {"dh": 0, "th": 0, "d": .1, "t": .7}, {"dh": 0, "th": 0, "d": .4, "t": .8}),
    "ப": ({"p": 0, "b": .3, "ph": .8}, {"pp": 0, "p": .25, "b": 1.2, "bb": 1}, {"b": 0, "p": .2}, {"b": 0, "p": .3, "bh": .5}),
    "ற": ({"r": 0}, {"tr": 0, "ttr": 0, "tt": .5, "t": .9, "rr": .8, "thr": .5}, {"dr": 0, "r": .25, "tr": .1, "d": 1, "nr": .3}, {"r": 0, "rr": .2, "dr": .6}),
}
_OTHER = {  # letter: single, doubled
    "ர": ({"r": 0, "rr": .5}, None), "ல": ({"l": 0, "ll": .6}, {"ll": 0, "l": .3}), "ள": ({"l": .1, "ll": .6}, {"ll": .1, "l": .35}), "ழ": ({"zh": 0, "z": .3, "l": .35, "zhl": .4, "ll": .8, "y": 1}, None),
    "ம": ({"m": 0, "mm": .7}, {"mm": 0, "m": .3}), "ன": ({"n": 0, "nn": .7}, {"nn": 0, "n": .3}), "ந": ({"n": 0, "nn": .8}, {"nn": .1, "n": .5}), "ண": ({"n": 0, "nn": .7}, {"nn": 0, "n": .3}),
    "ங": ({"n": 0, "ng": .5}, {"ng": 0}), "ஞ": ({"gn": 0, "ny": 0, "nj": .2, "n": .4}, {"nj": 0, "nny": 0, "ny": .2, "nn": .6}), "ய": ({"y": 0, "i": .5, "": .9, "yy": .5}, {"yy": 0, "y": .2, "iy": .3}), "வ": ({"v": 0, "w": .1, "vv": .6, "": 1.3}, {"vv": 0, "v": .2, "w": .3, "ww": .4}),
    "ஸ": ({"s": 0, "ss": .4, "z": .5, "sh": .6}, {"ss": 0, "s": .2}), "ஷ": ({"sh": 0, "s": .4, "ch": .8}, {"sh": 0, "s": .4}), "ஜ": ({"j": 0, "g": .8, "z": 1, "jh": .4}, {"jj": 0, "j": .2}), "ஹ": ({"h": 0, "": 1}, {"h": 0}), "ஃப": ({"f": 0, "ph": .4, "p": .8}, {"ff": 0, "f": .2, "p": .9}),
    "ஃ": ({"": .3, "h": .3, "k": .5}, None),
}
_NASAL = {"க": "ங", "ச": "ஞ", "ட": "ண", "த": "ந", "ப": "ம", "ற": "ன"}
_CLASS = {"k": "K", "g": "K", "q": "K", "s": "S", "c": "S", "j": "S", "z": "L", "t": "T", "d": "T", "p": "P", "b": "P", "f": "P", "v": "V", "w": "V", "l": "L", "m": "N", "n": "N", "r": "R"}

# Short forms and frequent words that the general method would get wrong or could confuse with English.
FIXED = {k: v for line in """
    en=என் un=உன் una=உன்ன unna=உன்ன enna=என்ன ena=என்ன nan=நான் naan=நான் na=நா naa=நா nee=நீ ni=நீ da=டா daa=டா di=டி dei=டேய் dai=டேய் ok=ஓகே k=ஓகே kk=ஓகே okay=ஓகே la=ல le=ல ku=கு nu=னு nnu=னு num=னும் tha=தா dha=தா than=தான் dhan=தான் dhaan=தான் thaan=தான்
    ah=ஆ oh=ஓ aah=ஆ aiyo=ஐயோ ayyo=ஐயோ aiyoo=ஐயோ bro=ப்ரோ broo=ப்ரோ pls=ப்ளீஸ் plz=ப்ளீஸ் plss=ப்ளீஸ் thx=தேங்க்ஸ் u=யூ ur=யுவர் r=ஆர் msg=மெசேஜ் frnd=ஃப்ரெண்ட் frnds=ஃப்ரெண்ட்ஸ் gud=குட் nyt=நைட் gn=குட்~நைட் gm=குட்~மார்னிங் tmrw=டுமாரோ lol=லால் btw=பை~த~வே omg=ஓ~மை~காட்
    ithu=இது idhu=இது idu=இது athu=அது adhu=அது adu=அது ethu=எது edhu=எது oru=ஒரு inga=இங்க enga=எங்க anga=அங்க ange=அங்க inge=இங்க enge=எங்க illa=இல்ல ila=இல்ல ille=இல்ல illai=இல்லை iruku=இருக்கு irukku=இருக்கு iruka=இருக்கா irukka=இருக்கா irukkaa=இருக்கா irukaa=இருக்கா irukum=இருக்கும் irukkum=இருக்கும்
    seri=சரி sari=சரி semma=செம்ம sema=செம செம=செம semaya=செமையா semmaya=செம்மையா romba=ரொம்ப rmba=ரொம்ப ramba=ரொம்ப nalla=நல்ல nallaa=நல்லா nala=நல்ல pola=போல pa=பா ma=மா ya=யா ye=யே yaar=யார் yaru=யாரு yaaru=யாரு yar=யார் inniku=இன்னைக்கு innaiku=இன்னைக்கு innikku=இன்னைக்கு innaikku=இன்னைக்கு indru=இன்று nethu=நேத்து naalaiku=நாளைக்கு nalaiku=நாளைக்கு naalaikku=நாளைக்கு
    panra=பண்ற panren=பண்றேன் pandren=பண்றேன் panna=பண்ண pana=பண்ண pannu=பண்ணு machan=மச்சான் machaan=மச்சான் machi=மச்சி macha=மச்சா maccha=மச்சா pathathu=பாத்தது pathathe=பாத்ததே coimbatore=கோயம்புத்தூர் trichy=திருச்சி bangalore=பெங்களூர் madurai=மதுரை thala=தல thalaiva=தலைவா thambi=தம்பி anna=அண்ணா akka=அக்கா amma=அம்மா appa=அப்பா mani=மணி vera=வேற vere=வேற evlo=எவ்ளோ evalo=எவ்ளோ avlo=அவ்ளோ avalo=அவ்ளோ ivlo=இவ்ளோ ivalo=இவ்ளோ enaku=எனக்கு enakku=எனக்கு unaku=உனக்கு unakku=உனக்கு
    apo=அப்போ appo=அப்போ ipo=இப்போ ippo=இப்போ epo=எப்போ eppo=எப்போ apdi=அப்படி ipdi=இப்படி epdi=எப்படி appadi=அப்படி ippadi=இப்படி eppadi=எப்படி epadi=எப்படி apram=அப்புறம் aprm=அப்புறம் aprom=அப்புறம் appuram=அப்புறம் konjam=கொஞ்சம் konja=கொஞ்ச mattum=மட்டும் matum=மட்டும் thaane=தானே thane=தானே vida=விட vidu=விடு poda=போடா podi=போடி vaa=வா va=வா vada=வாடா po=போ poi=போய் poyi=போய்
    pakka=பக்கா paka=பாக்க paaka=பாக்க paakka=பாக்க pakkam=பக்கம் padam=படம் kadhai=கதை kathai=கதை vela=வேல velai=வேலை veedu=வீடு veetla=வீட்ல veetula=வீட்டுல veetuku=வீட்டுக்கு oorla=ஊர்ல ooru=ஊரு thanni=தண்ணி saptiya=சாப்டியா saptingala=சாப்டிங்களா sapten=சாப்டேன் sapta=சாப்ட sapdu=சாப்டு sapdalam=சாப்டலாம் sapda=சாப்ட sapadu=சாப்பாடு saapadu=சாப்பாடு
    kekuthu=கேக்குது kekudhu=கேக்குது varen=வரேன் vandhuten=வந்துட்டேன் vanthuten=வந்துட்டேன் solren=சொல்றேன் soldren=சொல்றேன் sollren=சொல்றேன் solra=சொல்ற poren=போறேன் pore=போறே pona=போனா ponen=போனேன் theriyum=தெரியும் theriyala=தெரியல theriyathu=தெரியாது theriyuma=தெரியுமா mudiyum=முடியும் mudiyathu=முடியாது mudiyadhu=முடியாது mudiyala=முடியல peru=பேரு per=பேர் edu=எடு yen=ஏன் pattu=பாட்டு malai=மலை sandhosam=சந்தோஷம் santhosam=சந்தோஷம் diwali=தீபாவளி ellarum=எல்லாரும் kettathu=கெட்டது pathavanga=பாத்தவங்க podu=போடு podhu=போது pothu=போது laam=லாம் lam=லாம் laan=லாம் lan=லாம் kanna=கண்ணா matanga=மாட்டாங்க maatanga=மாட்டாங்க matten=மாட்டேன் maten=மாட்டேன் maaten=மாட்டேன் maatten=மாட்டேன் matan=மாட்டான் maatan=மாட்டான் parava=பரவா paravala=பரவால்ல paravalla=பரவால்ல mukiyam=முக்கியம் mukkiyam=முக்கியம் ayayo=ஐயையோ ayayoo=ஐயையோ vj=வீஜே nadanga=நடங்க maatra=மாட்ற maatren=மாட்றேன் pudichiruntha=புடிச்சிருந்தா pudichirundha=புடிச்சிருந்தா pidichiruntha=பிடிச்சிருந்தா pidichirundha=பிடிச்சிருந்தா aana=ஆனா aanaa=ஆனா maari=மாரி mari=மாரி aama=ஆமா ama=ஆமா aamaa=ஆமா enda=ஏன்டா yenda=ஏன்டா thaa=தா dei=டேய் adei=அடேய் venum=வேணும் venam=வேணாம் vendam=வேண்டாம் vendum=வேண்டும்
    kandippa=கண்டிப்பா vanakkam=வணக்கம் nandri=நன்றி tamil=தமிழ் thamizh=தமிழ் tamizh=தமிழ்
""".splitlines() for k, _, v in (pair.partition("=") for pair in line.split())}
TAMIL_FACTOR, ENGLISH_BONUS, MAX_COST = 5.0, -1.5, 3.2


def _units(word: str) -> list[dict[str, float]]:
    """The word as a list of sounds, each with its possible spellings and their costs."""
    out: list[dict[str, float]] = []
    letters: list[tuple[str, str]] = []  # consonant ("" for a plain vowel) and its vowel ("" for none)
    i = 0
    while i < len(word):
        c = word[i]
        i += 1
        if c == "ஃ" and word[i:i + 1] == "ப":
            c, i = "ஃப", i + 1
        if c in VOWELS:
            letters.append(("", c))
        elif c == "ஃ":
            letters.append((c, ""))
        else:
            sign = word[i:i + 1]
            if sign == PULLI or sign in SIGNS:
                i += 1
            letters.append((c, "" if sign == PULLI else SIGNS.get(sign, "அ")))
    k = 0
    while k < len(letters):
        c, v = letters[k]
        if c:
            before = letters[k - 1] if k else ("", "அ")
            double = not v and k + 1 < len(letters) and letters[k + 1][0] == c
            if double:
                k, v = k + 1, letters[k + 1][1]
            if c in _CONSONANT:
                start, doubled, nasal, other = _CONSONANT[c]
                out.append(start if not out else doubled if double else nasal if before == (_NASAL[c], "") else start if before[0] and not before[1] and before[0] not in "ரலளழ" else other)
            else:
                single, doubled = _OTHER.get(c, ({}, None))
                out.append(doubled if double and doubled else single)
        if v:
            out.append(_VOWEL[v])
        k += 1
    if letters and letters[-1][1] == "உ" and len(out) > 2:  # a final u is hardly spoken
        out[-1] = {**out[-1], "": .5, "i": .9}  # kudichi for குடிச்சு
    return out


def _cost(units: list[dict[str, float]], typed: str, limit: float) -> float:
    """How far a spelling is from the usual ways to type the word. 0 is a perfect fit."""
    n, far = len(typed), 99.0
    row = [0.0] + [far] * n
    for position, unit in enumerate(units):
        vowel = "a" in unit and "" not in unit
        new = [x + (1.1 if vowel and position else 2.2) for x in row]  # nothing typed for this sound
        for i, x in enumerate(row):
            if x < limit:
                for s, cost in unit.items():
                    if s and typed.startswith(s, i) and x + cost < new[i + len(s)]:
                        new[i + len(s)] = x + cost
                if "" in unit and x + unit[""] < new[i]:
                    new[i] = x + unit[""]
        for i in range(n):  # one letter too many
            extra = new[i] + (.5 if i and typed[i] in (typed[i - 1], "h") else 1.6)
            if extra < new[i + 1]:
                new[i + 1] = extra
        row = new
        if min(row) >= limit:
            return far
    return row[n]


def skeleton(typed: str) -> str:
    """The consonants as rough classes, so that all spellings of a word share a key."""
    s = re.sub(r"zh|zz", "l", typed.replace("tch", "ch").replace("x", "ks"))
    s = re.sub(r"(?<=[tdcgkpbs])h", "", s)
    out = "" if s[:1] not in "aeiouy" else "A"
    for c in s:
        c = _CLASS.get(c, "")
        if c and (not out or out[-1] != c):
            out += c
    return re.sub("TR", "R", out)


def _typed(word: str) -> str:
    """The most usual spelling of a Tamil word."""
    return "".join(min(u, key=u.get) for u in _units(word) if u)


class _Words:
    def __init__(self) -> None:
        self.tamil: dict[str, list[tuple[str, float]]] = defaultdict(list)
        self.common: dict[str, float] = {}
        for line in gzip.decompress((HERE / "tamil_words.txt.gz").read_bytes()).decode().splitlines():
            word, _, p = line.partition(" ")
            self.common[word] = int(p) / 10
        self.english = {w: int(p) / 10 for w, _, p in (x.partition(" ") for x in gzip.decompress((HERE / "english_words.txt.gz").read_bytes()).decode().splitlines())}
        for word, p in self.common.items():
            self.tamil[skeleton(_typed(word))].append((word, p))


_lock = threading.Lock()


@lru_cache(1)
def _words() -> _Words:
    return _Words()


def words() -> _Words:
    with _lock:
        return _words()


def candidates(typed: str) -> list[tuple[float, str]]:
    """Common Tamil words that this could be, best first. The score adds the unusualness of the spelling and the rarity of the word."""
    found, best, limit = [], 99.0, min(MAX_COST, .6 + .2 * len(typed))
    for word, rarity in words().tamil.get(skeleton(typed), ()):  # common words come first
        if rarity > best + 4:
            break
        cost = _cost(_units(word), typed, limit)
        if cost < limit:
            score = TAMIL_FACTOR * cost + rarity
            found.append((score, word))
            best = min(best, score)
    return sorted(found)


@lru_cache(1)
def _model():
    """IndicXlit as ONNX files, or None when they are missing. Small enough to stay in memory."""
    from ..config import MODELS_DIR
    from ..engines.runtime import physical_cores
    folder = MODELS_DIR / "indic-tamil"
    try:
        import onnxruntime as ort
        options = ort.SessionOptions()
        options.intra_op_num_threads = min(4, physical_cores())
        table = json.loads((folder / "tunglish.json").read_text(encoding="utf-8"))
        return *(ort.InferenceSession(str(folder / f"tunglish_{n}.onnx"), options, providers=["CPUExecutionProvider"]) for n in ("encoder", "decoder")), table
    except Exception as e:
        log.warning("The model for unknown Tunglish words is not available: %s", e)
        return None


def neural(typed: str, beam: int = 4) -> list[tuple[float, str]]:
    """Spellings that IndicXlit proposes, with their average negative log probability per letter."""
    with _lock:
        model = _model()
    if model is None:
        return []
    encoder, decoder, table = model
    ids, letters = np.array([table["end"], *map(int, table["tamil"])]), [""] + list(table["tamil"].values())
    memory = np.repeat(encoder.run(None, {"ids": np.array([[table["language"], *(table["roman"][c] for c in typed), table["end"]]], np.int64)})[0], beam, 0)
    rows, texts, scores, done = np.full((beam, 1), table["end"], np.int64), [""] * beam, np.array([0.0] + [-1e9] * (beam - 1), np.float32), []
    for step in range(1, 3 * len(typed) + 6):
        p = decoder.run(None, {"ids": rows, "memory": memory})[0][:, ids] + scores[:, None]
        done += [(-float(p[b, 0]) / step, texts[b]) for b in range(beam) if p[b, 0] > -1e6 and texts[b]]
        top = np.argsort(-p[:, 1:].reshape(-1))[:beam]
        source, letter = top // (len(ids) - 1), top % (len(ids) - 1) + 1
        rows, texts, scores = np.concatenate([rows[source], ids[letter][:, None]], 1), [texts[b] + letters[c] for b, c in zip(source, letter)], p[source, letter]
        if done and min(done)[0] < -float(scores.max()) / step:
            break
    return sorted(done)[:beam]


def loan_with_ending(word: str) -> tuple[str, str] | None:
    """An English word with a Tamil ending typed onto it: officeku, videola."""
    word, english = word.lower(), words().english
    for ending in ("ukku", "kku", "kum", "oda", "ode", "ku", "la", "le", "nu", "um", "ah", "aa", "a"):
        if word.endswith(ending) and len(word) - len(ending) > 2 and english.get(word[: -len(ending)], 99) < 13.2:
            return word[: -len(ending)], ending
    return None


def _shorten(typed: str) -> str:
    return re.sub(r"(.)\1{2,}", r"\1\1", typed)  # semmmma, vaaaaa


@lru_cache(8192)
def to_tamil(word: str) -> str | None:
    """A word in English letters as Tamil letters, or None if it is an English word, with or without a Tamil ending."""
    typed = _shorten(word.lower())
    if typed in FIXED:
        return FIXED[typed].replace("~", " ")
    w = words()
    english = w.english.get(typed)
    found = candidates(typed) if re.search("[aeiouy]", typed) else []
    loan = None if english is not None else loan_with_ending(typed)
    if loan and len(loan[0]) > 3 and (not found or found[0][0] > w.english[loan[0]] + 4):
        return None  # videola is வீடியோல, although a rare Tamil word would fit
    if found and (english is None or found[0][0] < english + ENGLISH_BONUS):
        return found[0][1]
    if english is not None:
        return None
    if not typed.isascii() or not typed.isalpha() or not re.search("[aeiouy]", typed) or loan_with_ending(typed):
        return None
    # A name or a rare form. A form that also occurs in the word table wins over the model's first choice if it is nearly as likely.
    proposals = neural(typed)
    if not proposals:
        return None
    return min(proposals, key=lambda x: 2.5 * x[0] + .08 * w.common.get(x[1], 19))[1]
