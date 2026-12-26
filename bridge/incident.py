"""One fire: which homes have been reached, who is out, who is not.

Two rules hold everywhere:
  * A home counts as out only after a person said so. No answer, a machine, silence or a dropped call all mean
    "may still be inside".
  * Danger can be raised by anyone, also by the language model. It can only be lowered by somebody at the home
    or by a firefighter.
"""
from __future__ import annotations

import asyncio
import math
import time
from dataclasses import dataclass, field
from enum import Enum

from . import alley

ROUNDS = 3  # how often a home that nobody answers for is called again
PAUSE = 12  # seconds before calling again


class Status(str, Enum):
    WAITING = "waiting"  # not called yet
    CALLING = "calling"
    OUT = "out"
    AWAY = "away"  # nobody was home when the fire started
    INSIDE = "inside"  # someone is inside and can probably walk
    HELP = "help"  # someone is inside and cannot get out alone
    SILENT = "no_answer"  # called, but nobody could say who is out

    @property
    def closed(self) -> bool:
        return self in (Status.OUT, Status.AWAY)


# What a firefighter should hear first.
URGENCY = {Status.HELP: 0, Status.INSIDE: 1, Status.SILENT: 2, Status.CALLING: 3, Status.WAITING: 4}


@dataclass(frozen=True)
class Home:
    n: int
    x: float
    y: float
    people: int
    needs: str = ""  # "", cannot_walk, cannot_hear
    door: str = ""  # "", outward
    phones: tuple[str, ...] = field(default=(), repr=False)  # the home first, then family or a neighbour


@dataclass
class Entry:
    home: Home
    status: Status = Status.WAITING
    inside: int | None = None
    room: str = ""  # in the resident's own words
    by: str = ""  # resident, neighbor, firefighter
    tries: int = 0


def training_homes() -> list[Home]:
    return [Home(h["n"], h["x"], h["y"], h["people"], h.get("needs", ""), h.get("door", "")) for h in alley.ALLEY["homes"]]


class Incident:
    def __init__(self, homes: list[Home], fire: int, ringer, now=time.monotonic, speed: float = 1.0, pace: float = 1.0):
        self.entries = {h.n: Entry(h) for h in homes}
        self.fire, self.ringer, self.now, self.speed, self.pace = fire, ringer, now, speed, pace
        self.started = now()
        self.closed = False
        self._tasks: list[asyncio.Task] = []

    # ---- calling -----------------------------------------------------------------------------------------

    def order(self) -> list[Home]:
        """The burning home, then people who cannot leave alone, then the nearest. All others follow by distance."""
        at = self.entries[self.fire].home

        def key(h: Home):
            distance = math.hypot(h.x - at.x, h.y - at.y)
            return (h.n != self.fire, distance - (600 if h.needs else 0), h.n)

        return sorted((e.home for e in self.entries.values()), key=key)

    async def run(self) -> None:
        """Start one call per ``pace`` seconds; each home is then followed up on its own."""
        for home in self.order():
            if self.closed:
                break
            self._tasks.append(asyncio.create_task(self._reach(self.entries[home.n])))
            await asyncio.sleep(self.pace / self.speed)
        await asyncio.gather(*self._tasks, return_exceptions=True)

    async def _reach(self, e: Entry) -> None:
        """Call until somebody can say who is out: the home, then its other contacts, then again."""
        for attempt in range(ROUNDS * max(1, len(e.home.phones))):
            if self.closed or e.status in (Status.OUT, Status.AWAY, Status.INSIDE, Status.HELP):
                return
            e.tries += 1
            if e.status in (Status.WAITING, Status.SILENT):
                e.status = Status.CALLING
            try:
                await self.ringer(self, e.home, attempt)
            except Exception as error:
                print(f"call failed: {type(error).__name__}", flush=True)
            if e.status == Status.CALLING:
                e.status = Status.SILENT
            if e.status != Status.SILENT:
                return
            if (attempt + 1) % max(1, len(e.home.phones)) == 0:
                await asyncio.sleep(PAUSE / self.speed)

    def close(self) -> None:
        self.closed = True
        for task in self._tasks:
            task.cancel()

    # ---- what people say ---------------------------------------------------------------------------------

    def report(self, n: int, status: Status, inside: int | None = None, room: str = "", by: str = "resident") -> None:
        """A person said something about a home. ``by`` "model" may raise the alarm but never close a home."""
        e = self.entries[n]
        if by == "model" and status.closed:
            return
        if status == Status.SILENT and e.status not in (Status.WAITING, Status.CALLING):
            return  # silence never overwrites what somebody has said
        if e.status == Status.HELP and status == Status.INSIDE:
            status = Status.HELP
        e.status, e.by = status, by
        if status.closed:
            e.inside, e.room = 0, ""
        else:
            # where only one person lives, "she is still inside" is one person
            e.inside = inside if inside is not None else e.inside or (1 if e.home.people == 1 else None)
            e.room = room or e.room

    # ---- what firefighters ask ---------------------------------------------------------------------------

    def open(self) -> list[Entry]:
        """Homes that are not known to be empty, the most urgent first."""
        at = self.entries[self.fire].home
        left = [e for e in self.entries.values() if not e.status.closed]
        return sorted(left, key=lambda e: (URGENCY[e.status], not e.home.needs, math.hypot(e.home.x - at.x, e.home.y - at.y)))

    def public(self) -> list[dict]:
        """For the website, in the order in which a firefighter hears them. No names and no phone numbers."""
        closed = sorted((e for e in self.entries.values() if e.status.closed), key=lambda e: e.home.n)
        return [{"n": e.home.n, "status": e.status.value, "people": e.home.people, "inside": e.inside, "room": e.room, "needs": e.home.needs,
                 "door": e.home.door, "by": e.by} for e in self.open() + closed]


def neighbours(script: dict | None = None, you: int | None = None):
    """The other people of the training alley. They answer, or do not, as alley.json says. Clearly simulated."""
    script = script or alley.ALLEY["script"]

    async def ring(incident: Incident, home: Home, attempt: int) -> None:
        if home.n == you:  # the caller plays this one: wait for what they say
            while incident.entries[home.n].status == Status.CALLING and not incident.closed:
                await asyncio.sleep(0.2 / incident.speed)
            return
        steps = script.get(str(home.n), [])
        step = steps[min(attempt, len(steps) - 1)] if steps else {"after": 5, "is": "no_answer"}
        await asyncio.sleep(step["after"] / incident.speed)
        incident.report(home.n, Status(step["is"]), step.get("inside"), step.get("room", ""), step.get("by", "resident"))

    return ring
