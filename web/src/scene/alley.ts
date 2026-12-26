import * as THREE from "three";
import data from "../../../bridge/alley.json";
import { buildFire } from "./fire";
import { buildSky, MOON } from "./sky";
import { dice, Painter } from "./toon";

export const RADIUS = data.radius / 100;
export const VIEWS = data.views;
export const HOMES = data.homes.map((h) => ({ n: h.n, people: h.people, x: h.x / 100, z: -h.y / 100, side: Math.sign(h.x) }));
/** Where people gather once they are out: on the square, to the left of the alley. */
export const MEETING = { x: -3.6, z: 3.9 };

const FRONT = 1.5; // half the width of the alley
const C = {
  ground: 0x5a5784, slab: 0x7d78a3, slabDark: 0x69648f, gutter: 0x2f2b56, asphalt: 0x45426e, line: 0xd9d3e8, wet: 0x4a6fb0,
  walls: [0x86b3bd, 0xe5c59c, 0xd694a0, 0x9fbf9a, 0xc9b5d9, 0xe0b27f, 0x7fa6cf, 0xd9cdb8], burnt: 0x3a2a48, base: 0x5b4f79, frame: 0x3f3157,
  tile: 0xc4604f, tileDark: 0x8d4058, tin: 0x8d97b8, tinDark: 0x6a7096, door: 0x8a5a58, glow: 0xffd98a, glowCool: 0xbfe6ff,
  wood: 0xa5785f, woodLight: 0xd3a878, metal: 0x9a9cb8, white: 0xf3ecea, red: 0xdf4d4a, redDark: 0xa8364a, blue: 0x3f7fc4, blueDark: 0x2f5c9a, green: 0x5f9f63, greenLight: 0x9cc96a,
  yellow: 0xf2c04e, orange: 0xe98a4a, black: 0x272244, tarp: 0x4a86a8, rope: 0xd9c7a8, skin: 0xe0ab86,
};
const LAUNDRY = [C.white, C.red, C.blue, C.yellow, C.green, 0xd58fc0];

type P = Painter;

