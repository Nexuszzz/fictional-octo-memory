"""Everything that outlives a single call: tickets, view codes, the daily budget, the one real drone and a real alarm."""
from __future__ import annotations

import asyncio
import hmac
import json
import math
import os
import secrets
import time
from collections import defaultdict, deque
from datetime import datetime, timezone
from pathlib import Path

from .anywhere import Lands, NoLand
from .brain import Brain
from .call import Call
from .callme import CallMe
from .config import Config
from .dialer import Dialer, load_village
from .drone import AppDrone
from .handover import Handovers
from .incident import Incident
from .land import SITES, site
from .line import Line
from .person_call import PersonCall


class WebBrain:
    """The model for visitors who train without a phone. No phone bill limits them, so their requests are counted.

    When they are used up, it is as if no model were set: fixed sentences and labelled training descriptions."""

    PER_CALL = 12

    def __init__(self, hub: Hub):
        self._hub, self._left = hub, self.PER_CALL * (5 if hub.cfg.llm_provider == "local" else 1)

    def __bool__(self) -> bool:
        return self._left > 0 and self._hub.web_ai_left() > 0

    def _count(self):
        self._left -= 1
        self._hub.web_ai_used += 1
        return self._hub.brain

    def decide(self, *args):
        return self._count().decide(*args)

    def see(self, *args):
        return self._count().see(*args)

    @property
    def eyes(self) -> bool:
        return getattr(self._hub.brain, "eyes", True)

    def listen(self, *args):
        return self._count().listen(*args)


