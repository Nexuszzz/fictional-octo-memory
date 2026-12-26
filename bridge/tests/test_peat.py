"""Where is the fire, and who is coming? The rules that decide about people, tested from the worst case."""
import asyncio
import itertools
import json
import math
import random
import re
from contextlib import contextmanager
from dataclasses import replace

import httpx
import pytest
from starlette.testclient import TestClient
from twilio.request_validator import RequestValidator

from bridge import benchmark
from bridge.app import create_app
from bridge.config import load
from bridge.dialer import load_village
from bridge.hub import Hub
from bridge.incident import Helper, Home, Incident, Status, Village, Way
from bridge.land import LAND
from bridge.locate import Search, Sight, bearing, compass
from bridge.peat_words import WORDS
from bridge.talks import Volunteer, Witness
from bridge.tests.helpers import FAST, FakeBrain, Phone
from bridge.training import METERS, neighbours, village

SMOKE = {"en": ["yes", "yes I see smoke", "no, I see smoke", "no wait, there is smoke", "I see flames", "the field is burning", "not close, but there's smoke", "there is a red glow", "I can see fire over there"],
         "id": ["ya", "ada asap", "tidak, saya lihat asap", "ada api di sana", "kelihatan asap", "lahannya terbakar", "langitnya merah"]}
SMELL = {"en": ["I only smell it", "no, but I smell something", "I can't see it but it smells burnt", "it stinks"], "id": ["cuma bau", "tidak lihat, tapi tercium bau asap", "bau asap"]}
NOTHING = {"en": ["no", "no smoke", "nothing", "I don't see anything", "there is no fire", "no smoke at all"], "id": ["tidak", "tidak ada asap", "nggak ada api", "belum lihat", "gak kelihatan"]}
MACHINES = ["Hi, we're not home right now. Please leave a message after the tone.", "The number you are calling is not available. Please try again later.",
            "Nomor yang Anda tuju sedang sibuk.", "Nomor yang Anda tuju tidak aktif, cobalah beberapa saat lagi."]
SMALL = Village([Home(1, 0, 0, 90), Home(2, 400, 0, 270), Home(3, 0, 400, 180)], [Helper("Joko", 8, True), Helper("Sari", 12), Helper("Budi", 15)],
                {"mosque": (-100, 300), "tree": (200, 200)}, {2: (200, 150)}, 225, 2, 1)


def start(who="home", **settings):
    incident = Incident(SMALL, None, 2, **settings)
    entry = incident.homes[1] if who == "home" else incident.crew["Joko"]
    entry.status = Status.CALLING
    return incident, entry, (Witness if who == "home" else Volunteer)(incident, entry)


# ---- what residents say ----------------------------------------------------------------------------------

@pytest.mark.parametrize("lang, text", [(k, t) for k, ts in SMOKE.items() for t in ts])
def test_smoke_is_heard_even_beside_a_no(lang, text):
    _, entry, talk = start()
    talk.hear(text, lang)
    assert entry.status == Status.SEES


@pytest.mark.parametrize("lang, text", [(k, t) for k, ts in SMELL.items() for t in ts])
def test_somebody_who_only_smells_it_is_not_a_line_of_sight(lang, text):
    incident, entry, talk = start()
    assert talk.hear(text, lang) == [("w_smells", {})] and talk.done
    assert entry.status == Status.SMELLS and incident.sights()[0].spread == 40 and incident.sights()[0].bearing == 225


@pytest.mark.parametrize("lang, text", [(k, t) for k, ts in NOTHING.items() for t in ts])
def test_nothing_needs_two_answers(lang, text):
    _, entry, talk = start()
    assert talk.hear(text, lang) == [("w_smell", {})]
    assert entry.status == Status.CALLING  # one no is not enough
    assert talk.hear(text, lang) == [("w_clear", {})] and entry.status == Status.CLEAR


@pytest.mark.parametrize("lang", ["en", "id"])
@pytest.mark.parametrize("text", MACHINES)
def test_a_voicemail_says_nothing_about_smoke(lang, text):
    for who in ("home", "crew"):
        _, entry, talk = start(who)
        assert talk.hear(text, lang) == [] and talk.done and entry.status == Status.SILENT