/** One narrow home. Its front looks to +z; the caller turns it to the alley. */
function home(p: P, glow: P, r: () => number, i: number, burning: boolean) {
  const w = 3.34, d = 3.6, two = i % 3 !== 1, h1 = 2.45, h2 = two ? 2.05 : 0, wall = burning ? 0xa9685c : C.walls[i % C.walls.length], upper = burning ? 0x7d4a55 : C.walls[(i * 3 + 2) % C.walls.length], f = d / 2;
  p.box(w, 0.22, d, C.base, { y: 0.11 });
  p.box(w, h1, d, wall, { y: 0.22 + h1 / 2 });
  p.box(w + 0.02, 0.5, 0.03, C.base, { y: 0.47, z: f + 0.005 }, false);
  // door, step, window with bars
  const flip = i % 2 ? 1 : -1, dx = 0.85 * flip;
  p.box(0.92, 1.95, 0.08, C.frame, { x: dx, y: 1.2, z: f + 0.01 });
  p.box(0.76, 1.82, 0.05, burning ? C.black : [C.door, C.blueDark, C.green, C.wood][i % 4], { x: dx, y: 1.14, z: f + 0.05 }, false);
  p.box(1.15, 0.12, 0.34, C.slabDark, { x: dx, y: 0.16, z: f + 0.18 });
  p.box(1.34, 1.05, 0.08, C.frame, { x: -0.72 * flip, y: 1.5, z: f + 0.01 });
  (burning ? p : glow).box(1.18, 0.88, 0.04, burning ? C.black : i % 5 === 2 ? C.glowCool : C.glow, { x: -0.72 * flip, y: 1.5, z: f + 0.045 }, false);
  for (let b = 0; b < 5; b++) p.rod(0.014, 0.92, C.frame, { x: -0.72 * flip - 0.48 + b * 0.24, y: 1.5, z: f + 0.09 }, 0.014, 5, false);
  // awning over the door side
  const awning = [C.tarp, C.redDark, C.tin, C.green][i % 4];
  if (!burning) p.box(w * 0.94, 0.045, 0.72, awning, { y: 2.42, z: f + 0.3, rx: 0.28 });
  // number plate
  p.box(0.3, 0.22, 0.03, C.white, { x: dx + 0.62 * flip * -1, y: 2.0, z: f + 0.03 }, false);
  if (two) {
    p.box(w, 0.14, d + 0.34, C.slabDark, { y: 0.22 + h1 + 0.05, z: 0.1 });
    p.box(w - 0.08, h2, d - 0.1, upper, { y: 0.22 + h1 + h2 / 2 });
    for (const x of [-0.78, 0.78]) {
      p.box(0.92, 0.98, 0.07, C.frame, { x, y: 3.82, z: f - 0.04 });
      const lit = !burning && r() < 0.62;
      (lit ? glow : p).box(0.78, 0.84, 0.04, burning ? C.black : lit ? C.glow : 0x4b5590, { x, y: 3.82, z: f - 0.005 }, false);
      p.box(0.04, 0.84, 0.03, C.frame, { x, y: 3.82, z: f + 0.02 }, false);
    }
    if (!burning && i % 2 === 0) { // washing nobody took in
      p.rod(0.012, w * 0.9, C.rope, { y: 3.32, z: f + 0.36, rz: Math.PI / 2 }, 0.012, 4, false);
      for (let k = 0; k < 5; k++) p.box(0.3, 0.36 + r() * 0.2, 0.014, LAUNDRY[Math.floor(r() * LAUNDRY.length)], { x: -1.15 + k * 0.55, y: 3.1, z: f + 0.36, rz: (r() - 0.5) * 0.12 });
      for (const x of [-1.5, 1.5]) p.rod(0.02, 0.5, C.metal, { x, y: 3.32, z: f + 0.18, rx: Math.PI / 2 }, 0.02, 5);
    } else if (!burning) { p.box(0.72, 0.42, 0.3, C.white, { x: 0.05, y: 3.05, z: f + 0.12 }); p.rod(0.13, 0.02, C.metal, { x: 0.05, y: 3.05, z: f + 0.28, rx: Math.PI / 2 }, 0.13, 14, false); }
  }
  const top = 0.22 + h1 + h2;
  if (i % 4 === 3) { // flat tin roof, weighed down with tyres
    p.box(w + 0.24, 0.06, d + 0.5, C.tin, { y: top + 0.16, rx: 0.09 });
    for (let k = 0; k < 9; k++) p.box(0.04, 0.03, d + 0.5, C.tinDark, { x: -1.55 + k * 0.39, y: top + 0.2, rx: 0.09 }, false);
    p.add(new THREE.TorusGeometry(0.24, 0.09, 6, 14).rotateX(Math.PI / 2), C.black, { x: 0.6, y: top + 0.3, z: 0.4 });
  } else { // gable, ridge along the alley
    const a = w / 2 + 0.12, b = d / 2 + 0.34, rise = 1.0;
    const v = [[-a, 0, -b], [a, 0, -b], [a, 0, b], [-a, 0, b], [-a, rise, 0], [a, rise, 0]], faces = [[3, 2, 5], [3, 5, 4], [1, 0, 4], [1, 4, 5], [2, 1, 5], [0, 3, 4], [0, 1, 2], [0, 2, 3]];
    const g = new THREE.BufferGeometry();
    g.setAttribute("position", new THREE.Float32BufferAttribute(faces.flat().flatMap((k) => v[k]), 3));
    g.computeVertexNormals();
    const tile = burning ? 0x7a3a4c : i % 4 === 2 ? C.tin : C.tile, dark = burning ? C.black : i % 4 === 2 ? C.tinDark : C.tileDark;
    p.add(g, tile, { y: top + 0.02 });
    for (let k = 1; k < 6; k++) for (const s of [-1, 1]) p.box(a * 2, 0.03, 0.05, dark, { y: top + 0.04 + rise * (k / 6), z: s * b * (1 - k / 6) }, false);
    p.rod(0.07, a * 2, dark, { y: top + 0.05 + rise, rz: Math.PI / 2 });
  }
  if (i % 5 === 0) { p.rod(0.42, 0.85, C.orange, { x: -0.7, y: top + 1.05, z: -0.9 }, 0.4, 14); p.rod(0.12, 0.1, C.orange, { x: -0.7, y: top + 1.52, z: -0.9 }); }
  if (i % 4 === 1) p.group({ x: 0.9, y: top + 1.0, z: 0.5, ry: 0.6 }, () => { p.rod(0.025, 0.8, C.metal, {}); p.add(new THREE.SphereGeometry(0.36, 14, 6, 0, 6.3, 0, 1.0), C.white, { y: 0.45, rx: 0.9 }); });
  // what stands beside the door: pots, sandals, a stool, a gas bottle
  for (let k = 0; k < 3; k++) if (r() < 0.8) p.group({ x: -1.35 * flip + k * 0.36 * flip, z: f + 0.24 + r() * 0.06, s: 0.8 + r() * 0.4 }, () => {
    p.rod(0.1, 0.2, [C.tile, C.white, C.blue][k], { y: 0.1 }, 0.13, 9);
    for (let l = 0; l < 6; l++) p.add(new THREE.ConeGeometry(0.045, 0.42, 4).translate(0, 0.21, 0), l % 2 ? C.green : C.greenLight, { y: 0.18, ry: l * 1.05, rz: 0.35 + r() * 0.35 }, false);
  });
  if (r() < 0.45) p.group({ x: dx + 0.75 * flip, z: f + 0.24 }, () => { p.rod(0.13, 0.32, C.green, { y: 0.18 }, 0.13, 12); p.rod(0.06, 0.08, C.metal, { y: 0.39 }); });
  for (const s of [-0.07, 0.07]) p.box(0.09, 0.03, 0.22, C.black, { x: dx + s, y: 0.24, z: f + 0.24, ry: r() * 0.4 }, false);
}

