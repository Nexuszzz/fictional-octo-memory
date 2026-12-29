"""What people say on any phone call, and what must never be mistaken for an answer. And how somebody in danger reaches a person."""
import asyncio
import json
import re

import pytest

from bridge import lines_en
from bridge.hearing import Heard, settle
from bridge.incident import Status, Way
from bridge.peat_words import WORDS
from bridge.tests.helpers import FakeBrain, Phone
from bridge.tests.test_peat import ALARM, LEADER, SIGN, Answered, call_to, dial, real, signed, start, wait  # noqa: F401 (real is a fixture)

T = lines_en.TEXT

# ---- picking up is not a report ------------------------------------------------------------------------------

NO_WITNESS = {
    "en": ["Hello?", "Yes, hello?", "Hi there", "Good evening", "Yes, this is Andy speaking", "Speaking", "Who is this?", "Yes, who is this please?", "What is this?", "Hello, what is this about?", "Are you a robot?", "Is this a scam?",
           "Is there a fire?", "What smoke?", "Where is the smoke?", "Is there really a fire?", "Let me see", "Hold on, let me see", "Wait a second", "I'll go and look", "One moment please", "Sorry?", "What?", "Pardon me?", "Can you repeat that?",
           "I didn't catch that", "I don't understand", "Should we leave?", "What should I do?", "Can I talk to a real person?"],
    "id": ["Halo?", "Ya, halo?", "Iya halo, selamat malam", "Assalamualaikum", "Ya, dengan Budi", "Ini siapa ya?", "Ya, ini siapa?", "Dari mana ya?", "Ini robot ya?", "Apa ada kebakaran?", "Asap apa?", "Apinya di mana?", "Sebentar, saya lihat dulu ya",
           "Tunggu, saya cek", "Saya lihat dulu", "Apa?", "Maaf, kurang jelas", "Bisa diulang?", "Apa kami harus mengungsi?", "Saya harus apa?", "Bisa bicara dengan orang?", "Kurang tahu ya"],
}


@pytest.mark.parametrize("lang, text", [(k, t) for k, ts in NO_WITNESS.items() for t in ts])
def test_this_is_no_answer(lang, text):
    """Each of these used to be, or could be, taken for "yes, I see smoke" or "yes, I can come"."""
    incident, entry, talk = start()
    talk.hear(text, lang)
    assert entry.status == Status.CALLING and not entry.way and not talk.done
    assert not incident._go.is_set()  # nobody is sent out because of it
    _, helper, talk = start("crew")
    talk.hear(text, lang)
    assert helper.status == Status.CALLING


@pytest.mark.parametrize("lang, text, status, way", [
    ("en", "Who is this? Yes I see smoke behind the mosque", Status.SEES, Way("place", "mosque")), ("en", "There's smoke in the south, should we leave?", Status.SEES, Way("compass", 180)),
    ("en", "Hold on... oh yes, there is smoke in the east", Status.SEES, Way("compass", 90)), ("en", "What is this? I only smell something", Status.SMELLS, None),
    ("id", "Sebentar... iya ada asap di selatan", Status.SEES, Way("compass", 180)), ("id", "Ada asap di belakang masjid, kami harus mengungsi?", Status.SEES, Way("place", "mosque")),
])
def test_an_answer_beside_a_question_still_counts(lang, text, status, way):
    _, entry, talk = start()
    said = talk.hear(text, lang)
    assert (entry.status, entry.way) == (status, way)
    if "?" in text and not text.startswith("Seb"):
        assert said[0][0].startswith("a_")  # and their question is answered first


@pytest.mark.parametrize("text, answer", [("who is this?", "a_who"), ("is there a fire?", "a_where"), ("what should I do?", "a_do"), ("are we in danger?", "a_danger")])
def test_a_question_is_answered_without_a_model(text, answer):
    _, _, talk = start()
    assert talk.hear(text, "en") == [(answer, {}), ("w_smoke", {})]


# ---- "not far" is not "far" --------------------------------------------------------------------------------

@pytest.mark.parametrize("lang, texts, close", [
    ("en", ["not far", "it's not far", "No, it's not that far", "not too far away", "isn't far from us", "very close", "right next to us", "yes"], True),
    ("en", ["far", "no", "quite far", "no, it's far away", "it's so far away", "not close", "not really close", "no, it is not very close"], False),
    ("en", ["no, it's very close", "no, it is near the bridge", "nothing so far", "I don't know"], None),
    ("id", ["tidak jauh", "nggak jauh", "gak terlalu jauh", "ga jauh dari rumah", "iya dekat", "dekat"], True),
    ("id", ["jauh", "lumayan jauh", "jauh kok", "nggak", "tidak dekat", "nggak terlalu dekat"], False),
    ("id", ["nggak, dekat banget", "kurang tahu ya"], None),
])
def test_close_or_far(lang, texts, close):
    """A wrong "no" would keep somebody at home with the fire next door. "Not far" used to be one."""
    assert {t: WORDS[lang].close(t) for t in texts} == dict.fromkeys(texts, close)


