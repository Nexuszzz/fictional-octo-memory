import { madeSite, type PlaceId } from "../places";
import type { Line, Site } from "./kit";

/** What scripts/make-site.py does ahead of time for the two places mapped by hand, done here in the browser for any other one:
    the ground from a satellite picture with roads, yards and water painted in, what grows where, and the trees. */
type Sheet = { canvas: HTMLCanvasElement; pen: CanvasRenderingContext2D };
export type Painted = { ground: CanvasImageSource & { width: number; height: number }; mask: CanvasImageSource & { width: number; height: number } };

export const EOX = "https://tiles.maps.eox.at/wmts/1.0.0/", TOP = 14; // the pictures end at this zoom: about ten meters for each pixel
export const satelliteTile = (z: number, x: number, y: number) => `${EOX}s2cloudless_3857/default/g/${z}/${y}/${x}.jpg`;
export const labelTile = (z: number, x: number, y: number) => `${EOX}overlay_bright_3857/default/g/${z}/${y}/${x}.png`;
const EARTH = 40_075_016.686;
/** Where a point is on the square map of the world, from 0 to 1. */
export const mercator = (lat: number, lon: number): [number, number] => [(lon + 180) / 360, (1 - Math.asinh(Math.tan((lat * Math.PI) / 180)) / Math.PI) / 2];
export const unmercator = (x: number, y: number): [number, number] => [(Math.atan(Math.sinh(Math.PI * (1 - 2 * y))) * 180) / Math.PI, x * 360 - 180];
/** The width of the whole map in meters, as measured at this latitude. */
export const around = (lat: number) => EARTH * Math.cos((lat * Math.PI) / 180);

function sheet(size: number): Sheet {
  const canvas = document.createElement("canvas"); canvas.width = canvas.height = size;
  return { canvas, pen: canvas.getContext("2d", { willReadFrequently: size <= 1024 })! };
}
/** From here on one draws in meters, x east and y north. */
function meters({ canvas, pen }: Sheet, site: Site) { const k = canvas.width / (site.half * 2); pen.setTransform(k, 0, 0, -k, -site.x0 * k, (site.y0 + site.half * 2) * k); pen.lineJoin = pen.lineCap = "round"; }
const trace = (pen: CanvasRenderingContext2D, rings: Line[]) => { pen.beginPath(); for (const r of rings) { r.forEach(([x, y], i) => (i ? pen.lineTo(x, y) : pen.moveTo(x, y))); pen.closePath(); } };
const stroke = (pen: CanvasRenderingContext2D, l: Line, width: number) => { pen.beginPath(); for (const [x, y] of l) pen.lineTo(x, y); pen.lineWidth = width; pen.stroke(); };

const picture = (url: string, wait = 9000) => new Promise<HTMLImageElement | null>((done) => {
  const i = new Image(), t = setTimeout(() => done(null), wait);
  i.crossOrigin = "anonymous"; i.onload = () => { clearTimeout(t); done(i); }; i.onerror = () => { clearTimeout(t); done(null); }; i.src = url;
});

/** How the ground looks where no picture came: the colours of what the map says. */
const COVER: Record<string, string> = { farmland: "#857f57", grass: "#6b7845", wetland: "#5c6744", wood: "#39492a", sand: "#b9a578" };
/** Farmland is mown or grazed, sand is bare: less grows there than the picture's green would say. */
const LOW: Record<string, number> = { farmland: 0.62, sand: 0.05 };

