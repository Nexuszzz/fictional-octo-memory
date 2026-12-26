"""A real call to or from somebody in the alley: one home, one short talk. No drone, no website, no view code."""
from __future__ import annotations

import asyncio

from . import brain as ai
from .incident import Home, Incident
from .line import Line
from .resident import Resident

SILENCE = 8  # seconds without a word before asking again
PATIENCE = 3  # how often


class HomeCall(Line):
    """``purpose``: resident (we called the home), neighbor (we called another contact), report (they called us)
    or warden (is the sensor right?)."""

    def __init__(self, hub, sid: str, home: Home, purpose: str, now):
        super().__init__(hub, sid, now)
        self.home, self.purpose = home, purpose
        self.lang = self.cfg.home_language
        self.talk: Resident | None = None
        self._asked = 0
        self._nudged = now()
        if purpose in ("resident", "neighbor"):
            self._join(hub.live)

    def _join(self, incident: Incident) -> None:
        self.incident = incident
        self.talk = Resident(incident, self.home, "neighbor" if self.purpose == "neighbor" else "resident")

    async def greet(self) -> None:
        if self.purpose == "warden":
            await self.say("warden_ask", fire=self.home.n)
        elif self.purpose == "report":
            await self.say("report_ask")
        elif self.purpose == "neighbor":
            await self.say("first_neighbor", you=self.home.n)
        else:
            await self.say("first_live", fire=self.incident.fire)

    async def heard(self, text: str, last: bool = True) -> None:
        self.last_input = self.now()
        if not last or self._ending or not text.strip():
            return
        self._asked = 0
        if self.talk is None:
            return await self._yes_or_no(self.words.is_real(text))
        if self.talk.stage != "room" and self.words.resident(text).kind == "unknown" and self.hub.brain:
            self._speech = asyncio.create_task(self._understand(text))
            return
        await self._say_all(self.talk.hear(text, self.lang))

    async def key(self, digit: str) -> None:
        self.last_input, self._asked = self.now(), 0
        if self._ending:
            return
        if digit == "8" and not (self.talk and self.talk.stage in ("count", "inside_count")):
            return await self._switch()
        if self.talk is None:
            return await self._yes_or_no({"1": True, "2": False}.get(digit))
        await self._say_all(self.talk.key(digit))

    async def _understand(self, text: str) -> None:
        """The model may only tell that somebody is inside. Everything else is asked again, plainly."""
        inside = await ai.somebody_inside(self.hub.brain, text, self.lines.NAME, self.cfg.llm_timeout)
        await self._say_all(self.talk.model_heard(inside))

    async def _yes_or_no(self, yes: bool | None) -> None:
        if yes is None:
            return await self.greet()
        if self.purpose == "warden":
            self.hub.verdict = yes
            await self.say("warden_yes" if yes else "warden_no")
            return self._finish_soon()
        if not yes:
            await self.say("no_fire")
            return self._finish_soon()
        self._join(self.hub.start_live(self.home.n, confirmed=True))
        self.incident.entries[self.home.n].tries += 1
        await self.say("report_started")

    async def _say_all(self, lines) -> None:
        for key, values in lines:
            await self.say(key, **values)
        if self.talk.done:
            self._finish_soon()

    def _finish_soon(self) -> None:
        async def later():
            await asyncio.sleep(self.cfg.goodbye_pause)
            await self.hang_up("bye")
        if not self._ending:
            self._ending = asyncio.create_task(later())

    async def tick(self) -> None:
        if self.ended.is_set() or self._ending:
            return
        now = self.now()
        if self._dropped_at is not None:
            if now - self._dropped_at > self.cfg.drop_grace:
                await self.hung_up()
        elif min(self.quiet(), now - self._nudged) > SILENCE * self.cfg.patience:
            self._nudged, self._asked = now, self._asked + 1
            if self._asked >= PATIENCE:
                return await self.hung_up(tell=True)
            await (self.say("r_silence") if self.talk else self.greet())

    async def hung_up(self, tell: bool = False) -> None:
        if self.talk:
            self.talk.silent()
        if tell:
            await self.hang_up("bye")
        else:
            self._send = None
            self.hub.forget(self)
            self.ended.set()
