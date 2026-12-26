import * as THREE from "three";
import data from "../../../bridge/land.json";
import { buildFire } from "./fire";
import { buildSky, MOON } from "./sky";
import { dice, Painter } from "./toon";

/** One scene meter stands for this many real meters. */
export const SCALE = data.scale;
export const RADIUS = data.radius / 100;
export const VIEWS = data.views;
export const HOMES = data.homes.map((h) => ({ n: h.n, x: h.x / 100, z: -h.y / 100, faces: (h.faces * Math.PI) / 180 }));
const spot = (id: string) => { const p = data.places.find((q) => q.id === id)!; return { x: p.x / 100, z: -p.y / 100 }; };
export const POST = spot("post"), FIRE = new THREE.Vector3(data.fire[0] / 100, 0, -data.fire[1] / 100);
/** The village road: a long way around the field, past the three hamlets, to the fire post. */
export const ROAD: [number, number][] = [[-14, 3.2], [-22, -4], [-26.8, -15], [-28, -25], [-24, -35], [-14, -41], [-3, -43.2], [8, -42.4], [19, -38], [26, -29], [27, -17], [23, -5], [14.5, 3], [5.2, 4.2], [0, 3.6], [-6, 3.9]];

const C = {
  peat: 0x4a3f52, peatDark: 0x3a3148, moss: 0x57664f, mossLight: 0x6f7f56, dry: 0x8a7a5a, dirt: 0x7d6a68, dirtLight: 0x94807a, water: 0x3f6fa8, waterLight: 0x8fb4e6, bank: 0x5c4a4a,
  burnt: 0x241d2e, ash: 0x6b6478, ember: 0xf0702e, wood: 0xa5785f, woodLight: 0xd3a878, woodDark: 0x6b4a52, tin: 0x8d97b8, tinDark: 0x6a7096, tile: 0xc4604f, tileDark: 0x8d4058,
  walls: [0x86b3bd, 0xe5c59c, 0xd694a0, 0x9fbf9a, 0xc9b5d9, 0xe0b27f, 0x7fa6cf, 0xd9cdb8, 0xe3a48a], frame: 0x3f3157, glow: 0xffd98a, glowCool: 0xbfe6ff, white: 0xf3ecea, metal: 0x9a9cb8, black: 0x272244,
  red: 0xdf4d4a, redDark: 0xa8364a, blue: 0x3f7fc4, orange: 0xe98a4a, yellow: 0xf2c04e, green: 0x5f9f63, greenLight: 0x9cc96a, palm: 0x4f8f62, palmLight: 0x7fb56c, trunk: 0x7a5a5c, mint: 0x8fd6c2,
};
type P = Painter;

