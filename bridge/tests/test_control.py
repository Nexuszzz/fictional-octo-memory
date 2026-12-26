"""The control room: the sticks obey the limits, the camera reaches the viewers, and nobody but the operator flies a real drone."""
import math
from dataclasses import replace

import pytest
from starlette.testclient import TestClient
from starlette.websockets import WebSocketDisconnect

from bridge.app import create_app
from bridge.cockpit import HOVER, Pilot
from bridge.rooms import KEEP, Room, Rooms
from bridge.tests.helpers import FAST

TOKEN = {"Authorization": "Bearer " + FAST.drone_token}
JPEG = b"\xff\xd8\xff" + b"picture" * 20


class Clock:
    def __init__(self):
        self.t = 100.0

    def __call__(self):
        return self.t


def flying():
    clock = Clock()
    p = Pilot(clock)
    p.do("takeoff")
    run(p, clock, 4)
    assert p.phase == "flying" and abs(p.height - HOVER) < 8
    return p, clock


def run(p, clock, seconds, *sticks):
    for _ in range(int(seconds * 20)):
        if sticks:
            p.sticks(*sticks)
        clock.t += 0.05
        p.tick(0.05)


# ---- the training drone -----------------------------------------------------------------------------------

@pytest.mark.parametrize("heading, sticks, want", [(0, (0, 1, 0, 0), (0, 1)), (0, (1, 0, 0, 0), (1, 0)), (90, (0, 1, 0, 0), (1, 0)), (90, (1, 0, 0, 0), (0, -1)), (180, (0, 1, 0, 0), (0, -1))])
def test_ahead_is_where_the_nose_points(heading, sticks, want):
    p, clock = flying()
    p.heading = heading
    run(p, clock, 2, *sticks)
    away = math.hypot(p.x, p.y)
    assert away > 100 and abs(p.x / away - want[0]) < 0.05 and abs(p.y / away - want[1]) < 0.05


def test_the_limits_of_the_real_drone_hold_here_too():
    p, clock = flying()
    run(p, clock, 20, 0, 1, 0, 1)
    assert math.hypot(p.x, p.y) <= 500 and p.height <= 150 and p.limit
    run(p, clock, 20, 1, 1, 1, -1)
    assert math.hypot(p.x, p.y) <= 500 and p.height >= 30


def test_without_sticks_it_hovers():
    p, clock = flying()
    run(p, clock, 1, 0, 1, 0, 0)
    run(p, clock, 1.5)  # the connection stutters
    y = p.y
    run(p, clock, 3)
    assert abs(p.y - y) < 2 and p.phase == "flying"


def test_it_comes_home_and_the_pilot_can_take_over():
    p, clock = flying()
    run(p, clock, 4, 0, 1, 0, 0)
    assert p.do("home")
    run(p, clock, 12)
    assert p.phase == "flying" and math.hypot(p.x, p.y) < 15
    run(p, clock, 3, 0, 1, 0, 0)
    p.do("home")
    run(p, clock, 0.5, 1, 0, 0, 0)
    assert p.phase == "flying"


def test_a_low_battery_lands_and_does_not_start():
    p, clock = flying()
    p.battery = 20.05
    run(p, clock, 6, 0, 1, 0, 1)
    assert not p.airborne and p.why == "battery"
    assert not p.do("takeoff") and p.why == "battery_low"


@pytest.mark.parametrize("what", ["emergency", "", "forward 100", "flip", "motoroff", "land"])
def test_unknown_commands_do_nothing(what):
    p = Pilot(Clock())
    assert not p.do(what) and p.phase == "ground"


@pytest.mark.parametrize("bad", [(None, 0, 0, 0), ("1", 0, 0, 0), (float("nan"), 0, 0, 0), (float("inf"), 0, 0, 0), (True, 0, 0, 0)])
def test_broken_sticks_are_ignored(bad):
    p, clock = flying()
    before = p.x, p.y
    p.sticks(*bad)
    run(p, clock, 1)
    assert (p.x, p.y) == before
    p.sticks(99, 0, 0, 0)
    assert p._sticks[0] == 1.0


# ---- rooms -------------------------------------------------------------------------------------------------

