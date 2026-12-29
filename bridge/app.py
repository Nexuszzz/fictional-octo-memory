"""The web server: Twilio on one side, the Android app and the website on the other.

  POST /alarm         a sensor in the peat reports heat or smoke (Bearer token)
  POST /voice         Twilio asks what to do with a call (signed); the answer opens ConversationRelay
  POST /voice/person  the same, for a call that we made to somebody on the village list
  POST /voice/ended   Twilio reports the end of the session (signed); somebody in danger goes on to a person, see handover.py
  POST /voice/me      a visitor asked on the website to be called, see callme.py
  WS   /relay         ConversationRelay: speech in, speech out
  WS   /drone         the SKOM DRONE app (Bearer token)
  WS   /watch         the website: one training call, by view code
  WS   /type          the website: training without a phone, typed instead of spoken
  WS   /fly /share /view   the control room, see control.py
  GET  /api/find /api/land  any other place to train at, see anywhere.py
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
from .accounts import add_accounts
from .admin import add_admin
from .anywhere import add_lands
from .brain import Brain
from .config import Config, load
from .control import add_control_room
from .drone import MAX_JPEG
from .handover import add_handovers, speak, xml
from .hub import Hub
from .land import SITES
from .training import village

WEB = Path(__file__).parent.parent / "web" / "dist"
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

    def forgive(self, key: str) -> None:
        """The last try was a good one after all."""
        if self.tries.get(key):
            self.tries[key].pop()


def create_app(cfg: Config | None = None, brain=None) -> FastAPI:
    cfg = cfg or load()
    hub = Hub(cfg, brain)
    wrong_codes, browser_calls = Limiter(12, 60), Limiter(6, 3600)
    wrong_codes_all = Limiter(120, 60)
    typed_calls, calls_back = Limiter(30, 3600), Limiter(4, 3600)

    @asynccontextmanager
    async def lifespan(_app):
        tasks = [asyncio.create_task(hub.run()), asyncio.create_task(hub.beats())]
        if isinstance(hub.brain, Brain):
            homes = ([hub.village] if hub.village else []) + [village(s) for s in (SITES.values() if cfg.training_site else [hub.site])]
            hub.brain.villages = tuple(tuple(v.places) for v in homes)
            tasks.append(asyncio.create_task(hub.brain.warm()))
        yield
        await hub.close()
        for task in tasks:
            task.cancel()
        accounts.close()

    app = FastAPI(title="Halo", lifespan=lifespan, docs_url=None, redoc_url=None, openapi_url=None)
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
            speak(answer, lang, LINES[lang][key])
        answer.hangup()
        return xml(answer)

    @app.post("/voice")
    async def voice(request: Request):
        form = dict(await request.form())
        if not signed(cfg.public_url + "/voice", form, request.headers.get("X-Twilio-Signature")):
            return Response(status_code=403)
        caller = str(form.get("From", ""))
        if caller.startswith(("person:", "invited:")):  # only we may say that; no phone number looks like this
            return Response(status_code=403)
        ticket, refused = hub.admit(str(form.get("CallSid", "")), caller, str(form.get("seat", ""))[:64], str(form.get("site", ""))[:32])
        if refused:
            return speak_and_hang_up(refused, "en", "id")
        return talk(ticket)

    async def ours(request: Request, path: str, calls: dict):
        """What we know about a call that we made ourselves, if Twilio really asks about it."""
        form, key = dict(await request.form()), request.query_params.get("key", "")
        url = f"{cfg.public_url}{path}?{request.url.query}"
        known = calls.get(key)
        return (form, key, known) if known and signed(url, form, request.headers.get("X-Twilio-Signature")) else (None, "", None)

    @app.post("/voice/person")
    async def voice_person(request: Request):
        form, _, known = await ours(request, "/voice/person", hub.dialer.open if hub.dialer else {})
        if not known:
            return Response(status_code=403)
        ticket, _ = hub.admit(str(form.get("CallSid", "")), f"person:{known[1]}:{known[0]}")
        return talk(ticket, cfg.language)

    @app.post("/voice/person/over")
    async def voice_person_over(request: Request):
        form, key, known = await ours(request, "/voice/person/over", hub.dialer.open if hub.dialer else {})
        if not known:
            return Response(status_code=403)
        call = hub.calls.get(str(form.get("CallSid", "")))
        if call:
            await call.hung_up()
        hub.dialer.over(key)
        return Response(status_code=204)

    @app.post("/voice/me")
    async def voice_me(request: Request):
        form, key, known = await ours(request, "/voice/me", hub.callme.asked)
        if not known or known.state != "ringing":
            return Response(status_code=403)
        known.state = "answered"
        ticket, refused = hub.admit(str(form.get("CallSid", "")), f"invited:{key}", known.seat, known.site)
        return speak_and_hang_up(refused, known.lang) if refused else talk(ticket, known.lang)

    @app.post("/voice/me/over")
    async def voice_me_over(request: Request):
        form, key, known = await ours(request, "/voice/me/over", hub.callme.asked)
        if not known:
            return Response(status_code=403)
        call = hub.calls.get(str(form.get("CallSid", "")))
        if call:
            await call.hung_up()
        hub.callme.over(key, str(form.get("CallStatus", "")))
        return Response(status_code=204)

    @app.post("/alarm")
    async def alarm(request: Request):
        """{"node": 2, "confirmed": false}, both optional. Rings the people on the village list and nobody else."""
        given = request.headers.get("Authorization", "").removeprefix("Bearer ")
        if not hub.village or not hmac.compare_digest(given.encode(), cfg.alarm_token.encode()):
            return Response(status_code=403)
        try:
            body = await request.json()
            node, confirmed = body.get("node"), body.get("confirmed") is True
        except (ValueError, AttributeError):
            return JSONResponse({"error": "JSON is missing"}, 400)
        if node is not None and node not in hub.village.nodes:
            return JSONResponse({"error": "unknown sensor"}, 404)
        hub.start_live(node, confirmed)
        return {"calling": True}

    @app.post("/alarm/over")
    async def alarm_over(request: Request):
        given = request.headers.get("Authorization", "").removeprefix("Bearer ")
        if not hub.village or not hmac.compare_digest(given.encode(), cfg.alarm_token.encode()):
            return Response(status_code=403)
        hub.end_live()
        return {"calling": False}

    def talk(ticket: str, language: str = "en") -> Response:
        """TwiML that connects the call to our WebSocket."""
        lines = lines_id if language == "id" else lines_en
        answer = VoiceResponse()
        connect = Connect(action=cfg.public_url + "/voice/ended")
        relay = connect.conversation_relay(
            url="wss://" + cfg.public_url.removeprefix("https://") + "/relay",
            language=lines.CODE,
            hints=lines.HINTS,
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
        sid = str(form.get("CallSid", ""))
        call = hub.calls.get(sid)
        if call:
            await call.hung_up()
        if form.get("SessionStatus") != "failed" and (dial := hub.handovers.dial(sid)):
            return xml(dial)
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
        return {"number": cfg.twilio_number, "browserCalls": cfg.browser_calls, "callMe": list(cfg.call_me) if cfg.calls_back else []}

    @app.post("/api/call-me")
    async def call_me(request: Request):
        """Halo phones a visitor. Everything that keeps this from being misused is in callme.py."""
        if not cfg.calls_back or not same_site(request):
            return JSONResponse({"error": "off"}, 404)
        try:
            body = await request.json()
            number, place, lang = str(body["number"])[:40], str(body.get("site", ""))[:32], "id" if body.get("lang") == "id" else "en"
        except (ValueError, KeyError, TypeError, AttributeError):
            return JSONResponse({"error": "number"}, 400)
        if calls_back.full(visitor(request)):
            return JSONResponse({"error": "later"}, 429)
        await hub.place_for(visitor(request), place)
        if why := hub.room():
            return JSONResponse({"error": why}, 503)
        seat, why = await hub.callme.ring(number, place, lang)
        if why not in ("number", "country"):  # a typing mistake costs nothing
            calls_back.add(visitor(request))
        return {"seat": seat} if seat else JSONResponse({"error": why}, 400 if why in ("number", "country") else 429 if why in ("again", "soon", "today") else 502)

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
            asked = hub.callme.seated(seat)
            if asked and not call:
                await ws.send_json({"type": "ringing"})
            for _ in range(250 if asked else 150 if seat and not code else 0):  # the phone, or the browser, may still be ringing
                if call or asked and asked.state not in ("ringing", "answered"):
                    break
                await asyncio.sleep(0.2)
                call = hub.watched(seat=seat)
            if asked and not call:
                await ws.send_json({"type": "missed", "why": asked.state if asked.state in ("busy", "no-answer") else "failed"})
                return await ws.close()
            if not call:
                wrong_codes.add(who)
                wrong_codes_all.add("all")
                await ws.send_json({"type": "unknown"})
                return await ws.close()
            call.watchers += 1
            try:
                await asyncio.gather(_show(ws, call), _listen(ws, call))
            finally:
                call.watchers -= 1
        except (WebSocketDisconnect, asyncio.TimeoutError, ValueError, AttributeError, RuntimeError):
            pass

    @app.websocket("/type")
    async def typed(ws: WebSocket):
        """Works without Twilio, a microphone or a phone, so nobody is ever locked out of the training."""
        if not same_site(ws):
            return await ws.close(1008)
        await ws.accept()
        await hub.place_for(visitor(ws), ws.query_params.get("site"))
        call = None if typed_calls.full(visitor(ws)) else hub.open_typed(ws.query_params.get("site"))
        if not call:
            await ws.send_json({"type": "wait"})
            return await ws.close()
        typed_calls.add(visitor(ws))

        async def nobody(_message: dict):  # there is no phone line; the website shows and speaks the events
            pass

        try:
            await call.attach(nobody)
            await asyncio.gather(_show(ws, call), _listen(ws, call))
        except (WebSocketDisconnect, ValueError, AttributeError, RuntimeError):
            pass
        finally:
            await call.finish()

    async def _show(ws: WebSocket, call):
        """Ten times a second: where the drone is, and what was said and flown since the last message."""
        sent = 0
        while (call.code or call.typed) and not call.real and not call.ended.is_set():
            fresh = call.events[sent:]
            sent += len(fresh)
            await ws.send_json({"type": "live", "at": round(time.monotonic() * 1000), "drone": call.snapshot(), "events": fresh})
            await asyncio.sleep(0.1)
        await ws.send_json({"type": "ended", "events": [] if call.real else call.events[sent:]})
        await ws.close()

    async def _listen(ws: WebSocket, call):
        while True:
            m = json.loads(await ws.receive_text())
            if call.typed and m.get("type") == "say":
                await call.receive({"type": "prompt", "voicePrompt": str(m.get("text", ""))[:200], "last": True})
                await asyncio.sleep(0.1)  # nobody types faster; a script must not keep the server busy
            elif call.typed and m.get("type") == "language":
                await call._switch()
                if call.role == "resident":
                    await call._say_all(call.talk.question(call.lines))
                await asyncio.sleep(0.1)
            elif call.typed and m.get("type") == "key":
                await call.receive({"type": "dtmf", "digit": str(m.get("digit", ""))[:1]})
                await asyncio.sleep(0.05)
            elif m.get("type") == "land" and (call.code or call.typed) and not call.real:
                call.log("viewer", "Land")
                await call.land()

    add_handovers(app, hub.handovers, signed)

    # ---- the control room, on its own ----------------------------------------------------------------------

    add_lands(app, hub.lands, visitor, same_site, Limiter)
    rooms = add_control_room(app, cfg, visitor, same_site, Limiter, hub.place_for)
    accounts = add_accounts(app, cfg, visitor, same_site, Limiter, hub.lands)
    add_admin(app, hub, visitor, same_site, Limiter, accounts)

    @app.get("/healthz")
    async def healthz():
        return {"ok": True, "calls": len(hub.calls), "rooms": len(rooms.open_rooms)}

    if WEB.is_dir():
        app.mount("/", StaticFiles(directory=WEB, html=True), name="web")
    return app
