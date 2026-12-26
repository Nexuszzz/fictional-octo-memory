"""Two drones with one interface: SimDrone for training, AppDrone for the Tello behind the Android app."""
from __future__ import annotations

import asyncio
import itertools
import json
import time
from dataclasses import dataclass, replace

from . import land, guard
from .guard import Pose

HOVER = 80  # cm after takeoff
MAX_JPEG = 300_000
MAX_FRAME_AGE_MS = 1000


@dataclass(frozen=True)
class Done:
    ok: bool
    why: str = ""
    jpeg: bytes | None = None


class SimDrone:
    """A Tello that only exists in the training field. The server's clock drives it; nobody else moves it."""

    real = False

    def __init__(self, speed: float = 1.0, now=time.monotonic, site: dict = land.LAND):
        self.now, self.speed, self.site = now, speed, site
        self.pose = Pose(battery=100)
        self.received: list[str] = []
        self._from = self._to = self.pose
        self._start = self._length = 0.0
        self._flown = 0.0  # airborne seconds, for the battery
        self._tick = now()
        self._land = asyncio.Event()
        self._clockwise = True
        self.connected = self.armed = True

    # A real Tello flies about 13 minutes on one charge.
    def _drain(self):
        t = self.now()
        if self.pose.airborne:
            self._flown += (t - self._tick) * self.speed
        self._tick = t
        return max(0, 100 - int(self._flown / 7.8))

    def live(self) -> tuple[Pose, bool]:
        """Where the drone is right now, also in the middle of a step, and whether it is moving."""
        self.pose = replace(self.pose, battery=self._drain())
        if not self._length:
            return self.pose, False
        f = min(1.0, (self.now() - self._start) * self.speed / self._length)
        f = f * f * (3 - 2 * f)  # speed up, slow down
        a, b = self._from, self._to
        turn = (b.heading - a.heading + 180) % 360 - 180
        if abs(turn) == 180:
            turn = 180 if self._clockwise else -180
        mix = lambda p, q: p + (q - p) * f
        return replace(
            self.pose, x=mix(a.x, b.x), y=mix(a.y, b.y), height=round(mix(a.height, b.height)),
            heading=round(a.heading + turn * f) % 360,
        ), True

    async def _glide(self, to: Pose, seconds: float) -> bool:
        """Move there; False when a landing interrupted it."""
        self._from, self._to, self._start, self._length = self.pose, to, self.now(), seconds
        try:
            await asyncio.wait_for(self._land.wait(), seconds / self.speed)
            self.pose = self.live()[0]
            return False
        except asyncio.TimeoutError:
            self.pose = replace(to, battery=self.pose.battery)
            return True
        finally:
            self._length = 0.0

    async def do(self, command: str, sentence: int = 0) -> Done:
        self.received.append(command)
        if command == "land":
            return await self._do_land()
        if command == "look":
            pose = self.live()[0]
            return Done(True, jpeg=land.picture(pose.x, pose.y, pose.heading, self.site))
        why = guard.check(command, self.live()[0])
        if why != "ok":
            return Done(False, why)
        if self._length or self._land.is_set():
            return Done(False, "busy")
        if command == "takeoff":
            self.pose = replace(self.pose, airborne=True, x=0.0, y=0.0, heading=0)
            done = await self._glide(replace(self.pose, height=HOVER), 2.2)
        else:
            name, n = command.split(" ")[0], guard.amount(command)
            self._clockwise = name == "cw"
            seconds = n / 60 if name in guard.TURNS else n / (35 if name in ("up", "down") else 50)
            done = await self._glide(guard.move(command, self.pose), max(0.6, seconds))
        return Done(done, "" if done else "landing")

    async def _do_land(self) -> Done:
        if not self.pose.airborne:
            return Done(True)
        if self._land.is_set():  # already coming down
            while self.pose.airborne:
                await asyncio.sleep(0.02 / self.speed)
            return Done(True)
        self._land.set()
        while self._length:
            await asyncio.sleep(0)
        start = self.pose
        self._from, self._to = start, replace(start, height=0)
        self._start, self._length = self.now(), max(0.8, start.height / 40)
        await asyncio.sleep(self._length / self.speed)
        self._length = 0.0
        self.pose = replace(start, height=0, airborne=False, battery=self._drain())
        self._land.clear()
        return Done(True)

    def describe(self) -> list[tuple[str, str]]:
        pose = self.live()[0]
        return land.visible(pose.x, pose.y, pose.heading, self.site)


