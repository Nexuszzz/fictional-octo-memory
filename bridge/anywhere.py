"""Training at any place in the world, not only at the two that were mapped by hand.

  GET /api/find?q=bajarsari     places with that name: [{"name", "region", "at": [latitude, longitude]}]
  GET /api/land/@LAT,LON        the land around that point: {"land": what a training needs, "site": what the maps draw}

The houses, roads and water are those of OpenStreetMap, read from the free vector tiles of OpenFreeMap. Halo puts its fire
on open ground close to the point somebody chose, and picks nine houses around it. Where the map has gaps, it makes up the
missing houses and says how many (``mapped``). The people, the calls and the fire are always made up.
Only the coordinates go out, and only from this server. Nothing about the visitor does.
"""
from __future__ import annotations

import asyncio
import gzip
import json
import math
import random
import re
import struct
import time
from collections import OrderedDict, defaultdict
from dataclasses import dataclass

import httpx
from fastapi import FastAPI, Request
from fastapi.responses import JSONResponse

from .land import SITES
from .locate import bearing
from .training import METERS, answers

ID = re.compile(r"@(-?\d{1,2}\.\d{4}),(-?\d{1,3}\.\d{4})")
TILES, FIND = "https://tiles.openfreemap.org/planet", "https://photon.komoot.io/api/"
ZOOM, HALF, AWAY = 14, 800, 450  # tiles; the land is a square of twice HALF meters; so far may the fire be from the chosen point
EARTH = 40_075_016.686
FIRE = (36.0, 59.0)  # meters from the takeoff mat, as at the places that were mapped by hand
KEEP = 60  # lands in memory
NEEDED = ("building", "transportation", "water", "waterway", "landcover", "landuse", "place", "poi")
WIDTH = {"motorway": 11, "trunk": 9, "primary": 8, "secondary": 7, "tertiary": 6, "minor": 4.4, "service": 3.2, "busway": 6, "track": 2.6, "path": 1.4}
OPEN = {"farmland": 1.5, "grass": 1.2, "wetland": 1.1, "wood": 0.7, "sand": 0.4}
BUILT = {"residential", "commercial", "industrial", "retail", "school", "hospital", "university", "cemetery", "military", "railway", "stadium"}


class NoLand(Exception):
    """Why there is no land here: "where", "water", "map" or "later"."""


def where(name: str | None) -> tuple[float, float] | None:
    """The latitude and longitude in the name of a land, or None."""
    found = ID.fullmatch(name or "")
    at = (float(found[1]), float(found[2])) if found else None
    return at if at and abs(at[0]) <= 75 and abs(at[1]) <= 180 else None


# ---- reading a vector tile ---------------------------------------------------------------------------------------

def _varint(b: bytes, i: int) -> tuple[int, int]:
    n = shift = 0
    while True:
        byte = b[i]
        n |= (byte & 127) << shift
        i += 1
        if byte < 128:
            return n, i
        shift += 7


def _parts(b: bytes):
    """The fields of one protobuf message."""
    i = 0
    while i < len(b):
        key, i = _varint(b, i)
        kind = key & 7
        if kind == 0:
            value, i = _varint(b, i)
        elif kind == 2:
            size, i = _varint(b, i)
            value, i = b[i:i + size], i + size
        elif kind in (1, 5):
            size = 8 if kind == 1 else 4
            value, i = b[i:i + size], i + size
        else:
            raise ValueError("not a vector tile")
        yield key >> 3, value


def _numbers(b: bytes) -> list[int]:
    out, n, shift = [], 0, 0
    for byte in b:
        if byte < 128:
            out.append(n | byte << shift)
            n = shift = 0
        else:
            n |= (byte & 127) << shift
            shift += 7
    return out


def _value(b: bytes):
    for field, v in _parts(b):
        if field == 1:
            return v.decode("utf-8", "replace")
        if field == 2:
            return struct.unpack("<f", v)[0]
        if field == 3:
            return struct.unpack("<d", v)[0]
        if field == 6:
            return (v >> 1) ^ -(v & 1)
        if field in (4, 5):
            return v
        if field == 7:
            return bool(v)
    return None


def _shape(commands: list[int]) -> list[list[tuple[int, int]]]:
    lines, x, y, i = [], 0, 0, 0
    while i < len(commands):
        what, count = commands[i] & 7, commands[i] >> 3
        i += 1
        if what == 7:
            continue
        for _ in range(count):
            x += (commands[i] >> 1) ^ -(commands[i] & 1)
            y += (commands[i + 1] >> 1) ^ -(commands[i + 1] & 1)
            i += 2
            if what == 1:
                lines.append([])
            lines[-1].append((x, y))
    return lines