/** A wooden home on stilts. Its front looks to +z; the caller turns it. */
function home(p: P, glow: P, r: () => number, i: number) {
  const w = 2.7, d = 2.3, up = 0.62, h = 1.45, wall = C.walls[i % C.walls.length];
  for (const x of [-1.15, 0, 1.15]) for (const z of [-0.95, 0.95]) p.rod(0.07, up, C.woodDark, { x, z, y: up / 2 }, 0.07, 6);
  p.box(w + 0.16, 0.12, d + 1.0, C.woodLight, { y: up, z: 0.42 });
  p.box(w, h, d, wall, { y: up + 0.06 + h / 2 });
  for (let k = 1; k < 5; k++) p.box(w + 0.02, 0.025, d + 0.02, C.frame, { y: up + 0.06 + (h * k) / 5 }, false);
  const f = d / 2;
  p.box(0.72, 1.16, 0.06, C.frame, { x: -0.62, y: up + 0.64, z: f + 0.01 });
  p.box(0.58, 1.04, 0.05, [C.wood, C.blue, C.green, C.redDark][i % 4], { x: -0.62, y: up + 0.6, z: f + 0.035 }, false);
  p.box(0.92, 0.72, 0.06, C.frame, { x: 0.58, y: up + 0.88, z: f + 0.01 });
  glow.box(0.78, 0.58, 0.04, i % 4 === 1 ? C.glowCool : C.glow, { x: 0.58, y: up + 0.88, z: f + 0.035 }, false);
  p.box(0.04, 0.58, 0.03, C.frame, { x: 0.58, y: up + 0.88, z: f + 0.06 }, false);
  for (const s of [-1, 1]) glow.box(0.04, 0.44, 0.6, C.glow, { x: s * (w / 2 + 0.01), y: up + 0.92, z: 0.1 }, false);
  // veranda, its rail and steps
  for (const x of [-1.28, 1.28]) p.rod(0.045, 1.5, C.woodLight, { x, z: f + 0.72, y: up + 0.78 }, 0.045, 6);
  p.box(1.55, 0.05, 0.05, C.woodLight, { x: 0.52, z: f + 0.74, y: up + 0.46 });
  for (let k = 0; k < 6; k++) p.box(0.04, 0.4, 0.04, C.woodLight, { x: -0.2 + k * 0.29, z: f + 0.74, y: up + 0.25 }, false);
  for (let k = 0; k < 3; k++) p.box(0.7, 0.06, 0.2, C.wood, { x: -0.72, y: up - 0.14 - k * 0.19, z: f + 0.98 + k * 0.17 });
  // gable roof with deep eaves
  const top = up + 0.06 + h, a = w / 2 + 0.3, b = d / 2 + 0.32, rise = 0.98, v = [[-a, 0, -b], [a, 0, -b], [a, 0, b + 0.62], [-a, 0, b + 0.62], [-a, rise, 0.15], [a, rise, 0.15]], faces = [[3, 2, 5], [3, 5, 4], [1, 0, 4], [1, 4, 5], [2, 1, 5], [0, 3, 4], [0, 1, 2], [0, 2, 3]];
  const g = new THREE.BufferGeometry(), tin = i % 3 === 0;
  g.setAttribute("position", new THREE.Float32BufferAttribute(faces.flat().flatMap((k) => v[k]), 3));
  g.computeVertexNormals();
  p.add(g, tin ? C.tin : C.tile, { y: top - 0.04 });
  for (let k = 1; k < 5; k++) p.box(a * 2, 0.03, 0.05, tin ? C.tinDark : C.tileDark, { y: top - 0.02 + rise * (1 - k / 5), z: 0.15 + (b + 0.47) * (k / 5) }, false);
  p.rod(0.06, a * 2, tin ? C.tinDark : C.tileDark, { y: top - 0.02 + rise, z: 0.15, rz: Math.PI / 2 });
  // rain barrel, plants, washing
  p.rod(0.24, 0.62, C.blue, { x: 1.62, z: 0.5, y: 0.31 }, 0.24, 14);
  for (let k = 0; k < 4; k++) if (r() < 0.75) tuft(p, r, -1.7 + r() * 0.4, -0.9 + k * 0.62, 0.5 + r() * 0.3);
}

function tuft(p: P, r: () => number, x: number, z: number, s: number, dry = false) {
  for (let l = 0; l < 6; l++) p.add(new THREE.ConeGeometry(0.06, 0.8, 4).translate(0, 0.4, 0), dry ? (l % 2 ? C.dry : 0x6f6350) : l % 2 ? C.moss : C.mossLight, { x, z, s, ry: l * 1.05 + r(), rz: 0.28 + r() * 0.45 }, false);
}

function palm(p: P, r: () => number, x: number, z: number, s: number) {
  p.group({ x, z, s, ry: r() * 6 }, () => {
    p.rod(0.2, 1.9, C.trunk, { y: 0.95 }, 0.15, 9);
    for (let k = 0; k < 5; k++) p.add(new THREE.TorusGeometry(0.185 - k * 0.008, 0.03, 5, 10).rotateX(Math.PI / 2), C.woodDark, { y: 0.3 + k * 0.34 }, false);
    for (let k = 0; k < 9; k++) p.group({ y: 1.9, ry: (k / 9) * 6.283 }, () => {
      const leaf = new THREE.BufferGeometry(), tip = 0.18 - (k % 3) * 0.24;
      leaf.setAttribute("position", new THREE.Float32BufferAttribute([0, 0, 0, 0.62, 0.42, -0.24, 0.62, 0.42, 0.24, 0.62, 0.42, -0.24, 1.55, tip, 0, 0.62, 0.42, 0.24, 0.62, 0.5, 0, 0, 0.06, 0, 1.55, tip + 0.02, 0], 3));
      leaf.computeVertexNormals();
      p.add(leaf, k % 2 ? C.palm : C.palmLight, {}, false);
      p.add(leaf.clone().scale(1, 1, -1), k % 2 ? C.palm : C.palmLight, { y: -0.01 }, false);
    });
    for (let k = 0; k < 3; k++) p.add(new THREE.SphereGeometry(0.13, 8, 6), C.redDark, { x: Math.cos(k * 2.1) * 0.24, z: Math.sin(k * 2.1) * 0.24, y: 1.78 }, false);
  });
}

