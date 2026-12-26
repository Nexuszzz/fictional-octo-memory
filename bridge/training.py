"""The made-up people of a training. They answer, or do not, as the file of the place says."""
from __future__ import annotations

import asyncio

from .incident import Helper, Home, Incident, Status, Village, Way
from .land import LAND

METERS = LAND["scale"] / 100  # one centimeter of the drone's world, in meters of the village


def village(land: dict = LAND) -> Village:
    at = lambda p: (p["x"] * METERS, p["y"] * METERS)  # noqa: E731
    return Village(
        [Home(h["n"], *at(h), h["faces"]) for h in land["homes"]],
        [Helper(c["name"], c["away"], c.get("pump", False)) for c in land["crew"]],
        {p["id"]: at(p) for p in land["places"]}, {n["id"]: at(n) for n in land["nodes"]}, land["wind_from"], land["need"]["people"], land["need"]["pumps"])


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
