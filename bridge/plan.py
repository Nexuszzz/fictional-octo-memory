"""What a caller asked for, independent of the language they used."""
from __future__ import annotations

import math
from dataclasses import dataclass, field
from enum import Enum


class Verb(str, Enum):
    TAKEOFF = "takeoff"
    LAND = "land"
    FORWARD = "forward"
    BACK = "back"
    LEFT = "left"
    RIGHT = "right"
    UP = "up"
    DOWN = "down"
    CW = "cw"
    CCW = "ccw"
    LOOK = "look"


MOVES = (Verb.FORWARD, Verb.BACK, Verb.LEFT, Verb.RIGHT, Verb.UP, Verb.DOWN)
TURNS = (Verb.CW, Verb.CCW)
BIT_CM = 30  # what "a bit" means, in both languages


@dataclass(frozen=True)
class Action:
    verb: Verb
    amount: int = 0  # centimeters for moves, degrees for turns

    @property
    def command(self) -> str:
        return f"{self.verb.value} {self.amount}" if self.verb in MOVES + TURNS else self.verb.value


@dataclass
class Draft:
    """A movement that may still miss its direction or its size."""

    turn: bool = False
    verb: Verb | None = None
    cm: float | None = None
    degrees: float | None = None
    number: float | None = None  # a number without a unit


class Kind(str, Enum):
    STEPS = "steps"
    STOP = "stop"
    LAND = "land"
    ASK = "ask"
    STATUS = "status"
    HELP = "help"
    CODE = "code"
    CAMERA = "camera"  # asked to look up or down; the camera cannot tilt
    BYE = "bye"
    CHAT = "chat"  # "okay", "thank you"
    UNKNOWN = "unknown"


@dataclass(frozen=True)
class Question:
    """The one thing missing, and the half-finished plan it belongs to."""

    about: str  # unit | distance | direction | side | turn_or_slide
    items: tuple = field(default=())  # Action and Draft, in order
    index: int = 0

    @property
    def draft(self) -> Draft:
        return self.items[self.index]


@dataclass(frozen=True)
class Plan:
    kind: Kind
    actions: tuple[Action, ...] = ()
    question: Question | None = None


def split_move(verb: Verb, cm: float) -> list[Action]:
    """Cut a distance into equal steps of at most 100 cm. Too small stays as is: the guard refuses it."""
    total = int(round(min(cm, 100_000)))
    steps = max(1, math.ceil(total / 100))
    if steps > 50:
        return [Action(verb, total)]
    base, extra = divmod(total, steps)
    return [Action(verb, base + (1 if n < extra else 0)) for n in range(steps)]


def split_turn(verb: Verb, degrees: float) -> list[Action]:
    total = int(round(degrees))
    out = []
    while total > 180:
        out.append(Action(verb, 180))
        total -= 180
    return out + [Action(verb, total)]


def merge(actions) -> list[Action]:
    """Join neighbouring steps of the same kind, so "100, 100, 100" is spoken as three meters."""
    out: list[Action] = []
    for a in actions:
        if out and out[-1].verb == a.verb and a.verb in MOVES + TURNS:
            out[-1] = Action(a.verb, out[-1].amount + a.amount)
        else:
            out.append(a)
    return out