function motorbike(p: P, color: number) {
  for (const z of [-0.56, 0.56]) { p.add(new THREE.TorusGeometry(0.22, 0.065, 7, 18).rotateY(Math.PI / 2), C.black, { y: 0.27, z }); p.rod(0.07, 0.08, C.metal, { y: 0.27, z, rz: Math.PI / 2 }); }
  p.box(0.2, 0.26, 0.62, color, { y: 0.5, z: 0.2 });
  p.box(0.3, 0.5, 0.09, color, { y: 0.6, z: -0.36, rx: 0.32 });
  p.box(0.22, 0.09, 0.72, C.black, { y: 0.71, z: 0.26, rx: 0.05 });
  p.rod(0.02, 0.62, C.metal, { y: 0.96, z: -0.42, rz: Math.PI / 2 });
  p.box(0.2, 0.16, 0.12, color, { y: 0.93, z: -0.48 });
}

const things: Record<string, (p: P, glow: P, r: () => number) => void> = {
  // peat burns from below: cracks that glow, small pits, smoke (the smoke itself is in fire.ts)
  holes: (p, glow, r) => {
    for (const [x, z, s] of [[0, 0, 0.36], [-0.5, -0.42, 0.24], [0.46, -0.6, 0.28], [0.2, 0.55, 0.2]] as const) {
      p.add(new THREE.CylinderGeometry(s, s * 0.55, 0.1, 9), C.burnt, { x, z, y: 0.03 });
      glow.add(new THREE.CircleGeometry(s * 0.4, 7).rotateX(-Math.PI / 2), C.ember, { x, z, y: 0.086 }, false);
      for (let k = 0; k < 5; k++) p.add(new THREE.DodecahedronGeometry(0.035 + r() * 0.045), k % 2 ? C.ash : C.peatDark, { x: x + Math.cos(k * 1.3 + s * 9) * s * 1.2, z: z + Math.sin(k * 1.3 + s * 9) * s * 1.2, y: 0.05 });
    }
    for (let k = 0; k < 9; k++) glow.box(0.24 + r() * 0.36, 0.012, 0.035, k % 3 ? C.ember : 0xffc56a, { x: (r() - 0.5) * 1.5, z: (r() - 0.5) * 1.5, y: 0.05, ry: r() * 3 }, false);
  },
  flames: (p, glow, r) => {
    for (let k = 0; k < 9; k++) p.add(new THREE.DodecahedronGeometry(0.09 + r() * 0.08), k % 2 ? C.burnt : C.woodDark, { x: (r() - 0.5) * 1.5, z: (r() - 0.5) * 1.1, y: 0.05 });
    for (const [x, z, a] of [[-0.3, 0.1, 0.4], [0.35, -0.15, 1.9], [0.05, 0.35, 2.7]] as const) p.rod(0.06, 1.1, C.burnt, { x, z, y: 0.1, rz: Math.PI / 2, ry: a }, 0.045, 7);
    for (let k = 0; k < 7; k++) glow.box(0.3 + r() * 0.3, 0.012, 0.04, C.ember, { x: (r() - 0.5) * 1.7, z: (r() - 0.5) * 1.4, y: 0.05, ry: r() * 3 }, false);
  },
  burnt: (p, _g, r) => {
    for (const [x, z, h] of [[-0.5, -0.5, 1.2], [0.7, -0.1, 0.8], [-0.1, 0.55, 0.5], [0.2, -1.1, 1.5]] as const) { p.rod(0.07, h, C.burnt, { x, z, y: h / 2, rz: (r() - 0.5) * 0.3 }, 0.03, 6); p.rod(0.025, h * 0.45, C.burnt, { x: x + 0.12, z, y: h * 0.72, rz: -0.9 }, 0.012, 5); }
    for (let k = 0; k < 12; k++) p.add(new THREE.DodecahedronGeometry(0.05 + r() * 0.07), k % 2 ? C.ash : C.peatDark, { x: (r() - 0.5) * 2.6, z: (r() - 0.5) * 2.2, y: 0.05 });
  },
  canal: () => {},
  tree: (p, _g, r) => {
    p.rod(0.34, 2.3, C.trunk, { y: 1.15 }, 0.22, 10);
    for (let k = 0; k < 6; k++) p.rod(0.1, 0.8, C.trunk, { x: Math.cos(k * 1.05) * 0.38, z: Math.sin(k * 1.05) * 0.38, y: 0.24, rz: Math.cos(k * 1.05) * 0.85, rx: -Math.sin(k * 1.05) * 0.85 }, 0.05, 6);
    for (const [x, y, z, s] of [[0, 3.0, 0, 1.25], [-0.95, 2.6, 0.2, 0.86], [0.95, 2.7, -0.1, 0.92], [0.2, 2.55, 0.85, 0.8], [-0.2, 3.6, -0.2, 0.85], [0.1, 2.6, -0.9, 0.8]] as const) p.add(new THREE.IcosahedronGeometry(s, 2), r() < 0.5 ? 0x4f7d63 : 0x5f8f66, { x, y, z, s: [1, 0.74, 1] });
    for (let k = 0; k < 9; k++) p.rod(0.014, 0.9 + r() * 0.6, C.woodDark, { x: (r() - 0.5) * 2.2, z: (r() - 0.5) * 1.8, y: 1.85 }, 0.01, 4, false);
  },
  pump: (p, glow) => {
    p.box(0.78, 0.36, 0.44, C.red, { y: 0.36 });
    p.box(0.62, 0.05, 0.5, C.black, { y: 0.14 });
    p.rod(0.17, 0.26, C.metal, { x: 0.5, y: 0.36, rz: Math.PI / 2 }, 0.17, 14);
    p.rod(0.1, 0.24, C.black, { x: -0.14, y: 0.62 }, 0.1, 10);
    glow.box(0.12, 0.06, 0.02, C.glow, { x: 0.16, y: 0.42, z: 0.23 }, false);
    for (const x of [-0.42, 0.42]) p.rod(0.02, 0.56, C.metal, { x, y: 0.62, z: 0, rx: 0.2 }, 0.02, 5);
    p.tube([[0.62, 0.34, 0], [1.1, 0.1, 0.35], [1.7, 0.07, -0.3], [2.5, 0.07, 0.2], [3.2, 0.05, -0.1]], 0.055, C.orange);
    p.tube([[-0.42, 0.3, 0.1], [-0.8, 0.07, 0.5], [-1.0, 0.07, 1.2]], 0.045, C.yellow);
  },
  post: (p, glow) => {
    for (const x of [-0.55, 0.55]) for (const z of [-0.55, 0.55]) p.rod(0.06, 3.3, C.woodLight, { x, z, y: 1.65, rz: -x * 0.05, rx: z * 0.05 }, 0.05, 6);
    for (const y of [1.0, 2.0]) for (const s of [-1, 1]) { p.box(1.2, 0.05, 0.05, C.wood, { y, z: s * 0.52 }); p.box(0.05, 0.05, 1.2, C.wood, { y, x: s * 0.52 }); }
    p.box(1.5, 0.1, 1.5, C.woodLight, { y: 3.1 });
    for (const s of [-1, 1]) { p.box(1.5, 0.42, 0.05, C.red, { y: 3.42, z: s * 0.72 }); p.box(0.05, 0.42, 1.5, C.red, { y: 3.42, x: s * 0.72 }); }
    for (const x of [-0.66, 0.66]) for (const z of [-0.66, 0.66]) p.rod(0.035, 1.1, C.woodLight, { x, z, y: 3.75 }, 0.035, 5);
    p.add(new THREE.ConeGeometry(1.25, 0.72, 4).rotateY(Math.PI / 4), C.tile, { y: 4.62 });
    glow.add(new THREE.SphereGeometry(0.1, 10, 8), C.glow, { y: 4.0 }, false);
    for (let k = 0; k < 9; k++) p.box(0.42, 0.04, 0.05, C.wood, { y: 0.3 + k * 0.32, z: 0.62 - k * 0.006 }, false);
    p.box(1.15, 0.42, 0.05, C.white, { x: 0, y: 2.42, z: 0.6 });
    p.box(0.9, 0.12, 0.02, C.red, { x: 0, y: 2.48, z: 0.635 }, false);
  },
};

