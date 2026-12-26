"""A real call to or from somebody in the village: one short talk. No drone, no website, no view code."""
from __future__ import annotations

import asyncio

from . import brain as ai
from .incident import Helper, Home
from .line import Line
from .peat_words import WORDS
from .talks import Talk, Volunteer, Witness

SILENCE = 8  # seconds without a word before asking again
PATIENCE = 3  # how often


class PersonCall(Line):
    """``purpose``: resident (what do you see?), crew (can you come?), message (from the crew leader)
    or report (a resident calls us while there is no alarm)."""

    def __init__(self, hub, sid: str, who: Home | Helper, purpose: str, now):
        super().__init__(hub, sid, now)
        self.who, self.purpose = who, purpose
        self.lang = self.cfg.language
        self.incident = hub.live
        self.talk: Talk | None = None
        self._asked, self._nudged = 0, now()
        if purpose == "resident":
            self.talk = Witness(self.incident, self.incident.homes[who.n])
        elif purpose == "crew":
            self.talk = Volunteer(self.incident, self.incident.crew[who.name])

    async def greet(self) -> None:
        if self.purpose == "resident":
            await self.say("first_live")
        elif self.purpose == "crew":
            await self.say("first_crew", place=self.lines.place(self.incident.nearest_place()[0]))
        elif self.purpose == "message":
            await self.say("first_message", said=self.incident.messages[-1])
            await self.say("message_again")
        else:
            await self.say("report_ask")

    async def heard(self, text: str, last: bool = True) -> None:
        self.last_input = self.now()
        if not last or self._ending or not text.strip():
            return
        self._asked = 0
        words = WORDS[self.lang]
        if self.purpose == "message":
            return None if words.machine(text) else await self._understood()  # a mailbox has not understood anything
        if self.purpose == "report" and not self.talk:
            return await self._report(words.smoke(text))
        if isinstance(self.talk, Witness) and self.talk.stage == "smoke" and words.smoke(text) is None and not words.machine(text) and self.hub.brain:
            self._speech = asyncio.create_task(self._understand(text))
            return
        await self._say_all(self.talk.hear(text, self.lang))

    async def key(self, digit: str) -> None:
        self.last_input, self._asked = self.now(), 0
        if self._ending:
            return
        if digit == "0":  # every other key answers a question
            return await self._switch()
        if self.purpose == "message":
            return await self._understood()
        if self.purpose == "report" and not self.talk:
            return await self._report({"1": "yes", "2": "no"}.get(digit))
        await self._say_all(self.talk.key(digit))

    async def _understand(self, text: str) -> None:
        """The model may only tell that somebody sees smoke. Everything else is asked again, plainly."""
        await self._say_all(self.talk.model_heard(await ai.sees_smoke(self.hub.brain, text, self.lines.NAME, self.cfg.llm_timeout)))

    async def _understood(self) -> None:
        self.incident.heard(self.who.name)
        await self.say("message_thanks")
        self._finish_soon()

    async def _report(self, kind: str | None) -> None:
        """Somebody reports smoke by themselves. That starts an alarm, and they are its first witness."""
        if kind == "no":
            await self.say("no_alarm")
            return self._finish_soon()
        if kind is None:
            return await self.greet()
        self.incident = self.hub.start_live()
        entry = self.incident.homes[self.who.n]
        entry.tries += 1
        self.talk = Witness(self.incident, entry)
        await self._say_all(self.talk.key("1") if kind != "smells" else self.talk.hear("smell", "en"))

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
            await self.say("silence")
            if not self.talk or self.talk.stage in ("smoke", "come"):
                await self.greet()
            else:
                await self.say(self.talk.PREFIX + self.talk.stage + "_again")

    async def hung_up(self, tell: bool = False) -> None:
        if self.talk:
            self.talk.silent()
        if tell:
            await self.hang_up("bye")
        else:
            self._send = None
            self.hub.forget(self)
            self.ended.set()
