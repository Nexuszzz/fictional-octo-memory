import * as THREE from "three";
import data from "../../../bridge/village.json";
import { buildSky, SUN } from "./sky";
import { dice, HAZE, Painter } from "./toon";
import { buildWater, type Ripple } from "./water";

export const RADIUS = data.radius / 100;
export const VIEWS = data.views;

const C = {
  mud: 0x97857d, wetMud: 0x6f6170, track: 0x877672, puddle: 0xe79c8e, puddleLight: 0xffcfa4, grass: 0x74a05a, grassLight: 0xaac763, grassDark: 0x4f7f5c,
  wood: 0xa07c68, woodLight: 0xd0a983, woodDark: 0x6e4c4f, wet: 0x54404f, bamboo: 0xc9b46c, bambooDark: 0x9a8a55,
  tile: 0xc96a58, tileDark: 0x94485a, wall: 0xe9cfae, wallBlue: 0x8fb5b8, wallPink: 0xe0a59a, stain: 0x8b6a72, frame: 0x5a3f4d,
  leaf: 0x7cb55c, leafLight: 0xbfd968, leafDark: 0x55936a, trunk: 0x8f7a78, tarp: 0x4f86a6, tarpLight: 0x79b1c0, sack: 0xd9bd92, sackDark: 0xb8987a,
  rope: 0xe8d5b0, metal: 0x8f8ea6, white: 0xf6ead8, red: 0xd9594f, glow: 0xffd98a,
};

type Draw = (p: Painter, glow: Painter, r: () => number) => void;

/** A soft-edged slab of land. Points are x (right) and y (ahead) in meters. */
function land(points: [number, number][], height: number, sink = 0.5): THREE.BufferGeometry {
  const curve = new THREE.CatmullRomCurve3(points.map(([x, y]) => new THREE.Vector3(x, y, 0)), true, "catmullrom", 0.6);
  const shape = new THREE.Shape(curve.getPoints(points.length * 7).map((v) => new THREE.Vector2(v.x, v.y)));
  const g = new THREE.ExtrudeGeometry(shape, { depth: height + sink - 0.03, bevelEnabled: true, bevelThickness: 0.03, bevelSize: 0.05, bevelSegments: 1, curveSegments: 1 });
  return g.rotateX(-Math.PI / 2).translate(0, -sink, 0);
}

function strip(from: number, to: number, half: number, r: () => number): [number, number][] {
  const left: [number, number][] = [], right: [number, number][] = [], n = Math.max(3, Math.round((to - from) / 1.3));
  for (let i = 0; i <= n; i++) {
    const y = from + ((to - from) * i) / n;
    right.push([half + (r() - 0.5) * 0.45, y]);
    left.unshift([-half - (r() - 0.5) * 0.45, y]);
  }
  return [...right, ...left];
}

/** One long leaf that bends down under its own weight. */
function leaf(length: number, width: number, droop: number, fold = 0.25): THREE.BufferGeometry {
  const n = 7, rows: THREE.Vector3[][] = [], at: number[] = [];
  for (let i = 0; i <= n; i++) {
    const t = i / n, w = width * Math.sin(Math.PI * Math.min(1, 0.12 + t * 0.95)) ** 0.7, x = length * t * (1 - droop * t * 0.35), y = length * (0.55 * t - droop * t * t);
    rows.push([new THREE.Vector3(x, y + w * fold, w), new THREE.Vector3(x, y, 0), new THREE.Vector3(x, y + w * fold, -w)]);
  }
  // both sides are real faces, so the underside is painted in shade instead of black
  for (let i = 1; i <= n; i++) for (const k of [0, 1]) {
    const a = rows[i - 1][k], b = rows[i][k], c = rows[i - 1][k + 1], d = rows[i][k + 1];
    for (const v of [a, b, c, c, b, d, c, b, a, d, b, c]) at.push(v.x, v.y, v.z);
  }
  const g = new THREE.BufferGeometry();
  g.setAttribute("position", new THREE.Float32BufferAttribute(at, 3));
  g.computeVertexNormals();
  // leaves are thin: let the light come through by turning every normal partly up
  const normals = g.getAttribute("normal"), v = new THREE.Vector3();
  for (let i = 0; i < normals.count; i++) { v.fromBufferAttribute(normals, i); normals.setXYZ(i, v.x * 0.6, Math.abs(v.y) * 0.8 + 0.35, v.z * 0.6); }
  return g;
}