@pytest.mark.parametrize("lang, text, want", [
    ("en", "behind the mosque", ("place", "mosque")), ("en", "near the old tree I think", ("place", "tree")), ("en", "to the south east", ("compass", 135)), ("en", "north-west", ("compass", 315)),
    ("en", "behind my house", ("house", 180)), ("en", "on the left", ("house", 270)), ("en", "I don't know", None),
    ("id", "di belakang masjid", ("place", "mosque")), ("id", "dekat pohon besar", ("place", "tree")), ("id", "ke barat daya", ("compass", 225)), ("id", "tenggara", ("compass", 135)), ("id", "sebelah kanan rumah", ("house", 90)),
])
def test_a_direction_is_understood_as_people_say_it(lang, text, want):
    assert WORDS[lang].way(text, SMALL.places) == (want and Way(*want))


def test_a_place_that_only_this_village_knows():
    assert WORDS["en"].way("over by canal three", {"canal three": (0, 0)}) == Way("place", "canal three")
    assert WORDS["en"].way("the water tower", SMALL.places) is None  # there is none here


def test_as_seen_from_the_front_door():
    home = SMALL.homes[0]  # looks east
    assert Way("house", 0).bearing(home, {}) == 90 and Way("house", 270).bearing(home, {}) == 0 and Way("house", 180).bearing(home, {}) == 270


def test_the_keys_are_enough_and_work_like_a_compass():
    for digit, degrees in {"2": 0, "6": 90, "8": 180, "4": 270, "1": 315, "3": 45, "9": 135, "7": 225}.items():
        _, entry, talk = start()
        talk.key("1"), talk.key(digit)
        assert entry.way.bearing(entry.who, {}) == degrees
        assert talk.key("2") == [("w_thanks", {})] and entry.status == Status.SEES and not entry.close


def test_somebody_close_to_the_fire_is_told_to_leave():
    for keys in ("15", "161"):
        incident, entry, talk = start()
        news = []
        incident.listeners.append(lambda what, values: news.append((what, values)))
        last = [talk.key(k) for k in keys][-1]
        assert last == [("w_leave", {})] and entry.close and ("close", {"n": 1}) in news


def test_every_answer_counts_even_if_the_call_drops_right_after():
    _, entry, talk = start()
    talk.hear("there is smoke", "en")
    talk.silent()
    assert entry.status == Status.SEES


def test_an_unclear_person_is_called_again():
    _, entry, talk = start()
    for _ in range(3):
        last = talk.hear("purple elephant", "en")
    assert last == [("confused", {})] and entry.status == Status.SILENT


def test_silence_and_models_never_end_an_alarm():
    incident, entry, _ = start()
    incident.saw(1, Status.CLEAR, by="model")
    assert entry.status == Status.CALLING
    incident.saw(1, Status.SEES, Way("compass", 90), by="model")
    incident.saw(1, Status.SILENT)
    incident.saw(1, Status.SMELLS)
    assert entry.status == Status.SEES
    for n in (1, 2, 3):
        incident.saw(n, Status.CLEAR)
    assert not incident.stopped and incident.fire is None


# ---- where the lines cross -------------------------------------------------------------------------------

def test_one_line_is_a_direction_and_two_are_a_place():
    incident = Incident(SMALL, None)
    incident.saw(1, Status.SEES, Way("compass", 45))
    assert not incident.fix.sure
    incident.saw(2, Status.SEES, Way("compass", 315))
    assert incident.fix.sure and math.hypot(incident.fix.x - 200, incident.fix.y - 200) < 45
    assert incident.fix.hectares < incident.widest / 2


def test_two_homes_that_look_the_same_way_do_not_make_a_place():
    search = Search((0, 0, 400, 400))
    assert not search.fix([Sight(0, 0, 45), Sight(20, 0, 45)]).sure
    assert not search.fix([Sight(0, 0, 45), Sight(400, 400, 225)]).sure  # they look at each other
    assert not search.fix([Sight(0, 0, 45, 40), Sight(400, 0, 315, 40)]).sure  # smelling is not seeing


