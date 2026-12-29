"""The control room: fly a training drone with two sticks, and watch any shared drone camera from far away.

  WS /fly     the website: a training drone of one's own. It never touches a real one.
  WS /share   the SKOM DRONE app sends what the operator sees (Bearer token). JPEG pictures and a little telemetry.
  WS /view    the website: watch a room by its six-digit code, and send requests that the pilot can read

A real drone can be watched here, but not flown: requests are shown on the operator's phone and nothing else happens.
Every picture is confirmed ("got") on both ways, and at most two are under way. On a weak network pictures are skipped
instead of piling up, so what a viewer sees stays recent.
"""
from __future__ import annotations

import asyncio
import hmac
import json
import time
from collections import Counter, deque

from fastapi import FastAPI, WebSocket, WebSocketDisconnect

from . import land, lines_en
from .cockpit import Pilot
from .config import Config
from .rooms import ASK_PAUSE, MAX_VIEWERS, Room, Rooms

MAX_PICTURE = 400_000  # bytes
DRONES = {"tello": "Ryze Tello", "neo": "DJI Neo"}
STATE = {"airborne": bool, "height": int, "battery": int, "speed": int, "mode": str, "fps": int, "lag": int}
HZ = 20
UNDER_WAY = 2  # pictures sent to a viewer and not confirmed yet


class Seen:
    """The pictures one viewer was sent and has not confirmed yet, and how long the last one took."""

    def __init__(self):
        self.sent: deque[float] = deque()
        self.lag: float | None = None


def clean(m: dict) -> dict:
    """Only what the page knows, and only with the right type."""
    out = {}
    for key, kind in STATE.items():
        v = m.get(key)
        if kind is bool and isinstance(v, bool):
            out[key] = v
        elif kind is int and isinstance(v, (int, float)) and not isinstance(v, bool) and -10_000 < v < 1_000_000:
            out[key] = round(v)
        elif kind is str and isinstance(v, str):
            out[key] = v[:40]
    return out


