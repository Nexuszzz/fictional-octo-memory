"""Rooms: one drone, its pilot, and everybody who watches its camera from far away.

A room opens when a pilot shares, and it has a six-digit code. Whoever has the code sees what the pilot sees.
Watching is all a room allows: viewers may send a request ("a little to the left"), which is only shown to the pilot.
Nothing in here can move a real drone.
"""
from __future__ import annotations

import asyncio
import secrets
import time
from collections import deque

ASKS = ("left", "right", "forward", "back", "up", "down", "turn_left", "turn_right", "hold", "land", "photo")
MAX_VIEWERS = 12
KEEP = 45  # seconds in which a pilot who lost the network gets the same room back
ASK_PAUSE = 0.4  # seconds between two requests of one viewer


class Room:
    def __init__(self, code: str, kind: str, name: str, now=time.monotonic):
        self.code, self.kind, self.name, self.now = code, kind, name, now  # kind: training or real
        self.secret = secrets.token_urlsafe(18)  # only the pilot's app knows it, to come back after a network change
        self.state: dict = {}
        self.frame: bytes | None = None  # always just the newest one: a slow viewer skips pictures instead of lagging behind
        self.frames = 0
        self.frame_at = -1e9
        self.viewers = 0
        self.asks: deque[dict] = deque(maxlen=20)
        self.online, self.left_at = True, 0.0
        self.closed = False
        self.owner: object | None = None  # the connection of the pilot that counts
        self._news = asyncio.Condition()
        self._asked = asyncio.Event()

    async def wake(self) -> None:
        async with self._news:
            self._news.notify_all()

    async def wait(self, seconds: float) -> None:
        """Until something new arrives, or at most this long."""
        try:
            async with asyncio.timeout(seconds):
                async with self._news:
                    await self._news.wait()
        except TimeoutError:
            pass

    def wake_asks(self) -> None:
        self._asked.set()

    async def wait_asks(self, seconds: float) -> None:
        """Until a viewer asks for something, or at most this long."""
        try:
            await asyncio.wait_for(self._asked.wait(), seconds)
        except asyncio.TimeoutError:
            pass
        self._asked.clear()

    async def show(self, jpeg: bytes) -> None:
        self.frame, self.frame_at, self.frames = jpeg, self.now(), self.frames + 1
        await self.wake()

    def ask(self, message: dict) -> bool:
        """A viewer's request, checked. It becomes a note on the pilot's screen and nothing else."""
        what = message.get("what")
        if what == "point":
            x, y = message.get("x"), message.get("y")
            if not all(isinstance(v, (int, float)) and not isinstance(v, bool) and 0 <= v <= 1 for v in (x, y)):
                return False
            self.asks.append({"type": "ask", "what": "point", "x": round(float(x), 3), "y": round(float(y), 3)})
            return True
        if what not in ASKS:
            return False
        self.asks.append({"type": "ask", "what": what})
        return True

    def public(self) -> dict:
        age = self.now() - self.frame_at
        return {"kind": self.kind, "name": self.name, "online": self.online, "viewers": self.viewers, "picture": round(age, 1) if self.frame else None, **self.state}


class Rooms:
    def __init__(self, now=time.monotonic, most: int = 24):
        self.now, self.most = now, most
        self.open_rooms: dict[str, Room] = {}

    def open(self, kind: str, name: str) -> Room | None:
        self.sweep()
        if sum(r.kind == kind for r in self.open_rooms.values()) >= self.most:  # counted apart: training never takes the place of a real drone
            return None
        while True:
            code = f"{secrets.randbelow(1_000_000):06d}"
            if code not in self.open_rooms:
                room = self.open_rooms[code] = Room(code, kind, name, self.now)
                return room

    def back(self, code: str, secret: str) -> Room | None:
        """The same pilot after a network change. The code alone is not enough: every viewer knows it."""
        self.sweep()
        room = self.open_rooms.get(code)
        if room and room.kind == "real" and secrets.compare_digest(room.secret, secret):
            room.online = True
            return room
        return None

    def find(self, code: str) -> Room | None:
        self.sweep()
        return self.open_rooms.get(code)

    def leave(self, room: Room) -> None:
        """The pilot's connection is gone. The room waits a little, without a picture."""
        room.online, room.left_at, room.frame = False, self.now(), None

    async def close(self, room: Room) -> None:
        room.closed, room.online, room.frame = True, False, None
        self.open_rooms.pop(room.code, None)
        await room.wake()

    def sweep(self) -> None:
        for room in [r for r in self.open_rooms.values() if not r.online and self.now() - r.left_at > KEEP]:
            room.closed = True
            self.open_rooms.pop(room.code, None)