def test_one_wrong_witness_does_not_hide_the_fire():
    homes = [(0, 0), (400, 0), (0, 400), (400, 400), (200, 0)]
    right = [Sight(x, y, bearing(x, y, 250, 220)) for x, y in homes]
    wrong = replace(right[2], bearing=(right[2].bearing + 180) % 360)
    f = Search((0, 0, 400, 400)).fix([*right[:2], wrong, *right[3:]])
    assert math.hypot(f.x - 250, f.y - 220) < 60


def test_more_calls_make_the_search_area_smaller():
    """Two hundred made-up fires, seen by people who point up to 25 degrees wrong."""
    dice, v = random.Random(7), village()
    miss = {2: [], 4: [], 8: []}
    for _ in range(200):
        fire = dice.uniform(-150, 150), dice.uniform(30, 330)
        homes = dice.sample(v.homes, 8)
        sights = [Sight(h.x, h.y, (bearing(h.x, h.y, *fire) + dice.uniform(-25, 25)) % 360) for h in homes]
        for n in miss:
            f = Search(v.box).fix(sights[:n])
            miss[n].append(math.hypot(f.x - fire[0], f.y - fire[1]))
    middle = {n: sorted(m)[100] for n, m in miss.items()}
    assert middle[8] < middle[4] < middle[2] and middle[8] < 50, middle  # in a field five hundred meters wide


def test_the_search_area_really_holds_the_fire():
    """It is spoken and drawn, so it must not promise too much: at least 8 of 10 fires lie inside."""
    _, inside, area = benchmark.run(6, liar=False)
    assert inside >= 0.8 and area < 4


def test_the_next_call_goes_to_a_new_point_of_view():
    v = village()
    first = Search(v.box, v.nodes[2])
    assert first.best_next(v.homes, []).n in (5, 6, 7, 8)  # close to the sensor
    seen = v.homes[1]  # looks east from the west side
    nxt = first.best_next([h for h in v.homes if h.n != seen.n], [Sight(seen.x, seen.y, 100)])
    assert nxt.n in (4, 5, 6)  # from the north, across that line


async def test_the_training_fire_is_found():
    incident = Incident(village(), neighbours(), LAND["alarm"], speed=400)
    run = asyncio.create_task(incident.run())
    while any(e.status in (Status.WAITING, Status.CALLING, Status.SILENT) for e in incident.homes.values() if e.who.n != 4) or not incident.enough:
        await asyncio.sleep(0.01)
    fire = [c * METERS for c in LAND["fire"]]
    assert math.hypot(incident.fix.x - fire[0], incident.fix.y - fire[1]) < 25 and incident.fix.hectares < incident.widest / 8
    incident.close()
    run.cancel()


# ---- the crew --------------------------------------------------------------------------------------------

def test_a_helper_says_when_and_with_what():
    incident, entry, talk = start("crew")
    assert talk.hear("yes", "en") == [("v_minutes", {})] and entry.status == Status.COMING
    assert talk.hear("about twenty minutes", "en") == [("v_pump", {})]
    assert talk.hear("yes", "en") == [("v_thanks", {})]
    assert (entry.minutes, entry.pump) == (20, True) and incident.minutes_left(entry) == 20
    _, entry, talk = start("crew")
    assert talk.hear("ya, setengah jam lagi", "id") == [("v_pump", {})] and entry.minutes == 30
    _, entry, talk = start("crew")
    assert talk.hear("no, I'm at work", "en") == [("v_cannot", {})] and entry.status == Status.CANNOT


def test_a_helper_can_use_the_keys():
    _, entry, talk = start("crew")
    talk.key("1"), talk.key("2"), talk.key("2")
    assert (entry.status, entry.minutes, entry.pump) == (Status.COMING, 20, False)


async def crew(answers, village=SMALL, **settings):
    """Run an incident whose helpers answer at once. Returns whom we rang."""
    rung = []

    async def ring(incident, who, purpose, attempt):
        if purpose == "crew":
            rung.append(who.name)
            await asyncio.sleep(0.002)
            incident.answered(who.name, *answers[who.name])
        elif purpose == "resident":
            incident.saw(who.n, *answers.get(who.n, (Status.CLEAR,)))
    incident = Incident(village, ring, 2, speed=2000, **settings)
    run = asyncio.create_task(incident.run())
    await asyncio.sleep(0.08)
    incident.close()
    run.cancel()
    return rung, incident