class Hub:
    def __init__(self, cfg: Config, brain=None, now=time.monotonic):
        self.cfg, self.now = cfg, now
        self.brain = brain or (Brain(cfg) if cfg.ai else None)
        self.calls: dict[str, Line] = {}
        self.handovers, self.callme = Handovers(cfg, now), CallMe(cfg, now)
        self.codes: dict[str, Call] = {}
        self.seats: dict[str, str] = {}  # seat of a browser caller -> call id
        self.app = AppDrone(cfg.app_timeout, now)
        self._app_user: Call | None = None
        self._tickets: dict[str, tuple[str, str, float, str]] = {}  # call id -> (secret, caller, until, training site)
        self._pin_misses: dict[str, deque] = defaultdict(deque)
        self._day, self._used = self._today(), 0.0
        self.web_ai_used, self._web_ai_day = 0, self._day
        self._load_usage()
        self.village = load_village(cfg.village_file) if cfg.live_calls else None
        self.dialer = Dialer(cfg) if self.village else None
        self.live: Incident | None = None
        self.lands = Lands()  # places that visitors chose on the map
        self.site = site(cfg.training_site)  # where trainings take place unless the website asks for another place
        self._live_task: asyncio.Task | None = None

    # ---- letting a call in -------------------------------------------------------------------------------

    def admit(self, sid: str, caller: str, seat: str = "", training_site: str = "") -> tuple[str, str]:
        """(ticket, "") or ("", reason). The ticket opens the WebSocket of this call, once."""
        now = self.now()
        self._tickets = {k: v for k, v in self._tickets.items() if v[2] > now}
        if not self._serves_alarm(caller) and (why := self.room(sid)):  # training has limits; a real fire has none
            return "", why
        ticket = secrets.token_urlsafe(24)
        self._tickets[sid] = (ticket, caller, now + self.cfg.ticket_seconds, training_site)
        if seat:
            self.seats[seat] = sid
        return ticket, ""

    def room(self, sid: str = "") -> str:
        """Why no other training call can start now, or "". Every one of them costs money."""
        if self.minutes_used() >= self.cfg.daily_minutes:
            return "cap"
        return "full" if len(self._training()) + len(self._tickets.keys() - self.calls.keys() - {sid}) + self.callme.ringing >= self.cfg.max_calls else ""

    def open(self, sid: str, ticket: str, again: bool) -> Call | None:
        """The call behind a "setup" message, or None. A reconnect must show the ticket it came in with."""
        call = self.calls.get(sid)
        if call:
            return call if again and hmac.compare_digest(call.ticket, ticket) else None
        known = self._tickets.pop(sid, None)
        if not known or known[2] <= self.now() or not hmac.compare_digest(known[0], ticket):
            return None
        call = self._answer(sid, known[1], known[3])
        if not call:  # the alarm ended while the phone was ringing
            return None
        call.ticket = ticket
        self.calls[sid] = call
        return call

    def _answer(self, sid: str, caller: str, training_site: str = "") -> Line | None:
        """Who is calling decides what the call is. Unknown numbers, and every browser, get training."""
        if caller.startswith("person:"):  # we called them; the key was checked when Twilio asked for instructions
            _, purpose, person = caller.split(":", 2)
            if not self.live:
                return None
            who = self.live.homes[int(person)] if purpose == "resident" else self.live.crew[person]
            return PersonCall(self, sid, who.who, purpose, self.now)
        if caller.startswith("invited:"):  # we called them because they asked for it on the website
            key = caller.removeprefix("invited:")
            call = Call(self, sid, caller, self.brain, self.now, site=self.place(training_site), invited=key)
            call.lang = self.callme.asked[key].lang
            return call
        if self.village and self.live and caller in self.cfg.leaders:
            return Call(self, sid, caller, self.brain, self.now, self.live)
        home = self._home_of(caller)
        if home:
            return PersonCall(self, sid, home, "resident" if self.live else "report", self.now)
        return Call(self, sid, caller, self.brain, self.now, site=self.place(training_site))

    def _home_of(self, caller: str):
        return next((h for h in self.village.homes if caller in h.phones), None) if self.village else None

    def _serves_alarm(self, caller: str) -> bool:
        return self.village is not None and (caller.startswith("person:") or caller in self.cfg.leaders and self.live is not None or self._home_of(caller) is not None)

    def _training(self) -> list[Call]:
        """Training by phone: this is what costs money."""
        return [c for c in self.calls.values() if isinstance(c, Call) and not c.live and not c.typed]

    def open_typed(self, place: str | None = None) -> Call | None:
        """Training on the website without a phone. The same server code, only typed instead of spoken. ``place`` is one of land.SITES, or a land that was made before."""
        if sum(1 for c in self.calls.values() if isinstance(c, Call) and c.typed) >= self.cfg.max_typed:
            return None
        call = Call(self, "web-" + secrets.token_hex(8), "", WebBrain(self) if self.brain else None, self.now, typed=True, site=self.place(place))
        self.calls[call.sid] = call
        return call

    def place(self, name: str | None) -> dict | None:
        """Where a training takes place, as far as this server knows it already."""
        return SITES.get(name or "") or self.lands.known(name)

    async def place_for(self, who: str, name: str | None) -> dict | None:
        """The same for a visitor of the website, who may also come to a place that this server has forgotten."""
        try:
            return SITES.get(name or "") or (await self.lands.ask(name or "", who)).land
        except NoLand:
            return None

    def forget(self, call: Line) -> None:
        if self.calls.pop(call.sid, None) and isinstance(call, Call) and not call.live and not call.typed:
            self.minutes_used()
            self._used += self._minutes(call)
            self._save_usage()
        self.seats = {k: v for k, v in self.seats.items() if v != call.sid}
        if isinstance(call, Call):
            self.drop_code(call)
            self.release_app(call)

    # ---- a real alarm ------------------------------------------------------------------------------------

    def start_live(self, node: int | None = None, confirmed: bool = False, drill: bool = False) -> Incident | None:
        """Call the homes on the list. Their answers decide whether the crew is called, unless the alarm is confirmed."""
        if not self.village:
            return None
        if self.live and self.live.drill and not drill:  # a real sign during a drill: start again, for real
            self.end_live()
        if self.live and not self.live.closed:  # one alarm, one list
            if confirmed and not self.live.confirmed:
                self.live.confirmed = True
                self.live.more(0)
            return self.live
        self.live = Incident(self.village, self.dialer, node if node in self.village.nodes else None, confirmed, self.now, pace=1 / self.cfg.calls_per_second)
        self.live.drill = drill
        self._live_task = asyncio.create_task(self.live.run())
        return self.live

    def end_live(self) -> None:
        if self.live:
            self.live.close()
            self.live = None

    # ---- view codes --------------------------------------------------------------------------------------

    def new_code(self, call: Call) -> str:
        while True:
            code = f"{secrets.randbelow(10_000):04d}"
            if code not in self.codes:
                self.codes[code] = call
                return code

    def drop_code(self, call: Call) -> None:
        if call.code:
            self.codes.pop(call.code, None)
            call.code = None

    def watched(self, code: str = "", seat: str = "") -> Call | None:
        """The training call behind a view code. A call on the real drone has no code, so it is never found."""
        call = self.codes.get(code) if code else self.calls.get(self.seats.get(seat, ""))
        return call if isinstance(call, Call) and call.code and not call.live and not call.real else None

    # ---- the real drone ----------------------------------------------------------------------------------

    def take_app(self, call: Call) -> bool:
        if self._app_user not in (None, call):
            return False
        self._app_user = call
        return True

    def release_app(self, call: Call) -> None:
        if self._app_user is call:
            self._app_user = None

    def pin_failed(self, caller: str) -> None:
        self._pin_misses[caller].append(self.now())

    def pin_locked(self, caller: str) -> bool:
        """Three wrong PINs lock a number for an hour, also across calls."""
        misses = self._pin_misses[caller]
        while misses and self.now() - misses[0] > 3600:
            misses.popleft()
        return len(misses) >= 3

    # ---- budget ------------------------------------------------------------------------------------------

    def _minutes(self, call: Call) -> int:
        return max(1, math.ceil((self.now() - call.started) / 60))  # Twilio bills started minutes

    @staticmethod
    def _today() -> str:
        return datetime.now(timezone.utc).date().isoformat()

    def web_ai_left(self) -> int:
        if self._web_ai_day != self._today():
            self._web_ai_day, self.web_ai_used = self._today(), 0
        return self.cfg.web_ai_per_day - self.web_ai_used

    def minutes_used(self) -> float:
        if self._day != self._today():
            self._day, self._used = self._today(), 0.0
        return self._used + sum(self._minutes(c) for c in self._training())

    def _load_usage(self) -> None:
        if self.cfg.usage_file:
            try:
                saved = json.loads(Path(self.cfg.usage_file).read_text())
                if saved.get("day") == self._day:
                    self._used = float(saved.get("minutes", 0))
            except (OSError, ValueError, AttributeError):
                pass

    def _save_usage(self) -> None:
        if self.cfg.usage_file:
            path = Path(self.cfg.usage_file)
            part = path.with_suffix(".part")
            part.write_text(json.dumps({"day": self._day, "minutes": self._used}))
            os.replace(part, path)

    # ---- the clock ---------------------------------------------------------------------------------------

    async def run(self) -> None:
        """The clock of every call. A slow call only delays itself."""
        ticks: dict[Line, asyncio.Task] = {}
        while True:
            ticks = {c: t for c, t in ticks.items() if not t.done()}
            for call in self.calls.values():
                if call not in ticks:
                    ticks[call] = asyncio.create_task(self._tick(call))
            await asyncio.sleep(0.1)

    @staticmethod
    async def _tick(call: Line) -> None:
        try:
            await call.tick()
        except Exception as error:
            print(f"tick failed: {type(error).__name__}", flush=True)

    async def beats(self) -> None:
        """One beat per second to the app. When they stop coming, the app lands the drone by itself."""
        while True:
            try:
                await asyncio.wait_for(self.app.beat(), 1)
            except Exception:
                self.app.detach()
            await asyncio.sleep(1)

    async def close(self) -> None:
        """Server shutdown: put every drone on the ground first."""
        self.end_live()
        flights = [c for c in self.calls.values() if isinstance(c, Call)]
        for call in flights:
            await call.finish("lost")
        for call in flights:
            try:
                await asyncio.wait_for(call.ended.wait(), 8)
            except asyncio.TimeoutError:
                pass
        if self.dialer:
            await self.dialer.close()
        await self.callme.close()
        if self.brain and hasattr(self.brain, "close"):
            await self.brain.close()