def test_a_pilot_gets_the_same_room_back_but_a_viewer_cannot_take_it():
    clock = Clock()
    rooms = Rooms(clock)
    room = rooms.open("real", "Tello")
    rooms.leave(room)
    assert rooms.back(room.code, "guess") is None and rooms.back(room.code, room.secret) is room
    rooms.leave(room)
    clock.t += KEEP + 1
    assert rooms.back(room.code, room.secret) is None and rooms.find(room.code) is None and room.closed


def test_training_never_takes_the_place_of_a_real_drone():
    rooms = Rooms(Clock(), most=3)
    assert [bool(rooms.open("training", "x")) for _ in range(4)] == [True, True, True, False]
    assert rooms.open("real", "Tello")


@pytest.mark.parametrize("message, ok", [
    ({"what": "left"}, True), ({"what": "point", "x": 0.2, "y": 1}, True), ({"what": "point", "x": 2, "y": 0}, False), ({"what": "point", "x": "0", "y": 0}, False), ({"what": "point"}, False),
    ({"what": "emergency"}, False), ({"what": "takeoff"}, False), ({"what": ["left"]}, False), ({}, False),
])
def test_only_known_requests_reach_the_pilot(message, ok):
    room = Room("1", "real", "Tello")
    assert room.ask(message) is ok and len(room.asks) == ok


# ---- over the network --------------------------------------------------------------------------------------

@pytest.fixture
def site():
    with TestClient(create_app(FAST)) as s:
        yield s


def until(ws, test, tries=300):
    for _ in range(tries):
        m = ws.receive()
        assert m["type"] != "websocket.close", m
        if m.get("bytes") is not None:
            if test(m["bytes"]):
                return m["bytes"]
            continue
        import json
        m = json.loads(m["text"])
        if test(m):
            return m
    raise AssertionError("never came")


def of(kind, **want):
    return lambda m: isinstance(m, dict) and m.get("type") == kind and all(m.get(k) == v for k, v in want.items())


def test_what_the_operator_sees_reaches_a_viewer_far_away(site):
    with site.websocket_connect("/share", headers=TOKEN) as app:
        app.send_json({"type": "hello", "drone": "tello"})
        code = until(app, of("room"))["code"]
        until(app, of("viewers", n=0))  # nobody watches: the app sends no pictures and saves its data
        with site.websocket_connect("/view") as viewer:
            viewer.send_json({"code": code})
            until(app, of("viewers", n=1))
            app.send_json({"type": "state", "height": 85, "battery": 71, "airborne": True, "mode": "manual", "secret": "x"})
            app.send_bytes(JPEG)
            assert until(viewer, lambda m: m == JPEG)
            seen = until(viewer, of("view", height=85))
            assert seen["battery"] == 71 and seen["name"] == "Ryze Tello" and seen["kind"] == "real" and "secret" not in seen
            viewer.send_json({"type": "ask", "what": "turn_left"})
            assert until(app, of("ask")) == {"type": "ask", "what": "turn_left"}
            app.send_json({"type": "stop"})
            until(viewer, of("closed"))
    with site.websocket_connect("/view") as late:
        late.send_json({"code": code})
        assert late.receive_json() == {"type": "unknown"}


def test_a_slow_viewer_skips_pictures_instead_of_lagging_behind(site):
    with site.websocket_connect("/share", headers=TOKEN) as app, site.websocket_connect("/view") as viewer:
        app.send_json({"type": "hello", "drone": "tello"})
        viewer.send_json({"code": until(app, of("room"))["code"]})
        until(app, of("viewers", n=1))
        app.send_json({"type": "state", "height": 1, "lag": 300})
        for n in range(10):
            app.send_bytes(JPEG + bytes([n]))
            until(app, of("got"))
        app.send_json({"type": "state", "height": 2, "lag": 300})
        got = []
        until(viewer, lambda m: isinstance(m, bytes) and got.append(m) or of("view", height=2)(m))
        assert len(got) <= 2  # not confirmed, so nothing more was sent
        for _ in got:
            viewer.send_json({"type": "got"})
        assert until(viewer, lambda m: isinstance(m, bytes)) == JPEG + bytes([9])  # the newest one, not the third
        assert 0.3 <= until(viewer, lambda m: isinstance(m, dict) and "delay" in m)["delay"] < 5