class AppDrone:
    """The real Tello. The Android app holds the last word: this class only sends requests and keeps the books."""

    real = True

    def __init__(self, timeout: float = 4.0, now=time.monotonic):
        self.now, self.timeout = now, timeout
        self.pose = Pose(battery=0)
        self.sim = False
        self.armed = False
        self.status = ""
        self._linked = False
        self._seen = -1e9
        self._send = None
        self._ids = itertools.count(1)
        self._waiting: dict[int, asyncio.Future] = {}
        self._frame: asyncio.Future | None = None
        self._moving = False

    @property
    def connected(self) -> bool:
        """The app is on the line and says that the Tello answers it."""
        return self.online and self._linked

    @property
    def online(self) -> bool:
        return self._send is not None and self.now() - self._seen < self.timeout

    def attach(self, send) -> None:
        self.detach()
        self._send, self._seen = send, self.now()

    def detach(self) -> None:
        self._send = None
        self._linked = self.armed = False
        for future in [*self._waiting.values(), self._frame]:
            if future and not future.done():
                future.set_result(None)
        self._waiting.clear()

    def uses(self, send) -> bool:
        return self._send == send

    async def beat(self) -> None:
        if self._send:
            await self._send('{"type":"beat"}')

    def heard(self, raw: str) -> None:
        """A text message from the app."""
        try:
            m = json.loads(raw)
            kind = m.get("type")
        except (ValueError, AttributeError):
            return
        self._seen = self.now()
        if kind == "state":
            self.sim, self._linked = bool(m.get("sim")), bool(m.get("connected"))
            airborne = bool(m.get("airborne"))
            height, battery = _int(m.get("height")), _int(m.get("battery"))
            if airborne and not self.pose.airborne:
                self.pose = Pose(airborne=True)
            self.pose = replace(self.pose, airborne=airborne, height=height, battery=battery)
            self.armed = bool(m.get("armed"))
            self.status = str(m.get("status", ""))[:200]
        elif kind == "done":
            future = self._waiting.pop(_int(m.get("id")), None)
            if future and not future.done():
                future.set_result(m)

    def heard_frame(self, data: bytes) -> None:
        if self._frame and not self._frame.done():
            self._frame.set_result(data)

    def live(self) -> tuple[Pose, bool]:
        return self.pose, self._moving

    async def do(self, command: str, sentence: int = 0) -> Done:
        if not self.online:
            return Done(False, "no_app")
        number = next(self._ids)
        loop = asyncio.get_running_loop()
        reply = self._waiting[number] = loop.create_future()
        if command == "look":
            self._frame = loop.create_future()
        name = command.split(" ")[0]
        self._moving = self._moving or name != "look"
        try:
            await self._send(json.dumps({"type": "do", "id": number, "cmd": command, "say": sentence}))
            m = await asyncio.wait_for(reply, 30)
            if not m:
                return Done(False, "no_app")
            if not m.get("ok"):
                return Done(False, str(m.get("why", ""))[:80] or "failed")
            if command == "look":
                return await self._picture(m)
            if name in guard.MOVES + guard.TURNS:
                moved = guard.move(command, self.pose)
                self.pose = replace(self.pose, x=moved.x, y=moved.y, heading=moved.heading)
            return Done(True)
        except (asyncio.TimeoutError, RuntimeError, OSError):
            return Done(False, "no_answer")
        finally:
            self._waiting.pop(number, None)
            if name != "look":
                self._moving = False

    async def _picture(self, m: dict) -> Done:
        """The app sends the JPEG right after "done"; "age" is how old the video frame was, in ms."""
        if not 0 <= _int(m.get("age"), -1) <= MAX_FRAME_AGE_MS:
            return Done(False, "old_frame")
        try:
            data = await asyncio.wait_for(self._frame, 5)
        except asyncio.TimeoutError:
            return Done(False, "no_picture")
        if not data or len(data) > MAX_JPEG or data[:3] != b"\xff\xd8\xff":
            return Done(False, "no_picture")
        return Done(True, jpeg=data)

    def describe(self) -> list:
        return []


def _int(value, default: int = 0) -> int:
    return value if isinstance(value, int) and not isinstance(value, bool) else default
