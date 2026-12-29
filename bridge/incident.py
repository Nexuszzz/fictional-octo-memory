"""One alarm in the peat: what the homes see, where the fire is, and who is coming to put it out.

Three rules hold everywhere:
  * Residents are asked what they see. They are never asked to go and look.
  * Silence, "no smoke" and the language model never end an alarm. Only a crew leader does, after a second yes.
  * The crew is called as far as it is needed, and as soon as one person sees smoke or the alarm is confirmed.
"""
from __future__ import annotations

import asyncio
import math
import time
from dataclasses import dataclass, field
from enum import Enum

from .locate import Fix, Search, Sight, bearing

ROUNDS = 3  # how often somebody who does not answer is called again
PAUSE = 12  # seconds before calling again


class Status(str, Enum):
    WAITING = "waiting"  # not called yet
    CALLING = "calling"
    SILENT = "no_answer"
    # homes
    SEES = "sees"
    SMELLS = "smells"
    CLEAR = "clear"  # neither sees nor smells smoke
    # crew
    COMING = "coming"
    CANNOT = "cannot"


WITNESS = (Status.SEES, Status.SMELLS, Status.CLEAR)


@dataclass(frozen=True)
class Home:
    n: int
    x: float  # meters
    y: float
    faces: float = 0  # the bearing one looks along from the front door
    phones: tuple[str, ...] = field(default=(), repr=False)


@dataclass(frozen=True)
class Helper:
    name: str
    away: int = 0  # minutes, used only to call the nearest first
    pump: bool = False
    phones: tuple[str, ...] = field(default=(), repr=False)


@dataclass  # not frozen: the wind turns
class Village:
    homes: list[Home]
    crew: list[Helper]
    places: dict[str, tuple[float, float]]
    nodes: dict[int, tuple[float, float]]
    wind_from: float | None = None
    people: int = 4  # how many are needed for a small peat fire
    pumps: int = 1

    @property
    def box(self) -> tuple[float, float, float, float]:
        points = [(h.x, h.y) for h in self.homes] + list(self.places.values()) + list(self.nodes.values())
        xs, ys = [p[0] for p in points], [p[1] for p in points]
        return min(xs), min(ys), max(xs), max(ys)


@dataclass(frozen=True)
class Way:
    """A direction as somebody said it: a place on the list, a compass bearing, or as seen from the front door."""
    kind: str  # place, compass, house
    value: str | float

    def bearing(self, home: Home, places: dict[str, tuple[float, float]]) -> float:
        if self.kind == "place":
            return bearing(home.x, home.y, *places[self.value])
        return (self.value + (home.faces if self.kind == "house" else 0)) % 360

    @property
    def spread(self) -> float:
        return {"place": 9, "compass": 14, "house": 20}[self.kind]


@dataclass
class Entry:
    who: Home | Helper
    status: Status = Status.WAITING
    tries: int = 0
    way: Way | None = None  # homes
    close: bool = False  # the fire is close to this home
    help: bool = False  # somebody there is trapped or hurt
    minutes: int | None = None  # crew: as they said it
    since: float = 0  # crew: when they said it
    pump: bool | None = None  # None: not asked yet
    told: int = 0  # crew: how many of the leader's messages they have heard