function tuft(p: Painter, r: () => number, x: number, z: number, size = 1, y = 0) {
  const n = 4 + Math.floor(r() * 3);
  for (let i = 0; i < n; i++) {
    const h = (0.14 + r() * 0.2) * size, a = r() * 6.28;
    p.add(new THREE.ConeGeometry(0.022 * size, h, 3).translate(0, h / 2, 0), [C.grass, C.grassLight, C.grassDark][Math.floor(r() * 3)], { x: x + Math.cos(a) * 0.07 * size, z: z + Math.sin(a) * 0.07 * size, y, rx: (r() - 0.5) * 0.8, rz: (r() - 0.5) * 0.8 }, false);
  }
}

const house = (wall: number): Draw => (p, glow, r) => {
  const w = 2.9, d = 2.3, h = 1.75;
  p.box(w + 0.5, 0.5, d + 0.5, C.stain, { y: 0.02 });
  p.box(w, h, d, wall, { y: 0.27 + h / 2 });
  p.box(w + 0.02, 0.36, d + 0.02, C.stain, { y: 0.45 }, false); // how high the flood was yesterday
  for (const x of [-w / 2, w / 2]) for (const z of [-d / 2, d / 2]) p.box(0.11, h, 0.11, C.frame, { x, z, y: 0.27 + h / 2 });
  // hipped roof with a short ridge
  const e = 0.55, top = 1.25, y0 = 0.27 + h, a = w / 2 + e, b = d / 2 + e, k = 0.62;
  const v = [[-a, 0, -b], [a, 0, -b], [a, 0, b], [-a, 0, b], [-k, top, 0], [k, top, 0]];
  const f = [[3, 2, 5], [3, 5, 4], [1, 0, 4], [1, 4, 5], [2, 1, 5], [0, 3, 4], [0, 1, 2], [0, 2, 3]];
  const g = new THREE.BufferGeometry();
  g.setAttribute("position", new THREE.Float32BufferAttribute(f.flat().flatMap((i) => v[i]), 3));
  g.computeVertexNormals();
  p.add(g, C.tile, { y: y0 - 0.12 });
  for (let i = 1; i < 6; i++) { // rows of tiles
    const t = i / 6, y = y0 - 0.12 + top * t, x = a + (k - a) * t, z = b * (1 - t);
    for (const s of [-1, 1]) p.box(x * 2, 0.035, 0.05, C.tileDark, { y: y + 0.012, z: s * z }, false);
    for (const s of [-1, 1]) p.box(0.05, 0.035, z * 2, C.tileDark, { y: y + 0.012, x: s * x }, false);
  }
  p.rod(0.07, k * 2 + 0.2, C.tileDark, { y: y0 - 0.1 + top, rz: Math.PI / 2 });
  // front: a door and two lit windows; back: one window
  p.box(0.62, 1.2, 0.07, C.woodDark, { x: -0.1, y: 0.9, z: d / 2 + 0.02 });
  for (const [x, z] of [[-1.0, 1], [0.82, 1], [0, -1]] as const) {
    p.box(0.74, 0.7, 0.07, C.frame, { x, y: 1.28, z: z * (d / 2 + 0.02) });
    glow.box(0.6, 0.56, 0.04, C.glow, { x, y: 1.28, z: z * (d / 2 + 0.05) }, false);
    p.box(0.045, 0.58, 0.04, C.frame, { x, y: 1.28, z: z * (d / 2 + 0.075) }, false);
    p.box(0.62, 0.045, 0.04, C.frame, { x, y: 1.28, z: z * (d / 2 + 0.075) }, false);
  }
  // porch roof and a washing line nobody took in
  p.box(w * 0.92, 0.05, 0.75, C.tarpLight, { y: 1.86, z: d / 2 + 0.52, rx: 0.2 });
  for (const x of [-1.2, 1.2]) p.rod(0.03, 1.75, C.bambooDark, { x, y: 0.9, z: d / 2 + 0.82 });
  p.rod(0.01, 2.4, C.rope, { y: 1.42, z: d / 2 + 0.82, rz: Math.PI / 2 }, 0.01, 4, false);
  for (const [x, c, s] of [[-0.75, C.white, 1], [-0.32, C.red, 0.8], [0.5, C.tarp, 1.1]] as const) p.box(0.32, 0.42 * s, 0.015, c, { x, y: 1.41 - 0.21 * s, z: d / 2 + 0.82, rz: (r() - 0.5) * 0.1 });
};