function motorbike(p: P, color: number) {
  for (const z of [-0.56, 0.56]) { p.add(new THREE.TorusGeometry(0.22, 0.065, 7, 18).rotateY(Math.PI / 2), C.black, { y: 0.27, z }); p.rod(0.07, 0.08, C.metal, { y: 0.27, z, rz: Math.PI / 2 }); }
  p.box(0.2, 0.26, 0.62, color, { y: 0.5, z: 0.2 });
  p.box(0.3, 0.5, 0.09, color, { y: 0.6, z: -0.36, rx: 0.32 });
  p.box(0.22, 0.09, 0.72, C.black, { y: 0.71, z: 0.26, rx: 0.05 });
  p.box(0.24, 0.07, 0.42, C.black, { y: 0.32, z: -0.1 });
  p.rod(0.02, 0.62, C.metal, { y: 0.96, z: -0.42, rz: Math.PI / 2 });
  p.box(0.2, 0.16, 0.12, color, { y: 0.93, z: -0.48 });
  p.add(new THREE.SphereGeometry(0.065, 8, 6), C.glow, { y: 0.91, z: -0.56 }, false);
  for (const x of [-0.2, 0.2]) p.box(0.1, 0.07, 0.02, C.metal, { x, y: 1.14, z: -0.42 });
}

