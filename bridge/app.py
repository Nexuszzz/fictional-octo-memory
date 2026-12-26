"""The web server: Twilio on one side, the Android app and the website on the other.

  POST /voice         Twilio asks what to do with a call (signed); the answer opens ConversationRelay
  POST /voice/ended   Twilio reports the end of the session (signed)
  WS   /relay         ConversationRelay: speech in, speech out
  WS   /drone         the SKOM DRONE app (Bearer token)
  WS   /watch         the website: one training call, by view code
"""
from __future__ import annotations

import asyncio
import hmac
import json
import secrets
import time
from collections import defaultdict, deque
from contextlib import asynccontextmanager
from pathlib import Path

from fastapi import FastAPI, Request, Response, WebSocket, WebSocketDisconnect
from fastapi.responses import JSONResponse
from fastapi.staticfiles import StaticFiles
from twilio.jwt.access_token import AccessToken
from twilio.jwt.access_token.grants import VoiceGrant
from twilio.request_validator import RequestValidator
from twilio.twiml.voice_response import Connect, VoiceResponse

from . import lines_en, lines_id
from .config import Config, load
from .drone import MAX_JPEG
from .hub import Hub

WEB = Path(__file__).parent.parent / "web" / "dist"
SAY_VOICE = {"en": ("en-US", "Google.en-US-Chirp3-HD-Aoede"), "id": ("id-ID", "Google.id-ID-Chirp3-HD-Aoede")}
LINES = {"en": lines_en.TEXT, "id": lines_id.TEXT}


class Limiter:
    """At most ``count`` tries per ``seconds`` for each key."""

    def __init__(self, count: int, seconds: float):
        self.count, self.seconds, self.tries = count, seconds, defaultdict(deque)

    def full(self, key: str) -> bool:
        q, now = self.tries[key], time.monotonic()
        while q and now - q[0] > self.seconds:
            q.popleft()
        if not q:
            del self.tries[key]
        return len(q) >= self.count

    def add(self, key: str) -> None:
        self.tries[key].append(time.monotonic())


