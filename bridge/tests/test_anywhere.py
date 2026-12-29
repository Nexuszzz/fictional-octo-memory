"""Training at any point on the map. The map in these tests is made up here; nothing goes out."""
import asyncio
import json
import math
from contextlib import suppress
from dataclasses import replace

import httpx
import pytest
from starlette.testclient import TestClient

from bridge import anywhere, lines_en, lines_id
from bridge.anywhere import FIRE, HALF, ID, TILES, ZOOM, Lands, NoLand, _mercator, _window, build, read_tile, tiles_for, where
from bridge.app import create_app
from bridge.config import Config
from bridge.hub import Hub
from bridge.incident import Incident, Status
from bridge.peat_words import PLACES, WORDS
from bridge.tests.helpers import FAST, FakeBrain
from bridge.tests.test_accounts import VILLAGE, joined, until
from bridge.training import METERS, neighbours, village

HERE = "@-3.2000,113.5000"
LOCAL = replace(FAST, public_url="")


# ---- a map of our own --------------------------------------------------------------------------------------------

def varint(n: int) -> bytes:
    out = b""
    while n > 127:
        out, n = out + bytes([n & 127 | 128]), n >> 7
    return out + bytes([n])


def part(field: int, value) -> bytes:
    return varint(field << 3) + varint(value) if isinstance(value, int) else varint(field << 3 | 2) + varint(len(value)) + value


def tile(name: str, at: tuple[int, int], things) -> bytes:
    """``things``: (layer, kind, tags, lines in meters around the point ``name``). Exactly what a map server sends."""
    (lat, lon), layers = where(name), {}
    mx, my = _mercator(lat, lon)
    scale, zig = anywhere.EARTH * math.cos(math.radians(lat)), lambda v: v << 1 if v >= 0 else (-v << 1) - 1
    for layer, kind, tags, lines in things:
        keys, values, features = layers.setdefault(layer, ([], [], []))
        numbers, x0, y0 = [], 0, 0
        for line in lines:
            points = [(round(((mx + x / scale) * 2 ** ZOOM - at[0]) * 4096), round(((my - y / scale) * 2 ** ZOOM - at[1]) * 4096)) for x, y in line]
            for i, (x, y) in enumerate(points):
                if i < 2:
                    numbers.append(1 | 1 << 3 if i == 0 else 2 | (len(points) - 1) << 3)
                numbers += [zig(x - x0), zig(y - y0)]
                x0, y0 = x, y
            if kind == 3:
                numbers.append(7 | 1 << 3)
        marks = []
        for k, v in tags.items():
            if k not in keys:
                keys.append(k)
            if v not in values:
                values.append(v)
            marks += [keys.index(k), values.index(v)]
        features.append(part(2, b"".join(map(varint, marks))) + part(3, kind) + part(4, b"".join(map(varint, numbers))))
    out = b""
    for layer, (keys, values, features) in layers.items():
        out += part(3, part(1, layer.encode()) + b"".join(part(2, f) for f in features) + b"".join(part(3, k.encode()) for k in keys) + b"".join(part(4, part(1, v.encode()) if isinstance(v, str) else part(5, v)) for v in values) + part(5, 4096))
    return out


def box(x: float, y: float, w: float, d: float) -> list[tuple[float, float]]:
    return [(x - w / 2, y + d / 2), (x + w / 2, y + d / 2), (x + w / 2, y - d / 2), (x - w / 2, y - d / 2)]  # clockwise, as outer rings are


HOUSES = [("building", 3, {"render_height": 5}, [box(math.sin(a) * r, math.cos(a) * r, 11, 8)]) for r in (300, 420) for a in [i * math.tau / 14 for i in range(14)]]
VILLAGE_MAP = [
    *HOUSES,
    ("transportation", 2, {"class": "minor"}, [[(-900, -200), (900, -190)]]), ("transportation", 2, {"class": "primary"}, [[(-1300, 520), (1300, 560)]]), ("transportation", 2, {"class": "minor", "brunnel": "bridge"}, [[(500, -200), (530, -200)]]),
    ("transportation", 2, {"class": "rail"}, [[(700, -1300), (700, 1300)]]), ("waterway", 2, {"class": "river"}, [[(520, -1300), (520, 1300)]]), ("water", 3, {"class": "lake"}, [box(-600, 500, 200, 100)]),
    ("landcover", 3, {"class": "farmland"}, [box(0, 0, 500, 500)]), ("poi", 1, {"class": "place_of_worship", "name": "Masjid Al-Falah"}, [[(-300, -330)]]), ("poi", 1, {"class": "school", "name": "SDN 1"}, [[(150, -420)]]),
    ("place", 1, {"class": "village", "name": "Desa Uji", "name:en": "Test  Village"}, [[(100, 100)]]),
]
EMPTY = [("transportation", 2, {"class": "track"}, [[(-900, -260), (900, -250)]])]
SEA = [("water", 3, {"class": "ocean"}, [box(0, 0, 6000, 6000)])]


