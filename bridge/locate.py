"""Where is the fire? Every phone call draws a line, and where the lines cross, there it burns.

Fire lookouts have done this for a century with two towers. Here every home is a tower. No model is involved: the
position comes from geometry alone, and it is always called an estimate.

Positions are meters: x to the east, y to the north. Bearings are degrees: 0 is north, 90 is east.
"""
from __future__ import annotations

import math
from dataclasses import dataclass

COMPASS = ("north", "north_east", "east", "south_east", "south", "south_west", "west", "north_west")
CELLS = 44  # the map is cut into about so many cells on its longer side
SHARE = 0.9  # the search area holds this much of the probability; bridge.benchmark measures how often it really holds the fire
CROSSING = 25  # degrees; flatter crossings say too little about the distance


@dataclass(frozen=True)
class Sight:
    """What one home told us. ``bearing`` None: they see and smell nothing."""
    x: float
    y: float
    bearing: float | None = None
    spread: float = 14  # degrees


@dataclass(frozen=True)
class Fix:
    x: float
    y: float
    radius: float
    hectares: float
    sure: bool  # two lines really cross; otherwise only the direction is known


def bearing(from_x: float, from_y: float, to_x: float, to_y: float) -> float:
    return math.degrees(math.atan2(to_x - from_x, to_y - from_y)) % 360


def apart(a: float, b: float) -> float:
    """Degrees between two bearings, 0 to 180."""
    return abs((a - b + 180) % 360 - 180)


def compass(degrees: float) -> str:
    return COMPASS[round(degrees / 45) % 8]


def rounded(meters: float) -> int:
    """No false precision: tens below one hundred meters, fifties above."""
    return max(10, round(meters / 10) * 10) if meters < 100 else round(meters / 50) * 50


class Search:
    """The field cut into cells. ``near``: where the first alarm came from, if anybody knows."""

    def __init__(self, box: tuple[float, float, float, float], near: tuple[float, float] | None = None):
        self.left, self.bottom, self.right, self.top = box
        self.cell = max(self.right - self.left, self.top - self.bottom) / CELLS
        self.near = near
        self.cells = [(self.left + (i + 0.5) * self.cell, self.bottom + (j + 0.5) * self.cell)
                      for i in range(max(1, round((self.right - self.left) / self.cell))) for j in range(max(1, round((self.top - self.bottom) / self.cell)))]
        self.size = max(self.right - self.left, self.top - self.bottom)

    def fix(self, sights: list[Sight]) -> Fix:
        weights = [self._weight(x, y, sights) for x, y in self.cells]
        total = sum(weights) or 1.0
        best = sorted(range(len(weights)), key=lambda i: -weights[i])
        held, kept, core = 0.0, [], 0  # the core half of the probability gives the point, the rest only the size
        for i in best:
            kept.append(i)
            held += weights[i]
            core += held <= total / 2
            if held >= SHARE * total:
                break
        near = kept[:max(1, core)]
        mass = sum(weights[i] for i in near) or 1.0
        x = sum(self.cells[i][0] * weights[i] for i in near) / mass
        y = sum(self.cells[i][1] * weights[i] for i in near) / mass
        area = len(kept) * self.cell ** 2
        seen = [s for s in sights if s.bearing is not None and s.spread < 30]
        sure = any(CROSSING <= min(d := apart(a.bearing, b.bearing), 180 - d) for i, a in enumerate(seen) for b in seen[i + 1:])
        return Fix(x, y, math.sqrt(area / math.pi), area / 10_000, sure)

    def _weight(self, x: float, y: float, sights: list[Sight]) -> float:
        w = 1.0
        if self.near:  # a sensor knows its own surroundings, but it can be wrong
            d = math.hypot(x - self.near[0], y - self.near[1])
            w *= 0.2 + math.exp(-((d / (self.size * 0.22)) ** 2) / 2)
        for s in sights:
            d = math.hypot(x - s.x, y - s.y)
            if s.bearing is None:  # nothing to see from here: less likely close by, but never impossible
                w *= 1 - 0.6 * math.exp(-((d / (self.size * 0.14)) ** 2) / 2)
            else:  # one wrong witness must not rule out the truth, so a line never weighs zero
                w *= 0.03 + math.exp(-((apart(bearing(s.x, s.y, x, y), s.bearing) / s.spread) ** 2) / 2)
        return w

    def best_next(self, homes: list, sights: list[Sight]):
        """Whom to call next: close to the search area, and looking at it from a new side."""
        f = self.fix(sights)
        lines = [s.bearing for s in sights if s.bearing is not None]

        def score(h):
            b = bearing(h.x, h.y, f.x, f.y)
            crossing = min((min(apart(b, o), 180 - apart(b, o)) for o in lines), default=90)
            return (crossing / 90 - math.hypot(h.x - f.x, h.y - f.y) / self.size, -h.n)
        return max(homes, key=score)