def test_a_viewer_can_never_fly_a_real_drone(site):
    """Whatever a viewer sends, the app hears nothing but a request. The link that flies (/drone) hears nothing at all."""
    with site.websocket_connect("/share", headers=TOKEN) as app, site.websocket_connect("/drone", headers=TOKEN) as flight:
        app.send_json({"type": "hello", "drone": "tello"})
        code = until(app, of("room"))["code"]
        with site.websocket_connect("/view") as viewer:
            viewer.send_json({"code": code})
            until(app, of("viewers", n=1))
            for m in ({"type": "do", "what": "takeoff"}, {"type": "sticks", "side": 1, "ahead": 1, "turn": 0, "lift": 1}, {"type": "do", "id": 1, "cmd": "takeoff"}, {"type": "ask", "what": "takeoff"},
                      {"type": "ask", "what": "emergency"}, {"type": "ask", "what": "land"}):
                viewer.send_json(m)
            assert until(app, of("ask")) == {"type": "ask", "what": "land"}
        assert flight.receive_json() == {"type": "beat"} and flight.receive_json() == {"type": "beat"}


def test_only_the_app_token_may_share(site):
    for headers in ({}, {"Authorization": "Bearer nope"}):
        with pytest.raises(WebSocketDisconnect), site.websocket_connect("/share", headers=headers) as ws:
            ws.receive_json()
    with TestClient(create_app(replace(FAST, drone_token=""))) as bare, pytest.raises(WebSocketDisconnect), bare.websocket_connect("/share", headers={"Authorization": "Bearer "}) as ws:
        ws.receive_json()


def test_codes_cannot_be_guessed_quickly(site):
    for n in range(12):
        with site.websocket_connect("/view") as ws:
            ws.send_json({"code": "000000"})
            last = ws.receive_json()["type"]
    assert last == "wait"


def test_other_websites_cannot_open_the_control_room(site):
    for path in ("/fly", "/view"):
        with pytest.raises(WebSocketDisconnect), site.websocket_connect(path, headers={"Origin": "https://evil.example"}) as ws:
            ws.receive_json()


@pytest.mark.parametrize("data", [b"GIF89a", b"", b"\xff\xd8\xff" + b"0" * 500_000])
def test_only_small_jpegs_are_passed_on(site, data):
    with site.websocket_connect("/share", headers=TOKEN) as app:
        app.send_json({"type": "hello", "drone": "neo"})
        code = until(app, of("room"))["code"]
        app.send_bytes(data)
        app.send_json({"type": "state", "height": 1})
        with site.websocket_connect("/view") as viewer:
            viewer.send_json({"code": code})
            assert until(viewer, of("view", height=1))["picture"] is None


def test_a_training_flight_can_be_flown_and_watched(site):
    with site.websocket_connect("/fly") as pilot:
        code = until(pilot, of("room"))["code"]
        pilot.send_json({"type": "do", "what": "takeoff"})
        with site.websocket_connect("/view") as viewer:
            viewer.send_json({"code": code})
            assert until(viewer, lambda m: isinstance(m, dict) and m.get("height", 0) > 20)["kind"] == "training"
            viewer.send_json({"type": "ask", "what": "point", "x": 0.25, "y": 0.5})
            m = until(pilot, lambda m: isinstance(m, dict) and m.get("asks"))
            assert m["asks"] == [{"type": "ask", "what": "point", "x": 0.25, "y": 0.5}] and m["viewers"] == 1
        pilot.send_json({"type": "look"})
        assert "Training description. I see" in until(pilot, of("seen"))["text"]
    with site.websocket_connect("/view") as late:  # the pilot has left
        late.send_json({"code": code})
        assert late.receive_json() == {"type": "unknown"}


def test_one_visitor_cannot_take_every_training_drone(site):
    flights = [site.websocket_connect("/fly") for _ in range(5)]
    first = [f.__enter__().receive_json()["type"] for f in flights]
    for f in flights:
        f.__exit__(None, None, None)
    assert first == ["room"] * 4 + ["wait"]


def test_a_flight_ends_on_the_ground_when_the_time_is_up():
    with TestClient(create_app(replace(FAST, fly_seconds=0.6))) as s, s.websocket_connect("/fly") as pilot:
        pilot.send_json({"type": "do", "what": "takeoff"})
        states = []
        until(pilot, lambda m: states.append(m) or m.get("type") == "over", 600)
        last = [m for m in states if m.get("type") == "state"][-1]
        assert max(m.get("height", 0) for m in states) > 5 and not last["airborne"]
