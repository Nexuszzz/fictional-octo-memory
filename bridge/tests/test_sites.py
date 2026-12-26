"""The real places one can train at. Their maps are real; everybody in them is made up."""
import asyncio
import math

import pytest

from bridge import land, lines_en, lines_id
from bridge.config import Config
from bridge.hub import Hub
from bridge.incident import Incident, Status
from bridge.peat_words import WORDS
from bridge.training import METERS, neighbours, village

from .helpers import FakeBrain

SITES = pytest.mark.parametrize("site", land.SITES.values(), ids=list(land.SITES))


@SITES
def test_every_place_has_a_name_and_is_understood_in_both_languages(site):
    v = village(site)
    for t, words in ((lines_en, WORDS["en"]), (lines_id, WORDS["id"])):
        for p in v.places:
            assert p in t.PLACES, p
            assert words.way(f"asap smoke {t.place(p)}", v.places).value == p
        assert all(thing["id"] in t.THINGS for thing in site["things"])
        assert "{you}" in t.TEXT[site["first"]]


@SITES
async def test_the_calls_lead_to_the_fire(site):
    i = Incident(village(site), neighbours(land=site), site["alarm"], speed=400)
    task = asyncio.create_task(i.run())
    for _ in range(400):
        await asyncio.sleep(0.01)
        if all(e.status not in (Status.WAITING, Status.CALLING, Status.SILENT) for e in i.homes.values()) and i.enough:
            break
    i.close()
    task.cancel()
    f, fire = i.fix, [c * METERS for c in site["fire"]]
    assert f.sure and f.hectares < i.public()["widest"] / 4
    assert math.hypot(f.x - fire[0], f.y - fire[1]) < f.radius


@SITES
async def test_a_training_takes_place_where_the_website_asks(site):
    hub = Hub(Config(sim_speed=200), FakeBrain())
    call = hub.open_typed(site["id"])

    async def nobody(_):
        pass

    await call.attach(nobody)
    assert call.snapshot()["site"] == site["id"] and call.incident.village.places.keys() == village(site).places.keys()
    assert ("sugarcane" if site["grows"] == "cane" else "peat") in " ".join(e["text"] for e in call.events)
    await call.finish()


async def test_an_unknown_place_is_the_usual_one():
    hub = Hub(Config(training_site="jambangan"), FakeBrain())
    call = hub.open_typed("../../etc")
    assert call.snapshot()["site"] == "jambangan"
    await call.finish()


@SITES
def test_the_fire_is_within_reach_of_the_drone_and_the_homes_stand_apart(site):
    assert math.hypot(*site["fire"]) < site["radius"]
    at = [(h["x"], h["y"]) for h in site["homes"]]
    assert len(at) == 9 and min(math.dist(a, b) for i, a in enumerate(at) for b in at[:i]) * METERS > 25
