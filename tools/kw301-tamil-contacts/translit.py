"""Offline romanised-name -> Tamil transliteration (dictionary first, then rules).

Romanised Tamil does not mark vowel length or dental/retroflex consonants, so
rules are a best guess. Each result reports how it was made, for the preview.
"""
import re
import unicodedata

WORDS = dict(p.split("=") for p in """
amma=அம்மா appa=அப்பா anna=அண்ணா annan=அண்ணன் akka=அக்கா thambi=தம்பி tambi=தம்பி
thangachi=தங்கச்சி thangai=தங்கை mama=மாமா maama=மாமா mami=மாமி athai=அத்தை aththai=அத்தை
chithi=சித்தி chitti=சித்தி chithappa=சித்தப்பா periyappa=பெரியப்பா periyamma=பெரியம்மா
thatha=தாத்தா paati=பாட்டி patti=பாட்டி machan=மச்சான் anni=அண்ணி magan=மகன் magal=மகள்
sir=சார் madam=மேடம் teacher=டீச்சர் doctor=டாக்டர் dr=டாக்டர் driver=டிரைவர் auto=ஆட்டோ
home=ஹோம் house=வீடு veedu=வீடு office=ஆபீஸ் shop=ஷாப் kadai=கடை school=ஸ்கூல் college=காலேஜ்
bank=பேங்க் hospital=ஹாஸ்பிடல் medical=மெடிக்கல் police=போலீஸ் bus=பஸ் car=கார் gas=கேஸ்
milk=மில்க் water=வாட்டர் paal=பால் new=நியூ old=ஓல்ட் friend=ஃப்ரெண்ட் uncle=அங்கிள்
aunty=ஆன்ட்டி aunt=ஆன்ட் brother=பிரதர் sister=சிஸ்டர் mobile=மொபைல் jio=ஜியோ airtel=ஏர்டெல்
plumber=பிளம்பர் electrician=எலக்ட்ரீஷியன் tailor=டெய்லர் store=ஸ்டோர் stores=ஸ்டோர்ஸ்
customer=கஸ்டமர் care=கேர் service=சர்வீஸ் number=நம்பர் work=வொர்க் emergency=எமர்ஜென்சி
ambulance=ஆம்புலன்ஸ் fire=ஃபயர் help=ஹெல்ப் line=லைன் helpline=ஹெல்ப்லைன்
chennai=சென்னை kovai=கோவை coimbatore=கோயம்புத்தூர் madurai=மதுரை salem=சேலம் erode=ஈரோடு
trichy=திருச்சி tiruppur=திருப்பூர் tirupur=திருப்பூர் ooty=ஊட்டி
kumar=குமார் raj=ராஜ் raja=ராஜா rajan=ராஜன் rajesh=ராஜேஷ் raju=ராஜு ravi=ரவி ram=ராம்
rama=ராமா raman=ராமன் ramesh=ரமேஷ் suresh=சுரேஷ் mahesh=மகேஷ் ganesh=கணேஷ் ganesan=கணேசன்
dinesh=தினேஷ் lokesh=லோகேஷ் mukesh=முகேஷ் naresh=நரேஷ் yogesh=யோகேஷ் rakesh=ராகேஷ்
sathish=சதீஷ் satish=சதீஷ் sathishkumar=சதீஷ்குமார் prakash=பிரகாஷ் pradeep=பிரதீப்
praveen=பிரவீன் prabhu=பிரபு prabu=பிரபு prabha=பிரபா priya=பிரியா prema=பிரேமா prem=பிரேம்
ashwin=அஸ்வின் aswin=அஸ்வின் arun=அருண் aravind=அரவிந்த் arvind=அரவிந்த் anand=ஆனந்த்
ananth=ஆனந்த் anandhi=ஆனந்தி anbu=அன்பு anitha=அனிதா anita=அனிதா anu=அனு abi=அபி ajith=அஜித்
akash=ஆகாஷ் aarthi=ஆர்த்தி arthi=ஆர்த்தி asha=ஆஷா babu=பாபு bala=பாலா balan=பாலன்
balaji=பாலாஜி balu=பாலு baskar=பாஸ்கர் bhaskar=பாஸ்கர் bharath=பரத் bharathi=பாரதி
bhuvana=புவனா chandra=சந்திரா chandran=சந்திரன் chandru=சந்துரு chitra=சித்ரா deepa=தீபா
deepak=தீபக் devi=தேவி dhanush=தனுஷ் divya=திவ்யா durga=துர்கா ezhil=எழில் gandhi=காந்தி
gayathri=காயத்ரி geetha=கீதா gita=கீதா gokul=கோகுல் gopal=கோபால் gopi=கோபி gowri=கௌரி
gowtham=கௌதம் guru=குரு hari=ஹரி harish=ஹரிஷ் hema=ஹேமா indira=இந்திரா jaya=ஜெயா
jayanthi=ஜெயந்தி jeeva=ஜீவா jothi=ஜோதி john=ஜான் joseph=ஜோசப் kala=கலா kalai=கலை
kalaivani=கலைவாணி kamal=கமல் kamala=கமலா kannan=கண்ணன் kani=கனி karthi=கார்த்தி
karthik=கார்த்திக் karthick=கார்த்திக் karthika=கார்த்திகா kavi=கவி kavitha=கவிதா
kavin=கவின் keerthana=கீர்த்தனா kishore=கிஷோர் krishna=கிருஷ்ணா krishnan=கிருஷ்ணன்
lakshmi=லட்சுமி laxmi=லட்சுமி latha=லதா lavanya=லாவண்யா leela=லீலா logu=லோகு
madhan=மதன் madhu=மது mala=மாலா malar=மலர் mallika=மல்லிகா mani=மணி manikandan=மணிகண்டன்
manoj=மனோஜ் mary=மேரி meena=மீனா meenakshi=மீனாட்சி mohan=மோகன் mohammed=முகமது
murali=முரளி murugan=முருகன் muthu=முத்து nagaraj=நாகராஜ் nandhini=நந்தினி nandini=நந்தினி
naveen=நவீன் nithya=நித்யா nirmala=நிர்மலா padma=பத்மா pandi=பாண்டி pandian=பாண்டியன்
parthiban=பார்த்திபன் pavithra=பவித்ரா perumal=பெருமாள் ponni=பொன்னி pooja=பூஜா
radha=ராதா raghu=ரகு rani=ராணி ranjith=ரஞ்சித் rekha=ரேகா revathi=ரேவதி rohini=ரோகிணி
sakthi=சக்தி shakthi=சக்தி sangeetha=சங்கீதா sanjay=சஞ்சய் santhosh=சந்தோஷ்
saranya=சரண்யா saravanan=சரவணன் saro=சரோ saroja=சரோஜா sasi=சசி selva=செல்வா
selvam=செல்வம் selvi=செல்வி senthil=செந்தில் shankar=சங்கர் sankar=சங்கர் shanthi=சாந்தி
shiva=சிவா siva=சிவா sivakumar=சிவகுமார் sneha=சினேகா sri=ஸ்ரீ shri=ஸ்ரீ sridhar=ஸ்ரீதர்
subramani=சுப்பிரமணி sudha=சுதா suganya=சுகன்யா sumathi=சுமதி sundar=சுந்தர்
surya=சூர்யா swathi=சுவாதி tamil=தமிழ் thamizh=தமிழ் tamilselvi=தமிழ்செல்வி uma=உமா
usha=உஷா vani=வாணி vasanth=வசந்த் vasantha=வசந்தா velu=வேலு vel=வேல் venkat=வெங்கட்
venkatesh=வெங்கடேஷ் vidhya=வித்யா vidya=வித்யா vignesh=விக்னேஷ் vijay=விஜய் vijaya=விஜயா
vimal=விமல் vinoth=வினோத் vinod=வினோத் vishnu=விஷ்ணு yamuna=யமுனா yuvaraj=யுவராஜ்
""".split())