const places: Record<string, (p: P, glow: P, r: () => number) => void> = {
  mosque: (p, glow) => {
    p.box(3.0, 1.5, 2.6, C.white, { y: 0.75 });
    p.box(3.3, 0.14, 2.9, C.mint, { y: 1.56 });
    p.box(1.9, 0.5, 1.9, C.white, { y: 1.86 });
    p.add(new THREE.SphereGeometry(0.95, 22, 12, 0, 6.3, 0, 1.75), C.green, { y: 2.32, s: [1, 1.08, 1] });
    p.rod(0.04, 0.5, C.yellow, { y: 3.55 });
    for (const x of [-0.95, 0, 0.95]) { p.box(0.56, 1.0, 0.05, C.frame, { x, y: 0.62, z: 1.31 }); glow.box(0.42, 0.84, 0.04, C.glow, { x, y: 0.6, z: 1.34 }, false); }
    p.rod(0.26, 4.2, C.white, { x: 2.1, y: 2.1, z: 0.8 }, 0.2, 12);
    p.rod(0.36, 0.16, C.mint, { x: 2.1, y: 3.6, z: 0.8 }, 0.36, 12);
    p.add(new THREE.ConeGeometry(0.28, 0.7, 12), C.green, { x: 2.1, y: 4.55, z: 0.8 });
  },
  tower: (p) => {
    for (const x of [-0.6, 0.6]) for (const z of [-0.6, 0.6]) p.rod(0.06, 3.6, C.metal, { x, z, y: 1.8, rz: x * 0.08, rx: -z * 0.08 }, 0.06, 6);
    for (const y of [1.0, 2.2]) for (const s of [-1, 1]) { p.box(1.3, 0.05, 0.05, C.tinDark, { y, z: s * 0.6 }); p.box(0.05, 0.05, 1.3, C.tinDark, { y, x: s * 0.6 }); }
    p.rod(0.86, 1.25, C.orange, { y: 4.2 }, 0.8, 18);
    p.add(new THREE.ConeGeometry(0.86, 0.36, 18), C.red, { y: 5.0 });
    for (const y of [3.85, 4.2, 4.55]) p.add(new THREE.TorusGeometry(0.85, 0.025, 5, 22).rotateX(Math.PI / 2), C.redDark, { y }, false);
  },
  palms: (p, _g, r) => { for (let i = -2; i <= 2; i++) for (let j = -3; j <= 3; j++) if (Math.abs(i) + Math.abs(j) < 5) palm(p, r, i * 1.2 + (r() - 0.5) * 0.2, j * 1.2 + (r() - 0.5) * 0.2, 0.9 + r() * 0.25); },
  pump_house: (p, glow) => {
    p.box(1.5, 1.2, 1.3, 0xc9b58a, { y: 0.6 });
    p.box(1.8, 0.07, 1.7, C.tin, { y: 1.3, rx: 0.12 });
    p.box(0.5, 0.86, 0.05, C.blue, { x: -0.3, y: 0.45, z: 0.67 });
    glow.box(0.34, 0.3, 0.04, C.glow, { x: 0.38, y: 0.76, z: 0.67 }, false);
    p.rod(0.12, 1.5, C.blue, { x: 1.1, y: 0.35, z: 0.1, rz: 1.35 }, 0.12, 10);
  },
  bridge: (p) => {
    for (let k = 0; k < 9; k++) p.box(0.22, 0.07, 1.5, k % 2 ? C.woodLight : C.wood, { x: -1.0 + k * 0.25, y: 0.26 });
    for (const s of [-1, 1]) { p.box(2.3, 0.05, 0.06, C.woodLight, { y: 0.76, z: s * 0.72 }); for (const x of [-1.05, 0, 1.05]) p.rod(0.04, 0.56, C.woodDark, { x, y: 0.5, z: s * 0.72 }, 0.04, 5); }
  },
};

