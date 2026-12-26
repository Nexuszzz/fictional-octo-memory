"""Safety limits for the simulator, and the first check before the real drone.

tello/.../mission/PhoneGuard.java holds the same rules and decides last for the real drone.
Both are tested with tello/src/test/resources/phone_guard_cases.txt: a new rule needs a new case there.
"""
from __future__ import annotations

import math
from dataclasses import dataclass, replace

MIN_HEIGHT, MAX_HEIGHT = 30, 150  # cm
MAX_RADIUS = 500  # cm from the takeoff point
MIN_STEP, MAX_STEP = 20, 100  # cm
MAX_TURN = 180  # degrees
MAX_SENTENCE = 300  # cm flown for one spoken sentence
MIN_TAKEOFF_BATTERY = 30  # percent
LAND_BATTERY = 20  # percent: the drone lands by itself

MOVES = ("forward", "back", "left", "right", "up", "down")
TURNS = ("cw", "ccw")


@dataclass(frozen=True)
class Pose:
    airborne: bool = False
    battery: int = 100
    height: int = 0
    x: float = 0.0  # cm to the right of the takeoff point
    y: float = 0.0  # cm in front of the takeoff point
    heading: int = 0  # degrees clockwise from the takeoff direction

    @property
    def distance(self) -> float:
        return math.hypot(self.x, self.y)


def amount(command: str) -> int | None:
    """The number of a "forward 100" style command, or None when it is not written exactly like that."""
    parts = command.split(" ")
    if len(parts) != 2 or not parts[1].isascii() or not parts[1].isdigit() or len(parts[1]) > 4:
        return None
    return int(parts[1])


def check(command: str, pose: Pose, used: int = 0) -> str:
    """Return "ok" or the reason for refusing. ``used`` is what this sentence has already flown, in cm."""
    if command in ("land", "look"):
        return "ok"
    if command == "takeoff":
        if pose.airborne:
            return "already_flying"
        return "ok" if pose.battery >= MIN_TAKEOFF_BATTERY else "battery_low"
    name = command.split(" ")[0]
    if name not in MOVES + TURNS:
        return "unknown"
    n = amount(command)
    if n is None:
        return "unknown"
    if not pose.airborne:
        return "not_flying"
    if pose.battery <= LAND_BATTERY:
        return "battery_low"
    if name in TURNS:
        return "ok" if 1 <= n <= MAX_TURN else "step_size"
    if not MIN_STEP <= n <= MAX_STEP:
        return "step_size"
    if used + n > MAX_SENTENCE:
        return "too_long"
    after = move(command, pose)
    if name == "up" and after.height > MAX_HEIGHT:
        return "too_high"
    if name == "down" and after.height < MIN_HEIGHT:
        return "too_low"
    if after.distance > MAX_RADIUS + 0.5 and after.distance > pose.distance:
        return "too_far"
    return "ok"


def move(command: str, pose: Pose) -> Pose:
    """Where the drone is after an accepted turn or move."""
    name, n = command.split(" ")[0], amount(command) or 0
    if name == "cw":
        return replace(pose, heading=(pose.heading + n) % 360)
    if name == "ccw":
        return replace(pose, heading=(pose.heading - n) % 360)
    if name == "up":
        return replace(pose, height=pose.height + n)
    if name == "down":
        return replace(pose, height=pose.height - n)
    a = math.radians(pose.heading)
    ahead = {"forward": n, "back": -n}.get(name, 0)
    side = {"right": n, "left": -n}.get(name, 0)
    return replace(
        pose,
        x=pose.x + ahead * math.sin(a) + side * math.cos(a),
        y=pose.y + ahead * math.cos(a) - side * math.sin(a),
    )


def check_all(commands, pose: Pose, hover_height: int = 80) -> str:
    """Check a whole sentence before the first step, so nothing starts that cannot be finished."""
    used = 0
    for command in commands:
        why = check(command, pose, used)
        if why != "ok":
            return why
        if command == "takeoff":
            pose = replace(pose, airborne=True, height=hover_height, x=0.0, y=0.0, heading=0)
        elif command == "land":
            pose = replace(pose, airborne=False, height=0)
        elif command != "look":
            if command.split(" ")[0] in MOVES:
                used += amount(command) or 0
            pose = move(command, pose)
    return "ok"