def add_control_room(app: FastAPI, cfg: Config, visitor, same_site, limiter, place) -> Rooms:
    """``place`` finds a land for a visitor by its name, or says None."""
    rooms = Rooms()
    app.state.rooms = rooms
    wrong, wrong_all, flights = limiter(10, 60), limiter(200, 60), limiter(40, 3600)
    in_the_air: Counter[str] = Counter()  # training flights of each visitor right now

    @app.websocket("/fly")
    async def fly(ws: WebSocket):
        if not same_site(ws):
            return await ws.close(1008)
        await ws.accept()
        who = visitor(ws)
        room = None if flights.full(who) or in_the_air[who] >= 4 else rooms.open("training", "Training drone")
        if not room:
            await ws.send_json({"type": "wait"})
            return await ws.close()
        flights.add(who)
        in_the_air[who] += 1
        pilot, until = Pilot(site=await place(who, ws.query_params.get("site")) or land.site(cfg.training_site)), time.monotonic() + cfg.fly_seconds

        async def move() -> None:
            before = time.monotonic()
            await ws.send_json({"type": "room", "code": room.code})
            while time.monotonic() < until or pilot.airborne:
                await asyncio.sleep(1 / HZ)
                now = time.monotonic()
                pilot.tick(now - before)
                before = now
                if now > until and pilot.phase not in ("ground", "landing"):
                    pilot.do("land")
                room.state = pilot.snapshot()
                await room.wake()
                asks = [room.asks.popleft() for _ in range(len(room.asks))]
                await ws.send_json({"type": "state", "at": round(now * 1000), "viewers": room.viewers, "asks": asks, **room.state})
            await ws.send_json({"type": "over"})
            await ws.close()

        async def hear() -> None:
            while True:
                m = json.loads(await ws.receive_text())
                if m.get("type") == "sticks":
                    pilot.sticks(m.get("side"), m.get("ahead"), m.get("turn"), m.get("lift"))
                elif m.get("type") == "do":
                    done = pilot.do(str(m.get("what", ""))[:20])
                    if not done and pilot.why:
                        await ws.send_json({"type": "refused", "why": pilot.why})
                elif m.get("type") == "look":
                    await ws.send_json({"type": "seen", "text": f"{lines_en.TEXT['training_description']} {lines_en.seen(pilot.sees())}"})

        try:
            await _both(move(), hear())
        finally:
            in_the_air[who] -= 1
            await rooms.close(room)

    @app.websocket("/share")
    async def share(ws: WebSocket):
        given = ws.headers.get("Authorization", "").removeprefix("Bearer ")
        if len(cfg.drone_token) < 16 or not hmac.compare_digest(given.encode(), cfg.drone_token.encode()):
            return await ws.close(1008)
        await ws.accept()
        try:
            hello = json.loads(await asyncio.wait_for(ws.receive_text(), 10))
            room = rooms.back(str(hello.get("code", "")), str(hello.get("secret", ""))) or rooms.open("real", DRONES.get(hello.get("drone"), "Drone"))
        except (WebSocketDisconnect, asyncio.TimeoutError, ValueError, AttributeError, RuntimeError):
            return
        if not room:
            return await ws.close(1013)
        mine = room.owner = object()  # a newer connection of the same phone replaces this one
        stopped = False

        async def tell() -> None:
            """The code first, then how many people watch. The app only sends pictures while somebody does."""
            await ws.send_json({"type": "room", "code": room.code, "secret": room.secret})
            told = None
            while room.owner is mine and not room.closed:
                if told != room.viewers:
                    told = room.viewers
                    await ws.send_json({"type": "viewers", "n": told})
                while room.asks:
                    await ws.send_json(room.asks.popleft())
                await ws.send_json({"type": "beat"})
                await room.wait_asks(1.0)

        async def hear() -> None:
            nonlocal stopped
            while room.owner is mine:
                m = await ws.receive()
                if m["type"] == "websocket.disconnect":
                    return
                if m.get("bytes") is not None:
                    data = m["bytes"]
                    if len(data) <= MAX_PICTURE and data[:3] == b"\xff\xd8\xff":
                        await room.show(data)
                    await ws.send_json({"type": "got"})
                elif m.get("text") is not None and len(m["text"]) < 2000:
                    news = json.loads(m["text"])
                    if news.get("type") == "stop":
                        stopped = True
                        return
                    if news.get("type") == "state":
                        room.state = clean(news)
                        await room.wake()

        await _both(tell(), hear())
        if room.owner is mine:
            if stopped:
                await rooms.close(room)
            else:
                rooms.leave(room)
                await room.wake()

    @app.websocket("/view")
    async def view(ws: WebSocket):
        if not same_site(ws):
            return await ws.close(1008)
        await ws.accept()
        who = visitor(ws)
        try:
            code = str(json.loads(await asyncio.wait_for(ws.receive_text(), 10)).get("code", ""))[:8]
            if wrong.full(who) or wrong_all.full("all"):
                await ws.send_json({"type": "wait"})
                return await ws.close()
            room = rooms.find(code)
            if not room or room.viewers >= MAX_VIEWERS:
                if not room:
                    wrong.add(who)
                    wrong_all.add("all")
                await ws.send_json({"type": "full" if room else "unknown"})
                return await ws.close()
        except (WebSocketDisconnect, asyncio.TimeoutError, ValueError, AttributeError, RuntimeError):
            return
        room.viewers += 1
        await room.wake()
        try:
            seen = Seen()
            await _both(_watch(ws, room, seen), _requests(ws, room, seen))
        finally:
            room.viewers -= 1
            await room.wake()

    async def _watch(ws: WebSocket, room: Room, seen: Seen) -> None:
        shown = 0
        while not room.closed:
            view = room.public()
            lag = view.pop("lag", None)  # from the phone to here; the rest is from here to the viewer
            if lag is not None and seen.lag is not None:
                view["delay"] = round(lag / 1000 + seen.lag, 1)
            await ws.send_json({"type": "view", "at": round(time.monotonic() * 1000), **view})
            if room.frame and room.frames != shown and len(seen.sent) < UNDER_WAY:
                shown = room.frames
                seen.sent.append(time.monotonic())
                await ws.send_bytes(room.frame)
            await room.wait(0.5)
        await ws.send_json({"type": "closed"})
        await ws.close()

    async def _requests(ws: WebSocket, room: Room, seen: Seen) -> None:
        last = -1e9
        while True:
            m = json.loads(await ws.receive_text())
            if m.get("type") == "got" and seen.sent:
                seen.lag = time.monotonic() - seen.sent.popleft()
                await room.wake()
            elif m.get("type") == "ask" and time.monotonic() - last >= ASK_PAUSE and room.ask(m):
                last = time.monotonic()
                room.wake_asks()

    return rooms


async def _both(*jobs) -> None:
    """Run both directions of a connection until one of them ends."""
    tasks = [asyncio.ensure_future(j) for j in jobs]
    try:
        await asyncio.wait(tasks, return_when=asyncio.FIRST_COMPLETED)
    finally:
        for t in tasks:
            t.cancel()
        for t in tasks:
            try:
                await t
            except (asyncio.CancelledError, WebSocketDisconnect, ValueError, AttributeError, RuntimeError, OSError):
                pass