const banana: Draw = (p, _g, r) => {
  for (const [x, z, s] of [[0, 0, 1.15], [0.75, 0.35, 0.85], [-0.6, 0.5, 0.7]] as const) p.group({ x, z, s, ry: r() * 6 }, () => {
    p.rod(0.14, 1.6, C.leafLight, { y: 0.7, rz: 0.05 }, 0.09, 9);
    for (let i = 0; i < 8; i++) p.add(leaf(1.35 + r() * 0.4, 0.2, 0.75 + r() * 0.35), [C.leaf, C.leafLight, C.leafDark][i % 3], { y: 1.42, x: 0.06, ry: (i / 8) * 6.28 + r() * 0.4, rz: 0.25 }, false);
  });
};

const palm: Draw = (p, _g, r) => {
  p.tube([[0, -0.3, 0], [0.15, 1.3, 0], [0.5, 2.9, 0.05], [1.05, 4.4, 0.1]], 0.105, C.trunk);
  for (let i = 0; i < 11; i++) p.add(leaf(1.9 + r() * 0.5, 0.17, 0.8 + r() * 0.4, -0.5), [C.leafDark, C.leaf][i % 2], { x: 1.05, y: 4.4, z: 0.1, ry: (i / 11) * 6.28, rz: 0.3 }, false);
  for (let i = 0; i < 4; i++) p.add(new THREE.IcosahedronGeometry(0.13, 1), C.trunk, { x: 1.05 + Math.cos(i * 1.6) * 0.17, y: 4.25, z: 0.1 + Math.sin(i * 1.6) * 0.17 });
};