def tiles(name: str, things) -> dict:
    return {at: tile(name, at, things) for at in tiles_for(*where(name))}


def server(things, name=HERE, failing=()):
    """Stands in for the map on the internet and remembers what it was asked."""
    asked = []

    async def download(url, params=None):
        asked.append((url, params))
        if any(f in url for f in failing):
            raise httpx.ConnectError("offline")
        if url == TILES:
            return json.dumps({"tiles": ["https://tiles.openfreemap.org/planet/1/{z}/{x}/{y}.pbf"]}).encode()
        if "photon" in url:
            return json.dumps({"features": [{"properties": {"name": "Bajarsari", "state": "Central Java", "country": "Indonesia"}, "geometry": {"coordinates": [110.123456, -7.5]}}, {"properties": {"name": "Bajarsari", "state": "Central Java", "country": "Indonesia"}, "geometry": {"coordinates": [110.12, -7.501]}}, {"properties": {}, "geometry": {"coordinates": [1, 1]}}]}).encode()
        z, x, y = url.removesuffix(".pbf").split("/")[-3:]
        return tile(name, (int(x), int(y)), things)
    download.asked = asked
    return download


@pytest.fixture
def web():
    app = create_app(LOCAL)
    app.state.hub.lands._download = download = server(VILLAGE_MAP)
    with TestClient(app) as s:
        s.asked = download.asked
        yield s


# ---- the land ----------------------------------------------------------------------------------------------------

@pytest.mark.parametrize("name, at", [(HERE, (-3.2, 113.5)), ("@48.0500,11.9000", (48.05, 11.9)), ("@80.0000,10.0000", None), ("@10.0000,200.0000", None), ("@1.2,3.4", None), ("@../../etc", None), ("kalampangan", None), ("", None), (None, None), (HERE + "\n", None)])
def test_a_land_is_named_after_its_point_and_nothing_else(name, at):
    assert where(name) == at


def test_a_vector_tile_is_read_as_it_was_written():
    at = tiles_for(*where(HERE))[0]
    layers = read_tile(tile(HERE, at, VILLAGE_MAP))
    assert len(layers["building"]) == len(HOUSES) and layers["building"][0][:2] == (3, {"render_height": 5}) and len(layers["building"][0][2][0]) == 4
    assert {f[1]["class"] for f in layers["transportation"]} == {"minor", "primary", "rail"}


@pytest.fixture(scope="module")
def made():
    return build(HERE, tiles(HERE, VILLAGE_MAP))


def test_the_homes_are_real_houses_on_all_sides_of_the_fire(made):
    land, site = made.land, made.site
    fire, at = [c * METERS for c in land["fire"]], [(h["x"] * METERS, h["y"] * METERS) for h in land["homes"]]
    assert land["name"] == "Test Village" and land["mapped"] == 9 == len(at) and len(site["buildings"]) == len(HOUSES)
    assert all(min(math.dist(h, b[:2]) for b in site["buildings"]) < 1 for h in at)
    turns = sorted(math.atan2(x - fire[0], y - fire[1]) for x, y in at)
    assert max((b - a) % math.tau for a, b in zip(turns, [*turns[1:], turns[0]], strict=True)) < math.pi * 0.75
    assert min(math.dist(a, b) for i, a in enumerate(at) for b in at[:i]) > 60 and 1 <= land["you"] <= 9
    assert all(math.dist(b[:2], fire) > 13 for b in site["buildings"])


def test_everything_that_is_drawn_lies_on_the_land(made):
    site = made.site
    lines = [*(line for _, line in site["roads"] + site["canals"] + site["fields"]), site["rail"], *(r for rings in site["lakes"] for r in rings)]
    assert all(abs(c) <= HALF + 0.1 for line in lines for p in line for c in p)
    lat, lon = where(HERE)
    assert math.hypot((site["center"][1] - lat) * 111_195, (site["center"][0] - lon) * 111_195) < 520


