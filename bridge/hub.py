"""Everything that outlives a single call: tickets, view codes, the daily budget, the one real drone and a real fire."""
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

from .brain import Brain
from .call import Call
from .config import Config
from .dialer import Dialer, load_homes
from .drone import AppDrone
from .home_call import HomeCall
from .incident import Incident
from .line import Line


class WebBrain:
    """The model for visitors who train without a phone. No phone bill limits them, so their requests are counted.

    When they are used up, it is as if no model were set: fixed sentences and labelled training descriptions."""

    PER_CALL = 12

    def __init__(self, hub: Hub):
        self._hub, self._left = hub, self.PER_CALL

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

    def listen(self, *args):
        return self._count().listen(*args)


class Hub:
    def __init__(self, cfg: Config, brain=None, now=time.monotonic):
        self.cfg, self.now = cfg, now
        self.brain = brain or (Brain(cfg) if cfg.ai else None)
        self.calls: dict[str, Line] = {}
        self.codes: dict[str, Call] = {}
        self.seats: dict[str, str] = {}  # seat of a browser caller -> call id
        self.app = AppDrone(cfg.app_timeout, now)
        self._app_user: Call | None = None
        self._tickets: dict[str, tuple[str, str, float]] = {}  # call id -> (secret, caller, until)
        self._pin_misses: dict[str, deque] = defaultdict(deque)
        self._day, self._used = self._today(), 0.0
        self.web_ai_used, self._web_ai_day = 0, self._day
        self._load_usage()
        self.homes = load_homes(cfg.homes_file) if cfg.live_calls else []
        self.dialer = Dialer(cfg) if self.homes else None
        self.live: Incident | None = None
        self._live_task: asyncio.Task | None = None
        self._checking: asyncio.Task | None = None
        self.verdict: bool | None = None  # what the warden said about the last unconfirmed alarm

    # ---- letting a call in -------------------------------------------------------------------------------

    def admit(self, sid: str, caller: str, seat: str = "") -> tuple[str, str]:
        """(ticket, "") or ("", reason). The ticket opens the WebSocket of this call, once."""
        now = self.now()
        self._tickets = {k: v for k, v in self._tickets.items() if v[2] > now}
        if not self._serves_fire(caller):  # training has limits; a real fire has none
            if self.minutes_used() >= self.cfg.daily_minutes:
                return "", "cap"
            if len(self._training()) + len(self._tickets.keys() - self.calls.keys() - {sid}) >= self.cfg.max_calls:
                return "", "full"
        ticket = secrets.token_urlsafe(24)
        self._tickets[sid] = (ticket, caller, now + self.cfg.ticket_seconds)
        if seat:
            self.seats[seat] = sid
        return ticket, ""

    def open(self, sid: str, ticket: str, again: bool) -> Call | None:
        """The call behind a "setup" message, or None. A reconnect must show the ticket it came in with."""
        call = self.calls.get(sid)
        if call:
            return call if again and hmac.compare_digest(call.ticket, ticket) else None
        known = self._tickets.pop(sid, None)
        if not known or known[2] <= self.now() or not hmac.compare_digest(known[0], ticket):
            return None
        call = self._answer(sid, known[1])
        call.ticket = ticket
        self.calls[sid] = call
        return call

    def _answer(self, sid: str, caller: str) -> Line:
        """Who is calling decides what the call is. Unknown numbers, and every browser, get training."""
        if caller.startswith("home:"):  # we called them; the key was checked when Twilio asked for instructions
            _, n, purpose = caller.split(":")
            return HomeCall(self, sid, self._home(int(n)), purpose, self.now)
        if self.homes and caller in self.cfg.responders and self.live:
            return Call(self, sid, caller, self.brain, self.now, self.live)
        home = next((h for h in self.homes if caller == h.phones[0]), None)
        if home:
            return HomeCall(self, sid, home, "resident" if self.live else "report", self.now)
        return Call(self, sid, caller, self.brain, self.now)

    def _home(self, n: int):
        return next(h for h in self.homes if h.n == n)

    def _serves_fire(self, caller: str) -> bool:
        return bool(self.homes) and (caller.startswith("home:") or caller in self.cfg.responders and self.live is not None or any(caller == h.phones[0] for h in self.homes))

    def _training(self) -> list[Call]:
        """Training by phone: this is what costs money."""
        return [c for c in self.calls.values() if isinstance(c, Call) and not c.live and not c.typed]

    def open_typed(self) -> Call | None:
        """Training on the website without a phone. The same server code, only typed instead of spoken."""
        if sum(1 for c in self.calls.values() if isinstance(c, Call) and c.typed) >= self.cfg.max_typed:
            return None
        call = Call(self, "web-" + secrets.token_hex(8), "", WebBrain(self) if self.brain else None, self.now, typed=True)
        self.calls[call.sid] = call
        return call

    def forget(self, call: Line) -> None:
        if self.calls.pop(call.sid, None) and isinstance(call, Call) and not call.live and not call.typed:
            self.minutes_used()
            self._used += self._minutes(call)
            self._save_usage()
        self.seats = {k: v for k, v in self.seats.items() if v != call.sid}
        if isinstance(call, Call):
            self.drop_code(call)
            self.release_app(call)

    # ---- a real fire -------------------------------------------------------------------------------------

    def start_live(self, fire: int, confirmed: bool) -> Incident | None:
        """Call every home on the list. An alarm nobody has confirmed goes to the warden first, for a few seconds."""
        if not self.homes or not any(h.n == fire for h in self.homes):
            return None
        if self.live and not self.live.closed:
            return self.live  # one fire, one list: a second alarm changes nothing
        if not confirmed and self.cfg.warden:
            if not self._checking or self._checking.done():
                self._checking = asyncio.create_task(self._ask_warden(fire))
            return None
        self.live = Incident(self.homes, fire, self.dialer, self.now, pace=1 / self.cfg.calls_per_second)
        self._live_task = asyncio.create_task(self.live.run())
        return self.live

    async def _ask_warden(self, fire: int) -> None:
        """Only a clear "false alarm" stops the calls. No answer, or no time, means: call everyone."""
        self.verdict = None
        ring = asyncio.create_task(self.dialer.ring(self.cfg.warden, fire, "warden"))
        end = self.now() + self.cfg.warden_wait
        while self.now() < end and not ring.done() and self.verdict is None:
            await asyncio.sleep(0.1)
        if self.verdict is not False:
            self.start_live(fire, confirmed=True)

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
        if self.brain and hasattr(self.brain, "close"):
            await self.brain.close()