YES = (Status.COMING, 10, True)


async def test_nobody_is_sent_out_before_somebody_sees_smoke():
    rung, _ = await crew({"Joko": YES, "Sari": YES, "Budi": YES, 1: (Status.SMELLS,)})
    assert rung == []
    rung, _ = await crew({"Joko": YES, "Sari": YES, "Budi": YES, 1: (Status.SEES, Way("compass", 45))})
    assert rung == ["Joko", "Sari"]


async def test_a_confirmed_alarm_calls_the_crew_at_once_but_only_as_many_as_needed():
    rung, incident = await crew({"Joko": YES, "Sari": (Status.COMING, 12, False), "Budi": YES}, confirmed=True)
    assert rung == ["Joko", "Sari"] and incident.enough


async def test_whoever_cannot_come_is_replaced():
    rung, incident = await crew({"Joko": (Status.CANNOT,), "Sari": (Status.COMING, 12, True), "Budi": YES}, confirmed=True)
    assert rung == ["Joko", "Sari", "Budi"] and incident.enough


async def test_a_pump_is_looked_for_even_when_there_are_enough_people():
    v = replace(SMALL, crew=[Helper("A", 1), Helper("B", 2), Helper("C", 3), Helper("D", 30, True)])
    rung, incident = await crew({"A": (Status.COMING, 1, False), "B": (Status.COMING, 2, False), "C": YES, "D": YES}, v, confirmed=True)
    assert "D" in rung and "C" not in rung and incident.enough


def test_somebody_who_has_not_been_asked_about_the_pump_counts_as_hoped():
    incident = Incident(replace(SMALL, people=1), None)
    order = list(incident.crew.values())
    assert incident._next_helper(order).who.name == "Joko"
    incident.answered("Joko", Status.COMING, 5)
    assert incident._next_helper(order) is None  # he has one on the list, so nobody else is woken up
    incident.answered("Joko", Status.COMING, pump=False)
    assert incident._next_helper(order) is None and not incident.enough  # nobody else on the list has a pump


async def test_a_failing_call_does_not_stop_the_others():
    async def ring(incident, who, purpose, attempt):
        if purpose == "resident" and who.n == 2:
            raise RuntimeError("line down")
        if purpose == "resident":
            incident.saw(who.n, Status.CLEAR)
    incident = Incident(SMALL, ring, speed=5000)
    run = asyncio.create_task(incident.run())
    await asyncio.sleep(0.1)
    assert [e.status for e in incident.homes.values()] == [Status.CLEAR, Status.SILENT, Status.CLEAR] and incident.homes[2].tries == 3
    incident.close()
    run.cancel()


# ---- a whole training call --------------------------------------------------------------------------------

async def test_a_judge_plays_both_sides():
    async with Phone(resident=True) as p:
        assert p.call.snapshot()["role"] == "resident"
        await p.say("Yes, I see smoke")
        await p.say("behind the old tree")
        await p.say("no")
        assert "Which way is it?" in p.spoken and "Please do not go there yourself." in p.spoken
        assert "Now you lead the crew" in p.spoken and p.call.snapshot()["role"] == "leader"
        await p.until(lambda: len(p.call.incident.witnesses()) == 6 and p.call.incident.enough, 6)
        await p.until(lambda: not p.call._fresh)
        p.sent.clear()
        await p.say("Where is the fire?")
        assert re.fullmatch(r"My estimate is about (sixty|seventy|eighty) meters south of the old tree\. Six homes see smoke, and the area is down to \w+( point \w+)? hectares\.", p.spoken), p.spoken
        p.sent.clear()
        await p.say("Who is coming?")
        assert p.spoken == "Four people are coming, with one pump. The first, Joko, should be there in eight minutes."
        await p.say("Which way is the wind?")
        assert p.spoken.endswith("The wind comes from the south west.")


async def test_the_leader_hears_when_the_lines_cross():
    async with Phone() as p:
        await p.until(lambda: "My estimate is" in p.spoken and "are coming" in p.spoken, 6)


