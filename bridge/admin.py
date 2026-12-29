"""Admin mode: the duty officer's desk.

  WS   /desk              {"mode": "training"}: a village of one's own to try the desk. Nobody is called.
                          {"mode": "own"}: the same with the village of one's account, see accounts.py
                          {"mode": "real"}: the real village, only after signing in
  POST /api/admin/login   {"password": ...} -> a session cookie, for twelve hours
  POST /api/admin/logout
  GET  /api/admin/me      {"set": is there a password at all, "in": are you signed in}

The desk starts and ends alarms and drills, calls more helpers, passes on messages and shows who said what. It cannot
fly a drone, it cannot dial a number that is not on the village list, and it never shows a whole phone number.
"""
from __future__ import annotations

import asyncio
import hashlib
import hmac
import json
import secrets
import time

from fastapi import FastAPI, Request, WebSocket, WebSocketDisconnect
from fastapi.responses import JSONResponse, Response

from . import lines_en
from .accounts import COOKIE as ACCOUNT, Accounts
from .brain import BrainError
from .hub import Hub, WebBrain
from .incident import Incident
from .person_call import PersonCall
from .training import answers, neighbours, own, village

COOKIE, STAY = "halo_admin", 12 * 3600
MAX_TRAINING = 20


def masked(phone: str) -> str:
    return "\u2022\u2022\u2022 " + phone[-3:]


