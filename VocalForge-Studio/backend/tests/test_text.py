import pytest

from app.text.chunker import Pauses, chunk_script, sentences, split_long
from app.text.normalize import clean, to_words
from app.text.numbers import cardinal, ordinal, year


@pytest.mark.parametrize("written, spoken", [
    ("Dr. Smith paid $1,234.50 to Mr. Jones.", "Doctor Smith paid one thousand two hundred thirty-four dollars and fifty cents to Mister Jones."),
    ("It cost £3.5 million, i.e. 40% more.", "It cost three point five million pounds, that is, forty percent more."),
    ("A $5 coffee and a $1 tip.", "A five dollar coffee and a one dollar tip."),
    ("On May 5, 2024 at 3:45 pm.", "On May fifth, twenty twenty-four at three forty-five P M."),
    ("Built in 1905, rebuilt in the 1980s.", "Built in nineteen oh five, rebuilt in the nineteen eighties."),
    ("From 1914-1918, about 10-20 km away.", "From nineteen fourteen to nineteen eighteen, about ten to twenty kilometres away."),
    ("The 21st century, 3/4 full, -5 °C outside.", "The twenty-first century, three quarters full, minus five degrees Celsius outside."),
    ("Meet at 10:00 or 9 a.m. Bring tea.", "Meet at ten o'clock or nine A M. Bring tea."),
    ("Pi is 3.14159, version 2.0.1 & more.", "Pi is three point one four one five nine, version two point zero point one and more."),
    ("Henry VIII fought in World War II.", "Henry the eighth fought in World War two."),
    ("Visit www.example.com/help today.", "Visit example dot com slash help today."),
    ("St. Mary lives on Oak St. near the shop.", "Saint Mary lives on Oak Street near the shop."),
    ("Cats, dogs, etc. are welcome.", "Cats, dogs, et cetera are welcome."),
    ("Open 24/7, call 555-010-1234.", "Open twenty-four seven, call five five five, zero one zero, one two three four."),
    ("I'm sure it's 1,000,000 bees.", "I'm sure it's one million bees."),
])
def test_written_forms_become_words(written, spoken):
    assert to_words(clean(written)) == spoken


def test_numbers():
    assert cardinal(105) == "one hundred five" and cardinal(105, british=True) == "one hundred and five"
    assert cardinal(2001, british=True) == "two thousand and one"
    assert ordinal(12) == "twelfth" and ordinal(20) == "twentieth" and ordinal(103) == "one hundred third"
    assert year(2000) == "two thousand" and year(1900) == "nineteen hundred" and year(2024) == "twenty twenty-four"


def test_clean_removes_markup_and_emoji():
    assert clean("# Title\n\n**Bold** and *soft* 😀 [link](https://a.b/c)…\n- one\n- two") == "Title.\n\nBold and soft link…\none.\ntwo."


def test_sentences_keep_initials_quotes_and_questions():
    assert sentences('J. K. Rowling wrote it. "Really?" she asked. Yes!') == ["J. K. Rowling wrote it.", '"Really?" she asked.', "Yes!"]
    assert sentences("Wait… what? OK.") == ["Wait… what?", "OK."]


def test_chunks_have_pauses_and_keep_every_word_in_order():
    script = "First sentence is here now. Second sentence is a question, right?\n\nA new paragraph starts here. No. It goes on [pause 1.5s] and ends."
    chunks = chunk_script(script, 300, pauses=Pauses(300, 900))
    assert [c.pause_ms for c in chunks] == [300, 900, 1500, 0]
    assert " ".join(c.text for c in chunks) == "First sentence is here now. Second sentence is a question, right? A new paragraph starts here. No. It goes on and ends."
    assert chunk_script("[pause] ... ", 300) == [] and chunk_script("", 300) == []


def test_long_sentences_are_split_between_words_only():
    s = "This is a clause that goes on, and here is another one that is quite long; finally the last part closes the sentence."
    parts = split_long(s, 50)
    assert all(len(p) <= 50 for p in parts) and " ".join(parts) == s
    words = " ".join(["word"] * 500)
    assert " ".join(c.text for c in chunk_script(words, 200)) == words