@pytest.mark.parametrize("lang, text", [("en", "it's not far"), ("id", "nggak jauh")])
def test_who_says_not_far_is_told_to_leave(lang, text):
    _, entry, talk = start()
    talk.hear({"en": "yes, in the south", "id": "iya, di selatan"}[lang], lang)
    assert talk.stage == "close"
    assert talk.hear(text, lang) == [("w_leave", {})] and entry.close


@pytest.mark.parametrize("lang, text", [("en", "Yes, there is smoke in the south, but it's quite far away"), ("id", "Iya ada asap di selatan, tapi jauh")])
def test_who_already_said_far_is_not_asked_again(lang, text):
    _, entry, talk = start()
    (line, values), = talk.hear(text, lang)
    assert line == "right" and entry.status == Status.SEES and not entry.way  # the direction waits for their yes
    assert talk.hear({"en": "yes", "id": "iya"}[lang], lang) == [("w_thanks", {})]
    assert entry.way == Way("compass", 180) and entry.close is False


def test_if_that_was_misheard_the_way_is_asked_again():
    _, entry, talk = start()
    talk.hear("smoke in the south, far away", "en")
    assert talk.hear("no", "en") == [("w_way", {})] and not entry.way


@pytest.mark.parametrize("lang, text", [("en", "Yes, in the south, but not far from here"), ("id", "Iya, di selatan, nggak jauh dari sini")])
def test_not_far_does_not_hide_the_smoke(lang, text):
    _, entry, talk = start()
    assert talk.hear(text, lang) == [("w_close", {})] and (entry.status, entry.way) == (Status.SEES, Way("compass", 180))


def test_a_helper_who_is_not_far_can_come():
    for lang, text in (("en", "Yes, I'm not far"), ("id", "Bisa, saya nggak jauh")):
        _, helper, talk = start("crew")
        talk.hear(text, lang)
        assert talk.stage == "minutes" and helper.status == Status.COMING


def test_the_model_cannot_turn_not_far_into_far():
    heard = Heard("sees", Way("compass", 180), False)
    assert settle(heard, "smoke in the south and it is not far from here", WORDS["en"], {}).close is None
    assert settle(heard, "smoke in the south, a good way from here", WORDS["en"], {}).close is False


def test_sorry_repeats_the_question_and_costs_no_patience():
    _, entry, talk = start()
    for _ in range(5):
        assert talk.hear("sorry?", "en") == [("w_smoke", {})]
    assert talk.hear("hold on, let me look", "en") == [("take_time", {})]
    assert talk.hear("yes", "en") == [("w_way", {})] and entry.status == Status.SEES


def test_first_ask_like_a_person_then_show_the_keys():
    _, _, talk = start()
    assert talk.hear("purple elephant", "en") == [("sorry", {}), ("w_smoke", {})]
    assert talk.hear("purple elephant", "en") == [("w_smoke_again", {})]
    _, _, talk = start()
    assert talk.key("7") == [("w_smoke_again", {})]  # whoever uses the keys is told which


def test_not_knowing_is_not_a_no():
    _, entry, talk = start()
    assert talk.hear("I don't know", "en") == [("w_smell", {})]
    assert talk.hear("I really don't know", "en") == [("w_clear", {})] and entry.status == Status.SILENT  # so they are called again
    _, entry, talk = start()
    talk.hear("yes", "en")
    assert talk.hear("no idea", "en") == [("w_close", {})] and talk.hear("hard to say", "en") == [("w_thanks", {})] and entry.status == Status.SEES


# ---- how it sounds -------------------------------------------------------------------------------------------

async def test_a_later_sentence_never_cuts_off_an_earlier_one():
    """Twilio drops a preemptible text as soon as the next one arrives."""
    async with Phone(resident=True) as p:
        for text in ("what should I do?", "purple elephant", "yes in the south", "no"):
            p.sent.clear()
            await p.say(text)
            said = [m for m in p.sent if m["type"] == "text"]
            assert all(m["preemptible"] is False for m in said[:-1]), said


async def test_who_talks_into_the_greeting_hears_it_again():
    async with Phone(resident=True, word_seconds=0.05) as p:
        await p.say("yes?")  # the question has not been asked yet
        assert "This is Halo" in p.spoken and p.call.incident.homes[p.call.site["you"]].status not in (Status.SEES,)
        p.sent.clear()
        await p.say("hello?")
        assert "This is Halo" in p.spoken and "Can you see smoke" in p.spoken


