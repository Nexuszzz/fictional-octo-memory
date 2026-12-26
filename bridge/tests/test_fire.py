"""Who is still inside? The rules that decide about people, tested from the worst case."""
import asyncio
import itertools
import json
import re
from dataclasses import replace

import httpx
import pytest
from starlette.testclient import TestClient
from twilio.request_validator import RequestValidator

from bridge.app import create_app
from bridge.config import load
from bridge.dialer import load_homes
from bridge.fire_words import WORDS
from bridge.hub import Hub
from bridge.incident import Home, Incident, Status, neighbours, training_homes
from bridge.resident import Resident
from bridge.tests.helpers import FAST, FakeBrain, Phone

DANGER = {"en": [
    "no", "not yet", "I don't know", "my mother is still upstairs", "everyone is out except my grandmother", "yes but my brother is inside", "there are two people inside",
    "two are still in there", "nobody got out", "my dad is asleep in the back room", "she can't walk", "I can't get out", "we are trapped", "one is missing", "not everyone",
    "yes, everyone but my son", "I am still inside", "he is in a wheelchair", "someone is in the house",
], "id": [
    "belum", "tidak tahu", "ibu saya masih di dalam", "semua keluar kecuali adik", "ada dua orang di dalam", "saya terjebak", "nenek tidak bisa jalan", "bapak masih tidur",
    "belum semua keluar", "anak saya ketinggalan", "saya masih di dalam", "kami tidak bisa keluar", "satu orang belum ketemu", "kakek pakai kursi roda",
]}
MACHINES = [
    "Hi, we're not home right now. Please leave a message after the tone.", "We are out at the moment, leave a message.", "The number you are calling is not available. Please try again later.",
    "Nomor yang Anda tuju sedang sibuk.", "Nomor yang Anda tuju tidak aktif, cobalah beberapa saat lagi.", "Silakan tinggalkan pesan setelah nada berikut.",
]


def talk(people=4, n=4):
    homes = [Home(n, 0, 0, people), Home(7, 0, 500, 3)]
    incident = Incident(homes, 7, None)
    incident.entries[n].status = Status.CALLING
    return Resident(incident, homes[0]), incident.entries[n]


@pytest.mark.parametrize("lang, text", [(k, t) for k, ts in DANGER.items() for t in ts])
def test_a_danger_word_never_closes_a_home_at_any_point_of_the_talk(lang, text):
    """Say it as the first answer, after "yes", and twice; with every household size."""
    yes = {"en": "yes", "id": "ya"}[lang]
    for people, before in itertools.product((1, 2, 3, 4), ([], [yes])):
        r, entry = talk(people)
        for said in [*before, text, text]:
            if not r.done:
                r.hear(said, lang)
            assert not entry.status.closed, (people, before, text, entry)
        assert entry.status in (Status.INSIDE, Status.HELP), (people, before, text, entry)


@pytest.mark.parametrize("lang", ["en", "id"])
@pytest.mark.parametrize("text", MACHINES)
def test_a_voicemail_greeting_never_closes_a_home(lang, text):
    r, entry = talk()
    assert r.hear(text, lang) == [] and r.done  # do not talk to a machine: call the neighbour instead
    assert entry.status == Status.SILENT


@pytest.mark.parametrize("lang, said", [
    ("en", ["Yes, everyone is out", "four"]), ("en", ["yes", "there are four of us"]), ("en", ["we're all out", "all of us are out"]), ("en", ["no one is inside", "4"]),
    ("id", ["sudah keluar semua", "empat orang"]), ("id", ["ya", "empat"]), ("id", ["tidak ada orang di dalam", "berempat, empat"]),
])
def test_two_clear_answers_close_a_home(lang, said):
    r, entry = talk()
    r.hear(said[0], lang)
    assert entry.status == Status.CALLING  # one answer is not enough
    assert r.hear(said[1], lang)[0][0] == "r_out"
    assert entry.status == Status.OUT and r.done