def read_tile(raw: bytes) -> dict[str, list[tuple[int, dict, list, int]]]:
    """Layer -> (1 point, 2 line, 3 polygon; what it is; its lines in tile units; how many units a tile has)."""
    if raw[:2] == b"\x1f\x8b":
        raw = gzip.decompress(raw)
    out: dict[str, list] = {}
    for field, layer in _parts(raw):
        if field != 3:
            continue
        parts = defaultdict(list)
        for f, v in _parts(layer):
            parts[f].append(v)
        name = parts[1][0].decode()
        if name not in NEEDED:
            continue
        keys, values, extent = [k.decode() for k in parts[3]], [_value(v) for v in parts[4]], parts[5][0] if parts[5] else 4096
        for feature in parts[2]:
            f = dict(_parts(feature))
            tags = _numbers(f.get(2, b""))
            out.setdefault(name, []).append((f.get(3, 0), {keys[k]: values[v] for k, v in zip(tags[::2], tags[1::2], strict=False)}, _shape(_numbers(f.get(4, b""))), extent))
    return out


# ---- plane geometry, in meters -----------------------------------------------------------------------------------

def _area(ring) -> float:
    return sum(a[0] * b[1] - b[0] * a[1] for a, b in zip(ring, [*ring[1:], ring[0]], strict=True)) / 2


def _inside(rings, x: float, y: float) -> bool:
    """Even and odd, so a lake with an island has land in it."""
    odd = False
    for ring in rings:
        (ax, ay) = ring[-1]
        for bx, by in ring:
            if (ay > y) != (by > y) and x < (bx - ax) * (y - ay) / (by - ay) + ax:
                odd = not odd
            ax, ay = bx, by
    return odd


class Patch:
    """A polygon with its holes. Most questions are answered by its outer limits alone."""

    def __init__(self, what: str, rings):
        self.what, self.rings = what, rings
        xs, ys = [p[0] for p in rings[0]], [p[1] for p in rings[0]]
        self.left, self.right, self.bottom, self.top = min(xs), max(xs), min(ys), max(ys)

    def has(self, x: float, y: float) -> bool:
        return self.left <= x <= self.right and self.bottom <= y <= self.top and _inside(self.rings, x, y)


def _nearest(line, x: float, y: float) -> tuple[float, float, float]:
    """(distance, x, y) of the closest point on a line."""
    best = (math.hypot(line[0][0] - x, line[0][1] - y), *line[0])
    for (ax, ay), (bx, by) in zip(line, line[1:], strict=False):
        dx, dy = bx - ax, by - ay
        t = max(0.0, min(1.0, ((x - ax) * dx + (y - ay) * dy) / ((dx * dx + dy * dy) or 1)))
        px, py = ax + t * dx, ay + t * dy
        best = min(best, (math.hypot(px - x, py - y), px, py))
    return best


def _cut_line(line, half: float) -> list[list[tuple[float, float]]]:
    """The parts of a line inside the square."""
    out, now = [], []
    for (ax, ay), (bx, by) in zip(line, line[1:], strict=False):
        t0, t1, dx, dy = 0.0, 1.0, bx - ax, by - ay
        for p, q in ((-dx, ax + half), (dx, half - ax), (-dy, ay + half), (dy, half - ay)):
            if p == 0:
                if q < 0:
                    t0 = 2.0
            elif p < 0:
                t0 = max(t0, q / p)
            else:
                t1 = min(t1, q / p)
        if t0 > t1:
            if now:
                out.append(now)
            now = []
            continue
        if not now or t0 > 0:
            if now:
                out.append(now)
            now = [(ax + t0 * dx, ay + t0 * dy)]
        now.append((ax + t1 * dx, ay + t1 * dy))
        if t1 < 1:
            out.append(now)
            now = []
    return [part for part in [*out, now] if len(part) > 1]


def _cut_ring(ring, half: float) -> list[tuple[float, float]]:
    """The part of a polygon inside the square."""
    for axis, side in ((0, 1), (0, -1), (1, 1), (1, -1)):
        out = []
        for a, b in zip([ring[-1], *ring[:-1]] if ring else [], ring, strict=True):
            ia, ib = a[axis] * side <= half, b[axis] * side <= half
            if ia != ib:
                t = (half * side - a[axis]) / (b[axis] - a[axis])
                out.append((a[0] + t * (b[0] - a[0]), a[1] + t * (b[1] - a[1])))
            if ib:
                out.append(b)
        ring = out
    return ring