def test_what_one_can_name_is_understood_in_both_languages(made):
    v = village(made.land)
    assert {"post", "river", "mosque", "school"} <= v.places.keys() and len(v.places) <= 7
    for t, words in ((lines_en, WORDS["en"]), (lines_id, WORDS["id"])):
        assert all(thing["id"] in t.THINGS for thing in made.land["things"])
        assert "{you}" in t.TEXT[made.land["first"]] and "{way}" in t.TEXT[made.land["first"]]
        assert t.PLACES.keys() == PLACES[words.name].keys()
        for p in t.PLACES:
            assert words.way(f"asap smoke {t.place(p)}", [p]).value == p


@pytest.mark.parametrize("things, mapped", [(VILLAGE_MAP, 9), (EMPTY, 0), ([], 0), (HOUSES[:3], 3)], ids=["village", "a track", "nothing", "three houses"])
async def test_the_calls_lead_to_the_fire_even_where_the_map_is_empty(things, mapped):
    land = build(HERE, tiles(HERE, things)).land
    assert land["mapped"] == mapped and len(land["homes"]) == 9
    i = Incident(village(land), neighbours(land=land), land["alarm"], speed=400)
    task = asyncio.create_task(i.run())
    for _ in range(500):
        await asyncio.sleep(0.01)
        if all(e.status not in (Status.WAITING, Status.CALLING, Status.SILENT) for e in i.homes.values()) and i.enough:
            break
    i.close()
    task.cancel()
    f, fire = i.fix, [c * METERS for c in land["fire"]]
    assert f.sure and f.hectares < i.public()["widest"] / 4
    assert math.hypot(f.x - fire[0], f.y - fire[1]) < f.radius


def test_a_window_is_high_enough_to_see_the_smoke_over_the_roofs():
    at = (FIRE[0], FIRE[1] - 250)
    assert _window(at, [(*at, 9, 7, 0, 3.4)]) == 6.4  # an ordinary house with nothing in the way
    assert _window(at, [(*at, 20, 12, 0, 15)]) > 17  # above one's own roof
    assert _window(at, [(at[0], at[1] + 60, 40, 12, 0, 15)]) > 15  # a block across the street
    assert _window(at, [(at[0] + 90, at[1] + 60, 40, 12, 0, 15), (FIRE[0], FIRE[1] + 60, 40, 12, 0, 40)]) == 6.4  # beside the view, and behind the fire


def test_the_sea_does_not_burn():
    with pytest.raises(NoLand, match="water"):
        build(HERE, tiles(HERE, SEA))


def test_the_same_point_always_gives_the_same_land(made):
    assert build(HERE, tiles(HERE, VILLAGE_MAP)) == made


# ---- the server --------------------------------------------------------------------------------------------------

def test_the_website_gets_the_land_but_not_what_people_are_going_to_say(web):
    answer = web.get(f"/api/land/{HERE}")
    assert answer.status_code == 200 and answer.json()["land"]["id"] == HERE == answer.json()["site"]["name"] and "script" not in answer.json()["land"]
    before = len(web.asked)
    web.get(f"/api/land/{HERE}")
    assert len(web.asked) == before  # made once


def test_only_coordinates_leave_the_server(web):
    web.get(f"/api/land/{HERE}")
    assert all(url.startswith("https://tiles.openfreemap.org/") and params is None for url, params in web.asked)


@pytest.mark.parametrize("name", ["@1,2", "@99.0000,10.0000", "kalampangan", "@..%2F..%2Fetc", "@10.0000,10.0000x"])
def test_nothing_else_is_a_land(web, name):
    assert web.get(f"/api/land/{name}").status_code in (400, 404) and not web.asked


def test_a_map_that_does_not_answer_is_not_an_error_of_the_server():
    app = create_app(LOCAL)
    app.state.hub.lands._download = server([], failing=("openfreemap", "photon"))
    with TestClient(app) as s:
        assert (s.get(f"/api/land/{HERE}").status_code, s.get(f"/api/land/{HERE}").json()) == (502, {"error": "map"})
        assert s.get("/api/find?q=bajarsari").json() == {"error": "map"}