def test_the_head_count_finds_a_missing_person():
    r, entry = talk(people=4)
    r.hear("everyone is out", "en")
    assert r.hear("three", "en") == [("r_short", {"people": 4, "missing": 1})]
    assert (entry.status, entry.inside) == (Status.INSIDE, 1)
    r.hear("no", "en")
    assert entry.status == Status.HELP
    r.hear("back bedroom", "en")
    assert entry.room == "back bedroom" and r.done


def test_every_answer_counts_even_if_the_call_drops_right_after():
    r, entry = talk()
    r.hear("my mother is still inside", "en")
    r.silent()
    assert entry.status == Status.INSIDE


def test_keys_work_without_a_word():
    r, entry = talk()
    r.key("1")
    r.key("4")
    assert entry.status == Status.OUT
    r, entry = talk()
    r.key("2"), r.key("2"), r.key("2")
    assert (entry.status, entry.inside) == (Status.HELP, 2)


def test_a_trapped_caller_gets_advice_first():
    r, entry = talk()
    assert r.hear("I can't get out", "en")[0][0] == "r_trapped"
    assert entry.status == Status.HELP and entry.inside == 1
    assert r.hear("kitchen", "en")[0][0] == "r_told_trapped"


def test_nobody_home_needs_a_second_yes():
    r, entry = talk()
    r.hear("we're at work, nobody is home", "en")
    assert entry.status == Status.CALLING
    r.hear("yes", "en")
    assert entry.status == Status.AWAY


def test_an_unclear_person_stays_on_the_list():
    r, entry = talk()
    for _ in range(3):
        r.hear("purple elephant", "en")
    assert r.done and entry.status == Status.SILENT


@pytest.mark.parametrize("lang, text, want", [
    ("en", "yes", True), ("en", "yes, it's burning", True), ("en", "no, it's real, hurry!", True), ("en", "No.", False), ("en", "no, false alarm", False), ("en", "there is no fire", False),
    ("en", "it's just cooking", False), ("en", "no I am not near the house now", None), ("en", "hello?", None),
    ("id", "benar, ada api", True), ("id", "alarm palsu", False), ("id", "tidak ada api", False), ("id", "tidak", False), ("id", "cuma masak", False),
])
def test_only_a_clear_no_is_a_false_alarm(lang, text, want):
    assert WORDS[lang].is_real(text) is want


# ---- the list --------------------------------------------------------------------------------------------

def test_silence_and_models_cannot_lower_a_danger():
    _, entry = talk()
    incident = Incident(training_homes(), 7, None)
    incident.report(9, Status.HELP, 1)
    incident.report(9, Status.SILENT)
    incident.report(9, Status.OUT, by="model")
    incident.report(9, Status.INSIDE, by="resident")
    assert incident.entries[9].status == Status.HELP
    incident.report(9, Status.OUT, by="firefighter")
    assert incident.entries[9].status == Status.OUT


def test_the_burning_home_is_called_first_then_those_who_cannot_leave_alone():
    order = [h.n for h in Incident(training_homes(), 7, None).order()]
    assert order[0] == 7 and order[1] == 9 and order.index(12) < order.index(10) and order[-1] in (1, 2)


async def test_nobody_answers_so_the_neighbour_is_called_and_then_all_again():
    rung = []

    async def ring(incident, home, attempt):
        rung.append((home.n, attempt % 2))
    homes = [Home(7, 0, 0, 3, phones=("+15550000001", "+15550000002"))]
    incident = Incident(homes, 7, ring, speed=5000)
    await incident.run()
    assert rung == [(7, 0), (7, 1)] * 3 and incident.entries[7].status == Status.SILENT
    assert incident.open()[0].home.n == 7


async def test_a_failing_call_does_not_stop_the_others():
    async def ring(incident, home, attempt):
        if home.n == 7:
            raise RuntimeError("line down")
        incident.report(home.n, Status.OUT)
    incident = Incident(training_homes(), 7, ring, speed=5000)
    await incident.run()
    assert [e.home.n for e in incident.open()] == [7] and incident.entries[7].status == Status.SILENT