async def test_a_message_reaches_everyone_on_the_way():
    async with Phone() as p:
        await p.say("tell the crew to bring masks")
        assert "Nobody is on the way yet." in p.spoken
        await p.until(lambda: p.call.incident.enough, 6)
        await p.say("Tell the crew to bring masks and water.")
        await p.until(lambda: "heard your message" in p.spoken)
        assert "Four people on the way heard your message." in p.spoken and p.call.incident.messages == ["Bring masks and water."]


async def test_only_a_second_yes_of_the_leader_ends_an_alarm():
    async with Phone() as p:
        await p.until(lambda: p.call.incident.enough, 6)
        await p.say("it's a false alarm")
        assert "Shall I send everyone home?" in p.spoken and not p.call.incident.stopped
        await p.say("yes, wait, I see smoke")
        assert "The alarm stays on." in p.spoken and not p.call.incident.stopped
        await p.say("false alarm")
        await p.say("yes")
        assert p.call.incident.stopped and p.call.incident.fire is False
        await p.until(lambda: all(e.told for e in p.call.incident.coming()))


async def test_more_people_when_the_leader_asks():
    async with Phone() as p:
        await p.until(lambda: p.call.incident.enough, 6)
        await p.say("we need more people")
        await p.until(lambda: len(p.call.incident.coming()) == 5)
        await p.say("call more people")
        assert "Nobody is left on my list." in p.spoken


async def test_the_drone_still_flies_for_the_leader():
    async with Phone() as p:
        await p.say("check the ground ahead, two meters")
        await p.quiet()
        assert p.flown == ["takeoff", "forward 100", "forward 100"]


async def test_a_resident_cannot_fly_the_drone():
    async with Phone(resident=True) as p:
        await p.say("take off and go forward two meters")
        await p.press("5")
        await p.quiet()
        assert p.call.drone.received == []


@pytest.mark.parametrize("claim", ["The fire is near the mosque.", "It burns fifty meters north of you.", "Everyone is on the way.", "There is no fire.", "The ground is safe.", "Apinya di dekat jembatan."])
async def test_the_model_never_says_where_the_fire_is_or_who_comes(claim):
    async with Phone(FakeBrain([("actions", []), ("say", claim + " "), ("say", "Good luck.")])) as p:
        await p.say("tell me a story about peat")
        await p.quiet()
        assert claim.split()[-1] not in p.spoken and "seen smoke yet" in p.spoken


async def test_the_model_may_report_smoke_but_not_its_absence():
    async with Phone(FakeBrain(sees=True), resident=True) as p:
        await p.say("the sky over there looks awful")
        await p.quiet()
        assert "Which way is it?" in p.spoken and p.call.incident.homes[4].status == Status.SEES
    async with Phone(FakeBrain(sees=False), resident=True) as p:
        await p.say("the sky over there looks awful")
        await p.quiet()
        assert "Press one if you see smoke" in p.spoken and p.call.incident.homes[4].status != Status.CLEAR


# ---- a judge must never get stuck -------------------------------------------------------------------------

async def test_a_silent_judge_is_helped_and_the_demo_goes_on():
    async with Phone(resident=True, nudge=0.15) as p:
        await p.until(lambda: p.spoken.count("Are you there?") == 2)
        await p.until(lambda: "Now you lead the crew" in p.spoken)
        await p.until(lambda: p.spoken.count("Or send the drone") == 2)
        await p.say("where is the fire?")
        assert "smoke" in p.spoken


async def test_nobody_is_asked_while_halo_is_still_talking():
    async with Phone(resident=True, nudge=0.1, word_seconds=0.05) as p:
        assert p.call.quiet() < -1  # several sentences are still being spoken
        await p.say("yes")
        assert -1 < p.call.quiet() < 0  # the answer cut them off; now only the next question is spoken
        assert "Are you there?" not in p.spoken


async def test_the_code_is_repeated_until_somebody_watches():
    async with Phone(resident=True) as p:
        await p.say("what is my code again?")
        assert p.call.lines.digits(p.call.code) in p.spoken and "Can you see smoke from your home?" in p.spoken
        p.sent.clear()
        await p.press("182")
        assert "open the website and type " + p.call.lines.digits(p.call.code) in p.spoken
    async with Phone(resident=True) as p:
        p.call.watchers = 1
        await p.press("182")
        assert "open the website" not in p.spoken


