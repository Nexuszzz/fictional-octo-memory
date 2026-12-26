"""The training drone for the control room: flown with two sticks, like a real one. It exists only in the server.

The limits are those of the real drone (guard.py): 30 to 150 cm high, five meters around the start, takeoff at 30%
battery or more, automatic landing at 20%. Sticks count for half a second; when they stop coming, the drone hovers.
"""
from __future__ import annotations

import math
import time

from . import guard, land

SPEEDS = {"slow": 45.0, "normal": 90.0}  # cm per second at full stick
TURN = {"slow": 40.0, "normal": 80.0}  # degrees per second
LIFT = {"slow": 25.0, "normal": 45.0}
HOVER = 80.0  # cm, reached after takeoff
STICKS_LAST = 0.5
MARGIN = 6.0


class Pilot:
    def __init__(self, now=time.monotonic, site: dict = land.LAND):
        self.now, self.site = now, site
        self.x = self.y = self.height = 0.0
        self.heading = 0.0
        self.battery = 100.0
        self.phase = "ground"  # ground, rising, flying, home, landing
        self.speed = "normal"
        self.limit = ""  # what holds the drone back right now: edge, top, bottom
        self.why = ""  # why it lands by itself, or why a command was refused
        self._sticks = (0.0, 0.0, 0.0, 0.0)  # side, ahead, turn, lift; each -1 to 1
        self._sticks_at = -1e9
        self._v = [0.0, 0.0, 0.0, 0.0]
        self.trail: list[tuple[int, int]] = []

    @property
    def airborne(self) -> bool:
        return self.phase != "ground"

    def sticks(self, side, ahead, turn, lift) -> None:
        values = (side, ahead, turn, lift)
        if not all(isinstance(v, (int, float)) and not isinstance(v, bool) and math.isfinite(v) for v in values):
            return
        self._sticks, self._sticks_at = tuple(max(-1.0, min(1.0, float(v))) for v in values), self.now()
        if self.phase == "home" and any(abs(v) > 0.25 for v in self._sticks):
            self.phase = "flying"  # the pilot takes over

    def do(self, what: str) -> bool:
        """takeoff, land, stop, home, slow, normal. Anything else is refused."""
        self.why = ""
        if what in SPEEDS:
            self.speed = what
        elif what == "takeoff" and self.phase == "ground":
            if self.battery < guard.MIN_TAKEOFF_BATTERY:
                self.why = "battery_low"
                return False
            self.phase, self.trail = "rising", [(round(self.x), round(self.y))]
        elif what == "land" and self.airborne:
            self.phase = "landing"
        elif what == "stop" and self.phase in ("flying", "home", "rising"):
            self.phase, self._sticks = "flying", (0.0, 0.0, 0.0, 0.0)
        elif what == "home" and self.phase == "flying":
            self.phase = "home"
        else:
            return False
        return True

    def tick(self, dt: float) -> None:
        dt = min(dt, 0.2)
        if not self.airborne:
            self._v, self.limit = [0.0] * 4, ""
            return
        self.battery = max(0.0, self.battery - dt * 0.11)
        if self.battery <= guard.LAND_BATTERY and self.phase != "landing":
            self.phase, self.why = "landing", "battery"
        side, ahead, turn, lift = self._sticks if self.now() - self._sticks_at < STICKS_LAST and self.phase == "flying" else (0.0, 0.0, 0.0, 0.0)
        a, fast = math.radians(self.heading), SPEEDS[self.speed]
        goal = [(side * math.cos(a) + ahead * math.sin(a)) * fast, (ahead * math.cos(a) - side * math.sin(a)) * fast, turn * TURN[self.speed], lift * LIFT[self.speed]]
        if self.phase == "home":
            away = math.hypot(self.x, self.y)
            if away < 8:
                self.phase = "flying"
            else:
                pace = min(70.0, away * 1.1)
                goal[0], goal[1] = -self.x / away * pace, -self.y / away * pace
        elif self.phase == "rising":
            goal[3] = min(55.0, (HOVER - self.height) * 2 + 8)  # slows down before it gets there
        elif self.phase == "landing":
            goal[3] = -45.0 if self.height > 25 else -22.0
        ease = min(1.0, dt * 5)
        self._v = [v + (g - v) * ease for v, g in zip(self._v, goal)]
        x, y, height = self.x + self._v[0] * dt, self.y + self._v[1] * dt, self.height + self._v[3] * dt
        self.heading = (self.heading + self._v[2] * dt) % 360
        self.limit = ""
        away, most = math.hypot(x, y), guard.MAX_RADIUS - MARGIN
        if away > most:  # slide along the edge instead of crossing it
            x, y, self.limit = x / away * most, y / away * most, "edge"
        if self.phase in ("flying", "home"):
            if height > guard.MAX_HEIGHT:
                height, self.limit = guard.MAX_HEIGHT, "top"
            elif height < guard.MIN_HEIGHT:
                height, self.limit = guard.MIN_HEIGHT, "bottom"
        if self.phase == "rising" and height >= HOVER:
            self.phase = "flying"
        if self.phase == "landing" and height <= 0:
            height, self.phase = 0.0, "ground"
        self.x, self.y, self.height = x, y, height
        if math.hypot(self.x - self.trail[-1][0], self.y - self.trail[-1][1]) > 12 and len(self.trail) < 600:
            self.trail.append((round(self.x), round(self.y)))

    def snapshot(self) -> dict:
        return {
            "site": self.site.get("id", ""), "airborne": self.airborne, "phase": self.phase, "x": round(self.x, 1), "y": round(self.y, 1), "height": round(self.height, 1), "heading": round(self.heading, 1),
            "battery": round(self.battery), "speed": round(math.hypot(self._v[0], self._v[1])), "distance": round(math.hypot(self.x, self.y)), "mode": self.speed, "limit": self.limit, "why": self.why,
        }

    def sees(self) -> list[tuple[str, str]]:
        return land.visible(self.x, self.y, self.heading, self.site)