LETTERS = dict(zip("abcdefghijklmnopqrstuvwxyz", (
    "ஏ பி சி டி இ எஃப் ஜி எச் ஐ ஜே கே எல் எம் என் ஓ பி கியூ ஆர் எஸ் டி யு வி "
    "டபிள்யூ எக்ஸ் ஒய் இசட்").split()))
ACRONYMS = {"sbi", "atm", "lic", "eb", "icici", "iob", "uco", "pg", "hr", "it"}

VOWELS = {  # roman -> (independent letter, dependent sign)
    "aa": ("ஆ", "ா"), "ai": ("ஐ", "ை"), "ay": ("ஐ", "ை"), "au": ("ஔ", "ௌ"),
    "ou": ("ஔ", "ௌ"), "ow": ("ஔ", "ௌ"), "ee": ("ஈ", "ீ"), "ii": ("ஈ", "ீ"),
    "oo": ("ஊ", "ூ"), "uu": ("ஊ", "ூ"), "a": ("அ", ""), "i": ("இ", "ி"),
    "u": ("உ", "ு"), "e": ("எ", "ெ"), "o": ("ஒ", "ொ"),
}
LONG = {"a": ("ஆ", "ா"), "e": ("ஏ", "ே"), "o": ("ஓ", "ோ")}
CONS = {
    "ksh": "க்ஷ", "zh": "ழ", "sh": "ஷ", "ch": "ச", "th": "த", "dh": "த", "kh": "க",
    "gh": "க", "ph": "ஃப", "bh": "ப", "ck": "க்க", "k": "க", "g": "க", "c": "க",
    "q": "க", "j": "ஜ", "t": "ட", "d": "ட", "p": "ப", "b": "ப", "f": "ஃப", "m": "ம",
    "n": "ன", "y": "ய", "r": "ர", "l": "ல", "v": "வ", "w": "வ", "s": "ஸ", "z": "ஸ",
    "h": "ஹ", "x": "க்ஸ",
}
PULLI = "்"


