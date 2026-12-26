"""The places one can train at. sites/*.json are real ones: what the website shows, what Halo says and what the drone sees all
come from the same file. land.json is a small made-up village that the tests use."""
from __future__ import annotations

import json
import math
from pathlib import Path

HERE = Path(__file__).parent
LAND = json.loads((HERE / "land.json").read_text(encoding="utf-8"))
SITES = {p.stem: json.loads(p.read_text(encoding="utf-8")) for p in sorted((HERE / "sites").glob("*.json"))}
VIEWS = HERE / "views"
RANGE, HALF_VIEW = 750, 33  # cm and degrees; the camera sees 35 degrees to each side


def site(name: str | None) -> dict:
    """An unknown name gives the made-up village."""
    return SITES.get(name or "", LAND)


def view_name(x: float, y: float, heading: float, land: dict = LAND) -> str:
    """The rendered picture closest to this position. x is right, y is ahead, in cm."""
    headings = land["views"]["headings"]
    turn = 360 / headings
    h = int(round(heading / turn) % headings * turn)
    best = min(land["views"]["points"], key=lambda p: math.hypot(p[0] - x, p[1] - y))
    return f"{best[0]}_{best[1]}_{h}.jpg"


def picture(x: float, y: float, heading: float, land: dict = LAND) -> bytes | None:
    path = VIEWS / land.get("id", "") / view_name(x, y, heading, land)
    return path.read_bytes() if path.is_file() else None


def visible(x: float, y: float, heading: float, land: dict = LAND) -> list[tuple[str, str]]:
    """(thing, side) for what the camera can see, nearest first. Side is left, center or right."""
    seen = []
    for thing in land["things"]:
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