def create_app(cfg: Config | None = None, brain=None) -> FastAPI:
    cfg = cfg or load()
    hub = Hub(cfg, brain)
    wrong_codes, browser_calls = Limiter(12, 60), Limiter(6, 3600)
    wrong_codes_all = Limiter(120, 60)

    @asynccontextmanager
    async def lifespan(_app):
        tasks = [asyncio.create_task(hub.run()), asyncio.create_task(hub.beats())]
        yield
        await hub.close()
        for task in tasks:
            task.cancel()

    app = FastAPI(title="Halo Drone", lifespan=lifespan, docs_url=None, redoc_url=None, openapi_url=None)
    app.state.hub = hub

    @app.middleware("http")
    async def headers(request: Request, call_next):
        response = await call_next(request)
        response.headers["X-Content-Type-Options"] = "nosniff"
        response.headers["Referrer-Policy"] = "no-referrer"
        response.headers["X-Frame-Options"] = "SAMEORIGIN"
        return response

    # ---- Twilio ------------------------------------------------------------------------------------------

    def signed(url: str, params: dict, signature: str | None) -> bool:
        return bool(cfg.twilio_auth_token and signature and RequestValidator(cfg.twilio_auth_token).validate(url, params, signature))

    def speak_and_hang_up(key: str, *languages: str) -> Response:
        answer = VoiceResponse()
        for lang in languages:
            code, voice = SAY_VOICE[lang]
            answer.say(LINES[lang][key], language=code, voice=voice)
        answer.hangup()
        return Response(str(answer), media_type="application/xml")

    @app.post("/voice")
    async def voice(request: Request):
        form = dict(await request.form())
        if not signed(cfg.public_url + "/voice", form, request.headers.get("X-Twilio-Signature")):
            return Response(status_code=403)
        sid, caller = str(form.get("CallSid", "")), str(form.get("From", ""))
        ticket, refused = hub.admit(sid, caller, str(form.get("seat", ""))[:64])
        if refused:
            return speak_and_hang_up(refused, "en", "id")
        answer = VoiceResponse()
        connect = Connect(action=cfg.public_url + "/voice/ended")
        relay = connect.conversation_relay(
            url="wss://" + cfg.public_url.removeprefix("https://") + "/relay",
            language="en-US",
            hints=lines_en.HINTS,
            dtmf_detection=True,
            interruptible="any",
            # Without this Twilio does not tell us about "stop" while the agent is speaking.
            report_input_during_agent_speech="any",
            # Unfinished transcripts let "stop" act before the caller's sentence has ended.
            partial_prompts=True,
            # After a network hiccup Twilio opens a new WebSocket and the call goes on.
            application_reconnect=True,
            # Echo filtering must stay off: it drops words the agent has just said, and one of them is "stop".
            echo_prompt_filtering=False,
        )
        relay.language(code="en-US", **({"voice": cfg.voice_en} if cfg.voice_en else {}))
        relay.language(code="id-ID", **({"voice": cfg.voice_id} if cfg.voice_id else {}))
        relay.parameter(name="ticket", value=ticket)
        answer.append(connect)
        return Response(str(answer), media_type="application/xml")

    @app.post("/voice/ended")
    async def ended(request: Request):
        form = dict(await request.form())
        if not signed(cfg.public_url + "/voice/ended", form, request.headers.get("X-Twilio-Signature")):
            return Response(status_code=403)
        call = hub.calls.get(str(form.get("CallSid", "")))
        if call:
            await call.hung_up()
        key, lang = "lost" if form.get("SessionStatus") == "failed" else "bye", call.lang if call else "en"
        try:
            handoff = json.loads(str(form.get("HandoffData", "")))
            if handoff["say"] in LINES["en"] and handoff["lang"] in LINES:
                key, lang = handoff["say"], handoff["lang"]
        except (ValueError, KeyError, TypeError):
            pass
        return speak_and_hang_up(key, lang)

    @app.websocket("/relay")
    async def relay(ws: WebSocket):
        url = "wss://" + cfg.public_url.removeprefix("https://") + "/relay"
        signature = ws.headers.get("X-Twilio-Signature")
        if not any(signed(u, {}, signature) for u in (url, url + "/")):
            return await ws.close(1008)
        await ws.accept()
        call = None

        async def send(message: dict):
            await ws.send_text(json.dumps(message, ensure_ascii=False))

        try:
            setup = json.loads(await asyncio.wait_for(ws.receive_text(), 10))
            again = setup.get("connectionType") == "reconnect"
            ticket = str((setup.get("customParameters") or {}).get("ticket", ""))
            call = hub.open(str(setup.get("callSid", "")), ticket, again) if setup.get("type") == "setup" else None
            if not call:
                return await ws.close(1008)
            await call.attach(send, again)
            while not call.ended.is_set():
                try:
                    message = json.loads(await ws.receive_text())
                except ValueError:
                    continue
                if isinstance(message, dict):
                    if message.get("type") == "error":
                        print("ConversationRelay error:", str(message.get("description", ""))[:200], flush=True)
                    await call.receive(message)
        except (WebSocketDisconnect, asyncio.TimeoutError, ValueError, AttributeError, RuntimeError):
            pass
        finally:
            if call:
                call.detach(send)

    # ---- the Android app ---------------------------------------------------------------------------------

    @app.websocket("/drone")
    async def drone(ws: WebSocket):
        given = ws.headers.get("Authorization", "").removeprefix("Bearer ")
        if len(cfg.drone_token) < 16 or not hmac.compare_digest(given.encode(), cfg.drone_token.encode()):
            return await ws.close(1008)
        await ws.accept()
        send = ws.send_text
        hub.app.attach(send)
        try:
            while hub.app.uses(send):  # a newer connection of the same phone replaces this one
                m = await ws.receive()
                if m["type"] == "websocket.disconnect":
                    break
                if m.get("text") is not None and len(m["text"]) < 4000:
                    hub.app.heard(m["text"])
                elif m.get("bytes") is not None and len(m["bytes"]) <= MAX_JPEG:
                    hub.app.heard_frame(m["bytes"])
        except (WebSocketDisconnect, RuntimeError):
            pass
        finally:
            if hub.app.uses(send):
                hub.app.detach()

    # ---- the website -------------------------------------------------------------------------------------

    def visitor(conn) -> str:
        return conn.client.host if conn.client else "?"

    def same_site(conn) -> bool:
        origin = conn.headers.get("Origin")
        return origin is None or origin.split("://")[-1] == conn.headers.get("Host") or origin == cfg.public_url

    @app.get("/api/info")
    async def info():
        return {"number": cfg.twilio_number, "browserCalls": cfg.browser_calls}

    @app.post("/api/browser-call")
    async def browser_call(request: Request):
        """A token to call Halo Drone from the browser. It can reach our own TwiML app and nothing else: no phone number."""
        if not cfg.browser_calls or not same_site(request):
            return JSONResponse({"error": "off"}, 404)
        if browser_calls.full(visitor(request)):
            return JSONResponse({"error": "later"}, 429)
        browser_calls.add(visitor(request))
        token = AccessToken(cfg.account_sid, cfg.api_key_sid, cfg.api_key_secret, identity="guest-" + secrets.token_hex(6), ttl=600)
        token.add_grant(VoiceGrant(outgoing_application_sid=cfg.twiml_app_sid, incoming_allow=False))
        return {"token": token.to_jwt(), "seat": secrets.token_urlsafe(24)}

    @app.websocket("/watch")
    async def watch(ws: WebSocket):
        if not same_site(ws):
            return await ws.close(1008)
        await ws.accept()
        who = visitor(ws)
        try:
            ask = json.loads(await asyncio.wait_for(ws.receive_text(), 10))
            code, seat = str(ask.get("code", ""))[:8], str(ask.get("seat", ""))[:64]
            if wrong_codes.full(who) or wrong_codes_all.full("all"):
                await ws.send_json({"type": "wait"})
                return await ws.close()
            call = hub.watched(code, seat)
            for _ in range(150 if seat and not code else 0):  # the browser call may still be ringing
                if call:
                    break
                await asyncio.sleep(0.2)
                call = hub.watched(seat=seat)
            if not call:
                wrong_codes.add(who)
                wrong_codes_all.add("all")
                await ws.send_json({"type": "unknown"})
                return await ws.close()
            await asyncio.gather(_show(ws, call), _listen(ws, call))
        except (WebSocketDisconnect, asyncio.TimeoutError, ValueError, AttributeError, RuntimeError):
            pass

    async def _show(ws: WebSocket, call):
        """Ten times a second: where the drone is, and what was said and flown since the last message."""
        sent = 0
        while call.code and not call.real:
            fresh = call.events[sent:]
            sent += len(fresh)
            await ws.send_json({"type": "live", "at": round(time.monotonic() * 1000), "drone": call.snapshot(), "events": fresh})
            await asyncio.sleep(0.1)
        await ws.send_json({"type": "ended", "events": [] if call.real else call.events[sent:]})
        await ws.close()

    async def _listen(ws: WebSocket, call):
        while True:
            m = json.loads(await ws.receive_text())
            if m.get("type") == "land" and call.code and not call.real:
                call.log("viewer", "Land")
                await call.land()

    @app.get("/healthz")
    async def healthz():
        return {"ok": True, "calls": len(hub.calls)}

    if WEB.is_dir():
        app.mount("/", StaticFiles(directory=WEB, html=True), name="web")
    return app