const things: Record<string, (p: P, glow: P, r: () => number) => void> = {
  motorbikes: (p) => { motorbike(p, C.red); p.group({ x: 0.06, z: 1.55, ry: 0.1 }, () => motorbike(p, C.blue)); },
  cart: (p, glow) => {
    p.box(0.72, 0.62, 1.15, C.blue, { y: 0.72 });
    p.box(0.76, 0.06, 1.2, C.woodLight, { y: 1.05 });
    for (const z of [-0.3, 0.32]) p.add(new THREE.TorusGeometry(0.26, 0.05, 6, 18).rotateY(Math.PI / 2), C.black, { x: 0.38, y: 0.3, z: z * 0.2 + 0.1 }), p.add(new THREE.TorusGeometry(0.26, 0.05, 6, 18).rotateY(Math.PI / 2), C.black, { x: -0.38, y: 0.3, z: z * 0.2 + 0.1 });
    for (const x of [-0.33, 0.33]) for (const z of [-0.54, 0.54]) p.rod(0.02, 0.78, C.white, { x, z, y: 1.45 });
    p.box(0.64, 0.42, 0.5, 0xa9cbe0, { y: 1.3, z: -0.26 });
    p.box(0.96, 0.07, 1.42, C.red, { y: 1.87 });
    p.box(0.97, 0.18, 1.43, C.yellow, { y: 1.77 }, false);
    glow.add(new THREE.SphereGeometry(0.06, 8, 6), C.glow, { y: 1.62, z: 0.2 }, false);
    p.rod(0.13, 0.2, C.metal, { y: 1.18, z: 0.3 }, 0.15, 12);
    for (const x of [-0.26, 0.26]) p.rod(0.02, 0.55, C.wood, { x, y: 0.86, z: 0.82, rx: Math.PI / 2 });
  },
  drums: (p) => { for (const [x, z] of [[0, -0.34], [0.05, 0.32], [-0.02, 0.95]] as const) { p.rod(0.28, 0.82, C.blue, { x, z, y: 0.42 }, 0.28, 16); for (const y of [0.18, 0.44, 0.7]) p.add(new THREE.TorusGeometry(0.285, 0.018, 5, 18).rotateX(Math.PI / 2), C.blueDark, { x, z, y }, false); } p.rod(0.2, 0.22, C.red, { x: 0.05, z: 0.32, y: 0.94 }, 0.24, 12); },
  cables: (p, _g, r) => { for (let i = 0; i < 9; i++) p.tube([[-1.5, 3.6 + r() * 0.9, (r() - 0.5) * 3], [(r() - 0.5) * 0.6, 2.25 + r() * 0.9, (r() - 0.5) * 2.4], [1.5, 3.5 + r() * 0.9, (r() - 0.5) * 3]], 0.012 + r() * 0.008, C.black, {}, false); },
  fire: () => {},
  post: (p, glow) => {
    p.box(2.0, 0.3, 1.7, C.slab, { y: 0.15 });
    for (const x of [-0.9, 0.9]) for (const z of [-0.72, 0.72]) p.rod(0.05, 1.9, C.woodLight, { x, z, y: 1.2 });
    p.box(1.9, 0.55, 0.05, C.wood, { y: 0.62, z: -0.72 });
    for (const x of [-0.92, 0.92]) p.box(0.05, 0.55, 1.45, C.wood, { x, y: 0.62 });
    for (const s of [-1, 1]) p.box(2.4, 0.05, 1.2, C.tile, { y: 2.36, z: s * 0.52, rx: s * 0.45 });
    p.rod(0.09, 0.62, C.wood, { x: 0.72, y: 1.62, z: 0.8 }, 0.09, 10); // the wooden alarm drum
    p.box(0.02, 0.4, 0.05, C.black, { x: 0.72, y: 1.6, z: 0.89 }, false);
    glow.add(new THREE.SphereGeometry(0.1, 10, 8), C.glow, { y: 1.9 }, false);
    p.box(0.86, 0.5, 0.04, C.green, { y: 1.72, z: -0.74 });
  },
  truck: (p, glow) => {
    p.box(2.05, 1.55, 3.5, C.red, { y: 1.42, z: 0.95 });
    p.box(2.08, 0.2, 3.52, C.white, { y: 1.12, z: 0.95 }, false);
    p.box(2.05, 1.65, 1.6, C.red, { y: 1.45, z: -1.7 });
    p.box(1.8, 0.74, 0.05, 0x9fd0ea, { y: 1.78, z: -2.52 });
    for (const s of [-1, 1]) { p.box(0.05, 0.66, 0.86, 0x9fd0ea, { x: s * 1.03, y: 1.8, z: -1.82 }); p.box(0.05, 0.95, 1.4, C.metal, { x: s * 1.03, y: 1.62, z: 0.3 }); for (let k = 0; k < 5; k++) p.box(0.07, 0.03, 1.4, C.tinDark, { x: s * 1.04, y: 1.26 + k * 0.18, z: 0.3 }, false); }
    p.box(2.15, 0.28, 0.3, C.white, { y: 0.62, z: -2.5 });
    for (const x of [-0.72, 0.72]) glow.box(0.32, 0.2, 0.06, 0xfff2c4, { x, y: 0.96, z: -2.52 }, false);
    for (const s of [-1, 1]) for (const z of [-1.75, 0.9, 1.95]) p.rod(0.46, 0.34, C.black, { x: s * 0.9, y: 0.46, z, rz: Math.PI / 2 }, 0.46, 18), p.rod(0.2, 0.36, C.metal, { x: s * 0.91, y: 0.46, z, rz: Math.PI / 2 }, 0.2, 12, false);
    for (const x of [-0.36, 0.36]) p.box(0.07, 0.07, 3.9, C.metal, { x, y: 2.36, z: 0.4 });
    for (let k = 0; k < 10; k++) p.box(0.72, 0.05, 0.05, C.metal, { y: 2.36, z: -1.4 + k * 0.4 }, false);
    p.box(1.3, 0.1, 0.34, C.white, { y: 2.32, z: -1.75 });
    p.tube([[1.1, 0.9, 0.4], [1.8, 0.1, 0.2], [3.2, 0.08, -0.9], [4.6, 0.08, -0.2], [5.4, 0.08, 0.6]], 0.055, C.orange);
  },
};

