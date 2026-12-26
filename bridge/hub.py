"""Everything that outlives a single call: tickets, view codes, the daily budget and the one real drone."""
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
from .drone import AppDrone


class Hub:
    def __init__(self, cfg: Config, brain=None, now=time.monotonic):
        self.cfg, self.now = cfg, now
        self.brain = brain or (Brain(cfg) if cfg.ai else None)
        self.calls: dict[str, Call] = {}
        self.codes: dict[str, Call] = {}
        self.seats: dict[str, str] = {}  # seat of a browser caller -> call id
        self.app = AppDrone(cfg.app_timeout, now)
        self._app_user: Call | None = None
        self._tickets: dict[str, tuple[str, str, float]] = {}  # call id -> (secret, caller, until)
        self._pin_misses: dict[str, deque] = defaultdict(deque)
        self._day, self._used = self._today(), 0.0
        self._load_usage()

    # ---- letting a call in -------------------------------------------------------------------------------

    def admit(self, sid: str, caller: str, seat: str = "") -> tuple[str, str]:
        """(ticket, "") or ("", reason). The ticket opens the WebSocket of this call, once."""
        now = self.now()
        self._tickets = {k: v for k, v in self._tickets.items() if v[2] > now}
        if self.minutes_used() >= self.cfg.daily_minutes:
            return "", "cap"
        if len(self.calls) + len(self._tickets.keys() - self.calls.keys() - {sid}) >= self.cfg.max_calls:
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
        call = Call(self, sid, known[1], self.brain, self.now)
        call.ticket = ticket
        self.calls[sid] = call
        return call

    def forget(self, call: Call) -> None:
        if self.calls.pop(call.sid, None):
            self.minutes_used()
            self._used += self._minutes(call)
            self._save_usage()
        self.seats = {k: v for k, v in self.seats.items() if v != call.sid}
        self.drop_code(call)
        self.release_app(call)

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
        return call if call and call.code and not call.real else None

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

    def minutes_used(self) -> float:
        if self._day != self._today():
            self._day, self._used = self._today(), 0.0
        return self._used + sum(self._minutes(c) for c in self.calls.values())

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
        ticks: dict[Call, asyncio.Task] = {}
        while True:
            ticks = {c: t for c, t in ticks.items() if not t.done()}
            for call in self.calls.values():
                if call not in ticks:
                    ticks[call] = asyncio.create_task(self._tick(call))
            await asyncio.sleep(0.1)

    @staticmethod
    async def _tick(call: Call) -> None:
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
        for call in list(self.calls.values()):
            await call.finish("lost")
        for call in list(self.calls.values()):
            try:
                await asyncio.wait_for(call.ended.wait(), 8)
            except asyncio.TimeoutError:
                pass
        if self.brain and hasattr(self.brain, "close"):
            await self.brain.close()