export type Field = { root: THREE.Group; tick: (time: number, drone?: { x: number; z: number; low: number }) => void };

export function buildField(): Field {
  const root = new THREE.Group(), p = new Painter(), glow = new Painter(), flat = new Painter(), r = dice(23);
  const put = (at: { x: number; z: number; ry?: number; s?: number }, draw: () => void) => p.group(at, () => glow.group(at, draw));
  const paint = (w: number, d: number, color: number, x: number, z: number, y: number, ry = 0) => flat.box(w, 0.012, d, color, { x, z, y, ry }, false);
  const blob = (x: number, z: number, a: number, b: number, color: number, y: number, ry = 0) => flat.add(new THREE.CircleGeometry(1, 26).rotateX(-Math.PI / 2), color, { x, z, y, ry, s: [a, 1, b] }, false);

  // ground: peat with moss, the village edge, canals, the road
  flat.add(new THREE.CircleGeometry(170, 56).rotateX(-Math.PI / 2), 0x4c5a58, { y: -0.08 }, false);
  blob(0, -19, 40, 32, 0x55634f, -0.05);
  blob(0, -18.6, 26, 23, C.peat, -0.03);
  for (let i = 0; i < 80; i++) { const a = r() * 6.283, far = Math.sqrt(r()); blob(Math.cos(a) * far * 8, -6.2 + Math.sin(a) * far * 8.6, 0.4 + r() * 1.1, 0.3 + r() * 0.7, [C.moss, C.peatDark, 0x50465a, C.moss][i % 4], -0.015 + i * 0.0001, r() * 3); }
  const canal = (x: number, z: number, w: number, d: number) => { paint(w + 0.36, d + 0.36, C.bank, x, z, 0.004); paint(w, d, C.water, x, z, 0.014); for (let k = 0; k < Math.max(w, d) * 1.1; k++) { const along = (r() - 0.5) * 0.94; paint(w > d ? 0.7 : 0.1, w > d ? 0.05 : 0.7, C.waterLight, x + (w > d ? along * w : (r() - 0.5) * 0.4), z + (w > d ? (r() - 0.5) * 0.4 : along * d), 0.022); } };
  canal(0, -9.3, 49, 0.78);
  canal(0, -21.5, 50, 0.9);
  canal(0, -33, 38, 0.9);
  canal(-5.2, -18.2, 0.7, 43);
  canal(5.2, -18.2, 0.7, 43);
  canal(-17, -18, 0.8, 32);
  canal(17, -18, 0.8, 32);
  // wide patches of moss, bare peat and old burns, so that the plain has a pattern from far away
  for (let i = 0; i < 110; i++) { const a = r() * 6.283, away = Math.sqrt(r()), x = Math.cos(a) * away * 25, z = -18.6 + Math.sin(a) * away * 22; if (Math.hypot(x, z + 5) > 8) blob(x, z, 1 + r() * 2.6, 0.7 + r() * 1.4, [C.moss, C.peatDark, 0x50465a, 0x5f6b50, 0x33293c][i % 5], -0.024 + i * 0.0001, r() * 3); }
  const curve = new THREE.CatmullRomCurve3(ROAD.map(([x, z]) => new THREE.Vector3(x, 0, z)), true);
  for (let i = 0; i < 380; i++) { const a = curve.getPointAt(i / 380), t = curve.getTangentAt(i / 380); paint(1.28, 0.5, C.dirt, a.x, a.z, 0.018 + (i % 2) * 0.002, Math.atan2(t.x, t.z)); for (const s of [-0.3, 0.3]) paint(0.17, 0.52, C.dirtLight, a.x + Math.cos(Math.atan2(t.x, t.z)) * s, a.z - Math.sin(Math.atan2(t.x, t.z)) * s, 0.032, Math.atan2(t.x, t.z)); }

  // the burnt patch around the fire, and the takeoff mat
  for (const [x, z, a, b, c] of [[0.2, -3.9, 2.5, 1.7, 0x33293c], [-1.4, -4.2, 1.7, 1.2, C.burnt], [1.1, -4.5, 1.4, 1.0, C.burnt], [-0.3, -3.1, 1.1, 0.8, C.burnt], [0.5, -5.2, 1.3, 0.6, 0x33293c]] as const) blob(x, z, a, b, c, 0.026 + a * 0.001, 0.2);
  flat.add(new THREE.CircleGeometry(0.46, 32).rotateX(-Math.PI / 2), C.orange, { y: 0.05 }, false);
  flat.add(new THREE.RingGeometry(0.3, 0.37, 32).rotateX(-Math.PI / 2), C.white, { y: 0.058 }, false);
  paint(0.34, 0.07, C.white, 0, 0, 0.06); for (const s of [-1, 1]) paint(0.07, 0.34, C.white, s * 0.14, 0, 0.061);

  for (const h of HOMES) put({ x: h.x, z: h.z, ry: Math.PI - h.faces }, () => home(p, glow, r, h.n));
  for (const q of data.places) if (places[q.id]) put({ x: q.x / 100, z: -q.y / 100, ry: q.id === "mosque" ? 0.5 : q.id === "tower" ? 0.3 : q.id === "pump_house" ? 1.2 : 0, s: q.id === "mosque" || q.id === "tower" ? 1.2 : 1 }, () => places[q.id](p, glow, r));
  for (const t of data.things) put({ x: t.x / 100, z: -t.y / 100, ry: (-t.turn * Math.PI) / 180 }, () => things[t.id](p, glow, r));

  // ferns and dry grass over the field, thicker away from the drone; dead trunks; a tree line far away
  for (let i = 0; i < 420; i++) {
    const a = r() * 6.283, far = Math.sqrt(r()), x = Math.cos(a) * far * 8.4, z = -6.2 + Math.sin(a) * far * 9;
    if (Math.hypot(x, z) < 1.5 || Math.hypot(x - 0.1, z + 4) < 2.2 || Math.abs(z + 9.3) < 0.75 || Math.abs(Math.abs(x) - 5.2) < 0.7 || Math.abs(x) < 0.55 && z > -3.4 || Math.hypot(x - POST.x, z - POST.z) < 1.2) continue;
    tuft(p, r, x, z, 0.4 + r() * 0.45, r() < 0.45);
  }
  // the open peat beyond: fewer, larger tufts, and what an old fire has left standing
  for (let i = 0; i < 520; i++) {
    const a = r() * 6.283, away = Math.sqrt(r()), x = Math.cos(a) * away * 25.4, z = -18.6 + Math.sin(a) * away * 22.4;
    if (Math.hypot(x, z + 6.2) < 8.6 || z > 1 || [9.3, 21.5, 33].some((c) => Math.abs(z + c) < 0.9) || [5.2, 17].some((c) => Math.abs(Math.abs(x) - c) < 0.9)) continue;
    tuft(p, r, x, z, 0.75 + r() * 0.7, r() < 0.5);
  }
  for (let i = 0; i < 26; i++) {
    const a = r() * 6.283, away = 0.42 + r() * 0.55, x = Math.cos(a) * away * 25, z = -18.6 + Math.sin(a) * away * 22, h = 1.6 + r() * 2.0;
    if (z > -4 || Math.hypot(x, z + 6) < 8) continue;
    p.rod(0.14, h, i % 3 ? C.ash : C.burnt, { x, z, y: h / 2, rz: (r() - 0.5) * 0.22 }, 0.05, 7);
    p.rod(0.045, h * 0.4, C.ash, { x: x + 0.24, z, y: h * 0.72, rz: -0.9 }, 0.02, 5);
  }
  for (const [x, z, h] of [[-3.4, -6.4, 2.6], [3.3, -7.4, 2.2], [-2.4, -11.2, 3.0], [2.9, -11.6, 2.4], [-4.2, -1.6, 1.7], [-6.6, -11.4, 2.4]] as const) { p.rod(0.12, h, C.ash, { x, z, y: h / 2, rz: 0.06 }, 0.05, 7); p.rod(0.04, h * 0.4, C.ash, { x: x + 0.24, z, y: h * 0.72, rz: -0.9 }, 0.02, 5); p.rod(0.035, h * 0.3, C.ash, { x: x - 0.16, z, y: h * 0.56, rz: 0.9 }, 0.02, 5); }
  const far = new Painter();
  for (let i = 0; i < 200; i++) {
    const a = r() * 6.283, d = 62 + r() ** 1.3 * 62, x = Math.sin(a) * d * 1.05, z = -18 + Math.cos(a) * d * 0.9, s = 1.5 + r() * 2.1;
    if (Math.sin(a * 5 + 1.2) > 0.55) continue; // gaps, so that the plain runs into the sky here and there
    if (z > 3 && Math.abs(x) < 46) continue; // the south stays open: this is where the viewer stands
    far.rod(0.16 * s, 1.6 * s, 0x54476e, { x, z, y: 0.8 * s }, 0.12 * s, 6, false);
    for (let k = 0; k < 3; k++) far.add(new THREE.IcosahedronGeometry(s * (0.9 - k * 0.16), 1), [0x4a5f78, 0x44567a, 0x55607f][k], { x: x + (r() - 0.5) * s, z: z + (r() - 0.5) * s, y: s * (1.7 + k * 0.55), s: [1, 0.78, 1] }, false);
  }
  put({ x: -3.9, z: 2.0, ry: 0.6 }, () => motorbike(p, C.blue));

  // LoRa sensors: a pole, a small solar panel, a blinking light
  const lamps = data.nodes.map((n) => {
    const at = { x: n.x / 100, z: -n.y / 100 };
    put(at, () => { p.rod(0.045, 1.5, C.metal, { y: 0.75 }, 0.045, 7); p.box(0.52, 0.03, 0.36, C.blue, { y: 1.52, rx: 0.5 }); p.box(0.2, 0.26, 0.16, C.white, { y: 1.12, z: 0.06 }); p.rod(0.012, 0.42, C.black, { x: 0.12, y: 1.42 }, 0.012, 4, false); });
    const lamp = new THREE.Mesh(new THREE.SphereGeometry(0.07, 10, 8), new THREE.MeshBasicMaterial({ color: 0x79ddbd }));
    lamp.position.set(at.x, 1.3, at.z + 0.12);
    root.add(lamp);
    return { lamp, hot: n.id === data.alarm };
  });

  const lit = new THREE.MeshBasicMaterial({ vertexColors: true });
  const mist = buildMist();
  root.add(p.bake(), far.bake(undefined, false), glow.bake(lit, false), buildSky(), mist.root);
  const floor = flat.bake(undefined, false);
  floor.children[0].receiveShadow = true;
  root.add(floor);
  const fire = buildFire(FIRE);
  const shadow = new THREE.Mesh(new THREE.CircleGeometry(0.3, 24).rotateX(-Math.PI / 2), new THREE.MeshBasicMaterial({ color: 0x1b1740, transparent: true, opacity: 0 }));
  shadow.position.y = 0.07;
  root.add(fire.root, shadow, ...lights());

  const sky = root.children.find((c) => c instanceof THREE.Mesh && c.renderOrder === -10) as THREE.Mesh;
  return {
    root,
    tick(time, drone) {
      (sky.material as THREE.ShaderMaterial).uniforms.time.value = time;
      fire.tick(time);
      mist.tick(time);
      const blink = Math.floor(time * 2.4) % 2;
      for (const { lamp, hot } of lamps) { (lamp.material as THREE.MeshBasicMaterial).color.setHex(hot ? (blink ? 0xffc56f : 0xe5555f) : 0x79ddbd); lamp.scale.setScalar(hot ? 1.5 + blink * 0.5 : 1); }
      if (drone) { shadow.position.x = drone.x; shadow.position.z = drone.z; (shadow.material as THREE.MeshBasicMaterial).opacity = drone.low * 0.55; }
    },
  };
}