export type Alley = { root: THREE.Group; tick: (time: number, drone?: { x: number; z: number; low: number }) => void };

export function buildAlley(): Alley {
  const root = new THREE.Group(), p = new Painter(), glow = new Painter(), flat = new Painter(), r = dice(11);
  const put = (at: { x: number; z: number; ry?: number }, draw: () => void) => p.group(at, () => glow.group(at, draw));
  const paint = (w: number, d: number, color: number, x: number, z: number, y: number, ry = 0) => flat.box(w, 0.012, d, color, { x, z, y, ry }, false);

  // ground: the main road, a small square, the paved alley with its gutters
  flat.add(new THREE.CircleGeometry(150, 48).rotateX(-Math.PI / 2), C.ground, { y: -0.06 }, false);
  paint(90, 5.2, C.asphalt, 0, 7.6, 0.0);
  for (let i = -12; i <= 12; i++) paint(1.5, 0.13, C.line, i * 3.1, 7.6, 0.012);
  paint(13, 6.2, C.slabDark, 0, 1.9, 0.004);
  paint(FRONT * 2, 27, C.slab, 0, -12, 0.012);
  for (let i = 0; i < 46; i++) for (const s of [-1, 1]) if (r() < 0.55) paint(0.62, 0.4, r() < 0.5 ? C.slabDark : 0x8b86b1, s * (0.36 + Math.floor(r() * 2) * 0.32), 1.0 - i * 0.56, 0.02);
  for (const s of [-1, 1]) paint(0.13, 26, C.gutter, s * (FRONT - 0.12), -12.3, 0.022);
  for (const [x, z, a, b] of [[-0.45, -1.1, 0.5, 0.32], [0.5, -6.2, 0.42, 0.6], [2.4, 3.9, 1.1, 0.5], [-3.4, 3.2, 0.9, 0.5], [3.0, 6.4, 1.5, 0.6]] as const)
    flat.add(new THREE.CircleGeometry(1, 22).rotateX(-Math.PI / 2), C.wet, { x, z, y: 0.03, s: [a, 1, b] }, false), flat.add(new THREE.CircleGeometry(1, 18).rotateX(-Math.PI / 2), 0x7fa0dd, { x: x + a * 0.2, z: z - b * 0.15, y: 0.034, s: [a * 0.55, 1, b * 0.4] }, false);

  for (const h of HOMES) put({ x: h.x, z: h.z, ry: h.side < 0 ? Math.PI / 2 : -Math.PI / 2 }, () => home(p, glow, r, h.n, h.n === data.fire));
  for (const t of data.things) put({ x: t.x / 100, z: -t.y / 100, ry: (-t.turn * Math.PI) / 180 }, () => things[t.id](p, glow, r));

  // power poles with their knots of cable, and lamps
  const poles = [[-1.32, 0.6], [1.32, -4.85], [-1.32, -10.2], [1.32, -15.7], [-1.32, -21.4]] as const;
  poles.forEach(([x, z], i) => {
    p.rod(0.075, 6.4, 0x6d6a95, { x, z, y: 3.2 }, 0.06, 8);
    p.box(1.0, 0.07, 0.07, C.frame, { x, z, y: 5.9 });
    p.box(0.3, 0.42, 0.24, C.tinDark, { x: x * 0.86, z, y: 4.7 });
    p.rod(0.02, 0.7, C.metal, { x: x * 0.74, z, y: 4.15, rz: Math.PI / 2 }, 0.02, 5);
    p.add(new THREE.ConeGeometry(0.17, 0.14, 12), C.metal, { x: x * 0.5, z, y: 4.1 });
    glow.add(new THREE.SphereGeometry(0.075, 10, 8), C.glow, { x: x * 0.5, z, y: 4.0 }, false);
    if (i) for (let k = 0; k < 4; k++) {
      const [a, b] = poles[i - 1];
      p.tube([[a + (k - 1.5) * 0.24, 5.9 - k * 0.12, b], [(a + x) / 2, 5.05 - k * 0.22, (b + z) / 2], [x + (k - 1.5) * 0.24, 5.9 - k * 0.12, z]], 0.014, C.black, {}, false);
    }
  });
  put({ x: 6.4, z: 3.4, ry: -1.2 }, () => motorbike(p, C.yellow));
  put({ x: 7.2, z: 3.0, ry: -1.35 }, () => motorbike(p, C.white));

  // the city around: plain roofs, a few lit windows, towers far away
  const city = new Painter();
  for (let i = 0; i < 230; i++) {
    const a = r() * 6.283, far = 9.5 + r() ** 1.4 * 62, x = Math.sin(a) * far, z = -11 + Math.cos(a) * far * 1.05;
    if (Math.abs(x) < 6.6 && z > -27 && z < 11 || Math.abs(z - 7.6) < 5.2) continue;
    const w = 3 + r() * 2.4, d = 3 + r() * 2.4, h = 2.6 + r() * 2.8, shade = [0x5d5a92, 0x6b5d94, 0x54608f, 0x72608f][Math.floor(r() * 4)], turn = Math.round(r()) * Math.PI / 2;
    city.group({ x, z, ry: turn }, () => {
      city.box(w, h, d, shade, { y: h / 2 });
      city.add(new THREE.ConeGeometry(0.72, 1, 4, 1).rotateY(Math.PI / 4), r() < 0.6 ? 0x7d4a6e : 0x5f6a9c, { y: h + 0.55, s: [w * 1.08, 1.15, d * 1.08] });
    });
    glow.group({ x, z, ry: turn }, () => { for (const s of [-1, 1]) if (r() < 0.4) glow.box(0.7, 0.7, 0.04, r() < 0.75 ? 0xe9b56a : 0x9cc4e6, { x: (r() - 0.5) * w * 0.5, y: 1.4 + r() * (h - 2), z: s * (d / 2 + 0.03) }, false); });
  }
  for (let i = 0; i < 26; i++) {
    const a = (i / 26) * 6.283 + r() * 0.2, far = 92 + r() * 40, h = 12 + r() * 34, w = 7 + r() * 7;
    flat.box(w, h, w, r() < 0.5 ? 0x4a3f86 : 0x584590, { x: Math.sin(a) * far, z: -11 - Math.cos(a) * far, y: h / 2 - 1, ry: a }, false);
    for (let k = 0; k < 9; k++) if (r() < 0.6) glow.box(0.9, 0.9, 0.1, 0xd99a72, { x: Math.sin(a) * (far - w * 0.72) + (r() - 0.5) * w * 0.5 * Math.cos(a), z: -11 - Math.cos(a) * (far - w * 0.72) + (r() - 0.5) * w * 0.5 * Math.sin(a), y: 2 + r() * (h - 5), ry: a }, false);
  }

  const lit = new THREE.MeshBasicMaterial({ vertexColors: true });
  root.add(p.bake(), city.bake(undefined, false), glow.bake(lit, false), buildSky());
  const floor = flat.bake(undefined, false);
  floor.children[0].receiveShadow = true;
  root.add(floor);

  const burning = HOMES.find((h) => h.n === data.fire)!;
  const fire = buildFire(new THREE.Vector3(burning.x - burning.side * 1.82, 0, burning.z));
  root.add(fire.root);
  if (burning.side > 0) fire.root.rotation.y = Math.PI;

  const beacons = [-1, 1].map((s) => {
    const m = new THREE.Mesh(new THREE.BoxGeometry(0.34, 0.2, 0.46), new THREE.MeshBasicMaterial({ color: 0x4aa3ff }));
    m.position.set(0.55, 2.5, 7.6 + s * 0.42);
    root.add(m);
    return m;
  });
  const flash = new THREE.PointLight(0x4aa3ff, 0, 13, 1.4);
  flash.position.set(0.5, 3.4, 6.4);
  const shadow = new THREE.Mesh(new THREE.CircleGeometry(0.3, 24).rotateX(-Math.PI / 2), new THREE.MeshBasicMaterial({ color: 0x1b1740, transparent: true, opacity: 0 }));
  shadow.position.y = 0.05;
  root.add(flash, shadow, ...lights());

  const sky = root.children.find((c) => c instanceof THREE.Mesh && c.renderOrder === -10) as THREE.Mesh;
  return {
    root,
    tick(time, drone) {
      (sky.material as THREE.ShaderMaterial).uniforms.time.value = time;
      fire.tick(time);
      const beat = Math.floor(time * 3) % 2;
      beacons.forEach((b, i) => (b.material as THREE.MeshBasicMaterial).color.setHex(i === beat ? 0x9fd4ff : 0x2a5fb0));
      flash.intensity = beat ? 16 : 7;
      if (drone) { shadow.position.x = drone.x; shadow.position.z = drone.z; (shadow.material as THREE.MeshBasicMaterial).opacity = drone.low * 0.55; }
    },
  };
}

function lights(): THREE.Object3D[] {
  const moon = new THREE.DirectionalLight(0xb9c6ff, 2.0);
  moon.position.set(MOON.x * 4 + 6, 15, 6);
  moon.target.position.set(0, 0, -9);
  moon.castShadow = true;
  moon.shadow.mapSize.set(2048, 2048);
  Object.assign(moon.shadow.camera, { left: -19, right: 19, top: 19, bottom: -19, near: 0.5, far: 60 });
  moon.shadow.bias = -0.0015;
  moon.shadow.normalBias = 0.05;
  const lamps = [[0.7, 3.7, -4.9], [-0.7, 3.7, 0.6]].map(([x, y, z]) => { const l = new THREE.PointLight(0xffc27a, 9, 7.5, 1.4); l.position.set(x, y, z); return l; });
  return [moon, moon.target, new THREE.HemisphereLight(0x8f95ea, 0x5a4a80, 1.75), ...lamps];
}
