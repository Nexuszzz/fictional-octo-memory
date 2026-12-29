"""From Halo to a person.

When somebody is trapped, or would rather talk to a person, Halo leaves the call and Twilio rings every crew leader at once:

  /relay "end" -> POST /voice/ended    <Dial> all leaders; the caller stays on the line
               -> POST /voice/whisper  each leader who picks up hears who needs help, and presses a key to be connected
               -> POST /voice/handed   nobody pressed a key: the caller hears what to do instead

The key keeps a leader's mailbox from taking the call. The leaders' numbers only ever leave in the answer to a signed
request from Twilio: no page, log or journal shows them.
"""
from __future__ import annotations

import secrets
import time
from dataclasses import dataclass
from urllib.parse import urlencode

from fastapi import FastAPI, Request, Response
from twilio.twiml.voice_response import Gather, VoiceResponse

from .config import Config
from .incident import Helper, Home, Incident
from .line import LANGUAGES

RING, TALK = 25, 1800  # seconds
VOICES = {"en": ("en-US", "Google.en-US-Chirp3-HD-Aoede"), "id": ("id-ID", "Google.id-ID-Chirp3-HD-Aoede")}


def speak(to, lang: str, text: str) -> None:
    code, voice = VOICES[lang]
    to.say(text, language=code, voice=voice)


def xml(answer: VoiceResponse) -> Response:
    return Response(str(answer), media_type="application/xml")


@dataclass
class Handover:
    sid: str
    who: Home | Helper
    urgent: bool
    lang: str  # of the caller
    incident: Incident | None
    at: float
    dialled: bool = False
    taken: bool = False


class Handovers:
    def __init__(self, cfg: Config, now=time.monotonic):
        self.cfg, self.now, self.open = cfg, now, {}

    @property
    def possible(self) -> bool:
        return bool(self.cfg.leaders and self.cfg.twilio_number and self.cfg.public_url)

    def start(self, sid: str, who: Home | Helper, urgent: bool, lang: str, incident: Incident | None) -> None:
        self.open = {k: h for k, h in self.open.items() if self.now() - h.at < 2 * TALK}
        self.open[secrets.token_urlsafe(18)] = Handover(sid, who, urgent, lang, incident, self.now())

    def _url(self, path: str, key: str, **more) -> str:
        return f"{self.cfg.public_url}{path}?{urlencode({'key': key, **more})}"

    def dial(self, sid: str) -> VoiceResponse | None:
        """The TwiML for a call that Halo has just left, or None if it is simply over."""
        key = next((k for k, h in self.open.items() if h.sid == sid and not h.dialled), None)
        if not key:
            return None
        h, answer = self.open[key], VoiceResponse()
        h.dialled = True
        speak(answer, h.lang, LANGUAGES[h.lang][1].TEXT["rescue" if h.urgent else "connecting"])
        dial = answer.dial(action=self._url("/voice/handed", key), timeout=RING, time_limit=TALK, caller_id=self.cfg.twilio_number)
        for leader in sorted(self.cfg.leaders)[:10]:  # Twilio rings ten at most; the first who takes it gets it
            dial.number(leader, url=self._url("/voice/whisper", key))
        return answer

    def whisper(self, key: str, pressed: bool) -> VoiceResponse:
        h, answer = self.open[key], VoiceResponse()
        if pressed:  # an empty answer connects the two
            if h.incident and not h.taken:
                h.incident.handed_over(self._name(h, "en"), True)
            h.taken = True
            return answer
        lang = self.cfg.language
        ask = Gather(num_digits=1, timeout=10, action=self._url("/voice/whisper", key, ok=1))
        speak(ask, lang, LANGUAGES[lang][1].TEXT["whisper" if h.urgent else "whisper_plain"].format(who=self._name(h, lang)))
        answer.append(ask)
        answer.hangup()
        return answer

    def handed(self, key: str) -> VoiceResponse:
        h, answer = self.open.pop(key), VoiceResponse()
        if not h.taken:
            if h.incident:
                h.incident.handed_over(self._name(h, "en"), False)
            speak(answer, h.lang, LANGUAGES[h.lang][1].TEXT["not_taken" if h.urgent else "not_taken_plain"])
        answer.hangup()
        return answer

    @staticmethod
    def _name(h: Handover, lang: str) -> str:
        return LANGUAGES[lang][1].house(h.who.n) if isinstance(h.who, Home) else h.who.name


def add_handovers(app: FastAPI, handovers: Handovers, signed) -> None:
    async def known(request: Request, path: str) -> str:
        form, key = dict(await request.form()), request.query_params.get("key", "")
        url = f"{handovers.cfg.public_url}{path}?{request.url.query}"
        return key if key in handovers.open and signed(url, form, request.headers.get("X-Twilio-Signature")) else ""

    @app.post("/voice/whisper")
    async def whisper(request: Request):
        key = await known(request, "/voice/whisper")
        return xml(handovers.whisper(key, request.query_params.get("ok") == "1")) if key else Response(status_code=403)

    @app.post("/voice/handed")
    async def handed(request: Request):
        key = await known(request, "/voice/handed")
        return xml(handovers.handed(key)) if key else Response(status_code=403)