class Desk:
    """One open desk. ``real`` works on the village that everybody shares, training on a village of its own."""

    def __init__(self, hub: Hub, real: bool, site: dict | None = None, now=time.monotonic, drawn: dict | None = None):
        """``drawn`` is the village of an account. It is only ever practised with."""
        self.hub, self.real, self.now, self.drawn = hub, real, now, not real and drawn is not None
        site = own(drawn) if self.drawn else site
        self.site = site or hub.site
        self.own = None if real else village(self.site)
        self.brain = hub.brain if real else WebBrain(hub) if hub.brain else None
        self._incident: Incident | None = None
        self._task: asyncio.Task | None = None
        self._sending: set[asyncio.Task] = set()

    @property
    def village(self):
        return self.hub.village if self.real else self.own

    @property
    def incident(self) -> Incident | None:
        return self.hub.live if self.real else self._incident

    def close(self) -> None:
        if self._incident:
            self._incident.close()

    # ---- what the desk can do ------------------------------------------------------------------------------

    async def do(self, m: dict) -> dict | None:
        """Returns an answer for this desk alone, if there is one. Whatever it does not know, it ignores."""
        what, i = m.get("do"), self.incident
        if what == "alarm":
            self._start(m.get("node"), m.get("confirmed") is True, m.get("drill") is True)
        elif what == "wind" and self._degrees(m.get("from")):
            self.village.wind_from = m["from"] % 360
        elif what == "hear":
            return await self._try_ear(str(m.get("text", ""))[:300], "id" if m.get("lang") == "id" else "en")
        elif not i or i.closed:
            return None
        elif what == "more" and not i.stopped:
            i.more(1)
        elif what == "tell" and str(m.get("text", "")).strip():
            task = asyncio.create_task(i.message(" ".join(str(m["text"]).split())[:200]))
            self._sending.add(task)
            task.add_done_callback(self._sending.discard)
        elif what == "over" and m.get("sure") is True:
            self._end()
        return None

    @staticmethod
    def _degrees(v) -> bool:
        return isinstance(v, (int, float)) and not isinstance(v, bool) and -360 <= v <= 360

    def _start(self, node, confirmed: bool, drill: bool) -> None:
        node = node if isinstance(node, int) and node in self.village.nodes else None
        if self.real:
            self.hub.start_live(node, confirmed, drill)
            return
        self.close()
        cfg = self.hub.cfg
        self._incident = Incident(self.own, neighbours(land=self.site, script=answers(self.site, node) if self.drawn or self.site.get("made") else None), node, confirmed, self.now, cfg.sim_speed, minute=cfg.training_minute)
        self._task = asyncio.create_task(self._incident.run())

    def _end(self) -> None:
        if self.real:
            self.hub.end_live()
        elif self._incident:
            self._incident.close()

    async def _try_ear(self, text: str, lang: str) -> dict:
        """Say a sentence as a resident would, and see what the model makes of it."""
        from .line import LANGUAGES
        t = LANGUAGES[lang][1]
        if not text.strip() or not self.brain:
            return {"type": "ear", "text": text, "facts": [], "why": "no model" if text.strip() else ""}
        began = time.perf_counter()
        try:
            heard = await asyncio.wait_for(self.brain.listen("resident", text, t.TEXT["w_smoke"], t.NAME, {p: t.place(p) for p in self.village.places}), 20)
        except (BrainError, asyncio.TimeoutError):
            return {"type": "ear", "text": text, "facts": [], "why": "slow"}
        return {"type": "ear", "text": text, "facts": t.facts(heard), "seconds": round(time.perf_counter() - began, 2)}

    # ---- what the desk shows -------------------------------------------------------------------------------

    def place(self) -> dict:
        v = self.village
        phones = lambda who: [masked(p) for p in who.phones]
        return {
            "type": "village", "real": self.real, "own": self.drawn, "name": "Your village" if self.real else self.site["name"], "site": "" if self.real else self.site.get("id", ""), "box": v.box,
            "homes": [{"n": h.n, "x": h.x, "y": h.y, "faces": h.faces, "phones": phones(h)} for h in v.homes],
            "crew": [{"name": c.name, "away": c.away, "pump": c.pump, "phones": phones(c)} for c in v.crew],
            "places": [{"id": p, "name": lines_en.place(p), "x": x, "y": y} for p, (x, y) in v.places.items()],
            "nodes": [{"id": n, "x": x, "y": y} for n, (x, y) in v.nodes.items()],
        }

    def state(self, since: int) -> dict:
        i, hub, cfg = self.incident, self.hub, self.hub.cfg
        brain = hub.brain
        out = {
            "type": "desk", "wind": self.village.wind_from, "alarm": None,
            "system": {"model": getattr(brain, "model", "") if brain else "", "local": cfg.llm_provider == "local", "minutes": hub.minutes_used(), "cap": cfg.daily_minutes, "number": cfg.twilio_number,
                       "calls": len(hub._training()), "dialer": hub.dialer is not None, "app": hub.app.online if self.real else None},
        }
        if i:
            place, meters, degrees = i.nearest_place()
            out["alarm"] = {
                **i.public(), "seconds": round(self.now() - i.started), "node": i.node, "confirmed": i.confirmed, "drill": i.drill, "over": i.closed or i.stopped, "messages": i.messages,
                "near": {"place": lines_en.place(place), "meters": round(meters), "degrees": round(degrees)}, "journal": i.journal[since:],
            }
            if self.real:
                out["alarm"]["calls"] = [self._call(c) for c in hub.calls.values() if isinstance(c, PersonCall)]
        return out

    @staticmethod
    def _call(c: PersonCall) -> dict:
        who = f"House {c.who.n}" if hasattr(c.who, "n") else c.who.name
        return {"who": who, "purpose": c.purpose, "said": [{"who": e["who"], "text": e["text"]} for e in c.events[-3:]]}


class Door:
    """The password and who is signed in. Sessions live in memory, so a restart signs everybody out."""

    def __init__(self, password: str, now=time.monotonic):
        self._hash = hashlib.sha256(password.encode()).digest() if password else b""
        self._now, self._sessions = now, {}

    @property
    def set(self) -> bool:
        return bool(self._hash)

    def open(self, password: str) -> str | None:
        if not self.set or not hmac.compare_digest(hashlib.sha256(password.encode()).digest(), self._hash):
            return None
        key = secrets.token_urlsafe(32)
        self._sessions[key] = self._now() + STAY
        return key

    def inside(self, key: str | None) -> bool:
        self._sessions = {k: t for k, t in self._sessions.items() if t > self._now()}
        return bool(key) and key in self._sessions

    def leave(self, key: str | None) -> None:
        self._sessions.pop(key or "", None)