async def test_a_judge_who_asks_what_this_is_gets_an_answer():
    async with Phone(resident=True) as p:
        await p.say("hello, what is this?")
        assert "an AI that phones the people around a fire" in p.spoken and "You live in house" in p.spoken and p.spoken.endswith("Can you see smoke from your home?")
        assert "Press" not in p.spoken


async def test_the_crew_leader_can_ask_again_too():
    async with Phone() as p:
        await p.say("where is the fire?")
        first = p.sent[-1]["token"]
        await p.say("sorry?")
        assert p.sent[-1]["token"] == first
        await p.say("hold on")
        assert p.sent[-1]["token"] == T["take_time"]
        await p.say("who is this?")
        assert "I'm Halo" in p.spoken


async def test_nobody_hears_silence_while_the_model_thinks():
    slow = lambda: FakeBrain(heard=Heard("sees", Way("compass", 180)), delay=0.15)  # noqa: E731
    async with Phone(slow(), resident=True, filler=0.03) as p:
        await p.say("so there is this grey stuff that keeps coming up over there somehow")
        await p.quiet()
        assert [m["token"] for m in p.sent][0] == T["moment"] and p.sent[0]["preemptible"] is False and "is that right?" in p.spoken
    async with Phone(slow(), resident=True, filler=1) as p:  # fast enough: no filler
        await p.say("so there is this grey stuff that keeps coming up over there somehow")
        await p.quiet()
        assert T["moment"] not in p.spoken


async def test_the_language_can_be_changed_by_asking():
    async with Phone(resident=True) as p:
        await p.say("bahasa Indonesia please")
        assert p.call.lang == "id" and p.spoken.endswith("Apa Anda melihat asap dari rumah?")
        await p.say("pakai bahasa Inggris")
        assert p.call.lang == "en"


# ---- a real alarm --------------------------------------------------------------------------------------------

def test_yes_hello_does_not_wake_the_village(real):  # noqa: F811
    with dial(real, "+15550000010", "CAR") as ws:
        assert "report smoke" in ws.receive_json()["token"]
        for text in ("yes, hello?", "who is this?", "is there a fire?"):
            ws.send_json({"type": "prompt", "voicePrompt": text, "last": True})
            while "report smoke" not in ws.receive_json()["token"]:
                pass
        assert real.hub.live is None and real.twilio.calls == []


def test_a_message_is_only_heard_when_it_was_heard(real):  # noqa: F811
    real.post("/alarm", json={"confirmed": True}, headers=ALARM)
    with Answered(real, call_to(real, "+15550000030"), "CA3") as joko:
        joko.hear()
        joko.say("yes, in five minutes")
        joko.say("yes")
        wait(lambda: real.hub.live.enough)
    with dial(real, LEADER, "CAL") as leader:
        leader.send_json({"type": "prompt", "voicePrompt": "tell the crew to bring masks", "last": True})
        wait(lambda: real.twilio.rung.count("+15550000030") == 2)
        with Answered(real, call_to(real, "+15550000030"), "CA4") as joko:
            message, ask = joko.ws.receive_json(), joko.ws.receive_json()
            assert "Bring masks" in message["token"] and message["preemptible"] is False and "Press one" in ask["token"]
            joko.say("Hello?")
            assert "Bring masks" in joko.hear() and real.hub.live.crew["Joko"].told == 0
            joko.hear()
            joko.say("got it")
            assert "Thank you" in joko.hear() and real.hub.live.crew["Joko"].told == 1


# ---- somebody in danger ----------------------------------------------------------------------------------------

HELP = {"en": ["We're trapped, please help us", "I can't get out", "The fire is all around, we are stuck", "my mother is hurt", "please send help", "our house is on fire"],
        "id": ["Kami terjebak!", "saya nggak bisa keluar", "tolong, tolong!", "ibu saya pingsan", "rumah kami kebakaran", "butuh ambulans"]}
NO_HELP = {"en": ["nobody is hurt", "we are not trapped", "yes I see smoke", "I can't see anything", "do you need help?"], "id": ["tidak ada yang terluka", "ada asap di selatan", "tidak lihat"]}


@pytest.mark.parametrize("lang, text, want", [(k, t, True) for k, ts in HELP.items() for t in ts] + [(k, t, False) for k, ts in NO_HELP.items() for t in ts])
def test_a_cry_for_help_is_heard(lang, text, want):
    assert WORDS[lang].trapped(text) is want


def ended(site, sid):
    return signed(site, "https://halo.test/voice/ended", CallSid=sid, SessionStatus="ended", HandoffData='{"say":"rescue","lang":"en"}').text


def cry(site, text="we are trapped, help us", sid="CA1"):
    """House 1 is called and cries for help. Returns the TwiML that Twilio gets next."""
    site.post("/alarm", json={"node": 5}, headers=ALARM)
    with Answered(site, call_to(site, "+15550000010"), sid) as home:
        home.hear()
        home.say(text)
        end = home.ws.receive_json()
        while end["type"] != "end":
            end = home.ws.receive_json()
        assert json.loads(end["handoffData"])["say"] in ("rescue", "connecting")
        return ended(site, sid)


