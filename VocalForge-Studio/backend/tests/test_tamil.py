"""Tamil: the text layer, and real speech with the model that comes with VocalForge."""
import pytest
from conftest import PROJECT, link_models, wait

from app.config import ensure_dirs
from app.services.model_manager import ModelManager
from app.text.chunker import chunk_script
from app.text.tamil import cardinal, english_word, to_words

TAMIL = ("kokoro-tamil", "indic-tamil")
VOICES = [f"{engine}:{voice}" for engine in TAMIL for voice in ("female", "male", "female-modern", "male-modern")]
SCRIPT = "வணக்கம்! இன்று வானிலை மிகவும் அழகாக இருக்கிறது. நாம் கடற்கரைக்குச் செல்லலாமா?"


@pytest.mark.parametrize("n, words", [(0, "பூஜ்ஜியம்"), (11, "பதினொன்று"), (21, "இருபத்து ஒன்று"), (99, "தொண்ணூற்று ஒன்பது"), (110, "நூற்று பத்து"), (900, "தொள்ளாயிரம்"), (1947, "ஆயிரத்து தொள்ளாயிரத்து நாற்பத்து ஏழு"), (3000, "மூவாயிரம்"),
                                      (5000, "ஐயாயிரம்"), (10000, "பத்தாயிரம்"), (150000, "ஒரு லட்சத்து ஐம்பதாயிரம்"), (12500000, "ஒரு கோடியே இருபத்து ஐந்து லட்சம்")])
def test_numbers(n, words):
    assert cardinal(n) == words


@pytest.mark.parametrize("written, spoken", [
    ("2024-ல் 5-வது முறை", "இரண்டாயிரத்து இருபத்து நான்கில் ஐந்தாவது முறை"), ("10-ம் வகுப்பு", "பத்தாம் வகுப்பு"), ("98.5%", "தொண்ணூற்று எட்டு புள்ளி ஐந்து சதவீதம்"),
    ("₹1,50,000 மட்டும்", "ஒரு லட்சத்து ஐம்பதாயிரம் ரூபாய் மட்டும்"), ("ரூ.500-க்கு", "ஐந்நூறு ரூபாய்க்கு"), ("Rs. 12.50", "பன்னிரண்டு ரூபாய் ஐம்பது பைசா"), ("₹5 கோடி", "ஐந்து கோடி ரூபாய்"),
    ("காலை 10:30 மணிக்கு", "காலை பத்து முப்பது மணிக்கு"), ("7 PM", "இரவு ஏழு மணி"), ("15/08/1947", "ஆகஸ்ட் பதினைந்து, ஆயிரத்து தொள்ளாயிரத்து நாற்பத்து ஏழு"), ("10-20 பேர்", "பத்து முதல் இருபது பேர்"),
    ("25 கி.மீ. தூரம்", "இருபத்து ஐந்து கிலோமீட்டர் தூரம்"), ("எம்.ஜி.ஆர். வந்தார்", "எம் ஜி ஆர் வந்தார்"), ("திரு. ரவி", "திரு ரவி"), ("2½ லட்சம்", "இரண்டரை லட்சம்"), ("௧௨", "பன்னிரண்டு"),
    ("YouTube channel-ஐ", "யூடியூப் சேனலை"), ("AI மற்றும் TV", "ஏ ஐ மற்றும் டி வி"), ("ஏன்? ஆஹா!", "ஏன். ஆஹா."),
])
def test_written_forms_become_tamil_words(written, spoken):
    from app.text.normalize import clean
    assert to_words(clean(written)) == spoken


def test_only_trained_signs_reach_the_model():
    import json
    table = json.loads((PROJECT / "models/indic-tamil/tamil.json").read_text(encoding="utf-8"))["symbols"]
    text = to_words("“மேற்கோள்” — ஸ்ரீ; (அடைப்பு) 日本 हिंदी 🙂 www.example.com a@b.com programming? ஶக்தி 5/7 #1 & * ௐ")
    assert set(text) <= set(table) - set("!¡'()-:;¿?0") and "ப்ரோக்ரேமிங்" in text


def test_english_words_are_written_by_sound():
    assert english_word("computer") == "கம்ப்யூட்டர்" and english_word("butter") == "பட்டர்" and english_word("IIT") == "ஐ ஐ டி"


@pytest.mark.parametrize("typed, script", [
    ("Naan nalla iruken", "நான் நல்லா இருக்கேன்"), ("Vanakkam makkale! Innaiku oru semma topic pathi pesa porom.", "வணக்கம் மக்களே! இன்னைக்கு ஒரு செம்ம டாப்பிக் பத்தி பேச போறோம்."),
    ("Machan enna da panra? Office ku late ah ponen", "மச்சான் என்ன டா பண்ற? ஆபீஸுக்கு லேட்டா போனேன்"), ("officeku ponen, videola pathen", "ஆபீஸுக்கு போனேன், வீடியோல பாத்தேன்"), ("5 mani ku vaa", "5 மணிக்கு வா"),
    ("Neenga saptingala? Biriyani romba super ah irundhuchu", "நீங்க சாப்டிங்களா? பிரியாணி ரொம்ப சூப்பரா இருந்துச்சு"), ("idhu nalla padam", "இது நல்ல படம்"), ("semmmmaaaa bro", "செம்ம ப்ரோ"),
    ("நான் office ku போறேன்", "நான் ஆபீஸுக்கு போறேன்"), ("Life is beautiful", "லைஃப் இஸ் ப்யூட்டிஃபல்"), ("seri ah? avan vandhutan ah? kovam ah iruka", "சரியா? அவன் வந்துட்டானா? கோவமா இருக்கா"), ("iruku irukku irukkuu", "இருக்கு இருக்கு இருக்கு"), ("NAAN INGA IRUKEN", "நான் இங்க இருக்கேன்"),
])
def test_tunglish_becomes_tamil_script(client, typed, script):
    assert client.post("/api/tamil-script", json={"text": typed}).json()["text"] == script