async def test_eight_means_south_only_while_a_direction_is_asked():
    async with Phone(resident=True) as p:
        await p.press("8")
        assert p.call.lang == "id"
        await p.press("18")
        assert p.call.lang == "id" and p.call.incident.homes[4].way == Way("compass", 180)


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
            live(ws, lambda m, said: "Can you see smoke from your home?" in said and "code" not in said)
            ws.send_json({"type": "say", "text": "yes, behind the old tree"})
            ws.send_json({"type": "key", "digit": "2"})
            live(ws, lambda m, said: "Now you lead the crew" in said)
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
    for digit in "1825":
        await call.receive({"type": "dtmf", "digit": digit})
    for _ in range(100):
        if "Training description." in " ".join(e["text"] for e in call.events):
            break
        await asyncio.sleep(0.02)
    else:
        raise AssertionError(call.events)
    assert not brain.pictures
    await call.finish()


# ---- a real alarm ----------------------------------------------------------------------------------------

LEADER = "+15553334444"
ALARM = {"Authorization": "Bearer " + "a" * 32}
SIGN = RequestValidator(FAST.twilio_auth_token).compute_signature
LIST = {"homes": [{"n": 1, "x": 0, "y": 0, "faces": 90, "phones": ["+15550000010"]}, {"n": 2, "x": 400, "y": 0, "phones": ["+15550000020", "+15550000021"]}],
        "crew": [{"name": "Joko", "away": 8, "pump": True, "phones": ["+15550000030"]}, {"name": "Sari", "away": 12, "phones": ["+15550000040"]}],
        "places": [{"id": "mosque", "x": 200, "y": 190}], "nodes": [{"id": 5, "x": 200, "y": 150}], "need": {"people": 1, "pumps": 1}}


class Twilio:
    """Pretends to be Twilio's REST API and remembers whom it was told to ring."""

    def __init__(self):
        self.calls = []

    def __call__(self, request):
        assert request.url.path == "/2010-04-01/Accounts/AC1/Calls.json" and request.headers["Authorization"].startswith("Basic ")
        self.calls.append(dict(httpx.QueryParams(request.content.decode())))
        return httpx.Response(201, json={"sid": "CA"})

    @property
    def rung(self):
        return [c["To"] for c in self.calls]


@pytest.fixture
def real(tmp_path):
    (tmp_path / "village.json").write_text(json.dumps(LIST))
    cfg = replace(FAST, account_sid="AC1", api_key_sid="SK1", api_key_secret="s", twilio_number="+15550123456", alarm_token="a" * 32, village_file=str(tmp_path / "village.json"),
                  leaders=frozenset({LEADER}), calls_per_second=50, language="en")
    with TestClient(create_app(cfg)) as site:
        twilio = Twilio()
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
    return site.post(url.removeprefix("https://halo.test"), data=form, headers={"X-Twilio-Signature": SIGN(url, form)})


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


@contextmanager
def dial(site, caller, sid):
    """Somebody calls us."""
    ring = {"CallSid": sid, "From": caller}
    r = site.post("/voice", data=ring, headers={"X-Twilio-Signature": SIGN("https://halo.test/voice", ring)})
    with site.websocket_connect("/relay", headers={"X-Twilio-Signature": SIGN("wss://halo.test/relay", {})}) as ws:
        ws.send_json({"type": "setup", "callSid": sid, "customParameters": {"ticket": re.search(r'name="ticket" value="([^"]+)"', r.text)[1]}})
        yield ws


def call_to(site, phone):
    wait(lambda: phone in site.twilio.rung)
    return [c for c in site.twilio.calls if c["To"] == phone][-1]  # the newest call to this phone; others may be rung meanwhile