def _box(ring) -> tuple[float, float, float, float, float]:
    """The smallest rectangle around a house: middle, length, depth, and its turn in degrees."""
    points = sorted(set(ring))
    hull: list = []
    for order in (points, points[::-1]):
        side: list = []
        for p in order:
            while len(side) > 1 and (side[-1][0] - side[-2][0]) * (p[1] - side[-2][1]) <= (side[-1][1] - side[-2][1]) * (p[0] - side[-2][0]):
                side.pop()
            side.append(p)
        hull += side[:-1]
    best = None
    for (ax, ay), (bx, by) in zip(hull, [*hull[1:], hull[0]], strict=True):
        length = math.hypot(bx - ax, by - ay)
        if not length:
            continue
        c, s = (bx - ax) / length, (by - ay) / length
        us, vs = [x * c + y * s for x, y in hull], [y * c - x * s for x, y in hull]
        w, d = max(us) - min(us), max(vs) - min(vs)
        if best is None or w * d < best[0]:
            u, v, turn = (max(us) + min(us)) / 2, (max(vs) + min(vs)) / 2, math.degrees(math.atan2(s, c))
            best = (w * d, u * c - v * s, u * s + v * c, w, d, turn)
    if best is None:
        return *ring[0], 0, 0, 0
    _, x, y, w, d, turn = best
    return (x, y, w, d, turn % 180) if w >= d else (x, y, d, w, (turn + 90) % 180)


def _house(ring, high: float) -> tuple[float, float, float, float, float, float]:
    """A house with corners and wings becomes a plain one of the same size."""
    x, y, w, d, turn = _box(ring)
    fill = min(1.0, abs(_area(ring)) / max(1, w * d)) ** 0.5
    return x, y, max(3.2, w * fill), max(3.0, d * fill), turn, high


