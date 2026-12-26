"""A pretend Twilio, a pretend phone app, a pretend model and a pretend dialer."""
from __future__ import annotations

import asyncio
import json
from dataclasses import replace

from bridge.call import Call
from bridge.config import Config
from bridge.hearing import BrainError
from bridge.hub import Hub

OWNER = "+6281234567890"
FAST = Config(
    public_url="https://halo.test", twilio_auth_token="t" * 32, drone_token="d" * 32, pin="4826", callers=frozenset({OWNER}),
    sim_speed=20, readback_pause=0, goodbye_pause=0, language="en", word_seconds=0, nudge=30, training_minute=60, drop_grace=0.3, app_timeout=0.5, llm_timeout=0.4,
)


class FakeBrain:
    """Answers with whatever the test puts in: a list of ("actions", ...)/("say", ...) and picture sentences."""

    def __init__(self, reply=(), picture="Smoke rises on the left. The ground behind it is unclear.", delay=0.0, heard=None):
        self.reply, self.picture, self.delay, self.answer = list(reply), picture, delay, heard
        self.asked, self.pictures, self.listened = [], [], []

    async def decide(self, text, language, situation, history):
        self.asked.append(text)
        await asyncio.sleep(self.delay)
        for item in self.reply:
            yield item

    async def listen(self, kind, text, question, language, places):
        self.listened.append(text)
        await asyncio.sleep(self.delay)
        if self.answer is None:
            raise BrainError("down")
        return self.answer.pop(0) if isinstance(self.answer, list) else self.answer

    async def see(self, jpeg, language):
        self.pictures.append(jpeg)
        await asyncio.sleep(self.delay)
        for word in self.picture.split(" "):
            yield word + " "


class Phone:
    """The caller. Everything the call sends to Twilio lands in ``sent``. Starts as the crew leader unless told otherwise."""

    def __init__(self, brain=None, caller="+15550001111", hub=None, resident=False, **settings):
        self.resident = resident
        self.hub = hub or Hub(replace(FAST, **settings), brain)
        ticket, why = self.hub.admit("CA1" if not hub else f"CA{len(hub.calls) + 1}", caller)
        assert not why
        sid = next(k for k, v in self.hub._tickets.items() if v[0] == ticket)
        self.call: Call = self.hub.open(sid, ticket, False)
        self.sent: list[dict] = []

    async def __aenter__(self):
        self._clock = [asyncio.create_task(self.hub.run()), asyncio.create_task(self.hub.beats())]
        await self.call.attach(self.receive)
        if not self.resident and self.call.talk:
            self.call.talk.done = True
        self.sent.clear()
        return self

    async def __aexit__(self, *_):
        for task in self._clock:
            task.cancel()
        self.call.incident.close()

    async def receive(self, message: dict):
        self.sent.append(message)

    async def say(self, text: str, last: bool = True):
        await self.call.receive({"type": "prompt", "voicePrompt": text, "lang": "en-US", "last": last})

    async def press(self, keys: str):
        for digit in keys:
            await self.call.receive({"type": "dtmf", "digit": digit})

    async def until(self, test, seconds: float = 4):
        end = asyncio.get_running_loop().time() + seconds
        while not test():
            if asyncio.get_running_loop().time() > end:
                raise AssertionError(f"timed out; said {self.spoken}; flown {self.flown}")
            await asyncio.sleep(0.005)

    async def quiet(self):
        """Wait until nothing is being flown, thought or said."""
        c = self.call
        await self.until(lambda: not c.flying and not c.landing and (c._speech is None or c._speech.done()))

    @property
    def spoken(self) -> str:
        return " ".join(m["token"] for m in self.sent if m["type"] == "text")

    @property
    def flown(self) -> list[str]:
        return [c for c in getattr(self.call.drone, "received", []) if c != "look"]


class App:
    """The Android app with its own guard, as the bridge sees it."""

    def __init__(self, hub: Hub, armed=True, linked=True):
        self.hub, self.armed, self.linked = hub, armed, linked
        self.airborne, self.height, self.battery = False, 0, 90
        self.commands: list[str] = []
        self.answers = True
        self.age, self.jpeg = 80, b"\xff\xd8\xff" + b"0" * 1000
        hub.app.attach(self.receive)
        self.state()

    def state(self):
        self.hub.app.heard(json.dumps({"type": "state", "sim": False, "connected": self.linked, "armed": self.armed, "airborne": self.airborne,
                                       "height": self.height, "battery": self.battery, "status": "ok"}))

    async def receive(self, raw: str):
        m = json.loads(raw)
        if m["type"] == "beat":
            return self.state()
        self.commands.append(m["cmd"])
        if self.answers:
            asyncio.get_running_loop().call_later(0.02, self.answer, m)

    def answer(self, m):
        cmd, extra = m["cmd"], {}
        if cmd == "takeoff":
            self.airborne, self.height = True, 80
        elif cmd == "land":
            self.airborne, self.height, self.armed = False, 0, False
        elif cmd == "look":
            extra = {"age": self.age}
        self.state()
        self.hub.app.heard(json.dumps({"type": "done", "id": m["id"], "ok": True, "why": "", **extra}))
        if cmd == "look" and self.jpeg:
            self.hub.app.heard_frame(self.jpeg)