const things: Record<string, Draw> = {
  branch: (p, _g, r) => {
    p.tube([[-1.05, 0.02, 0.1], [-0.45, 0.2, 0], [0.25, 0.17, 0.05], [1.0, 0.3, -0.12]], 0.105, C.wood);
    p.rod(0.115, 0.05, C.woodLight, { x: -1.07, y: 0.02, z: 0.1, rz: 1.25 }, 0.115, 9);
    for (const [x, y, z, tx, ty, tz, n] of [[0.2, 0.18, 0.05, 0.55, 0.75, 0.45, 6], [0.95, 0.29, -0.12, 1.45, 0.62, -0.05, 7], [-0.35, 0.2, 0, -0.1, 0.72, -0.5, 5], [0.6, 0.24, 0, 0.95, 0.5, -0.6, 6]] as const) {
      p.tube([[x, y, z], [(x + tx) / 2, (y + ty) / 2 + 0.06, (z + tz) / 2], [tx, ty, tz]], 0.04, C.wood);
      for (let i = 0; i < n; i++) p.add(leaf(0.36 + r() * 0.16, 0.085, 0.6), [C.leaf, C.leafLight, C.leafDark][i % 3], { x: tx - (tx - x) * r() * 0.45, y: ty - (ty - y) * r() * 0.35, z: tz - (tz - z) * r() * 0.4, ry: r() * 6.28, rz: 0.2 + r() * 0.5 }, false);
    }
  },
  bridge: (p) => {
    for (const x of [-0.42, 0.42]) p.box(0.1, 0.13, 1.72, C.woodDark, { x, y: 0.16 });
    for (let i = 0; i < 11; i++) {
      if (i === 4 || i === 7) continue; // the two missing planks
      p.box(1.08, 0.05, 0.128, i % 3 ? C.woodLight : C.wood, { y: 0.25, z: -0.78 + i * 0.156, ry: ((i * 37) % 7) * 0.008 - 0.024 });
    }
    p.box(0.5, 0.045, 0.12, C.wood, { x: -0.62, y: 0.04, z: 0.02, ry: 0.7, rz: 0.12 }); // one of them floats below
    for (const x of [-0.52, 0.52]) {
      for (const z of [-0.8, 0, 0.8]) p.rod(0.04, 0.85, C.woodDark, { x, z, y: 0.34 }, 0.035, 7);
      p.tube([[x, 0.72, -0.8], [x, 0.64, -0.4], [x, 0.72, 0], [x, 0.64, 0.4], [x, 0.72, 0.8]], 0.017, C.rope);
    }
  },
  fence: (p, _g, r) => {
    for (let i = 0; i < 12; i++) {
      const x = -1.1 + i * 0.2, h = 0.72 + r() * 0.16;
      p.rod(0.032, h, i % 4 === 1 ? C.bambooDark : C.bamboo, { x, y: h / 2 - 0.02, rz: (r() - 0.5) * 0.07, rx: (r() - 0.5) * 0.06 }, 0.029, 7);
      for (const y of [0.3, 0.56]) p.rod(0.036, 0.018, C.bambooDark, { x, y }, 0.036, 7, false);
    }
    for (const y of [0.24, 0.52]) p.rod(0.026, 2.5, C.bamboo, { y, z: 0.05, rz: Math.PI / 2 }, 0.024, 7);
    for (const x of [-0.7, 0.1, 0.9]) p.box(0.06, 0.07, 0.12, C.rope, { x, y: 0.52, z: 0.02 }, false);
  },
  house: (p, g, r) => house([C.wall, C.wallBlue, C.wallPink][Math.floor(r() * 3)])(p, g, r),
  boat: (p) => {
    const hull = new THREE.SphereGeometry(1, 14, 7, 0, Math.PI * 2, Math.PI / 2, Math.PI / 2);
    p.add(hull, C.tarp, { y: 0.27, s: [1.35, 0.36, 0.44] });
    p.add(new THREE.CylinderGeometry(1, 1, 0.03, 14), C.woodDark, { y: 0.2, s: [1.22, 1, 0.36] }, false);
    p.add(new THREE.TorusGeometry(1, 0.035, 6, 28).rotateX(Math.PI / 2), C.white, { y: 0.27, s: [1.35, 1.2, 0.44] });
    for (const x of [-0.55, 0.15, 0.75]) p.box(0.17, 0.035, 0.74, C.woodLight, { x, y: 0.27 });
    p.rod(0.022, 1.7, C.woodLight, { x: 0.1, y: 0.33, z: 0.12, rz: Math.PI / 2 - 0.06, ry: 0.15 });
    p.box(0.34, 0.025, 0.12, C.woodLight, { x: -0.8, y: 0.29, z: 0.25, ry: 0.15 });
  },
  pole: (p) => p.group({ rz: 0.12, rx: -0.05 }, () => {
    p.rod(0.09, 5.4, C.trunk, { y: 2.4 }, 0.065, 9);
    for (const y of [4.7, 4.3]) p.box(1.3, 0.09, 0.09, C.woodDark, { y });
    for (const y of [4.7, 4.3]) for (const x of [-0.55, 0, 0.55]) p.rod(0.04, 0.13, C.white, { x, y: y + 0.1 }, 0.025, 7);
    p.rod(0.16, 0.42, C.metal, { x: 0.22, y: 3.75 });
    p.box(0.3, 0.4, 0.02, C.glow, { y: 1.7, z: 0.1 });
  }),
  sandbags: (p, _g, r) => {
    const bag = new THREE.SphereGeometry(0.5, 9, 6);
    for (let row = 0; row < 3; row++) for (let i = 0; i < 6 - row; i++)
      p.add(bag, (i + row) % 3 ? C.sack : C.sackDark, { x: (i - (5 - row) / 2) * 0.4, y: 0.09 + row * 0.155, z: (r() - 0.5) * 0.06, ry: (r() - 0.5) * 0.25, s: [0.43, 0.2, 0.3] });
  },
  tent: (p, g) => {
    for (const x of [-1.2, 1.2]) for (const z of [-0.8, 0.8]) p.rod(0.03, 1.75, C.metal, { x, z, y: 0.87 }, 0.03, 7);
    for (const s of [-1, 1]) p.box(2.75, 0.04, 1.08, C.tarp, { y: 1.93, z: s * 0.47, rx: s * 0.42 });
    p.box(2.75, 0.3, 0.025, C.tarpLight, { y: 1.58, z: 0.97 });
    p.box(1.5, 0.05, 0.6, C.woodLight, { y: 0.78 });
    for (const x of [-0.6, 0.6]) p.box(0.06, 0.78, 0.5, C.woodDark, { x, y: 0.39 });
    p.box(0.34, 0.24, 0.18, C.red, { x: -0.35, y: 0.93 }); // the field radio
    p.rod(0.008, 0.5, C.metal, { x: -0.22, y: 1.25, rz: -0.25 }, 0.008, 4, false);
    p.rod(0.08, 0.2, C.frame, { x: 0.4, y: 0.92 }, 0.06);
    g.add(new THREE.IcosahedronGeometry(0.085, 1), C.glow, { x: 0.4, y: 0.94 }, false);
    g.add(new THREE.IcosahedronGeometry(0.1, 1), C.glow, { y: 1.62 }, false);
    for (let i = 0; i < 3; i++) p.box(0.42, 0.3, 0.34, i % 2 ? C.sack : C.wood, { x: 0.75, y: 0.15 + (i === 2 ? 0.3 : 0), z: -0.2 + (i % 2) * 0.4, ry: i * 0.2 });
  },
  banana,
};

