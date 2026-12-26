"""How close does Halo get, and how many calls does it take? A simulation, not a field test:

    python -m bridge.benchmark

It lights 200 made-up fires in the fields of every place one can train at. Every witness points in the right direction, but wrong by a random
angle (standard deviation 15 degrees). In the second table one of them points anywhere at all.
"""
from __future__ import annotations

import math
import random

from .land import LAND, SITES
from .locate import Search, Sight, bearing
from .training import village

FIRES, ERROR = 200, 15.0
FIELDS = {"kalampangan": (-350, 350, -120, 300), "jambangan": (-100, 430, -20, 200)}  # west, east, south, north in meters


def run(witnesses: int, liar: bool, seed: int = 1, site: dict = LAND) -> tuple[float, float, float]:
    """(median distance in meters, share of fires inside the search area, median area in hectares)"""
    dice, v = random.Random(seed), village(site)
    west, east, south, north = FIELDS.get(site.get("id", ""), (-330, 330, 30, 540))
    search, misses, inside, areas = Search(v.box), [], 0, []
    for _ in range(FIRES):
        fire = dice.uniform(west, east), dice.uniform(south, north)
        homes = dice.sample(v.homes, witnesses)
        sights = [Sight(h.x, h.y, (bearing(h.x, h.y, *fire) + dice.gauss(0, ERROR)) % 360) for h in homes]
        if liar:
            sights[-1] = Sight(homes[-1].x, homes[-1].y, dice.uniform(0, 360))
        f = search.fix(sights)
        miss = math.hypot(f.x - fire[0], f.y - fire[1])
        misses.append(miss)
        inside += miss <= f.radius
        areas.append(f.hectares)
    return sorted(misses)[FIRES // 2], inside / FIRES, sorted(areas)[FIRES // 2]


if __name__ == "__main__":
    for site in SITES.values():
        left, bottom, right, top = village(site).box
        print(f"{site['name']}: {right - left:.0f} x {top - bottom:.0f} m, {FIRES} fires, witnesses {ERROR:.0f} degrees off")
        for liar in (False, True):
            print(" one witness points anywhere" if liar else " all witnesses mean it well")
            for n in (2, 3, 4, 6, 9):
                miss, inside, area = run(n, liar, site=site)
                print(f"  {n} witnesses: {miss:4.0f} m off, inside the search area {inside:4.0%}, area {area:4.1f} ha")