/** The land from above, one pixel for about ten meters. */
async function fromSpace(site: Site): Promise<Sheet> {
  const s = sheet(192), { pen } = s, [lon, lat] = site.center!, [mx, my] = mercator(lat, lon), n = 2 ** TOP, wide = around(lat), step = wide / n;
  pen.fillStyle = Math.abs(lat) < 14 ? "#6d7347" : "#74764f"; pen.fillRect(0, 0, 192, 192);
  meters(s, site);
  for (const [what, ring] of site.fields) { pen.fillStyle = COVER[what] ?? COVER.grass; trace(pen, [ring]); pen.fill(); }
  const reach = (site.half * 1.02) / wide, jobs: Promise<void>[] = [], drawn = sheet(192); let all = true;
  meters(drawn, site); drawn.pen.scale(1, -1); // pictures stand upright
  for (let i = Math.floor((mx - reach) * n); i <= (mx + reach) * n; i++) for (let j = Math.floor((my - reach) * n); j <= (my + reach) * n; j++)
    jobs.push(picture(satelliteTile(TOP, ((i % n) + n) % n, j)).then((img) => { if (img) drawn.pen.drawImage(img, (i / n - mx) * wide, (j / n - my) * wide, step * 1.004, step * 1.004); else all = false; }));
  await Promise.all(jobs);
  if (!all) return s;
  // the 2016 pictures are dark and a little blue: bring them to the light of the two places mapped by hand
  const d = drawn.pen.getImageData(0, 0, 192, 192), a = d.data; let sum = 0;
  for (let i = 0; i < a.length; i += 4) { a[i] = Math.min(255, a[i] * 1.24); a[i + 2] *= 0.8; sum += a[i] * 0.3 + a[i + 1] * 0.59 + a[i + 2] * 0.11; }
  const mean = sum / (a.length / 4) / 255, gain = Math.min(2.3, Math.max(0.85, 0.41 / mean ** 0.82)); // after the curve below
  for (let i = 0; i < a.length; i += 4) for (let k = 0; k < 3; k++) a[i + k] = Math.min(255, 255 * (a[i + k] / 255) ** 0.82 * gain);
  s.pen.setTransform(1, 0, 0, 1, 0, 0); s.pen.putImageData(d, 0, 0);
  return s;
}

const kinds = (lat: number): [number[], number[]] => (Math.abs(lat) < 24 ? [[4, 3, 2, 0], [4, 1, 1, 2]] : Math.abs(lat) < 38 ? [[6, 0, 1, 1], [6, 0, 0, 2]] : [[6, 0, 0, 1], [5, 0, 0, 4]]); // near houses, and out in the open
function dice(seed: number) { let a = seed; return () => { a = (a * 16807) % 2147483647; return (a - 1) / 2147483646; }; }