def _tokens(word):
    out, i = [], 0
    while i < len(word):
        for size in (3, 2, 1):
            part = word[i:i + size]
            # "ay"/"ow" are vowels only when no other vowel follows (Jayan, Gowri)
            if part == "ay" and word[i + 2:i + 3] in tuple("aeiou"):
                continue
            if part in VOWELS or part in CONS:
                out.append(part)
                i += size
                break
        else:
            raise ValueError(f"cannot transliterate {word!r}")
    return out


def _by_rules(word):
    toks, out = _tokens(word), ""
    after_consonant = False
    for i, tok in enumerate(toks):
        nxt = toks[i + 1] if i + 1 < len(toks) else ""
        last = i == len(toks) - 1
        if tok in VOWELS:
            # final a/e/o are long; medial e/o are long before a single consonant
            single = nxt in CONS and (i + 2 >= len(toks) or toks[i + 2] in VOWELS)
            long = tok in LONG and ((last and i > 0) or (tok in "eo" and single))
            pair = (LONG if long else VOWELS)[tok]
            if after_consonant:
                out = out[:-1] + pair[1]
            else:
                out += pair[0]
            after_consonant = False
            continue
        if tok == "y" and last and after_consonant:
            out, after_consonant = out[:-1] + "ி", False
            continue
        letter = CONS[tok]
        if i == 0 and tok in ("t", "d"):
            letter = "த"
        elif tok == "s" and nxt in VOWELS:
            letter = "ச"
        elif tok == "n":
            if i == 0 or nxt in ("th", "dh"):
                letter = "ந"
            elif nxt in ("t", "d"):
                letter = "ண"
            elif nxt in ("k", "g"):
                letter = "ங"
            elif nxt in ("ch", "j"):
                letter = "ஞ"
        out += letter + PULLI
        after_consonant = True
    return out


def to_tamil(name):
    """Return (tamil_name, method); method is dictionary, rules or unchanged."""
    if "@" in name or not re.search("[A-Za-z]", name):
        return name, "unchanged"
    used_rules = False

    def convert(match):
        nonlocal used_rules
        word = match.group()
        low = word.lower()
        if low in WORDS:
            return WORDS[low]
        if len(low) == 1 or low in ACRONYMS or not re.search("[aeiouy]", low):
            return "".join(LETTERS[c] for c in low)
        used_rules = True
        return _by_rules(low)

    out = unicodedata.normalize("NFC", re.sub("[A-Za-z]+", convert, name))
    return out, "rules" if used_rules else "dictionary"