def test_somebody_in_danger_reaches_a_person(real):  # noqa: F811
    xml = cry(real)
    assert "Get out if you can" in xml and f'callerId="+15550123456"' in xml and f">{LEADER}</Number>" in xml
    home = real.hub.live.homes[1]
    assert home.help and home.status == Status.SEES and home.close  # and the crew is called as well
    whisper, handed = (re.search(rf'"(https://halo\.test/voice/{p}\?key=[^"]+)"', xml)[1] for p in ("whisper", "handed"))
    asks = signed(real, whisper, CallSid="CA9").text
    assert "House one needs help" in asks and "<Gather" in asks and "<Hangup" in asks  # a mailbox presses nothing
    accept = re.search(r'action="([^"]+)"', asks)[1].replace("&amp;", "&")
    assert re.search(r"<Response\s*/>|<Response></Response>", signed(real, accept, CallSid="CA9", Digits="1").text)  # empty: Twilio connects the two
    assert {"what": "joined", "who": "House one"}.items() <= real.hub.live.journal[-1].items()
    after = signed(real, handed, CallSid="CA1", DialCallStatus="completed").text
    assert "<Hangup" in after and "Nobody" not in after
    assert signed(real, handed, CallSid="CA1").status_code == 403  # the key is used up


def test_if_no_leader_answers_the_caller_is_not_left_alone(real):  # noqa: F811
    handed = re.search(r'"(https://halo\.test/voice/handed\?key=[^"]+)"', cry(real))[1]
    after = signed(real, handed, CallSid="CA1", DialCallStatus="no-answer").text
    assert "Nobody could take the call" in after and "one one three" in after and real.hub.live.journal[-1]["what"] == "alone"


def test_a_person_can_be_asked_for(real):  # noqa: F811
    xml = cry(real, "can I talk to a real person please")
    assert "One moment" in xml and LEADER in xml and not real.hub.live.homes[1].help
    whisper = re.search(r'"(https://halo\.test/voice/whisper\?key=[^"]+)"', xml)[1]
    assert "wants to talk to you" in signed(real, whisper, CallSid="CA9").text


def test_only_twilio_gets_to_the_leaders_number(real):  # noqa: F811
    xml = cry(real)
    path = re.search(r'"https://halo\.test(/voice/whisper\?key=[^"]+)"', xml)[1]
    assert real.post(path, data={"CallSid": "CA9"}).status_code == 403
    assert signed(real, "https://halo.test/voice/whisper?key=guess", CallSid="CA9").status_code == 403
    assert "<Dial" not in ended(real, "CA1")  # only once
    assert LEADER not in json.dumps(real.hub.live.public()) + json.dumps(real.hub.live.journal)


def test_without_a_leader_they_hear_whom_to_call(real):  # noqa: F811
    object.__setattr__(real.hub.handovers.cfg, "leaders", frozenset())
    real.post("/alarm", json={"node": 5}, headers=ALARM)
    with Answered(real, call_to(real, "+15550000010"), "CA1") as home:
        home.hear()
        home.say("we are trapped")
        assert "call one one three now" in home.hear() and real.hub.live.homes[1].help


def test_a_neighbour_who_calls_for_help_starts_the_alarm(real):  # noqa: F811
    with dial(real, "+15550000010", "CAR") as ws:
        ws.receive_json()
        ws.send_json({"type": "prompt", "voicePrompt": "my house is on fire", "last": True})
        assert json.loads(ws.receive_json()["handoffData"])["say"] == "rescue"
    assert real.hub.live.homes[1].help and LEADER in ended(real, "CAR")


async def test_in_training_nobody_is_connected():
    async with Phone(FakeBrain(heard=Heard("no")), resident=True) as p:
        await p.say("we are trapped, I can't breathe and the whole street is full of smoke here")
        assert "In a real alarm I would now connect you" in p.spoken and "Now you lead the crew" in p.spoken
        home = p.call.incident.homes[p.call.site["you"]]
        assert home.help and home.close and p.call.brain.listened == []  # never left to the model
        assert not p.hub.handovers.open


async def test_the_leader_hears_of_somebody_in_danger_first():
    async with Phone() as p:
        p.call._fresh = ["fix:"]
        p.call.incident.needs_help(2)
        await p.until(lambda: "House two needs help" in p.spoken)
        assert p.call._fresh in ([], ["fix:"]) and "says the fire is close" not in p.spoken
        await asyncio.sleep(0)


def test_the_signature_helper_is_the_real_one():
    assert SIGN("https://halo.test/voice", {})