class Near:
    """Points in cells, so that one finds what is close without looking at everything."""

    def __init__(self, points, cell: float = 60):
        self.cell, self.cells = cell, defaultdict(list)
        for p in points:
            self.cells[(int(p[0] // cell), int(p[1] // cell))].append(p)

    def closest(self, x: float, y: float, most: float) -> float:
        reach, i, j = math.ceil(most / self.cell), int(x // self.cell), int(y // self.cell)
        found = (math.hypot(p[0] - x, p[1] - y) - (p[2] / 2 if len(p) > 2 else 0) for a in range(i - reach, i + reach + 1) for b in range(j - reach, j + reach + 1) for p in self.cells.get((a, b), ()))
        return max(0.0, min(most, min(found, default=most)))


# ---- from a map to a training ------------------------------------------------------------------------------------

@dataclass(frozen=True)
class Made:
    land: dict  # like the files in sites/: who lives where and where it burns
    site: dict  # like web/public/sites/*/site.json: what there is to draw


def tiles_for(lat: float, lon: float) -> list[tuple[int, int]]:
    """Every tile that the land may need, wherever around the chosen point the fire ends up."""
    n, reach = 2 ** ZOOM, (HALF + AWAY + 80) / (EARTH * math.cos(math.radians(lat)))
    x, y = _mercator(lat, lon)
    return [(i, j) for j in range(max(0, math.floor((y - reach) * n)), min(n - 1, math.floor((y + reach) * n)) + 1) for i in range(math.floor((x - reach) * n), math.floor((x + reach) * n) + 1)]


def _mercator(lat: float, lon: float) -> tuple[float, float]:
    return (lon + 180) / 360, (1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2


WORSHIP = (("mosque", r"masjid|mesjid|mosque|mus[hs]?ol+a|surau|langgar|cami\b|mosquee|mezquita"), ("church", r"church|chapel|gereja|kirche|kapelle|[eé]glise|iglesia|igreja|chiesa|kerk|kirke|cathedral|\bst\.? "), ("temple", r"temple|pura\b|vihara|wihara|klenteng|\bwat\b|mandir|pagoda"))


def _worship(name: str) -> str | None:
    return next((kind for kind, words in WORSHIP if re.search(words, name.lower())), None)


def build(name: str, tiles: dict[tuple[int, int], bytes]) -> Made:
    """Everything a training needs, from the map alone. The same point always gives the same land."""
    lat, lon = where(name) or (0.0, 0.0)
    rnd, n = random.Random(name), 2 ** ZOOM
    mx, my = _mercator(lat, lon)
    scale = EARTH * math.cos(math.radians(lat))
    houses, roads, rails, waters, streams, covers, urban, names, spots = [], [], [], [], [], [], [], [], []
    wide = HALF + AWAY + 80
    for (i, j), raw in tiles.items():
        left, right, top, bottom = (mx - wide / scale) * n - i, (mx + wide / scale) * n - i, (my - wide / scale) * n - j, (my + wide / scale) * n - j
        for layer, features in read_tile(raw).items():
            for kind, tags, lines, extent in features:
                if not lines or layer != "place" and (max(p[0] for r in lines for p in r) < left * extent or min(p[0] for r in lines for p in r) > right * extent or max(p[1] for r in lines for p in r) < top * extent or min(p[1] for r in lines for p in r) > bottom * extent):
                    continue  # too far away to matter
                at = [[(((i + x / extent) / n - mx) * scale, (my - (j + y / extent) / n) * scale) for x, y in line] for line in lines]
                what = str(tags.get("class", ""))
                if layer == "building" and kind == 3 and not tags.get("hide_3d"):
                    for tile_ring, ring in zip(lines, at, strict=True):
                        middle = [sum(p[k] for p in tile_ring) / len(tile_ring) for k in (0, 1)]
                        if len(ring) > 2 and _area(tile_ring) > 0 and 0 <= middle[0] < extent and 0 <= middle[1] < extent:  # yards are holes; a house on the edge is in two tiles
                            xs, ys = [p[0] for p in ring], [p[1] for p in ring]
                            if (size := -_area(ring)) >= 14:  # which way it stands is worked out later, for those that are shown
                                houses.append(((max(xs) + min(xs)) / 2, (max(ys) + min(ys)) / 2, size ** 0.5 * 1.2, ring, float(tags.get("render_height") or 5)))
                elif layer == "transportation" and kind == 2:
                    if what in ("rail", "transit") and tags.get("brunnel") != "tunnel":
                        rails += [line for line in at if len(line) > 1]
                    elif what.removesuffix("_construction") in WIDTH and tags.get("brunnel") != "tunnel":
                        roads += [(what, line, tags.get("brunnel") == "bridge") for line in at if len(line) > 1]
                elif layer == "water" and kind == 3:
                    waters += _patches(what, at)
                elif layer == "waterway" and kind == 2 and tags.get("brunnel") != "tunnel":
                    streams += [(what, line) for line in at if len(line) > 1]
                elif layer == "landcover" and kind == 3 and what in OPEN:
                    covers += _patches(what, at)
                elif layer == "landuse" and kind == 3 and what in BUILT:
                    urban += _patches(what, at)
                elif layer == "place" and what in ("city", "town", "village", "suburb", "hamlet", "quarter", "neighbourhood", "isolated_dwelling"):
                    label = next((str(tags[k]) for k in ("name:en", "name_en", "name:latin", "name") if tags.get(k)), "")
                    if label:
                        names.append((math.hypot(*at[0][0]) * {"village": 1, "town": 1.2, "hamlet": 1.1, "suburb": 1.1}.get(what, 1.7), " ".join(label.split())[:60]))
                elif layer == "poi" and kind == 1:
                    label = str(tags.get("name:latin") or tags.get("name") or "")
                    found = _worship(label) if what == "place_of_worship" else {"school": "school", "college": "school", "railway": "station"}.get(what)
                    if found:
                        spots.append((found, *at[0][0]))

    wet = lambda x, y: any(w.has(x, y) for w in waters)  # noqa: E731
    fx, fy = _fire_at(houses, roads, streams, covers, urban, wet)
    ox, oy = fx - FIRE[0], fy - FIRE[1]  # from here on everything is measured from the takeoff mat
    shift = lambda line: [(x - ox, y - oy) for x, y in line]  # noqa: E731
    keep_out = ((0, 0), FIRE, (FIRE[0] / 2, FIRE[1] / 2), (-10, -6))
    houses = [h for h in houses if abs(h[0] - ox) < HALF and abs(h[1] - oy) < HALF and all(math.hypot(h[0] - ox - x, h[1] - oy - y) > 13 + h[2] / 2 for x, y in keep_out)]
    houses = [_house(shift(ring), high) for *_, ring, high in sorted(houses, key=lambda h: math.hypot(h[0] - ox, h[1] - oy))[:5000]]
    roads = [(what, part, bridge) for what, line, bridge in roads for part in _cut_line(shift(line), HALF)]
    rails = [part for line in rails for part in _cut_line(shift(line), HALF)]
    streams = [(what, part) for what, line in streams for part in _cut_line(shift(line), HALF)]
    waters = [Patch(w.what, cut) for w in waters if (cut := [c for r in w.rings if len(c := _cut_ring(shift(r), HALF)) > 2])]
    covers = [(c.what, cut) for c in covers if len(cut := _cut_ring(shift(c.rings[0]), HALF)) > 2]
    spots = [(kind, x - ox, y - oy) for kind, x, y in spots]
    dry = lambda x, y: not any(w.has(x, y) for w in waters)  # noqa: E731

    homes, made_up = _homes(houses, roads, dry, rnd)
    houses += made_up
    away = Near([(h[0], h[1], h[2]) for h in houses])
    nodes = [(FIRE[0] + 14, FIRE[1] + 12)]
    for turn in (200, 320, 80):  # the other sensors stand around the field, in the open
        around = [(math.sin(math.radians(turn + t)) * r, math.cos(math.radians(turn + t)) * r) for r in (230, 180, 280) for t in (0, 20, -20, 40, -40)]
        nodes.append(max(around, key=lambda p: (dry(*p), min(40, away.closest(*p, 60)))))
    cm = lambda x, y: {"x": round(x / METERS), "y": round(y / METERS)}  # noqa: E731
    base, road = SITES["kalampangan"], min((_nearest(line, 0, 0) for what, line, _ in roads if WIDTH[what.removesuffix("_construction")] > 2), default=None)
    come = (road[1], road[2]) if road and 25 < road[0] < 260 and (road[1] * FIRE[0] + road[2] * FIRE[1]) / road[0] < 40 else (-124.0, 20.0)  # the crew comes from the road, but not through the fire
    here = min(names, default=(0, ""))[1] or f"{abs(lat):.2f}\u00b0 {'S' if lat < 0 else 'N'}, {abs(lon):.2f}\u00b0 {'W' if lon < 0 else 'E'}"
    fire = [round(FIRE[0] / METERS), round(FIRE[1] / METERS)]
    listed = [{"n": k, **cm(x, y), "faces": round(bearing(x, y, *FIRE) / 10) * 10 % 360} for k, (x, y) in enumerate(homes, 1)]
    you, window = _you(homes, houses)
    land = {
        "note": "Made by bridge/anywhere.py. The map is real. The people, the calls and the fire are made up.", "id": name, "name": here, "made": True, "mapped": len(homes) - len(made_up),
        "grows": "field", "first": "first_field", "radius": base["radius"], "scale": base["scale"], "need": base["need"], "crew": [{"pump": False, **c} for c in base["crew"]], "alarm": 1, "views": base["views"], "wind_from": 135, "fire": fire,
        "homes": listed, "you": you, "window": window, "places": [{"id": p, **cm(x, y)} for p, (x, y) in _places(roads, rails, streams, waters, covers, spots).items()],
        "nodes": [{"id": k, **cm(x, y)} for k, (x, y) in enumerate(nodes, 1)], "arrive": [[round(come[0] * k / METERS), round(come[1] * k / METERS)] for k in (1, 0.4)] + [[-30, 0]],
        "things": [{"id": "holes", "x": fire[0] - 70, "y": fire[1] - 63}, {"id": "flames", "x": fire[0], "y": fire[1]}, {"id": "burnt", "x": fire[0] - 130, "y": fire[1] + 27}, {"id": "engine", "x": -95, "y": 10}, {"id": "post", "x": -70, "y": -40}],
    }
    land["script"] = answers(land, None)

    tidy = lambda line: [[round(x, 1), round(y, 1)] for x, y in line]  # noqa: E731
    roof = lambda w, d: 2 if w * d > 420 else rnd.choice([0, 0, 1, 1, 4, 2])  # noqa: E731
    tall = lambda h: min(70.0, h) if h != 5 else rnd.choice([3.2, 3.4, 3.6, 6.4]) + rnd.uniform(0, 0.4)  # 5 is what the map says when it does not know  # noqa: E731
    x0, y0 = mx + ox / scale, my - oy / scale
    site = {
        "name": name, "half": HALF, "x0": -HALF, "y0": -HALF, "satellite": "EOxCloudless 2016", "center": [round(x0 * 360 - 180, 6), round(math.degrees(math.atan(math.sinh(math.pi * (1 - 2 * y0)))), 6)],
        "buildings": [[round(x, 1), round(y, 1), round(w, 1), round(d, 1), round(turn, 1), round(tall(h), 1), roof(w, d)] for x, y, w, d, turn, h in houses], "trees": [], "window": [round(homes[you - 1][0], 1), round(homes[you - 1][1], 1)],
        "roads": [[WIDTH[what.removesuffix("_construction")], tidy(line)] for what, line, _ in roads if what != "path"], "tracks": [tidy(line) for what, line, _ in roads if what == "path"] + [tidy([come, (come[0] * 0.4, come[1] * 0.4), (0, 0)])],
        "rail": tidy(max(rails, key=lambda r: math.dist(r[0], r[-1]))) if rails else None, "rivers": [], "lakes": [[tidy(r) for r in w.rings] for w in waters],
        "canals": [[{"river": 7, "canal": 5.5, "drain": 3.4, "ditch": 2.4}.get(what, 2.6), tidy(line)] for what, line in streams], "fields": [[what, tidy(r)] for what, r in covers],
    }
    return Made(land, site)


def _patches(what: str, rings) -> list[Patch]:
    """One feature may be many polygons. In a tile, y points down: an outer ring turns the other way here, and its holes follow it."""
    out: list[list] = []
    for ring in rings:
        if len(ring) > 2:
            if _area(ring) < 0 or not out:
                out.append([ring])
            else:
                out[-1].append(ring)
    return [Patch(what, r) for r in out]


def _fire_at(houses, roads, streams, covers, urban, wet) -> tuple[float, float]:
    """Open ground near the chosen point, with people living around it."""
    near, half = Near([(h[0], h[1], h[2]) for h in houses]), AWAY - 30
    ways = Near([p for _, line, *_ in [*roads, *streams] for a, b in zip(line, line[1:], strict=False) for p in ((a[0] + (b[0] - a[0]) * k / m, a[1] + (b[1] - a[1]) * k / m) for m in [max(1, int(math.dist(a, b) // 15))] for k in range(m + 1)) if abs(p[0]) < 600 and abs(p[1]) < 600], 30)
    found = []
    for i in range(-half, half + 1, 30):
        for j in range(-half, half + 1, 30):
            far = math.hypot(i, j)
            if far > half or wet(i, j) or wet(i - FIRE[0], j - FIRE[1]):
                continue
            room = min(near.closest(i, j, 120), near.closest(i - FIRE[0], j - FIRE[1], 60) * 2)
            cover = max((OPEN[c.what] for c in covers if c.has(i, j)), default=0.5)
            if any(u.has(i, j) for u in urban):
                cover = 0
            clear = min(ways.closest(i, j, 25), ways.closest(i - FIRE[0], j - FIRE[1], 25)) / 25
            found.append((room / 40 + cover + clear - far / AWAY * 1.6, i, j))
    if not found:
        raise NoLand("water")

    some = houses[::len(houses) // 1200 + 1]  # enough to tell on which sides people live

    def around(x: float, y: float) -> int:
        return len({int(bearing(x, y, h[0], h[1]) // 40) for h in some if 130 < math.hypot(h[0] - x, h[1] - y) < 560})
    _, x, y = max((s + around(i, j) / 9 * 2.4, i, j) for s, i, j in sorted(found, reverse=True)[:60])
    return float(x), float(y)


def _homes(houses, roads, dry, rnd) -> tuple[list[tuple[float, float]], list[tuple]]:
    """Nine houses on all sides of the fire, some near and some far. Whatever the map does not have is made up, beside a road if there is one."""
    lived = [h for h in houses if 24 <= h[2] * h[3] <= 700 and 150 < math.hypot(h[0] - FIRE[0], h[1] - FIRE[1]) < 640]
    chosen, new = [], []
    side = lambda x, y: int(bearing(*FIRE, x, y) // 40)  # noqa: E731
    apart = lambda x, y, least: all(math.hypot(x - a, y - b) > least for a, b in chosen)  # noqa: E731
    by_side = defaultdict(list)
    for h in lived:
        by_side[side(h[0], h[1])].append(h)
    for k in range(9):
        goal = (260, 420, 330)[k % 3]
        fits = [h for h in by_side[k] if apart(h[0], h[1], 90)]
        if fits:
            h = min(fits, key=lambda h: abs(math.hypot(h[0] - FIRE[0], h[1] - FIRE[1]) - goal))
            chosen.append((h[0], h[1]))
    for least in (150, 90):  # some sides are empty: take more from the others, as far apart as possible
        for h in sorted(lived, key=lambda h: abs(math.hypot(h[0] - FIRE[0], h[1] - FIRE[1]) - 380)):
            if len(chosen) < 9 and apart(h[0], h[1], least):
                chosen.append((h[0], h[1]))
    beside = [(x, y, math.degrees(math.atan2(b[1] - a[1], b[0] - a[0]))) for what, line, _ in roads if WIDTH[what.removesuffix("_construction")] < 9 for a, b in zip(line, line[1:], strict=False) if (d := math.dist(a, b)) > 1
              for m in [max(1, int(d // 40))] for t in range(m) for x, y in [(a[0] + (b[0] - a[0]) * (t + 0.5) / m - (b[1] - a[1]) / d * 14, a[1] + (b[1] - a[1]) * (t + 0.5) / m + (b[0] - a[0]) / d * 14)]]
    for k in range(18):
        if len(chosen) >= 9:
            break
        turn = k * 160 % 360 + 20 + rnd.uniform(-12, 12)  # round and round, so that they never all stand on one side
        r = (270, 400, 330)[k % 3]
        x, y = FIRE[0] + math.sin(math.radians(turn)) * r, FIRE[1] + math.cos(math.radians(turn)) * r
        road = min(((math.hypot(p[0] - x, p[1] - y), *p) for p in beside if 150 < math.hypot(p[0] - FIRE[0], p[1] - FIRE[1]) < 640 and apart(p[0], p[1], 90)), default=(999, 0, 0, 0))
        x, y, way = road[1:] if road[0] < 130 else (x, y, rnd.uniform(0, 180))
        if dry(x, y) and apart(x, y, 80) and abs(x) < HALF - 40 and abs(y) < HALF - 40:
            chosen.append((x, y))
            new.append((x, y, 9.5, 7.0, way % 180, 3.4))
    if len(chosen) < 3:
        raise NoLand("water")
    return sorted(chosen, key=lambda p: (bearing(*FIRE, *p) + 60) % 360), new  # numbered around the field, beginning in the north west


def _window(at, houses) -> float:
    """How high one has to live in this house to see the smoke over the roofs in between. Meters; web/src/cameras.ts looks out there."""
    far, high = math.dist(at, FIRE), 6.4
    eye = (at[0] - (FIRE[0] - at[0]) / far * 4, at[1] - (FIRE[1] - at[1]) / far * 4)
    for x, y, w, d, _, tall in houses:
        s = math.hypot(x - eye[0], y - eye[1])
        if s < far * 0.92 and _nearest([eye, FIRE], x, y)[0] < max(w, d) / 2 + 2:
            t = max(0.0, s - max(w, d) / 2) / far
            high = max(high, (tall + 2.4 - 12 * t) / (1 - t))
    return round(min(60.0, high), 1)


def _you(homes, houses) -> tuple[int, float]:
    """The house that a visitor plays, and its window: not too far, with as little as possible between it and the smoke."""
    windows = [_window(at, houses) for at in homes]
    best = min(range(len(homes)), key=lambda k: abs(math.dist(homes[k], FIRE) - 260) / 60 + (windows[k] - 6.4) / 2.5)
    return best + 1, windows[best]


def _places(roads, rails, streams, waters, covers, spots) -> dict[str, tuple[float, float]]:
    """What people here would name when somebody asks them which way: at most seven, all of them words that Halo understands."""
    best: dict[str, tuple[float, float, float]] = {}

    def add(kind: str, x: float, y: float) -> None:
        d = math.hypot(x - FIRE[0], y - FIRE[1])
        if 60 < d < 700 and abs(x) < HALF and abs(y) < HALF and d < best.get(kind, (9e9,))[0]:
            best[kind] = (d, x, y)

    def along(kind: str, line) -> None:
        add(kind, *_nearest(line, *FIRE)[1:])

    for kind, x, y in spots:
        add(kind, x, y)
    for what, line in streams:
        along({"river": "river", "canal": "canal", "drain": "canal", "ditch": "canal"}.get(what, "stream"), line)
    for w in waters:
        along({"river": "river", "ocean": "sea"}.get(w.what, "lake"), [*w.rings[0], w.rings[0][0]])
    for line in rails:
        along("railway", line)
    for what, line, bridge in roads:
        if bridge:
            add("bridge", *line[len(line) // 2])
        if what in ("motorway", "trunk", "primary", "secondary"):
            along("main_road", line)
    for what, ring in covers:
        if what == "wood" and abs(_area(ring)) > 4000:
            along("woods", [*ring, ring[0]])
    out: dict[str, tuple[float, float]] = {"post": (-10.5, -6.0)}
    for kind, (_, x, y) in sorted(best.items(), key=lambda b: b[1][0]):
        if len(out) < 7 and all(math.hypot(x - a, y - b) > 70 for a, b in out.values()):
            out[kind] = (x, y)
    return out


# ---- the server --------------------------------------------------------------------------------------------------

async def _download(url: str, params: dict | None = None) -> bytes:
    async with httpx.AsyncClient(timeout=12, follow_redirects=False, headers={"User-Agent": "Halo training website"}) as web:
        answer = await web.get(url, params=params)
        if answer.status_code in (204, 404):  # the open sea has no tiles
            return b""
        answer.raise_for_status()
        return answer.content


class Lands:
    """Makes each land once and keeps the last ones."""

    def __init__(self, download=_download, now=time.monotonic):
        self._download, self._now = download, now
        self._made: OrderedDict[str, Made] = OrderedDict()
        self._doing: dict[str, asyncio.Task] = {}
        self._source, self._until = "", 0.0
        self._few = asyncio.Semaphore(2)  # phone calls run next to this
        self.limits: tuple = ()  # of new lands: for each visitor, and for everybody together

    def known(self, name: str | None) -> dict | None:
        """What a training needs, if this land was made already."""
        made = self._made.get(name or "")
        return made.land if made else None

    async def get(self, name: str) -> Made:
        if not where(name):
            raise NoLand("where")
        if name in self._made:
            self._made.move_to_end(name)
            return self._made[name]
        task = self._doing.get(name)
        if not task:
            task = self._doing[name] = asyncio.create_task(self._make(name))
            task.add_done_callback(lambda t: (self._doing.pop(name, None), t.cancelled() or t.exception()))
        return await asyncio.shield(task)

    async def ask(self, name: str, who: str) -> Made:
        """The same for a visitor. Only a new land makes work for us and for the map, so only those are counted."""
        if where(name) and name not in self._made and self.limits:
            each, everybody = self.limits
            if each.full(who) or everybody.full("all"):
                raise NoLand("later")
            each.add(who)
            everybody.add("all")
        return await self.get(name)

    async def _make(self, name: str) -> Made:
        async with self._few:
            try:
                if self._now() >= self._until:
                    source = json.loads(await self._download(TILES))["tiles"][0]
                    if not source.startswith("https://tiles.openfreemap.org/"):
                        raise ValueError("an unknown source")
                    self._source, self._until = source, self._now() + 3600
                wanted, n = tiles_for(*where(name)), 2 ** ZOOM
                raw = await asyncio.gather(*(self._download(self._source.format(z=ZOOM, x=i % n, y=j)) for i, j in wanted))
                made = await asyncio.to_thread(build, name, {at: r for at, r in zip(wanted, raw, strict=True) if r})
            except (httpx.HTTPError, ValueError, KeyError, IndexError, TypeError, OSError) as error:
                print(f"no map for a training: {type(error).__name__}", flush=True)
                raise NoLand("map") from error
        self._made[name] = made
        while len(self._made) > KEEP:
            self._made.popitem(last=False)
        return made

    async def find(self, words: str) -> list[dict]:
        try:
            found = json.loads(await self._download(FIND, {"q": words, "limit": 12, "lang": "en"}))["features"]
        except (httpx.HTTPError, ValueError, KeyError, TypeError) as error:
            raise NoLand("map") from error
        out = []
        for f in found:
            p, (lon, lat) = f["properties"], f["geometry"]["coordinates"][:2]
            name = p.get("name") or " ".join(x for x in (p.get("street"), p.get("housenumber")) if x)
            region = ", ".join(dict.fromkeys(x for x in (p.get("city") or p.get("district"), p.get("county"), p.get("state"), p.get("country")) if x and x != name))
            one = {"name": str(name)[:80], "region": region[:120], "at": [round(lat, 4), round(lon, 4)]}
            twice = any((o["name"], o["region"]) == (one["name"], one["region"]) and math.dist(o["at"], one["at"]) < 0.03 for o in out)  # the village, its border and its bus stop
            if name and abs(lat) <= 75 and not twice:
                out.append(one)
        return out[:6]


STATUS = {"where": 400, "water": 422, "map": 502, "later": 429}


def add_lands(app: FastAPI, lands: Lands, visitor, same_site, limiter) -> None:
    asked, asked_all = limiter(60, 600), limiter(600, 600)
    lands.limits = limiter(40, 3600), limiter(400, 3600)

    def no(why: str) -> JSONResponse:
        return JSONResponse({"error": why}, STATUS[why], {"Cache-Control": "no-store"})

    @app.get("/api/land/{name}")
    async def land(request: Request, name: str):
        if not same_site(request):
            return no("where")
        try:
            made = await lands.ask(name, visitor(request))
        except NoLand as why:
            return no(str(why))
        return JSONResponse({"land": {k: v for k, v in made.land.items() if k != "script"}, "site": made.site}, headers={"Cache-Control": "no-store"})

    @app.get("/api/find")
    async def find(request: Request, q: str = ""):
        words = " ".join(q.split())[:100]
        if not same_site(request) or len(words) < 2:
            return no("where")
        if asked.full(visitor(request)) or asked_all.full("all"):
            return no("later")
        asked.add(visitor(request))
        asked_all.add("all")
        try:
            return JSONResponse(await lands.find(words), headers={"Cache-Control": "private, max-age=3600"})
        except NoLand as why:
            return no(str(why))