def test_an_alarm_finds_the_fire_and_a_crew_without_a_single_model(real):
    assert real.post("/alarm", json={"node": 5}, headers=ALARM).json() == {"calling": True}
    wait(lambda: len(real.twilio.calls) == 2)
    assert set(real.twilio.rung) == {"+15550000010", "+15550000020"}  # only the homes: nobody has seen smoke yet
    with Answered(real, call_to(real, "+15550000010"), "CA1") as home:
        assert "Can you see smoke" in home.hear()
        home.say("yes")
        assert "Which way" in home.hear()
        home.say("to the north east")
        assert "close to your house" in home.hear()
        home.say("no")
        assert "do not go there" in home.hear()
    with Answered(real, call_to(real, "+15550000020"), "CA2") as home:
        home.hear()
        home.say("yes, behind the mosque")
        assert "close to your house" in home.hear()
        home.say("no")
        home.hear()
    with Answered(real, call_to(real, "+15550000030"), "CA3") as joko:
        assert "burning near the mosque" in joko.hear()
        joko.say("yes, in fifteen minutes")
        assert "pump" in joko.hear()
        joko.say("yes")
        assert "fire post" in joko.hear()
    assert "+15550000040" not in real.twilio.rung  # one person with a pump is enough here
    with dial(real, LEADER, "CAL") as leader:
        assert "for crew leaders" in leader.receive_json()["token"]
        leader.send_json({"type": "prompt", "voicePrompt": "where is the fire?", "last": True})
        assert re.match(r"My estimate is (right by|about (ten|twenty|thirty|forty) meters \w+ of) the mosque\. Two homes see smoke", leader.receive_json()["token"])
        leader.send_json({"type": "prompt", "voicePrompt": "take off", "last": True})
        assert "drone is not connected" in leader.receive_json()["token"]
        assert not real.hub.codes  # a real alarm is never on the website
        leader.send_json({"type": "prompt", "voicePrompt": "tell the crew to bring masks", "last": True})
        assert "calling them now" in leader.receive_json()["token"]
        wait(lambda: real.twilio.rung.count("+15550000030") == 2)
        with Answered(real, call_to(real, "+15550000030"), "CA4") as joko:
            assert "Bring masks" in joko.hear() and "Press one" in joko.hear()
            joko.say("okay")
            assert "Thank you" in joko.hear()
        assert "One person on the way heard your message." in leader.receive_json()["token"]


def test_a_mailbox_has_not_heard_a_message(real):
    real.post("/alarm", json={"confirmed": True}, headers=ALARM)
    with Answered(real, call_to(real, "+15550000030"), "CA3") as joko:
        joko.hear()
        joko.say("yes, in five minutes")
        joko.say("yes")
        wait(lambda: real.hub.live.enough)
    with dial(real, LEADER, "CAL") as leader:
        leader.send_json({"type": "prompt", "voicePrompt": "tell the crew to hurry", "last": True})
        wait(lambda: real.twilio.rung.count("+15550000030") == 2)
        with Answered(real, call_to(real, "+15550000030"), "CA5") as box:
            box.hear()
            box.say("Please leave a message after the tone.")
            assert real.hub.live.crew["Joko"].told == 0
        wait(lambda: real.twilio.rung.count("+15550000030") == 3)  # so it is tried once more


def test_only_the_alarm_token_can_make_calls_and_only_to_the_list(real):
    for headers in ({}, {"Authorization": "Bearer " + "b" * 32}, {"Authorization": "Bearer " + "d" * 32}):
        assert real.post("/alarm", json={"confirmed": True}, headers=headers).status_code == 403
    for body in ({"node": "+15559999999"}, {"node": 99}, []):
        assert real.post("/alarm", json=body, headers=ALARM).status_code in (400, 404)
    assert real.twilio.calls == []
    real.post("/alarm", json={"phone": "+15559999999"}, headers=ALARM)
    wait(lambda: len(real.twilio.calls) == 2)
    assert "+15559999999" not in real.twilio.rung


def test_a_second_alarm_does_not_call_everyone_again(real):
    for _ in range(5):
        real.post("/alarm", json={"node": 5}, headers=ALARM)
    wait(lambda: len(real.twilio.calls) == 2)
    assert set(real.twilio.rung) == {"+15550000010", "+15550000020"}
    real.post("/alarm", json={"node": 5, "confirmed": True}, headers=ALARM)  # now a second sensor agrees
    call_to(real, "+15550000030")
    assert real.post("/alarm/over", headers=ALARM).json() == {"calling": False} and real.hub.live is None