const FOOTPRINT: Record<string, number> = { house: 0, branch: 0.55, boat: 0.75, pole: 0.12, banana: 0.3, fence: 0.2 };

export type Village = { root: THREE.Group; tick: (time: number, drone?: { x: number; z: number; low: number }) => void };

export function buildVillage(): Village {
  const root = new THREE.Group(), p = new Painter(), glow = new Painter(), ripples: Ripple[] = [];
  const r = dice(7);

  // the road rises just above the flood; a channel cuts it where the bridge is
  for (const [from, to] of [[-17, -8.5], [-8.6, 3.72], [4.9, 13], [13.1, 34]] as const) {
    p.add(land(strip(from, to, 1.25, r), 0.09), C.mud);
    p.add(land(strip(from + 0.15, to - 0.1, 1.62, r), 0.045), C.grass);
  }
  const puddles = new Painter();
  for (const [x, y, s] of [[0.62, 1.55, 0.36], [-0.6, 2.75, 0.3], [0.5, -1.9, 0.4], [-0.55, -3.2, 0.34], [0.3, 6.4, 0.5], [-0.4, 9, 0.45]] as const) {
    const blob = (k: number, up: number, dx = 0, dy = 0) => land([[x + dx - s * k, y + dy], [x + dx - s * 0.2, y + dy + s * 0.62 * k], [x + dx + s * k, y + dy + s * 0.2], [x + dx + s * 0.5 * k, y + dy - s * 0.6 * k]], up, 0);
    puddles.add(blob(1.16, 0.093), C.wetMud, {}, false);
    puddles.add(blob(1, 0.097), C.puddle, {}, false);
    puddles.add(blob(0.5, 0.1, s * 0.18, s * 0.08), C.puddleLight, {}, false);
  }
  for (const x of [-0.62, 0.62]) for (let i = 0; i < 26; i++) if (r() < 0.8) p.box(0.13 + r() * 0.06, 0.006, 0.66, C.track, { x: x + (r() - 0.5) * 0.05, y: 0.092, z: 7.4 - i * 0.62 - (i > 17 ? 1.4 : 0) }, false); // wheel tracks
  for (let i = 0; i < 150; i++) {
    const s = r() < 0.5 ? -1 : 1, y = -13 + r() * 30;
    if (y > 3.5 && y < 5.1) continue;
    tuft(p, r, s * (1.3 + r() * 0.5), -y, 0.8 + r() * 0.7, 0.03);
  }
  // rice that still stands in the flooded fields, in rows
  for (const [x0, y0, nx, ny] of [[2.6, 2.6, 8, 9], [-6.4, 5.4, 9, 7], [2.9, -6.6, 9, 7], [-7, -8.4, 9, 6]] as const)
    for (let i = 0; i < nx; i++) for (let j = 0; j < ny; j++) if (r() < 0.82) tuft(p, r, x0 + i * 0.42 + r() * 0.1, -(y0 + j * 0.42 + r() * 0.1), 1.05, -0.03);

  // the takeoff mat
  p.rod(0.62, 0.03, C.tarp, { y: 0.115 }, 0.62, 28);
  p.add(new THREE.TorusGeometry(0.5, 0.022, 4, 36).rotateX(Math.PI / 2), C.white, { y: 0.132 }, false);
  for (const [w, d, x] of [[0.07, 0.42, -0.14], [0.07, 0.42, 0.14], [0.22, 0.07, 0]] as const) p.box(w, 0.012, d, C.white, { x, y: 0.133 }, false);

  for (const t of data.things) {
    const x = t.x / 100, z = -t.y / 100;
    p.group({ x, z, ry: (-t.turn * Math.PI) / 180 }, () => glowGroup(glow, { x, z, ry: (-t.turn * Math.PI) / 180 }, () => things[t.id](p, glow, r)));
    if (t.id === "house") { p.add(land(ring(1.95, 1.7, r), 0.1), C.grassDark, { x, z, ry: (-t.turn * Math.PI) / 180 }); ripples.push({ x, z, r: 1.95 }); }
    else if (t.id === "tent") { p.add(land(ring(1.9, 1.5, r), 0.05), C.mud, { x, z }); ripples.push({ x, z, r: 1.8 }); }
    else if (t.id === "fence") for (const k of [-0.9, -0.3, 0.3, 0.9]) ripples.push({ x: x + Math.cos((t.turn * Math.PI) / 180) * k, z: z + Math.sin((t.turn * Math.PI) / 180) * k, r: 0.13 });
    else if (FOOTPRINT[t.id]) ripples.push({ x, z, r: FOOTPRINT[t.id] });
  }

  // beyond the training area: palms, more roofs, the line of power poles, hills
  for (const [x, y, s] of [[-4.3, 8.6, 1], [-8.6, 3.6, 1.15], [7.9, 6.9, 1.05], [9.6, 1.4, 1.2], [-6.6, -5.4, 1], [6.6, -6.2, 1.1], [-12, 12, 1.3], [13, 15, 1.4], [3.1, 14.5, 1.2]] as const) {
    p.group({ x, z: -y, s, ry: r() * 6.28 }, () => palm(p, glow, r));
    ripples.push({ x, z: -y, r: 0.16 * s });
  }
  for (const [x, y, turn, wall] of [[-7.5, 13.5, 30, C.wallPink], [10.8, 11.8, -40, C.wallBlue], [-14, 5.5, 80, C.wall], [14.5, 3.5, -95, C.wall], [-10.5, -9, 140, C.wallBlue], [9.8, -11, -150, C.wallPink], [-2.8, 20, 10, C.wall]] as const) {
    const at = { x, z: -y, ry: (-turn * Math.PI) / 180 };
    p.group(at, () => glowGroup(glow, at, () => house(wall)(p, glow, r)));
    ripples.push({ x, z: -y, r: 1.95 });
  }
  const tops: THREE.Vector3[] = [];
  for (let i = 0; i < 6; i++) {
    const y = 6.5 + i * 6.5;
    p.group({ x: 2.7, z: -y }, () => { p.rod(0.09, 5.6, C.trunk, { y: 2.6 }, 0.065); p.box(1.3, 0.09, 0.09, C.woodDark, { y: 5 }); });
    tops.push(new THREE.Vector3(2.7, 5.1, -y));
    if (i < 3) ripples.push({ x: 2.7, z: -y, r: 0.12 });
  }
  for (let i = 1; i < tops.length; i++) for (const dx of [-0.55, 0.55]) {
    const a = tops[i - 1], b = tops[i];
    p.tube([[a.x + dx, a.y, a.z], [a.x + dx, a.y - 0.42, (a.z + b.z) / 2], [b.x + dx, b.y, b.z]], 0.011, C.frame, {}, false);
  }
  root.add(p.bake(), puddles.bake(new THREE.MeshBasicMaterial({ vertexColors: true }), false), glow.bake(new THREE.MeshBasicMaterial({ vertexColors: true }), false), hills());

  const sky = buildSky(), water = buildWater(ripples);
  root.add(sky, water, ...lights());
  const skyTime = (sky.material as THREE.ShaderMaterial).uniforms.time, w = water.material.uniforms;
  return {
    root,
    tick(time, drone) {
      skyTime.value = w.time.value = time;
      if (drone) w.drone.value.set(drone.x, drone.z, 0, drone.low);
    },
  };
}

