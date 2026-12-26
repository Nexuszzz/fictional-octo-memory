"""The training alley: a narrow lane with twelve homes, one of them on fire. alley.json is also what the
3D scene is built from, so the picture, the description and the website always show the same place."""
from __future__ import annotations

import json
import math
from pathlib import Path

HERE = Path(__file__).parent
ALLEY = json.loads((HERE / "alley.json").read_text(encoding="utf-8"))
VIEWS = HERE / "views"
HEADINGS = ALLEY["views"]["headings"]
RANGE, HALF_VIEW = 750, 33  # cm and degrees; the camera sees 35 degrees to each side


def view_name(x: float, y: float, heading: float) -> str:
    """The rendered picture closest to this position. x is right, y is ahead, in cm."""
    turn = 360 / HEADINGS
    h = int(round(heading / turn) % HEADINGS * turn)
    best = min(ALLEY["views"]["points"], key=lambda p: math.hypot(p[0] - x, p[1] - y))
    return f"{best[0]}_{best[1]}_{h}.jpg"


def picture(x: float, y: float, heading: float) -> bytes | None:
    path = VIEWS / view_name(x, y, heading)
    return path.read_bytes() if path.is_file() else None


def visible(x: float, y: float, heading: float) -> list[tuple[str, str]]:
    """(thing, side) for what the camera can see, nearest first. Side is left, center or right."""
    seen = []
    for thing in ALLEY["things"]:
        dx, dy = thing["x"] - x, thing["y"] - y
        distance = math.hypot(dx, dy)
        if not 40 < distance < thing.get("range", RANGE):
            continue
        angle = (math.degrees(math.atan2(dx, dy)) - heading + 180) % 360 - 180
        if abs(angle) > HALF_VIEW:
            continue
        seen.append((distance, thing["id"], "center" if abs(angle) < 12 else "right" if angle > 0 else "left"))
    out, used = [], set()
    for _, name, side in sorted(seen):
        if name not in used:
            used.add(name)
            out.append((name, side))
    return out[:3]
