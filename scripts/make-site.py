"""Builds the digital twin of a real place from open data: every building, road, canal, field and tree where it really is.

    pip install pyarrow rasterio shapely pillow numpy
    python scripts/make-site.py jambangan [--cache FOLDER]

Reads scripts/sites/NAME.json (where it is, and which fields grow what), then
  * Overture Maps for buildings, roads, rails and water (from OpenStreetMap and others), and
  * one cloudless Sentinel-2 picture for the colours of the ground, the roofs and the trees,
and writes web/public/sites/NAME/{site.json,ground.jpg,mask.png}. Both sources are open and need no key.
Only the map is real. The people, the phone calls and the fire in a training are made up.
"""
from __future__ import annotations

import argparse
import concurrent.futures as cf
import json
import math
import os
import random
from pathlib import Path

import numpy as np
import pyarrow as pa
import pyarrow.compute as pc
import pyarrow.fs as fs
import pyarrow.parquet as pq
import rasterio
import shapely
from PIL import Image, ImageDraw, ImageFilter
from rasterio.warp import transform
from rasterio.windows import from_bounds

ROOT = Path(__file__).resolve().parents[1]
RELEASE = "overturemaps-us-west-2/release/2026-12-16.0/"
SENTINEL = "https://sentinel-cogs.s3.us-west-2.amazonaws.com/sentinel-s2-l2a-cogs/"
THEMES = {"buildings": "theme=buildings/type=building", "roads": "theme=transportation/type=segment", "water": "theme=base/type=water"}
WIDTH = {"trunk": 9, "primary": 8, "secondary": 7, "tertiary": 6, "unclassified": 4.5, "residential": 4.2, "living_street": 3.6, "service": 3.2, "track": 2.6, "path": 1.4, "footway": 1.4}


def overture(theme: str, box: tuple, cache: Path) -> list[dict]:
    """Reads only the parts of the worldwide files that touch this box."""
    path = cache / f"{theme}.parquet"
    if not path.is_file():
        s3 = fs.S3FileSystem(anonymous=True, region="us-west-2", proxy_options=os.environ.get("HTTPS_PROXY") or None)
        names = [f.path for f in s3.get_file_info(fs.FileSelector(RELEASE + THEMES[theme])) if f.path.endswith("parquet")]

        def groups(name):
            meta = pq.ParquetFile(name, filesystem=s3).metadata
            at = {meta.schema.column(i).path: i for i in range(meta.num_columns)}
            for g in range(meta.num_row_groups):
                st = lambda c: meta.row_group(g).column(at["bbox." + c]).statistics  # noqa: B023, E731
                if st("xmin").min <= box[2] and st("xmax").max >= box[0] and st("ymin").min <= box[3] and st("ymax").max >= box[1]:
                    yield name, g

        def read(job):
            t = pq.ParquetFile(job[0], filesystem=s3).read_row_group(job[1])
            b = t["bbox"].combine_chunks()
            side = lambda c: pc.struct_field(b, c)  # noqa: E731
            keep = pc.and_(pc.and_(pc.less_equal(side("xmin"), box[2]), pc.greater_equal(side("xmax"), box[0])), pc.and_(pc.less_equal(side("ymin"), box[3]), pc.greater_equal(side("ymax"), box[1])))
            return t.filter(keep)

        with cf.ThreadPoolExecutor(32) as pool:
            jobs = [j for found in pool.map(lambda n: list(groups(n)), names) for j in found]
        with cf.ThreadPoolExecutor(8) as pool:
            pq.write_table(pa.concat_tables(list(pool.map(read, jobs)), promote_options="permissive"), path)
    return pq.read_table(path).to_pylist()