function glowGroup(glow: Painter, at: { x: number; z: number; ry: number }, draw: () => void) {
  glow.group(at, draw);
}

function ring(a: number, b: number, r: () => number): [number, number][] {
  return Array.from({ length: 10 }, (_, i) => { const t = (i / 10) * 6.2832, k = 0.94 + r() * 0.14; return [Math.cos(t) * a * k, Math.sin(t) * b * k]; });
}

/** Three cut-out ranges, paler the farther away. */
function hills(): THREE.Group {
  const group = new THREE.Group(), r = dice(21);
  for (const [distance, height, color] of [[150, 26, 0xc97f8c], [122, 17, 0x9d6a8d], [94, 8.5, 0x6d5a85]] as const) {
    const at: number[] = [], faces: number[] = [], n = 160, waves = Array.from({ length: 6 }, (_, i) => [2 + i * 2.6 + Math.floor(r() * 3), r() * 6.28, 1 / (1 + i * 0.75)]);
    for (let i = 0; i <= n; i++) {
      const a = (i / n) * Math.PI * 2;
      const bump = waves.reduce((sum, [f, phase, w]) => sum + Math.sin(a * Math.round(f) + phase) * w, 0) / 3;
      const x = Math.sin(a) * distance, z = -Math.cos(a) * distance;
      at.push(x, -2, z, x, Math.max(1.2, height * (0.42 + bump * 0.55)), z);
      if (i) faces.push(i * 2 - 2, i * 2, i * 2 - 1, i * 2 - 1, i * 2, i * 2 + 1);
    }
    const g = new THREE.BufferGeometry();
    g.setAttribute("position", new THREE.Float32BufferAttribute(at, 3));
    g.setIndex(faces);
    group.add(new THREE.Mesh(g, new THREE.MeshBasicMaterial({ color, side: THREE.DoubleSide })));
  }
  return group;
}

function lights(): THREE.Object3D[] {
  const sun = new THREE.DirectionalLight(0xffd9b0, 2.9);
  // Lit from the side the picture is seen from, or every face toward the viewer would be in shade.
  sun.position.set(SUN.x * 14 - 6, 9, SUN.z * 4 + 7);
  sun.castShadow = true;
  sun.shadow.mapSize.set(2048, 2048);
  Object.assign(sun.shadow.camera, { left: -13, right: 13, top: 13, bottom: -13, near: 0.5, far: 45 });
  sun.shadow.bias = -0.0015;
  sun.shadow.normalBias = 0.05;
  return [sun, new THREE.HemisphereLight(0xd9c3f0, 0x7f86b8, 1.6)];
}

export { HAZE };
