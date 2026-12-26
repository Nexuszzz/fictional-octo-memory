"""Speech to plan, in both languages, without a model."""
import pytest

from bridge import lines_en, lines_id, parser, parser_en
from bridge.plan import Kind


def steps(p, text):
    plan = p.parse(text)
    assert plan.kind == Kind.STEPS, (text, plan)
    return " ".join(a.command.replace(" ", ":") for a in plan.actions)


@pytest.mark.parametrize("text, want", [
    ("check the road ahead, two meters", "forward:100 forward:100 look"),
    ("Go forward three meters.", "forward:100 forward:100 forward:100"),
    ("forward 2.5 meters", "forward:84 forward:83 forward:83"),
    ("go forward two and a half meters", "forward:84 forward:83 forward:83"),
    ("a meter and a half back", "back:75 back:75"),
    ("half a meter up", "up:50"),
    ("go up 30 centimeters", "up:30"),
    ("one hundred and fifty centimeters forward", "forward:75 forward:75"),
    ("slide right one fifty centimeters", "right:75 right:75"),
    ("go forward six feet", "forward:92 forward:91"),
    ("move a little to the right", "right:30"),
    ("go left a bit", "left:30"),
    ("go back up two meters", "back:100 back:100"),
    ("go forward to meters", "forward:100 forward:100"),
    ("fly to the left 2m", "left:100 left:100"),
    ("turn around", "cw:180"),
    ("turn left", "ccw:90"),
    ("rotate clockwise 90 degrees", "cw:90"),
    ("turn right 270 degrees", "cw:180 cw:90"),
    ("turn left 45 degrees and go two meters", "ccw:45 forward:100 forward:100"),
    ("look left", "ccw:90 look"),
    ("What's in front of you?", "look"),
    ("take off and go forward one meter, then look", "takeoff forward:100 look"),
    ("go forward two meters then stop", "forward:100 forward:100"),
    ("go forward two meters and land", "forward:100 forward:100 land"),
])
def test_english_steps(text, want):
    assert steps(parser_en, text) == want


@pytest.mark.parametrize("text, want", [
    ("maju dua meter", "forward:100 forward:100"),
    ("maju 1,5 meter", "forward:75 forward:75"),
    ("maju satu setengah meter", "forward:75 forward:75"),
    ("belok kanan 45 derajat lalu maju semeter", "cw:45 forward:100"),
    ("maju seratus lima puluh senti", "forward:75 forward:75"),
    ("mundur dua puluh lima senti", "back:25"),
    ("naik setengah meter", "up:50"),
    ("geser kanan sedikit", "right:30"),
    ("putar balik", "cw:180"),
    ("terbang maju dua meter", "takeoff forward:100 forward:100"),
    ("cek jalan di depan, dua meter", "forward:100 forward:100 look"),
    ("lihat kiri", "ccw:90 look"),
    ("maju dua meter lalu mendarat", "forward:100 forward:100 land"),
])
def test_indonesian_steps(text, want):
    assert steps(parser, text) == want


@pytest.mark.parametrize("p, text, kind", [
    (parser_en, "stop", "stop"), (parser_en, "Don't move!", "stop"), (parser_en, "don\u2019t go there", "stop"), (parser_en, "whoa whoa", "stop"),
    (parser_en, "wait", "stop"), (parser_en, "emergency", "stop"), (parser_en, "Go forward. Stop!", "stop"), (parser_en, "do not land", "stop"),
    (parser_en, "no", "stop"), (parser_en, "land", "land"), (parser_en, "Please land the drone now", "land"), (parser_en, "stop and land", "land"),
    (parser_en, "look down", "camera"), (parser_en, "how high are you", "status"), (parser_en, "what can you do", "help"), (parser_en, "what is my view code", "code"),
    (parser_en, "thank you", "chat"), (parser_en, "goodbye", "bye"),
    (parser_en, "see if a motorbike could get through on the right", "unknown"), (parser_en, "go to the bridge", "unknown"), (parser_en, "do a flip", "unknown"),
    (parser_en, "my friend lives two meters behind the left house", "unknown"), (parser_en, "go forward three to four meters", "unknown"),
    (parser, "berhenti", "stop"), (parser, "jangan bergerak", "stop"), (parser, "jangan mendarat", "stop"), (parser, "maju tiga meter, stop", "stop"),
    (parser, "mendarat", "land"), (parser, "berhenti lalu mendarat", "land"), (parser, "baterai berapa", "status"), (parser, "lihat ke bawah", "camera"),
    (parser, "lihat apakah motor bisa lewat di kanan", "unknown"),
])
def test_kinds(p, text, kind):
    assert p.parse(text).kind.value == kind


@pytest.mark.parametrize("p, text, about, reply, want", [
    (parser_en, "go forward ten", "unit", "meters", "forward:100 " * 10),
    (parser_en, "go forward fifty", "unit", "centimeters", "forward:50"),
    (parser_en, "go forward", "distance", "one meter", "forward:100"),
    (parser_en, "go forward", "distance", "a bit", "forward:30"),
    (parser_en, "two meters", "direction", "to the left", "left:100 left:100"),
    (parser_en, "turn 90 degrees", "side", "right", "cw:90"),
    (parser_en, "turn left two meters", "turn_or_slide", "slide", "left:100 left:100"),
    (parser_en, "turn left two meters", "turn_or_slide", "turn", "ccw:90"),
    (parser, "maju sepuluh", "unit", "senti", "forward:10"),
    (parser, "maju", "distance", "dua meter", "forward:100 forward:100"),
])
def test_asks_instead_of_guessing(p, text, about, reply, want):
    plan = p.parse(text)
    assert plan.kind == Kind.ASK and plan.question.about == about
    done = p.answer(plan.question, reply)
    assert " ".join(a.command.replace(" ", ":") for a in done.actions) == want.strip()


def test_a_number_without_unit_is_asked_twice_if_needed():
    first = parser_en.parse("go forward")
    second = parser_en.answer(first.question, "two")
    assert second.kind == Kind.ASK and second.question.about == "unit"


def test_both_languages_have_the_same_sentences():
    assert lines_en.TEXT.keys() == lines_id.TEXT.keys()
    assert lines_en.REFUSED.keys() == lines_id.REFUSED.keys() and lines_en.FAILED.keys() == lines_id.FAILED.keys()
    assert lines_en.THINGS.keys() == lines_id.THINGS.keys()
    for text in [*lines_en.TEXT.values(), *lines_id.TEXT.values()]:
        assert not any(c.isdigit() for c in text), text  # numbers are spoken as words


def test_numbers_are_spoken_as_words():
    assert [lines_en.distance(n) for n in (30, 50, 100, 150, 183, 300)] == ["thirty centimeters", "half a meter", "one meter", "one and a half meters", "one point eight meters", "three meters"]
    assert [lines_id.distance(n) for n in (30, 50, 100, 150, 183)] == ["tiga puluh senti", "setengah meter", "satu meter", "satu setengah meter", "satu koma delapan meter"]
    assert lines_en.number(96) == "ninety six" and lines_id.number(117) == "seratus tujuh belas"