async def test_the_training_alley_ends_as_written():
    incident = Incident(training_homes(), 7, neighbours(), speed=400)
    await incident.run()
    left = {e.home.n: e.status.value for e in incident.open()}
    assert left == {4: "no_answer", 9: "help", 11: "inside", 12: "no_answer"}
    assert [e.home.n for e in incident.open()][:2] == [9, 11]


# ---- a whole training call --------------------------------------------------------------------------------

async def test_a_judge_plays_both_sides():
    async with Phone(resident=True) as p:
        assert p.call.snapshot()["role"] == "resident" and p.call.snapshot()["fire"] == 7
        await p.say("Yes, everybody is out")
        await p.say("three")
        assert "My list says four people for your home, so one person may still be inside." in p.spoken
        await p.say("no")
        await p.say("the back bedroom")
        assert "Now you are the firefighter" in p.spoken and p.call.snapshot()["role"] == "firefighter"
        await p.until(lambda: len(p.call.incident.open()) == 4 and not any(e.status == Status.CALLING for e in p.call.incident.open()), 6)
        p.sent.clear()
        await p.say("Who is still inside?")
        assert p.spoken == "Four homes are still open. House nine: one person inside, cannot get out alone. The door opens outward. Say next for the next one."
        p.sent.clear()
        await p.say("next")
        await p.say("next")
        await p.say("next")
        await p.say("next")
        assert "House four: one person inside, the back bedroom, cannot get out alone." in p.spoken
        assert "House eleven: one person inside, upstairs." in p.spoken
        assert "House twelve does not answer. One person lives there and cannot hear the phone." in p.spoken and p.spoken.endswith("That was the last one.")


async def test_a_firefighter_closes_a_home_only_after_confirming():
    async with Phone() as p:
        p.call.incident.report(9, Status.HELP, 1)
        await p.say("house nine is clear")
        assert "House nine, everyone is out. Is that right?" in p.spoken and p.call.incident.entries[9].status == Status.HELP
        await p.say("no")
        assert "stays open" in p.spoken and p.call.incident.entries[9].status == Status.HELP
        await p.say("house nine is clear")
        await p.say("yes")
        assert p.call.incident.entries[9].status == Status.OUT and p.call.incident.entries[9].by == "firefighter"
        await p.say("house thirty")
        assert "no house thirty" in p.spoken


async def test_the_drone_still_flies_for_the_firefighter():
    async with Phone() as p:
        await p.say("check the alley ahead, two meters")
        await p.quiet()
        assert p.flown == ["takeoff", "forward 100", "forward 100"]


async def test_a_resident_cannot_fly_the_drone():
    async with Phone(resident=True) as p:
        await p.say("take off and go forward two meters")
        await p.press("5")
        await p.quiet()
        assert p.call.drone.received == []


@pytest.mark.parametrize("claim", ["Everyone is out.", "House nine is empty.", "No one is left inside.", "The alley is safe.", "Semua orang sudah keluar."])
async def test_the_model_never_says_who_is_out(claim):
    async with Phone(FakeBrain([("actions", []), ("say", claim + " "), ("say", "Good luck.")])) as p:
        p.call.incident.report(9, Status.HELP, 1)
        await p.say("could you tell a joke please")
        await p.quiet()
        assert claim not in p.spoken and "still open" in p.spoken


async def test_the_model_can_raise_the_alarm_but_not_end_it():
    async with Phone(FakeBrain(inside=True), resident=True) as p:
        await p.say("grandma went to fetch the cat")
        await p.quiet()
        assert p.call.incident.entries[4].status == Status.INSIDE and "How many are still inside?" in p.spoken
    async with Phone(FakeBrain(inside=False), resident=True) as p:
        await p.say("purple elephant")
        await p.quiet()
        assert not p.call.incident.entries[4].status.closed and "Press one if everyone is out" in p.spoken


async def test_a_slow_model_only_means_asking_again():
    async with Phone(FakeBrain(inside=True, delay=5), resident=True) as p:
        await p.say("grandma went to fetch the cat")
        await p.quiet()
        assert "Press one if everyone is out" in p.spoken