class Incident:
    def __init__(self, village: Village, ringer, node: int | None = None, confirmed: bool = False, now=time.monotonic, speed: float = 1.0, pace: float = 1.0, minute: float = 60):
        self.village, self.ringer, self.now, self.speed, self.pace = village, ringer, now, speed, pace
        self.minute = minute  # seconds in a minute; training runs a faster clock for the crew
        self.homes = {h.n: Entry(h) for h in village.homes}
        self.crew = {c.name: Entry(c) for c in village.crew}
        self.node = node
        self.needed, self.pumps = village.people, village.pumps
        self.search = Search(village.box, village.nodes.get(node))
        self.started = now()
        self.stopped = False  # called off: nobody new is phoned, but messages still go out
        self.closed = False
        self.fire: bool | None = None  # what the crew leader has seen
        self.confirmed = confirmed
        self.drill = False  # everybody who is called hears that this is a drill
        self.journal: list[dict] = []  # what happened, for the duty officer; seconds since the start
        self._note("alarm", node=node, confirmed=confirmed)
        self.messages: list[str] = []
        self.listeners: list = []  # crew leaders on the phone: called with (what, values)
        self._go = asyncio.Event()  # the crew is needed
        self._tasks: list[asyncio.Task] = []
        self._fix, self._was_sure, self._was_enough = self.search.fix([]), False, False
        self.widest = self._fix.hectares

    def _note(self, what: str, **more) -> None:
        self.journal.append({"at": round(self.now() - self.started), "what": what, **more})

    # ---- calling -----------------------------------------------------------------------------------------

    async def run(self) -> None:
        if self.confirmed:
            self._go.set()
        await asyncio.gather(self._call_homes(), self._call_crew())

    async def _call_homes(self) -> None:
        """One call per ``pace`` seconds. Each time the home is chosen whose view would help most."""
        first = []
        while not self.stopped and (left := [e.who for e in self.homes.values() if e.status == Status.WAITING]):
            home = self.search.best_next(left, self.sights())
            first.append(asyncio.create_task(self._reach(self.homes[home.n], "resident")))
            self._tasks.append(first[-1])
            await asyncio.sleep(self.pace / self.speed)
        await asyncio.gather(*first, return_exceptions=True)

    async def _call_crew(self) -> None:
        """The nearest first, and only as many as are still needed."""
        await self._go.wait()
        order = sorted(self.crew.values(), key=lambda e: e.who.away)
        while not self.stopped:
            e = self._next_helper(order)
            if e:
                self._tasks.append(asyncio.create_task(self._reach(e, "crew")))
                e.status = Status.CALLING
            await asyncio.sleep(self.pace / self.speed)

    def _next_helper(self, order: list[Entry]) -> Entry | None:
        """Whoever is still talking to us counts as coming until they say no."""
        waiting = [e for e in order if e.status == Status.WAITING]
        hoped = [e for e in order if e.status in (Status.COMING, Status.CALLING)]
        if sum(e.who.pump if e.pump is None else e.pump for e in hoped) < self.pumps:
            with_pump = next((e for e in waiting if e.who.pump), None)
            if with_pump:
                return with_pump
        return waiting[0] if waiting and len(hoped) < self.needed else None

    async def _reach(self, e: Entry, purpose: str) -> None:
        """Call until somebody answers. All phones of a home or helper are tried in turn."""
        phones = max(1, len(e.who.phones))
        for attempt in range(ROUNDS * phones):
            if self.stopped or e.status not in (Status.WAITING, Status.CALLING, Status.SILENT):
                return
            e.tries, e.status = e.tries + 1, Status.CALLING
            self._note("call", who=self._who(e), time=e.tries)
            await self._ring(e, purpose, attempt)
            if e.status == Status.CALLING:
                e.status = Status.SILENT
            if e.status == Status.SILENT:
                self._note("silent", who=self._who(e))
            if e.status != Status.SILENT:
                return
            if (attempt + 1) % phones == 0:
                await asyncio.sleep(PAUSE / self.speed)

    async def _ring(self, e: Entry, purpose: str, attempt: int) -> None:
        try:
            await self.ringer(self, e.who, purpose, attempt)
        except Exception as error:
            print(f"call failed: {type(error).__name__}", flush=True)

    def call_off(self) -> None:
        """The crew leader has seen for themself that there is no fire."""
        self.fire, self.stopped = False, True
        self._note("over")
        self._go.set()

    @staticmethod
    def _who(e: Entry) -> str:
        return f"House {e.who.n}" if isinstance(e.who, Home) else e.who.name

    def close(self) -> None:
        if not self.stopped:
            self._note("over")
        self.stopped = self.closed = True
        self._go.set()
        for task in self._tasks:
            task.cancel()

    # ---- what people say ---------------------------------------------------------------------------------

    def sights(self) -> list[Sight]:
        out = []
        for e in self.homes.values():
            h, wind = e.who, self.village.wind_from
            if e.status == Status.CLEAR:
                out.append(Sight(h.x, h.y))
            elif e.status in (Status.SEES, Status.SMELLS) and e.way:
                out.append(Sight(h.x, h.y, e.way.bearing(h, self.village.places), e.way.spread if e.status == Status.SEES else 40))
            elif e.status == Status.SMELLS and wind is not None:  # smoke that one only smells comes with the wind
                out.append(Sight(h.x, h.y, wind, 40))
        return out

    @property
    def fix(self) -> Fix:
        return self._fix

    def saw(self, n: int, status: Status, way: Way | None = None, close: bool | None = None, by: str = "resident") -> None:
        """A home has told us something. ``by`` "model" may report smoke but never its absence."""
        e = self.homes[n]
        if by == "model" and status == Status.CLEAR or status == Status.SILENT and e.status in WITNESS:
            return
        if e.status == Status.SEES and status == Status.SMELLS:
            status = Status.SEES
        if status != Status.SILENT and (e.status, e.way, e.close) != (status, way or e.way, e.close if close is None else close):
            w = way or e.way
            self._note("saw", who=self._who(e), status=status.value, toward=None if not w else round(w.bearing(e.who, self.village.places)), place=w.value if w and w.kind == "place" else None, close=bool(close), by=by)
        e.status, e.way = status, way or e.way
        if close is not None:
            e.close = close
        if status == Status.SEES:
            self._go.set()  # somebody sees smoke: that is reason enough to call the crew
        self._fix = self.search.fix(self.sights())
        if self._fix.sure and not self._was_sure:
            self._was_sure = True
            self._note("fix", hectares=round(self._fix.hectares, 1))
            self._tell("fix")
        if close and not e.help:
            self._tell("close", n=n)

    def needs_help(self, n: int) -> None:
        """Somebody in this home is trapped or hurt. The crew leader hears that before anything else."""
        e = self.homes[n]
        if not e.help:
            e.help = True
            self._note("help", who=self._who(e))
            self._tell("help", n=n)
        self.saw(n, Status.SEES, close=True)

    def handed_over(self, who: str, taken: bool) -> None:
        """Halo connected somebody to the crew leader, or tried to."""
        self._note("joined" if taken else "alone", who=who)

    def answered(self, name: str, status: Status, minutes: int | None = None, pump: bool | None = None) -> None:
        """Somebody of the crew has decided."""
        e = self.crew[name]
        if status == Status.SILENT and e.status in (Status.COMING, Status.CANNOT):
            return
        e.status = status
        if minutes is not None:
            e.minutes, e.since = minutes, self.now()
        if pump is not None:
            e.pump = pump
        if status in (Status.COMING, Status.CANNOT):
            self._note("crew", who=name, status=status.value, minutes=e.minutes if status == Status.COMING else None, pump=e.pump is True)
        if self.enough and not self._was_enough:
            self._was_enough = True
            self._note("enough", people=len(self.coming()))
            self._tell("enough")

    # ---- the crew ----------------------------------------------------------------------------------------

    def coming(self) -> list[Entry]:
        return sorted((e for e in self.crew.values() if e.status == Status.COMING), key=self.minutes_left)

    def minutes_left(self, e: Entry) -> int:
        return max(0, math.ceil((e.minutes if e.minutes is not None else 99) - (self.now() - e.since) / self.minute))

    @property
    def enough(self) -> bool:
        coming = self.coming()
        return len(coming) >= self.needed and sum(e.pump is True for e in coming) >= self.pumps

    def more(self, people: int = 2) -> None:
        self.needed, self._was_enough = self.needed + people, False
        if people:
            self._note("more", people=people)
        self._go.set()

    async def message(self, text: str) -> int:
        """Call everyone who is on the way and read them the leader's words. Returns how many have heard it."""
        self.messages.append(text)
        self._note("tell", text=text)
        number, people = len(self.messages), self.coming()

        async def tell(e: Entry):
            for attempt in range(2 * max(1, len(e.who.phones))):
                if e.told >= number or self.closed:
                    return
                await self._ring(e, "message", attempt)
        jobs = [asyncio.create_task(tell(e)) for e in people]
        self._tasks += jobs
        if jobs:
            await asyncio.gather(*jobs, return_exceptions=True)
        return sum(e.told >= number for e in people)

    def heard(self, name: str) -> None:
        self.crew[name].told = len(self.messages)
        self._note("told", who=name)

    # ---- for the crew leader and the website -------------------------------------------------------------

    def _tell(self, what: str, **values) -> None:
        for listener in list(self.listeners):
            listener(what, values)

    def nearest_place(self) -> tuple[str, float, float]:
        """(place, meters, bearing from the place to the fire): how one would explain it to somebody who lives here."""
        f = self._fix
        return min(((p, math.hypot(f.x - x, f.y - y), bearing(x, y, f.x, f.y)) for p, (x, y) in self.village.places.items()), key=lambda t: t[1])

    def witnesses(self) -> list[Entry]:
        return [e for e in self.homes.values() if e.status == Status.SEES]

    def public(self) -> dict:
        """For the website. No phone numbers; names only exist here in training, where they are made up."""
        f = self._fix
        lines = {(s.x, s.y): s for s in self.sights() if s.bearing is not None}
        homes = []
        for e in self.homes.values():
            s = lines.get((e.who.x, e.who.y))
            homes.append({"n": e.who.n, "status": e.status.value, "toward": round(s.bearing) if s else None, "spread": round(s.spread) if s else None, "close": e.close, "help": e.help})
        crew = [{"name": e.who.name, "status": e.status.value, "minutes": self.minutes_left(e) if e.status == Status.COMING else None, "said": e.minutes,
                 "pump": e.pump is True, "told": bool(self.messages) and e.told >= len(self.messages)} for e in self.crew.values()]
        return {"homes": homes, "crew": crew, "needed": self.needed, "enough": self.enough, "fire": self.fire,
                "fix": {"x": round(f.x, 1), "y": round(f.y, 1), "radius": round(f.radius, 1), "hectares": round(f.hectares, 2), "sure": f.sure}, "widest": round(self.widest, 1)}