def test_a_resident_can_report_smoke_and_is_the_first_witness(real):
    with dial(real, "+15550000010", "CAR") as ws:
        assert "report smoke" in ws.receive_json()["token"]
        ws.send_json({"type": "dtmf", "digit": "1"})
        assert "Which way" in ws.receive_json()["token"]
        wait(lambda: "+15550000020" in real.twilio.rung)
        assert real.hub.live.homes[1].status == Status.SEES and "+15550000010" not in real.twilio.rung


@pytest.mark.parametrize("caller", ["+15559999999", "client:guest-1", "anonymous", "person:crew:Joko", ""])
def test_strangers_never_reach_the_real_list(real, caller):
    real.post("/alarm", json={"confirmed": True}, headers=ALARM)
    form = {"CallSid": "CAX", "From": caller}
    r = real.post("/voice", data=form, headers={"X-Twilio-Signature": SIGN("https://halo.test/voice", form)})
    if caller.startswith("person:"):
        assert r.status_code == 403
        return
    with dial(real, caller, "CAY") as ws:
        assert "training mode" in ws.receive_json()["token"]
        assert real.hub.calls["CAY"].incident is not real.hub.live


def test_a_typed_call_can_never_become_real(real):
    real.post("/alarm", json={"confirmed": True}, headers=ALARM)
    with real.websocket_connect("/type") as ws:
        live(ws, lambda m, said: "Can you see smoke" in said)
        for digit in "182*4826#":
            ws.send_json({"type": "key", "digit": digit})
        live(ws, lambda m, said: "can only use training mode" in said)
        assert all(not c.real and c.incident is not real.hub.live for c in real.hub.calls.values() if c.sid.startswith("web-"))


def test_a_call_key_works_once_and_only_with_a_signature(real):
    real.post("/alarm", json={"node": 5}, headers=ALARM)
    wait(lambda: real.twilio.calls)
    url = real.twilio.calls[0]["Url"]
    assert real.post(url.removeprefix("https://halo.test"), data={"CallSid": "CA1"}).status_code == 403
    assert signed(real, "https://halo.test/voice/person?key=guess", CallSid="CA1").status_code == 403
    signed(real, real.twilio.calls[0]["StatusCallback"], CallSid="CA1", CallStatus="busy")
    wait(lambda: signed(real, url, CallSid="CA1").status_code == 403)


def test_phone_numbers_are_never_printed(real, capsys):
    def refuse(request):
        return httpx.Response(400, json={"message": "+15550000070 is not allowed"})
    real.hub.dialer.http = httpx.AsyncClient(transport=httpx.MockTransport(refuse))
    real.post("/alarm", json={"confirmed": True}, headers=ALARM)
    wait(lambda: real.hub.live.homes[2].tries > 0)
    out = "".join(capsys.readouterr())
    assert "refused: HTTP 400" in out and "555" not in out and "5550000" not in repr(real.hub.village) + repr(real.hub.cfg)


@pytest.mark.parametrize("change", [
    {"homes": []}, {"homes": LIST["homes"][:1]}, {"homes": [LIST["homes"][0]] * 2}, {"homes": [{**LIST["homes"][0], "phones": ["0812"]}, LIST["homes"][1]]}, {"crew": [{"name": "A", "phones": []}]},
    {"crew": [LIST["crew"][0]] * 2}, {"places": []}, {"homes": "x"}, {"homes": [{**LIST["homes"][0], "x": 9e9}, LIST["homes"][1]]},
])
def test_a_broken_list_stops_the_server_at_the_start(tmp_path, change):
    (tmp_path / "v.json").write_text(json.dumps({**LIST, **change}))
    with pytest.raises(SystemExit) as error:
        load_village(str(tmp_path / "v.json"))
    assert "0812" not in str(error.value)


def test_the_example_list_is_valid():
    from pathlib import Path
    assert len(load_village(str(Path(__file__).parents[2] / "village.example.json")).homes) == 3


def test_without_a_list_no_real_call_is_possible():
    hub = Hub(FAST)
    assert hub.dialer is None and hub.start_live(2, True) is None
    with pytest.raises(SystemExit):
        load({"ALARM_TOKEN": "short"})


def test_every_word_for_a_direction_points_the_right_way():
    for name, lang in itertools.product(("north", "south_west", "east"), ("en",)):
        assert compass(WORDS[lang].way(name.replace("_", " "), {}).value) == name