def test_unknown_names_use_the_small_model(client):
    from app.config import ensure_dirs
    from app.text import tunglish
    ensure_dirs()
    link_models(("indic-tamil",))
    tunglish._model.cache_clear()
    assert tunglish.neural("vanakkam")[0][1] == "வணக்கம்" and not tunglish.candidates("kavithaanjali") and tunglish.to_tamil("kavithaanjali").startswith("கவிதா")


@pytest.mark.parametrize("written, said", [
    ("அவர்கள் 25 ரூபாய் கொடுத்தார்கள்.", "அவங்க இருவத்தி அஞ்சு ரூபாய் கொடுத்தாங்க."), ("நீங்கள் எப்போது வருகிறீர்களா?", "நீங்க எப்போ வர்றீங்களா."), ("எனக்குத் தெரியவில்லை", "எனக்கு தெரியல"),
    ("நான் படித்துக்கொண்டிருக்கிறேன்", "நான் படிச்சுட்டு இருக்கேன்"), ("நாம் அங்கே போக வேண்டும்", "நாம அங்க போகணும்"), ("குழந்தை ஓடுகிறது", "குழந்தை ஓடுது"), ("நான் நல்லா இருக்கேன்", "நான் நல்லா இருக்கேன்"),
])
def test_the_modern_style_speaks_as_people_do(written, said):
    assert to_words(written, "modern") == said and to_words(said, "modern") == said


def test_chunks_keep_paragraphs_lines_and_pauses():
    c = chunk_script("என் பட்டியல்\nமுதல் வரி\n\nஅடுத்த பகுதி. [pause 2s] முடிந்தது.", 180, language="ta")
    assert [x.paragraph for x in c] == [0, 1, 1] and c[0].text == "என் பட்டியல். முதல் வரி" and c[1].pause_ms == 2000


def test_the_language_must_fit_the_voice(client, fake_engine):
    r = client.post("/api/generate", json={"script": SCRIPT, "voice": "kokoro:af_heart"})
    assert r.status_code == 422 and "Nila (Modern)" in r.json()["error"]["message"]
    assert client.post("/api/preview", json={"text": SCRIPT, "voice": "kokoro:af_heart"}).status_code == 422


@pytest.mark.parametrize("engine", TAMIL)
def test_the_included_model_cannot_be_deleted_or_downloaded(client, engine):
    model = next(m for m in client.get("/api/models").json() if m["id"] == engine)
    assert model["bundled"] and not model["sources"]
    assert client.delete(f"/api/models/{engine}").status_code == 409 and client.post(f"/api/models/{engine}/download").status_code == 409


@pytest.mark.parametrize("engine", TAMIL)
def test_the_included_model_is_intact(engine):
    assert ModelManager(PROJECT / "models").verify(engine)["ok"]


def test_kokoro_tamil_keeps_the_signs_that_carry_the_melody():
    import json
    from app.engines.kokoro_tamil_engine import phonemes
    assert to_words("ஏன்?! ஆஹா!! சரி… போகலாம்.", "modern", marks=True) == "ஏன்? ஆஹா! சரி. போகலாம்."
    said = phonemes("வணக்கம், மக்களே! என்ன இது?")
    assert "," in said and "! " in said and said.endswith("?") and " !" not in said
    vocabulary = json.loads((PROJECT / "backend/app/engines/kokoro_vocab.json").read_text(encoding="utf-8"))
    everything = to_words("“ஃபேஸ்புக்” ஸ்ரீ ஷூ ஹோட்டல் ஜன்னல் க்ஷணம் ஞாயிறு அங்ஙனம் மழை பள்ளி அறை நன்றி ஔவை ஐந்து; www.example.com 5/7 ₹20", marks=True)
    assert set(phonemes(everything)) <= set(vocabulary)


@pytest.mark.parametrize("voice", VOICES)
def test_tamil_speaks_to_mp3(client, voice):
    ensure_dirs()
    link_models(TAMIL)
    job = wait(client, client.post("/api/generate", json={"script": SCRIPT, "voice": voice}).json()["job_id"], 120)
    assert job["state"] == "done", job["error"]
    audio = client.get(f"/api/audio/{job['job_id']}?format=mp3").content
    assert 4 < job["result"]["audio_seconds"] < 14 and audio[:3] == b"ID3" and "வணக்கம்" in job["result"]["mp3"]["name"]
    faster = wait(client, client.post("/api/generate", json={"script": SCRIPT, "voice": voice, "speed": 1.5}).json()["job_id"], 120)
    assert faster["result"]["audio_seconds"] < 0.85 * job["result"]["audio_seconds"]
    assert client.get(f"/api/audio/{job['job_id']}?format=mp3&download=true").headers["content-disposition"].startswith("attachment")
    assert client.post("/api/preview", json={"voice": voice}).content[:4] == b"RIFF"


def test_kokoro_tamil_sounds_the_same_with_openvino():
    """OpenVINO once read some weights of this model the wrong way round, which changed the rhythm without any error."""
    pytest.importorskip("openvino")
    from app.engines.kokoro_tamil_engine import KokoroTamilEngine
    lengths = []
    for backend in ("cpu", "openvino-cpu"):
        engine = KokoroTamilEngine(PROJECT / "models/kokoro-tamil")
        engine.load(backend, 2)
        lengths.append([len(engine.synthesize("கயிறு அறுந்தாலும் லிஃப்ட் கீழ விழாது! ஏன்?", v)) for v in engine.voices()[:2]])
    assert lengths[0] == lengths[1]