def test_a_broken_tile_is_not_an_error_of_the_server():
    app, good = create_app(LOCAL), server([])

    async def broken(url, params=None):
        return await good(url, params) if url == TILES else b"\x1a\xff\x01broken"
    app.state.hub.lands._download = broken
    with TestClient(app) as s:
        assert s.get(f"/api/land/{HERE}").json() == {"error": "map"}


def test_water_says_so(web):
    web.app.state.hub.lands._download = server(SEA)
    assert web.get(f"/api/land/{HERE}").status_code == 422


def test_places_are_found_by_name(web):
    assert web.get("/api/find?q=bajarsari").json() == [{"name": "Bajarsari", "region": "Central Java, Indonesia", "at": [-7.5, 110.1235]}]
    assert web.get("/api/find?q=b").status_code == 400
    assert web.get("/api/find?q=bajarsari", headers={"Origin": "https://evil.example"}).status_code == 400


def test_one_visitor_cannot_keep_the_map_busy(web):
    web.app.state.hub.lands._download = server([], failing=("openfreemap",))
    answers = [web.get(f"/api/land/@1.0000,{i}.0000").status_code for i in range(10, 52)]
    assert answers == [502] * 40 + [429] * 2


async def test_only_the_last_lands_are_kept(monkeypatch):
    monkeypatch.setattr(anywhere, "KEEP", 2)
    lands = Lands(server([]))
    for i in range(3):
        await lands.get(f"@1.0000,{i}.0000")
    assert lands.known("@1.0000,0.0000") is None and lands.known("@1.0000,2.0000")


async def test_two_visitors_at_the_same_place_make_it_once():
    download = server(VILLAGE_MAP)
    lands = Lands(download)
    a, b = await asyncio.gather(lands.get(HERE), lands.get(HERE))
    assert a is b and len(download.asked) == 1 + len(tiles_for(*where(HERE)))


# ---- practising there --------------------------------------------------------------------------------------------

async def test_the_call_speaks_of_this_place():
    hub = Hub(Config(sim_speed=200), FakeBrain())
    hub.lands._download = server(VILLAGE_MAP)
    land = (await hub.lands.get(HERE)).land
    call = hub.open_typed(HERE)

    async def nobody(_):
        pass

    await call.attach(nobody)
    said = " ".join(e["text"] for e in call.events)
    assert call.snapshot()["site"] == HERE and call.snapshot()["you"] == land["you"]
    assert "sensor in the field" in said and "there is smoke in the" in said and "{" not in said
    assert "one one three" not in call.text("a_danger") + call.text("w_leave")  # that is the number in Indonesia
    await call.finish()


def test_the_desk_and_the_drone_go_there_too(web):
    with web.websocket_connect("/desk") as ws:
        ws.send_json({"mode": "training", "site": HERE})
        place = ws.receive_json()
        assert (place["site"], place["name"], place["own"]) == (HERE, "Test Village", False) and len(place["homes"]) == 9
    with web.websocket_connect(f"/fly?site={HERE}") as ws:
        assert HERE in json.dumps(until(ws, lambda m: "airborne" in json.dumps(m)))


def test_ones_own_village_can_stand_there_and_needs_the_map_only_once(web):
    joined(web)
    drawn = web.post("/api/account/village", json={**VILLAGE, "land": HERE}).json()["village"]
    assert drawn["land"] == HERE and "ground" not in drawn
    lands = web.app.state.hub.lands
    lands._made.clear()  # as after a restart
    lands._download = server([], failing=("openfreemap",))
    assert web.post("/api/account/village", json={**VILLAGE, "land": HERE, "name": "Desa Baru"}).json()["village"]["name"] == "Desa Baru"
    ws = web.websocket_connect("/desk").__enter__()
    try:
        ws.send_json({"mode": "own"})
        place = ws.receive_json()
        assert (place["site"], place["name"], place["own"]) == (HERE, "Desa Baru", True) and "river" in {p["id"] for p in place["places"]}
        ws.send_json({"do": "alarm", "node": 1})
        assert until(ws, lambda m: m["type"] == "desk" and m["alarm"] and m["alarm"]["fix"]["sure"])
    finally:
        ws.close()
        with suppress(BaseException):
            ws.__exit__(None, None, None)
    assert web.post("/api/account/village", json={**VILLAGE, "land": "@5.0000,5.0000"}).json() == {"error": "land"}


def test_every_name_the_website_may_use_is_short_enough_for_twilio():
    assert len("@-75.0000,-180.0000") <= 32 and ID.fullmatch("@-75.0000,-180.0000")