/** Haze that lies low over the plain at night, in flat layers like on painted film. */
function buildMist() {
  const root = new THREE.Group(), uniforms = { time: { value: 0 } };
  for (const [z, w, h, seed] of [[-15.5, 66, 1.8, 1], [-25, 80, 2.7, 5], [-36, 96, 3.8, 9]] as const) {
    const m = new THREE.Mesh(new THREE.PlaneGeometry(w, h).translate(0, h / 2, 0), new THREE.ShaderMaterial({
      transparent: true, depthWrite: false, uniforms: { ...uniforms, seed: { value: seed } },
      vertexShader: /* glsl */ `varying vec2 at; varying float steep; void main() { at = uv; vec3 w = (modelMatrix * vec4(position, 1.0)).xyz; steep = abs(normalize(w - cameraPosition).y); gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.0); }`,
      fragmentShader: /* glsl */ `
        varying vec2 at; varying float steep; uniform float time, seed;
        void main() {
          float x = at.x * 9.0 + seed, top = 0.42 + 0.2 * sin(x * 1.3 + time * 0.05) + 0.14 * sin(x * 2.9 - time * 0.08 + seed);
          float ends = smoothstep(0.0, 0.16, at.x) * smoothstep(1.0, 0.84, at.x), soft = fwidth(at.y) * 1.5;
          float a = smoothstep(top + soft, top, at.y) * 0.13 + smoothstep(top * 0.55 + soft, top * 0.55, at.y) * 0.12;
          gl_FragColor = vec4(vec3(0.60, 0.50, 0.78), a * ends * smoothstep(0.5, 0.2, steep)); // from above there is nothing to see of it
          #include <colorspace_fragment>
        }`,
    }));
    m.position.z = z;
    m.renderOrder = 3;
    root.add(m);
  }
  return { root, tick: (time: number) => root.children.forEach((c) => { ((c as THREE.Mesh).material as THREE.ShaderMaterial).uniforms.time.value = time; }) };
}

function lights(): THREE.Object3D[] {
  const moon = new THREE.DirectionalLight(0xd6d3ff, 2.5);
  moon.position.set(MOON.x * 6 + 12, 36, 6);
  moon.target.position.set(0, 0, -20);
  moon.castShadow = true;
  moon.shadow.mapSize.set(2048, 2048);
  Object.assign(moon.shadow.camera, { left: -35, right: 35, top: 34, bottom: -34, near: 0.5, far: 120 });
  moon.shadow.bias = -0.0015;
  moon.shadow.normalBias = 0.05;
  return [moon, moon.target, new THREE.HemisphereLight(0xa6a8f4, 0x745c80, 2.35)];
}