async def test_the_whole_talk_in_indonesian():
    async with Phone(resident=True) as p:
        await p.press("8")
        assert p.call.lang == "id" and "Kebakaran di rumah tujuh" in p.spoken
        await p.say("belum, ibu masih di dalam")
        await p.say("satu")
        await p.say("tidak")
        await p.say("lantai atas")
        assert "Sekarang Anda petugasnya" in p.spoken
        await p.say("siapa yang masih di dalam?")
        assert "Rumah empat: satu orang di dalam, lantai atas, tidak bisa keluar sendiri." in p.spoken


# ---- a judge must never get stuck -------------------------------------------------------------------------

async def test_a_silent_judge_is_helped_and_the_demo_goes_on():
    async with Phone(resident=True, nudge=0.15) as p:
        await p.until(lambda: p.spoken.count("Are you there?") == 2)
        await p.until(lambda: "Now you are the firefighter" in p.spoken)
        await p.until(lambda: p.spoken.count("Or send the drone: check the alley ahead") == 2)
        await p.say("who is still inside?")
        assert "still open" in p.spoken and not p.call.incident.entries[4].status.closed


async def test_nobody_is_asked_while_halo_is_still_talking():
    async with Phone(resident=True, nudge=0.1, word_seconds=0.05) as p:
        assert p.call.quiet() < -1  # four sentences are still being spoken
        await p.say("yes")
        assert -1 < p.call.quiet() < 0  # the answer cut them off; now only the next question is spoken
        assert "Are you there?" not in p.spoken


async def test_the_code_is_repeated_until_somebody_watches():
    async with Phone(resident=True) as p:
        await p.say("what is my code again?")
        assert p.call.lines.digits(p.call.code) in p.spoken and "Is everyone in your home out?" in p.spoken
        p.sent.clear()
        await p.press("14")
        assert "open the website and type " + p.call.lines.digits(p.call.code) in p.spoken
    async with Phone(resident=True) as p:
        p.call.watchers = 1
        await p.press("14")
        assert "open the website" not in p.spoken


def live(ws, test, tries=200):
    said = []
    for _ in range(tries):
        m = ws.receive_json()
        said += m.get("events", [])
        if test(m, " ".join(e["text"] for e in said)):
            return m
    raise AssertionError([e["text"] for e in said])


def test_the_website_works_without_twilio():
    with TestClient(create_app(replace(FAST, twilio_auth_token="", max_typed=1, daily_minutes=0))) as site:
        with site.websocket_connect("/type") as ws:
            live(ws, lambda m, said: "Is everyone in your home out?" in said and "code" not in said)
            ws.send_json({"type": "say", "text": "yes, everybody is out"})
            ws.send_json({"type": "key", "digit": "4"})
            live(ws, lambda m, said: "Now you are the firefighter" in said)
            ws.send_json({"type": "say", "text": "take off"})
            live(ws, lambda m, said: m["drone"]["airborne"])
            with site.websocket_connect("/type") as second:
                assert second.receive_json() == {"type": "wait"}
            ws.send_json({"type": "land"})
            live(ws, lambda m, said: not m["drone"]["airborne"])
            assert not site.app.state.hub.codes and site.app.state.hub.minutes_used() == 0
        wait(lambda: not site.app.state.hub.calls)


async def test_visitors_without_a_phone_cannot_run_up_the_ai_bill():
    brain = FakeBrain()
    hub = Hub(replace(FAST, web_ai_per_day=15), brain)
    first, second = hub.open_typed(), hub.open_typed()
    for call, allowed in ((first, 12), (second, 3)):  # 12 for each visitor, 15 for all of them
        asked = 0
        while call.brain:
            await call.brain.listen("something odd", "English")
            asked += 1
        assert asked == allowed
    phone, _ = hub.admit("CA1", "+15550001111")
    assert hub.open("CA1", phone, False).brain is brain  # calls by phone have their own limits
    hub._web_ai_day = "yesterday"
    assert second.brain and not first.brain
    assert not Hub(FAST).open_typed().brain