class Site:
    def __init__(self, name: str, cache: Path):
        self.name, self.cfg = name, json.loads((ROOT / f"scripts/sites/{name}.json").read_text(encoding="utf-8"))
        self.crs, (lon, lat) = self.cfg["crs"], self.cfg["center"]
        (self.cx,), (self.cy,) = transform("EPSG:4326", self.crs, [lon], [lat])
        self.half, self.px = self.cfg["half"], self.cfg["pixels"]
        ox, oy = self.cfg["mat"]  # the takeoff mat is the origin of the twin: x is east, y is north, in meters
        self.ox, self.oy = self.cx + (ox - self.px / 2) * 2 * self.half / self.px, self.cy - (oy - self.px / 2) * 2 * self.half / self.px
        self.x0, self.y0 = self.cx - self.half - self.ox, self.cy - self.half - self.oy
        d = (self.half + 60) / 110000
        self.box, self.cache = (lon - d, lat - d, lon + d, lat + d), cache / name
        self.cache.mkdir(parents=True, exist_ok=True)

    def at(self, p) -> tuple[float, float]:
        """A pixel of the preview picture, in meters."""
        return self.x0 + p[0] * 2 * self.half / self.px, self.y0 + 2 * self.half - p[1] * 2 * self.half / self.px

    def meters(self, g):
        def turn(a):
            x, y = transform("EPSG:4326", self.crs, a[:, 0].tolist(), a[:, 1].tolist())
            return np.column_stack([np.array(x) - self.ox, np.array(y) - self.oy])
        return shapely.transform(g, turn)

    def satellite(self) -> np.ndarray:
        path = self.cache / "satellite.npy"
        if not path.is_file():
            os.environ.update(GDAL_DISABLE_READDIR_ON_OPEN="EMPTY_DIR", CPL_VSIL_CURL_ALLOWED_EXTENSIONS=".tif")
            with rasterio.open(f"/vsicurl/{SENTINEL}{self.cfg['satellite']}/TCI.tif") as d:
                w = from_bounds(self.cx - self.half, self.cy - self.half, self.cx + self.half, self.cy + self.half, d.transform)
                np.save(path, d.read(window=w, out_shape=(3, self.half // 5, self.half // 5), resampling=rasterio.enums.Resampling.nearest).transpose(1, 2, 0))
        return np.load(path)


def lines(g):
    return [x for x in getattr(g, "geoms", [g]) if x.geom_type == "LineString"]


def polygons(g):
    return [x for x in getattr(g, "geoms", [g]) if x.geom_type == "Polygon"]


def build(site: Site) -> None:
    c, rnd = site.cfg, random.Random(7)
    area = shapely.box(site.x0, site.y0, site.x0 + 2 * site.half, site.y0 + 2 * site.half)
    rows = {}
    for theme in THEMES:
        rows[theme] = []
        for r in overture(theme, site.box, site.cache):
            g = shapely.make_valid(shapely.from_wkb(r["geometry"]))
            g = site.meters(shapely.intersection(g, shapely.box(*site.box))).intersection(area)
            if not g.is_empty:
                rows[theme].append((r, g))
    sat = site.satellite().astype(np.float32)
    n = sat.shape[0]

    def colour(x, y):
        return sat[min(n - 1, max(0, int((site.y0 + 2 * site.half - y) / (2 * site.half) * n))), min(n - 1, max(0, int((x - site.x0) / (2 * site.half) * n)))]

    # ---- what stands where
    buildings, shapes = [], []
    for r, g in rows["buildings"]:
        for p in polygons(g):
            if p.area < 14:
                continue
            q = p.minimum_rotated_rectangle
            a = np.array(q.exterior.coords)[:4]
            e, f = a[1] - a[0], a[2] - a[1]
            w, d = float(np.hypot(*e)), float(np.hypot(*f))
            if w < d:
                w, d, e = d, w, f
            fill = min(1.0, p.area / max(1, w * d)) ** 0.5
            w, d = max(3.2, w * fill), max(3, d * fill)
            r_, g_, b_ = colour(q.centroid.x, q.centroid.y)
            light = (r_ + g_ + b_) / 3
            roof = 0 if r_ > g_ * 1.13 else 2 if light > 205 else 3 if b_ > r_ * 1.1 else rnd.choice([0, 0, 1, 1, 4]) if w * d < 400 else 2
            floors = r.get("num_floors") or (2 if rnd.random() < c.get("upstairs", 0.12) and 45 < w * d < 260 else 1)
            high = r.get("height") or (rnd.uniform(6, 8) if w * d > 600 else 3.1 * floors + rnd.uniform(-0.1, 0.5))
            buildings.append([round(q.centroid.x, 1), round(q.centroid.y, 1), round(w, 1), round(d, 1), round(math.degrees(math.atan2(e[1], e[0])) % 180, 1), round(high, 1), roof])
            shapes.append(p)
    if c.get("roofs_from_space"):  # where the map has gaps, bright roofs in the picture show the missing houses
        near, lum = shapely.STRtree(shapes), sat.mean(2)
        for i in range(2, n - 2):
            for j in range(2, n - 2):
                if lum[i, j] > c["roofs_from_space"] and lum[i, j] >= lum[i - 2:i + 3, j - 2:j + 3].max():
                    x, y = site.x0 + (j + 0.5) / n * 2 * site.half, site.y0 + 2 * site.half - (i + 0.5) / n * 2 * site.half
                    if len(near.query(shapely.Point(x, y).buffer(15), "intersects")) == 0:
                        red, grn, blu = sat[i, j]
                        buildings.append([round(x, 1), round(y, 1), round(rnd.uniform(8, 13), 1), round(rnd.uniform(6, 8), 1), c.get("turn", 0) + rnd.choice([0, 90]), 3.3, 0 if red > grn * 1.1 else 3 if blu > red * 1.08 else 2])
                        shapes.append(shapely.Point(x, y).buffer(5))
    lived = {}
    for k, at in c.get("points", {}).items():  # the homes of the training stand at real houses
        if k.startswith("h"):
            x, y = site.at(at)
            house = min(buildings, key=lambda b: math.hypot(b[0] - x, b[1] - y))
            if math.hypot(house[0] - x, house[1] - y) > 45:
                house = [round(x, 1), round(y, 1), 9.5, 7.0, c.get("turn", 0), 3.4, rnd.choice([0, 2])]
                buildings.append(house)
                shapes.append(shapely.Point(x, y).buffer(5))
            lived[k] = house[:2]
    roads = [(WIDTH.get(r["class"], 3), r["class"], x) for r, g in rows["roads"] if r["subtype"] == "road" for x in lines(g)]
    rails = [x for r, g in rows["roads"] if r["subtype"] == "rail" for x in lines(g)]
    rail = shapely.line_merge(shapely.union_all(rails)) if rails else None
    rail = max(lines(rail), key=lambda x: x.length) if rail else None
    tracks = [shapely.LineString([site.at(p) for p in t]) for t in c.get("tracks", [])]
    rivers = [p for r, g in rows["water"] for p in polygons(g)]
    canals = [(5.5 if r["class"] == "drain" else 3.4, x) for r, g in rows["water"] for x in lines(g) if r["class"] in ("ditch", "drain", "canal", "stream")]
    if not rivers:
        rivers += [x.buffer(c.get("river", 9)) for r, g in rows["water"] for x in lines(g) if r["subtype"] == "river"]
    fields = [(f["grows"], shapely.Polygon([site.at(p) for p in f["at"]])) for f in c["fields"]]

    # ---- the ground, seen from above
    size = 2048
    to = lambda pts: [((x - site.x0) / (2 * site.half) * size, (site.y0 + 2 * site.half - y) / (2 * site.half) * size) for x, y in pts]  # noqa: E731
    scale = size / (2 * site.half)
    base = Image.fromarray(np.clip(sat, 0, 255).astype(np.uint8)).resize((size, size), Image.BICUBIC).filter(ImageFilter.GaussianBlur(2.2))
    g = np.asarray(base).astype(np.float32) / 255
    g = np.clip(g, 0, 1) ** 0.82
    grey = g.mean(2, keepdims=True)
    g = np.clip((grey + (g - grey) * c.get("vivid", 1.0)) * c.get("bright", 1.0), 0, 1)
    noise = np.random.default_rng(3)
    grain = sum(np.asarray(Image.fromarray(noise.random((k, k), dtype=np.float32)).resize((size, size), Image.BICUBIC)) * a for k, a in ((64, 0.5), (256, 0.3), (1024, 0.2)))[..., None]

    def mask(shapes_, grow=0.0, blur=1.0):
        m = Image.new("L", (size, size), 0)
        d = ImageDraw.Draw(m)
        for x in shapes_:
            for p in polygons(x.buffer(grow) if grow else x):
                d.polygon(to(p.exterior.coords), fill=255)
                for hole in p.interiors:
                    d.polygon(to(hole.coords), fill=0)
        return (np.asarray(m.filter(ImageFilter.GaussianBlur(blur)) if blur else m).astype(np.float32) / 255)[..., None]

    lay = lambda under, m, rgb, k=0.25: under * (1 - m) + m * np.array(rgb, np.float32) * (1 - k + 2 * k * grain)  # noqa: E731
    yards = mask(shapes, 7, 5)
    camp = [shapely.Point(0, 0).buffer(15)]  # trodden ground around the takeoff mat
    g = lay(g, yards * 0.86, c.get("yard", [0.43, 0.38, 0.31]))
    for grows, rgb in (("stubble", [0.50, 0.42, 0.28]), ("soil", [0.44, 0.31, 0.22]), ("burnt", [0.13, 0.11, 0.10])):
        g = lay(g, mask([f for k, f in fields if k == grows], 0, 3) * 0.62, rgb)
    g = lay(g, mask([f for k, f in fields if k == "cane"], 0, 2) * 0.8, [0.36, 0.33, 0.20])
    wet = [x.buffer(w / 2 + 1.6) for w, x in canals] + [r.buffer(3) for r in rivers]
    g = lay(g, mask(wet, 0, 2.5) * 0.8, [0.27, 0.27, 0.17])
    road = mask([x.buffer(w / 2) for w, k, x in roads if k not in ("track", "path", "footway")], 0, 0.7)
    g = lay(g, mask([x.buffer(w / 2 + 1.2) for w, _, x in roads], 0, 1.5) * 0.7, [0.47, 0.42, 0.34])
    g = lay(g, road, c.get("road", [0.37, 0.36, 0.35]), 0.1)
    path = mask([x.buffer(1.7) for x in tracks] + [x.buffer(w / 2) for w, k, x in roads if k in ("track", "path", "footway")], 0, 0.8)
    g = lay(g, path, [0.53, 0.44, 0.33])
    g = lay(g, mask(camp, 0, 6) * 0.8, [0.50, 0.41, 0.30])
    if rail is not None:
        g = lay(g, mask([rail], 3.6, 1), [0.40, 0.38, 0.36], 0.4)

    # ---- what grows where: red is tall crop, green is low growth, blue is bare (roads, yards, water)
    green = np.asarray(Image.fromarray(np.clip((sat[..., 1] / np.maximum(sat[..., 0], 1) - 0.86) / 0.42 * 255, 0, 255).astype(np.uint8)).resize((size, size), Image.BICUBIC)).astype(np.float32)[..., None] / 255
    bare = np.clip(np.maximum.reduce([mask(shapes, 1.4, 1), road, path, mask(wet, 0, 1), mask(camp, 0, 2), mask([rail], 5, 1) if rail is not None else road * 0]), 0, 1)
    tall = np.maximum(mask([f for k, f in fields if k == "cane"], -1.5, 1), 0.68 * mask([f for k, f in fields if k == "young"], -1.5, 1)) * (1 - bare)
    low = np.clip(green * (1 - yards * 0.6) + 0.25, 0, 1) * (1 - bare) * (1 - mask([f for k, f in fields if k in ("soil", "burnt", "cane")], 0, 2) * 0.93) * (1 - mask([f for k, f in fields if k == "stubble"], 0, 2) * 0.6)
    out = ROOT / "web/public/sites" / site.name
    out.mkdir(parents=True, exist_ok=True)
    Image.fromarray((np.clip(g, 0, 1) * 255).astype(np.uint8)).save(out / "ground.jpg", quality=84)
    Image.fromarray((np.clip(np.concatenate([tall, low, bare], 2), 0, 1) * 255).astype(np.uint8)).resize((1024, 1024), Image.BOX).save(out / "mask.png", optimize=True)

    # ---- trees where the picture is dark green, outside fields, roads and roofs
    stay = shapely.union_all([f for k, f in fields] + [x.buffer(w / 2 + 1) for w, _, x in roads] + [r.buffer(1) for r in rivers] + [x.buffer(w / 2) for w, x in canals] + ([rail.buffer(6)] if rail is not None else []) + [x.buffer(4) for x in tracks] + camp)
    shapely.prepare(stay)
    index, trees, step = shapely.STRtree(shapes), [], c.get("tree_step", 9)
    for i in range(int(2 * site.half / step)):
        for j in range(int(2 * site.half / step)):
            x, y = site.x0 + (i + rnd.random()) * step, site.y0 + (j + rnd.random()) * step
            r_, g_, b_ = colour(x, y)
            thick = (g_ / max(1, r_) - 1.02) * 3.2 + (62 - g_) / 90
            if rnd.random() > thick or stay.contains(shapely.Point(x, y)) or len(index.query(shapely.Point(x, y).buffer(1.6), "intersects")):
                continue
            homes = len(index.query(shapely.Point(x, y).buffer(30)))
            kind = rnd.choices([0, 1, 2, 3], c["trees_near"] if homes else c["trees_far"])[0]
            trees.append([round(x, 1), round(y, 1), round(rnd.uniform(0.7, 1.3), 2), kind])
    rnd.shuffle(trees)
    trees = trees[:c.get("trees", 2600)]

    def path_of(x, step_=1.2):
        return [[round(a, 1), round(b, 1)] for a, b in x.simplify(step_).coords]

    land = ROOT / f"bridge/sites/{site.name}.json"  # nothing stands on the roof of the house whose window one looks out of
    you = next((h for h in json.loads(land.read_text(encoding="utf-8"))["homes"] if h["n"] == json.loads(land.read_text(encoding="utf-8"))["you"]), None) if land.is_file() else None
    data = {
        **({"window": [round(you["x"] * 0.15, 1), round(you["y"] * 0.15, 1)]} if you else {}), "name": site.name, "center": c["center"], "half": site.half, "x0": round(site.x0, 1), "y0": round(site.y0, 1), "satellite": c["satellite"].split("/")[-1],
        "buildings": buildings, "trees": trees,
        "roads": [[w, path_of(x)] for w, k, x in roads if k not in ("path", "footway")], "tracks": [path_of(x) for x in tracks],
        "rail": path_of(rail, 0.3) if rail is not None else None, "canals": [[w, path_of(x)] for w, x in canals],
        "rivers": [path_of(p.exterior) for p in rivers], "fields": [[k, path_of(f.exterior)] for k, f in fields],
    }
    (out / "site.json").write_text(json.dumps(data, separators=(",", ":")))
    print(site.name, {k: len(v) for k, v in data.items() if isinstance(v, list)}, {f.name: f"{f.stat().st_size // 1024} KB" for f in out.iterdir()})
    print("scenario points (cm of the drone's world, scale 15):", {k: [round(v / 0.15) for v in lived.get(k, site.at(p))] for k, p in c.get("points", {}).items()})


if __name__ == "__main__":
    a = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    a.add_argument("name")
    a.add_argument("--cache", type=Path, default=ROOT / ".site-cache")
    args = a.parse_args()
    build(Site(args.name, args.cache))
