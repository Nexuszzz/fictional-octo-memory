"""The made-up people of a training. They answer, or do not, as the file of the place says."""
from __future__ import annotations

import asyncio
import math

from .incident import Helper, Home, Incident, Status, Village, Way
from .land import LAND, SITES
from .locate import bearing

METERS = LAND["scale"] / 100  # one centimeter of the drone's world, in meters of the village


def village(land: dict = LAND) -> Village:
    at = lambda p: (p["x"] * METERS, p["y"] * METERS)  # noqa: E731
    return Village(
        [Home(h["n"], *at(h), h["faces"]) for h in land["homes"]],
        [Helper(c["name"], c["away"], c.get("pump", False)) for c in land["crew"]],
        {p["id"]: at(p) for p in land["places"]}, {n["id"]: at(n) for n in land["nodes"]}, land["wind_from"], land["need"]["people"], land["need"]["pumps"])


def own(drawn: dict) -> dict:
    """The land of a village that somebody drew on the website: their homes and helpers, on the ground of a real place.
    ``ground`` is that place if it is not one of ours, kept with the village so that it works without the map."""
    land, people = drawn.get("ground") or SITES[drawn["land"]], min(4, len(drawn["crew"]))
    return {**land, "name": drawn["name"], "crew": drawn["crew"], "homes": [{"n": h["n"], "x": h["x"] / METERS, "y": h["y"] / METERS, "faces": 0} for h in drawn["homes"]],
            "need": {"people": people, "pumps": 1 if any(c["pump"] for c in drawn["crew"]) else 0}}


def answers(land: dict, node: int | None) -> dict:
    """What the made-up people of such a village do. The fire is at the sensor, and a home points at it as well as people can.
    The homes farthest away notice less, a few answer only the second call, and never so many helpers refuse that the crew stays too small."""
    x, y = next(((n["x"], n["y"]) for n in land["nodes"] if n["id"] == node), land["fire"])
    far = sorted(land["homes"], key=lambda h: -math.hypot(h["x"] - x, h["y"] - y))
    clear, smells = {h["n"] for h in far[:len(far) // 5]}, {h["n"] for h in far[len(far) // 5:(len(far) - 1) // 3]}
    homes = {}
    for h in land["homes"]:
        n = h["n"]
        step = {"after": 5 + n * 3 % 4, "is": "clear" if n in clear else "smells" if n in smells else "sees"}
        if step["is"] == "sees":
            step["toward"] = round(bearing(h["x"], h["y"], x, y) + n * 7 % 9 - 4) % 360
        homes[str(n)] = [{"after": 8, "is": "no_answer"}, step] if n % 4 == 2 else [step]
    pumps, spare, crew = sum(c["pump"] for c in land["crew"]), len(land["crew"]) - land["need"]["people"], {}
    for i, c in enumerate(land["crew"]):
        out = i % 3 == 2 and spare > 0 and not (c["pump"] and pumps == 1)
        if out:
            spare, pumps = spare - 1, pumps - c["pump"]
        crew[c["name"]] = {"after": 6 + i % 3, "is": ("no_answer" if i % 2 else "cannot") if out else "coming"}
    return {"homes": homes, "crew": crew}


def way(toward: str | float | None) -> Way | None:
    return None if toward is None else Way("place" if isinstance(toward, str) else "compass", toward)


def neighbours(you: int | None = None, script: dict | None = None, land: dict = LAND):
    script = script or land["script"]

    async def ring(incident: Incident, who: Home | Helper, purpose: str, attempt: int) -> None:
        if purpose == "message":
            await asyncio.sleep((2 + attempt + who.away % 3) / incident.speed)
            return incident.heard(who.name)
        if purpose == "crew":
            step = script["crew"][who.name]
            await asyncio.sleep(step["after"] / incident.speed)
            status = Status(step["is"])
            return incident.answered(who.name, status, *((who.away, who.pump) if status == Status.COMING else ()))
        if who.n == you:  # the caller plays this one: wait for what they say
            while incident.homes[who.n].status == Status.CALLING and not incident.closed:
                await asyncio.sleep(0.2 / incident.speed)
            return
        steps = script["homes"].get(str(who.n), [{"after": 5, "is": "no_answer"}])
        step = steps[min(attempt, len(steps) - 1)]
        await asyncio.sleep(step["after"] / incident.speed)
        incident.saw(who.n, Status(step["is"]), way(step.get("toward")))

    return ring