async def test_without_an_allowance_the_picture_is_described_as_training():
    brain = FakeBrain()
    hub = Hub(replace(FAST, web_ai_per_day=0), brain)
    call = hub.open_typed()

    async def nobody(_message):
        pass
    await call.attach(nobody)
    for digit in "145":
        await call.receive({"type": "dtmf", "digit": digit})
    for _ in range(100):
        if "Training description." in " ".join(e["text"] for e in call.events):
            break
        await asyncio.sleep(0.02)
    else:
        raise AssertionError(call.events)
    assert not brain.pictures
    await call.finish()


def test_a_typed_call_can_never_become_real(real):
    real.post("/alarm", json={"home": 7, "confirmed": True}, headers=ALARM)
    with real.websocket_connect("/type") as ws:
        live(ws, lambda m, said: "Is everyone" in said)
        ws.send_json({"type": "key", "digit": "1"})
        ws.send_json({"type": "key", "digit": "4"})
        for digit in "*4826#":
            ws.send_json({"type": "key", "digit": digit})
        live(ws, lambda m, said: "can only use training mode" in said)
        assert all(not c.real and c.incident is not real.hub.live for c in real.hub.calls.values() if c.sid.startswith("web-"))


# ---- a real fire -------------------------------------------------------------------------------------------

SIGN = RequestValidator(FAST.twilio_auth_token).compute_signature
ALARM = {"Authorization": "Bearer " + "a" * 32}
HOMES = {"homes": [
    {"n": 7, "x": 0, "y": 0, "people": 3, "phones": ["+15550000070"]},
    {"n": 9, "x": 0, "y": 400, "people": 1, "needs": "cannot_walk", "door": "outward", "phones": ["+15550000090", "+15550000091"]},
]}


class Twilio:
    """Twilio's REST API: remembers every call it was asked to make."""

    def __init__(self):
        self.calls: list[dict] = []

    def __call__(self, request):
        assert request.url.host == "api.twilio.com" and request.headers["authorization"].startswith("Basic ")
        self.calls.append(dict(httpx.QueryParams(request.content.decode())))
        return httpx.Response(201, json={"sid": f"CA{len(self.calls)}"})

    @property
    def rung(self):
        return [c["To"] for c in self.calls]


@pytest.fixture
def real(tmp_path):
    (tmp_path / "homes.json").write_text(json.dumps(HOMES))
    cfg = replace(FAST, homes_file=str(tmp_path / "homes.json"), alarm_token="a" * 32, twilio_number="+15551112222", account_sid="AC1", api_key_sid="SK1", api_key_secret="s",
                  calls_per_second=50, warden_wait=0.5, responders=frozenset({"+15553334444"}))
    twilio = Twilio()
    with TestClient(create_app(cfg)) as site:
        site.app.state.hub.dialer.http = httpx.AsyncClient(transport=httpx.MockTransport(twilio))
        site.twilio, site.hub = twilio, site.app.state.hub
        yield site


def wait(test, seconds=4):
    import time
    end = time.monotonic() + seconds
    while not test():
        assert time.monotonic() < end, "timed out"
        time.sleep(0.01)


def signed(site, url, **form):
    path = url.removeprefix("https://halo.test")
    return site.post(path, data=form, headers={"X-Twilio-Signature": SIGN(url, form)})


class Answered:
    """Somebody picks up a call that we made."""

    def __init__(self, site, call, sid):
        self.site, self.call, self.sid = site, call, sid
        self.ticket = re.search(r'name="ticket" value="([^"]+)"', signed(site, call["Url"], CallSid=sid, From=call["From"]).text)[1]

    def __enter__(self):
        self.ws = self.site.websocket_connect("/relay", headers={"X-Twilio-Signature": SIGN("wss://halo.test/relay", {})})
        self.ws.__enter__()
        self.ws.send_json({"type": "setup", "callSid": self.sid, "customParameters": {"ticket": self.ticket}})
        return self

    def __exit__(self, *_):
        self.ws.__exit__(None, None, None)
        signed(self.site, self.call["StatusCallback"], CallSid=self.sid, CallStatus="completed")

    def say(self, text):
        self.ws.send_json({"type": "prompt", "voicePrompt": text, "last": True})

    def hear(self):
        return self.ws.receive_json().get("token", "")