async function paint(site: Site): Promise<Painted> {
  const small = await fromSpace(site), size = matchMedia("(pointer: coarse)").matches ? 1024 : 2048, blur = 512, S = site.half * 2, lat = site.center![1];
  const ground = sheet(size), { pen } = ground;
  pen.imageSmoothingQuality = "high";
  const mid = sheet(blur); mid.pen.imageSmoothingQuality = "high"; mid.pen.drawImage(small.canvas, 0, 0, blur, blur); // in two steps, so that no pixels show
  pen.drawImage(mid.canvas, 0, 0, size, size);
  /** Everything of one colour. ``soft``: drawn small and enlarged, which gives it a blurred edge. */
  const lay = (colour: string, alpha: number, soft: boolean, draw: (pen: CanvasRenderingContext2D) => void) => {
    const s = sheet(soft ? blur / 2 : size); meters(s, site); s.pen.fillStyle = s.pen.strokeStyle = colour; draw(s.pen);
    pen.globalAlpha = alpha; pen.drawImage(s.canvas, 0, 0, size, size); pen.globalAlpha = 1;
  };
  const houses = (grow: number) => (p: CanvasRenderingContext2D) => { for (const [x, y, w, d, turn] of site.buildings) { p.save(); p.translate(x, y); p.rotate((turn * Math.PI) / 180); p.fillRect(-w / 2 - grow, -d / 2 - grow, w + grow * 2, d + grow * 2); p.restore(); } };
  const water = (grow: number) => (p: CanvasRenderingContext2D) => { for (const l of site.lakes ?? []) { trace(p, l); p.fill("evenodd"); if (grow) { p.lineWidth = grow * 2; p.stroke(); } } for (const [w, l] of site.canals) stroke(p, l, w + grow * 2); };
  const wide = site.roads.filter(([w]) => w > 3), narrow = [...site.roads.filter(([w]) => w <= 3).map(([, l]) => l), ...site.tracks];
  const camp = (r: number) => (p: CanvasRenderingContext2D) => { p.beginPath(); p.arc(0, 0, r, 0, 7); p.fill(); };
  const roads = (grow: number) => (p: CanvasRenderingContext2D) => { for (const [w, l] of wide) stroke(p, l, w + grow); }, paths = (p: CanvasRenderingContext2D) => { for (const l of narrow) stroke(p, l, 3.2); };
  const tropics = Math.abs(lat) < 24;
  lay(tropics ? "#6e614f" : "#6f6c55", tropics ? 0.8 : 0.5, true, houses(6));
  lay("#45452b", 0.8, true, water(1.8));
  lay("#786b57", 0.6, true, roads(3));
  lay("#5e5c59", 0.95, false, roads(0));
  lay("#877054", 0.9, false, paths);
  lay("#80694d", 0.8, true, camp(15));
  if (site.rail) lay("#66615c", 0.95, false, (p) => stroke(p, site.rail!, 7.2));

  // what grows where: red is a tall crop (none), green is low growth, blue is bare
  const M = 1024, bare = sheet(M), yards = sheet(M), wood = sheet(M), low = sheet(M), mask = sheet(M);
  for (const s of [bare, yards, wood, low]) { meters(s, site); s.pen.fillStyle = s.pen.strokeStyle = "#fff"; }
  houses(1.4)(bare.pen); roads(0)(bare.pen); paths(bare.pen); water(1)(bare.pen); camp(14)(bare.pen); if (site.rail) stroke(bare.pen, site.rail, 10);
  houses(7)(yards.pen);
  for (const [what, ring] of site.fields) { if (what === "wood") { trace(wood.pen, [ring]); wood.pen.fill(); } if (what in LOW) { low.pen.globalAlpha = 1 - LOW[what]; trace(low.pen, [ring]); low.pen.fill(); } }
  const seen = sheet(M); seen.pen.imageSmoothingQuality = "high"; seen.pen.drawImage(small.canvas, 0, 0, M, M);
  const read = (s: Sheet) => { s.pen.setTransform(1, 0, 0, 1, 0, 0); return s.pen.getImageData(0, 0, M, M).data; };
  const [sky, no, yard, tree, less] = [seen, bare, yards, wood, low].map(read), out = mask.pen.createImageData(M, M), o = out.data;
  for (let i = 0; i < o.length; i += 4) {
    const green = Math.min(1, Math.max(0, (sky[i + 1] / Math.max(1, sky[i]) - 0.86) / 0.42)), empty = no[i + 3] / 255;
    o[i + 1] = 255 * Math.min(1, green * (1 - (yard[i + 3] / 255) * 0.6) + 0.25) * (1 - less[i + 3] / 255) * (1 - empty); o[i + 2] = 255 * empty; o[i + 3] = 255;
  }
  mask.pen.putImageData(out, 0, 0);

  // trees: thick where the map says there is a wood, otherwise where the picture is dark green
  const r = dice(1 + Math.abs(Math.round(lat * 1e4 + site.center![0] * 1e3))), step = 9, trees: Site["trees"] = [], [near, far] = kinds(lat);
  const one = (odds: number[]) => { let k = r() * odds.reduce((a, b) => a + b); return odds.findIndex((v) => (k -= v) < 0); };
  for (let i = 0; i < S / step; i++) for (let j = 0; j < S / step; j++) {
    const x = site.x0 + (i + r()) * step, y = site.y0 + (j + r()) * step, luck = r(), scale = 0.7 + r() * 0.6;
    const at = (Math.min(M - 1, Math.floor(((site.y0 + S - y) / S) * M)) * M + Math.min(M - 1, Math.floor(((x - site.x0) / S) * M))) * 4;
    const thick = tree[at + 3] ? 0.85 : (sky[at + 1] / Math.max(1, sky[at]) - 1.08) * 2.2 + (72 - sky[at + 1]) / 110;
    if (luck > thick || no[at + 3] > 40 || Math.hypot(x - 36, y - 59) < 40 || Math.hypot(x, y) < 26) continue; // nothing hides the fire
    trees.push([Math.round(x * 10) / 10, Math.round(y * 10) / 10, Math.round(scale * 100) / 100, one(yard[at + 3] ? near : far)]);
  }
  for (let i = trees.length - 1; i > 0; i--) { const j = Math.floor(r() * (i + 1)); [trees[i], trees[j]] = [trees[j], trees[i]]; }
  // when there are too many, those far away can be missed
  site.trees = trees.map((t) => [t, Math.hypot(t[0], t[1]) * (0.6 + r() * 0.8)] as const).sort((a, b) => a[1] - b[1]).slice(0, 4200).map(([t]) => t);
  return { ground: ground.canvas, mask: mask.canvas };
}

const painted = new WeakMap<Site, Promise<Painted>>();
/** The pictures of a land that was made from the open map. Its trees are filled in on the way. */
export function paintSite(site: Site): Promise<Painted> {
  let p = painted.get(site);
  if (!p) painted.set(site, (p = paint(site)));
  return p;
}
/** A made land, ready to be drawn. */
export async function paintedSite(id: PlaceId): Promise<{ site: Site } & Painted> { const site = await madeSite(id); return { site, ...(await paintSite(site)) }; }
export const isMade = (site: Site) => !!site.center && site.name.startsWith("@");