def add_admin(app: FastAPI, hub: Hub, visitor, same_site, limiter, accounts: Accounts) -> Door:
    cfg = hub.cfg
    door, wrong, wrong_all, trying = Door(cfg.admin_password), limiter(5, 600), limiter(40, 600), limiter(40, 3600)
    desks: set[Desk] = set()

    @app.get("/api/admin/me")
    async def me(request: Request):
        return {"set": door.set and hub.village is not None, "in": door.inside(request.cookies.get(COOKIE))}

    @app.post("/api/admin/login")
    async def login(request: Request):
        who = visitor(request)
        if not same_site(request) or not door.set:
            return JSONResponse({"error": "off"}, 404)
        if wrong.full(who) or wrong_all.full("all"):
            return JSONResponse({"error": "later"}, 429)
        try:
            key = door.open(str((await request.json()).get("password", ""))[:200])
        except (ValueError, AttributeError):
            key = None
        if not key:
            wrong.add(who)
            wrong_all.add("all")
            return JSONResponse({"error": "wrong"}, 403)
        answer = JSONResponse({"in": True})
        answer.set_cookie(COOKIE, key, max_age=STAY, httponly=True, samesite="strict", secure=cfg.public_url.startswith("https://") and request.url.hostname not in ("localhost", "127.0.0.1"))
        return answer

    @app.post("/api/admin/logout")
    async def logout(request: Request):
        if same_site(request):
            door.leave(request.cookies.get(COOKIE))
        answer = Response(status_code=204)
        answer.delete_cookie(COOKIE)
        return answer

    @app.websocket("/desk")
    async def desk(ws: WebSocket):
        if not same_site(ws):
            return await ws.close(1008)
        await ws.accept()
        key, d = ws.cookies.get(COOKIE), None
        try:
            hello = json.loads(await asyncio.wait_for(ws.receive_text(), 10))
            real = isinstance(hello, dict) and hello.get("mode") == "real"
            if real and not (door.inside(key) and hub.village):
                await ws.send_json({"type": "locked"})
                return await ws.close()
            mine = isinstance(hello, dict) and hello.get("mode") == "own"
            me = accounts.who(ws.cookies.get(ACCOUNT)) if mine else None
            if mine and not (me and me["village"]):
                await ws.send_json({"type": "locked"})
                return await ws.close()
            if not real and (trying.full(visitor(ws)) or sum(not x.real for x in desks) >= MAX_TRAINING):
                await ws.send_json({"type": "wait"})
                return await ws.close()
            if not real:
                trying.add(visitor(ws))
            d = Desk(hub, real, await hub.place_for(visitor(ws), str(hello.get("site", ""))) if isinstance(hello, dict) and not real and not mine else None, drawn=me["village"] if me else None)
            desks.add(d)
            await ws.send_json(d.place())

            def welcome() -> bool:  # signing out closes every desk of that session
                return door.inside(key) if real else not mine or accounts.who(ws.cookies.get(ACCOUNT)) is not None

            async def show():
                told, shown = 0, None
                while welcome():
                    if shown is not d.incident:
                        told, shown = 0, d.incident
                    state = d.state(told)
                    if state["alarm"]:
                        told += len(state["alarm"]["journal"])
                    await ws.send_json(state)
                    await asyncio.sleep(0.25)
                await ws.send_json({"type": "locked"})
                await ws.close()

            async def hear():
                while True:
                    m = json.loads(await ws.receive_text())
                    if isinstance(m, dict) and welcome():
                        answer = await d.do(m)
                        if answer:
                            await ws.send_json(answer)
                    await asyncio.sleep(0.05)

            tasks = [asyncio.ensure_future(show()), asyncio.ensure_future(hear())]
            try:
                await asyncio.wait(tasks, return_when=asyncio.FIRST_COMPLETED)
            finally:
                for t in tasks:
                    t.cancel()
                for error in await asyncio.gather(*tasks, return_exceptions=True):
                    if error and not isinstance(error, (asyncio.CancelledError, WebSocketDisconnect, ValueError, RuntimeError)):
                        print(f"the desk failed: {type(error).__name__}", flush=True)  # a mistake of ours: say so
        except (WebSocketDisconnect, asyncio.TimeoutError, ValueError, RuntimeError):
            pass
        finally:
            if d:
                desks.discard(d)
                d.close()

    return door