def test_an_alarm_calls_every_home_and_the_answers_reach_the_firefighter(real):
    assert real.post("/alarm", json={"home": 7, "confirmed": True}, headers=ALARM).json() == {"calling": True}
    wait(lambda: len(real.twilio.calls) == 2)
    assert real.twilio.rung == ["+15550000070", "+15550000090"]
    with Answered(real, real.twilio.calls[0], "CA70") as home:
        assert "Get out now" in home.hear()
        home.say("everyone is out")
        assert "How many people" in home.hear()
        home.say("three")
        assert "Stay outside" in home.hear()
    signed(real, real.twilio.calls[1]["StatusCallback"], CallSid="CA90", CallStatus="no-answer")
    wait(lambda: len(real.twilio.calls) == 3)
    assert real.twilio.rung[2] == "+15550000091"  # house nine is silent, so its neighbour is asked
    with Answered(real, real.twilio.calls[2], "CA91") as neighbour:
        assert "nobody answers there" in neighbour.hear()
        neighbour.say("she is in a wheelchair, she can't walk")
        assert "Which room" in neighbour.hear()
        neighbour.say("ground floor, at the back")
    ring = {"CallSid": "CAFF", "From": "+15553334444"}
    r = real.post("/voice", data=ring, headers={"X-Twilio-Signature": SIGN("https://halo.test/voice", ring)})
    ticket = re.search(r'name="ticket" value="([^"]+)"', r.text)[1]
    with real.websocket_connect("/relay", headers={"X-Twilio-Signature": SIGN("wss://halo.test/relay", {})}) as ws:
        ws.send_json({"type": "setup", "callSid": "CAFF", "customParameters": {"ticket": ticket}})
        assert "for firefighters. Fire at house seven" in ws.receive_json()["token"]
        ws.send_json({"type": "prompt", "voicePrompt": "who is still inside?", "last": True})
        assert ws.receive_json()["token"] == "One home is still open. House nine: one person inside, ground floor, at the back, cannot get out alone. The door opens outward."
        ws.send_json({"type": "prompt", "voicePrompt": "take off", "last": True})
        assert "drone is not connected" in ws.receive_json()["token"]
        assert not real.hub.codes  # a real fire is never on the website


def test_only_the_alarm_token_can_make_calls_and_only_to_the_list(real):
    for headers in ({}, {"Authorization": "Bearer " + "b" * 32}, {"Authorization": "Bearer " + "d" * 32}):
        assert real.post("/alarm", json={"home": 7, "confirmed": True}, headers=headers).status_code == 403
    for body in ({}, {"home": "+15559999999"}, {"home": 99}, {"phone": "+15559999999"}, []):
        assert real.post("/alarm", json=body, headers=ALARM).status_code in (400, 404)
    assert real.twilio.calls == []


def test_a_second_alarm_does_not_call_everyone_again(real):
    for _ in range(5):
        real.post("/alarm", json={"home": 7, "confirmed": True}, headers=ALARM)
    wait(lambda: len(real.twilio.calls) == 2)
    assert real.twilio.rung == ["+15550000070", "+15550000090"]
    assert real.post("/alarm/over", headers=ALARM).json() == {"calling": False} and real.hub.live is None


def test_the_warden_can_stop_a_false_alarm_but_silence_cannot(real):
    real.hub.cfg = real.hub.dialer.cfg = replace(real.hub.cfg, warden="+15550000001")
    assert real.post("/alarm", json={"home": 7}, headers=ALARM).json() == {"calling": False}
    wait(lambda: real.twilio.calls)
    with Answered(real, real.twilio.calls[0], "CAW") as warden:
        assert "Is it real" in warden.hear()
        warden.say("no, false alarm")
        assert "will not call anyone" in warden.hear()
        wait(lambda: real.hub._checking.done())
    assert real.twilio.rung == ["+15550000001"] and real.hub.live is None
    real.post("/alarm", json={"home": 7}, headers=ALARM)  # the next time nobody picks up
    wait(lambda: len(real.twilio.calls) == 4)
    assert real.hub.live is not None and set(real.twilio.rung[2:]) == {"+15550000070", "+15550000090"}


