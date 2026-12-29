"""A voice on the phone: speaking, languages, dropped connections. Used by every kind of call."""
from __future__ import annotations

import asyncio
import re

from . import lines_en, lines_id, parser, parser_en

LANGUAGES = {"en": (parser_en, lines_en), "id": (parser, lines_id)}
_NUMBERS = re.compile(r"\+?\d[\d\s().-]{4,}\d")


QUESTION = 8  # words; so long is the question at the end of a greeting


class Line:
    typed = False

    def __init__(self, hub, sid: str, now):
        self.hub, self.cfg, self.sid, self.now = hub, hub.cfg, sid, now
        self.lang = "en"
        self.ticket = ""
        self.started = self.last_input = now()
        self.events: list[dict] = []
        self.ended = asyncio.Event()
        self._send = None
        self._talking_until = now()  # an estimate: nobody should be asked "are you there?" while Halo still talks
        self._held = False
        self._asked_by = now()  # before that, nobody can have answered the question of the greeting
        self._last_said = ""
        self._dropped_at: float | None = now()
        self._speech: asyncio.Task | None = None
        self._ending: asyncio.Task | None = None

    @property
    def parser(self):
        return LANGUAGES[self.lang][0]

    @property
    def lines(self):
        return LANGUAGES[self.lang][1]

    def log(self, who: str, text: str) -> None:
        """What the website shows. Long numbers are removed: nobody's phone number belongs on a screen."""
        self.events.append({"id": len(self.events) + 1, "who": who, "text": _NUMBERS.sub("[number]", text)[:300]})

    # ---- speaking ----------------------------------------------------------------------------------------

    async def _emit(self, message: dict) -> None:
        if self._send:
            try:
                await asyncio.wait_for(self._send(message), 2)
            except Exception:  # the socket closed under us; the drop timer is already running
                pass

    def text(self, key: str, **values) -> str:
        """A line with its values in words: numbers of homes and people are never read as digits."""
        t = self.lines
        words = {k: v if isinstance(v, str) else t.cap(t.people(v)) if k == "people" else t.number(v) for k, v in values.items()}
        return t.TEXT[key].format(**words)

    async def say(self, key: str, lang: str = "", hold: bool = False, **values) -> None:
        await self.speak(self.text(key, **values) if not lang else LANGUAGES[lang][1].TEXT[key].format(**values), lang, hold)

    async def speak(self, text: str, lang: str = "", hold: bool = False) -> None:
        """``hold`` keeps the next sentence from cutting this one off."""
        self.log("halo", text)
        self._last_said = text
        self._talking_until = max(self.now(), self._talking_until if self._held else 0) + len(text.split()) * self.cfg.word_seconds
        self._held = hold
        message = {"type": "text", "token": text, "last": True, "preemptible": not hold}
        if lang and lang != self.lang:
            message["lang"] = LANGUAGES[lang][1].CODE
        await self._emit(message)

    def quiet(self) -> float:
        """Seconds since the last word of either side."""
        return self.now() - max(self.last_input, self._talking_until)

    def _hush(self) -> None:
        """Cancel the model and what it is saying."""
        if self._speech and self._speech is not asyncio.current_task():
            self._speech.cancel()
        self._speech = None

    def _language_message(self) -> dict:
        return {"type": "language", "ttsLanguage": self.lines.CODE, "transcriptionLanguage": self.lines.CODE, "hints": self.lines.HINTS}

    async def _switch(self) -> None:
        self.lang = "id" if self.lang == "en" else "en"
        await self._emit(self._language_message())
        await self.say("language", hold=True)

    # ---- the phone line ----------------------------------------------------------------------------------

    async def attach(self, send, again: bool = False) -> None:
        self._send, self._dropped_at = send, None
        self.last_input = self.now()
        if again:
            await self._emit(self._language_message())
            await self.say("again")
        else:
            await self._greet()

    async def greet(self) -> None:
        raise NotImplementedError

    async def _greet(self) -> None:
        await self.greet()
        self._asked_by = self._talking_until - QUESTION * self.cfg.word_seconds

    def detach(self, send) -> None:
        """The WebSocket closed. Twilio may come back with a new one, so only the timer starts here."""
        if self._send == send:
            self._send, self._dropped_at = None, self.now()
            self._hush()

    async def receive(self, m: dict) -> None:
        """One message from Twilio."""
        kind = m.get("type")
        if kind == "prompt":
            await self.heard(str(m.get("voicePrompt", "")), bool(m.get("last", True)))
        elif kind == "dtmf":
            await self.key(str(m.get("digit", "")))
        elif kind == "interrupt":
            self._talking_until = self.now()
            self._interrupted()

    def _interrupted(self) -> None:
        """Somebody talks over Halo. Background noise can cause this too, so it changes nothing else."""
        self._hush()

    async def hang_up(self, goodbye: str) -> None:
        """Hand the goodbye to Twilio, which speaks it and ends the call."""
        self._hush()
        self.log("halo", self.lines.TEXT[goodbye])
        await self._emit({"type": "end", "handoffData": f'{{"say":"{goodbye}","lang":"{self.lang}"}}'})
        self.hub.forget(self)
        self.ended.set()