def test_a_resident_can_report_a_fire(real):
    ring = {"CallSid": "CAR", "From": "+15550000070"}
    r = real.post("/voice", data=ring, headers={"X-Twilio-Signature": SIGN("https://halo.test/voice", ring)})
    with real.websocket_connect("/relay", headers={"X-Twilio-Signature": SIGN("wss://halo.test/relay", {})}) as ws:
        ws.send_json({"type": "setup", "callSid": "CAR", "customParameters": {"ticket": re.search(r'value="([^"]+)"', r.text)[1]}})
        assert "report a fire" in ws.receive_json()["token"]
        ws.send_json({"type": "dtmf", "digit": "1"})
        assert "one one three" in ws.receive_json()["token"]
        wait(lambda: "+15550000090" in real.twilio.rung)


@pytest.mark.parametrize("caller", ["+15559999999", "client:guest-1", "anonymous", "home:9:resident", ""])
def test_strangers_never_reach_the_real_list(real, caller):
    real.post("/alarm", json={"home": 7, "confirmed": True}, headers=ALARM)
    form = {"CallSid": "CAX", "From": caller}
    r = real.post("/voice", data=form, headers={"X-Twilio-Signature": SIGN("https://halo.test/voice", form)})
    if caller.startswith("home:"):
        assert r.status_code == 403
        return
    with real.websocket_connect("/relay", headers={"X-Twilio-Signature": SIGN("wss://halo.test/relay", {})}) as ws:
        ws.send_json({"type": "setup", "callSid": "CAX", "customParameters": {"ticket": re.search(r'name="ticket" value="([^"]+)"', r.text)[1]}})
        assert "training mode" in ws.receive_json()["token"]
        assert real.hub.calls["CAX"].incident is not real.hub.live


def test_a_call_key_works_once_and_only_with_a_signature(real):
    real.post("/alarm", json={"home": 7, "confirmed": True}, headers=ALARM)
    wait(lambda: real.twilio.calls)
    url = real.twilio.calls[0]["Url"]
    assert real.post(url.removeprefix("https://halo.test"), data={"CallSid": "CA1"}).status_code == 403
    assert signed(real, "https://halo.test/voice/home?key=guess", CallSid="CA1").status_code == 403
    signed(real, real.twilio.calls[0]["StatusCallback"], CallSid="CA1", CallStatus="busy")
    wait(lambda: signed(real, url, CallSid="CA1").status_code == 403)


def test_phone_numbers_are_never_printed(real, capsys):
    def refuse(request):
        return httpx.Response(400, json={"message": "+15550000070 is not allowed"})
    real.hub.dialer.http = httpx.AsyncClient(transport=httpx.MockTransport(refuse))
    real.post("/alarm", json={"home": 7, "confirmed": True}, headers=ALARM)
    wait(lambda: real.hub.live.entries[9].tries > 0)
    out = "".join(capsys.readouterr())
    assert "refused: HTTP 400" in out and "555" not in out and "5550000" not in repr(real.hub.homes) + repr(real.hub.cfg)


@pytest.mark.parametrize("broken", [
    {"homes": []}, {"homes": [{"n": 1, "people": 2, "phones": []}]}, {"homes": [{"n": 1, "people": 2, "phones": ["0812"]}]}, {"homes": [{"n": 1, "people": 0, "phones": ["+15550000001"]}]},
    {"homes": [{"n": 1, "people": 2, "phones": ["+15550000001"], "needs": "x"}]}, {"rows": 1}, {"homes": [{"n": 1, "people": 1, "phones": ["+15550000001"]}] * 2},
])
def test_a_broken_list_stops_the_server_at_the_start(tmp_path, broken):
    (tmp_path / "h.json").write_text(json.dumps(broken))
    with pytest.raises(SystemExit):
        load_homes(str(tmp_path / "h.json"))


def test_without_a_list_no_real_call_is_possible():
    hub = Hub(FAST)
    assert hub.dialer is None and hub.start_live(7, True) is None
    with pytest.raises(SystemExit):
        load({"ALARM_TOKEN": "short"})
