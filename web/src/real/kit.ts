import * as THREE from "three";
import { isMade, paintSite, type Painted } from "./paint";
import { SUN } from "./sun";

export type Line = [number, number][];
/** What scripts/make-site.py found at a real place. Meters from the takeoff mat: x is east, y is north. */
export type Site = {
  name: string; half: number; x0: number; y0: number; satellite: string;
  buildings: [number, number, number, number, number, number, number][]; // x, y, width, depth, degrees, height, roof
  trees: [number, number, number, number][]; roads: [number, Line][]; tracks: Line[]; rail: Line | null; canals: [number, Line][]; rivers: Line[]; fields: [string, Line][];
  /** Only where the open map was read just now: water with its islands, and where the takeoff mat is (longitude, latitude). */
  lakes?: Line[][]; center?: [number, number]; /** The house whose window one looks out of: nothing stands on its roof. */ window?: [number, number];
};
export type Tier = { name: string; pixels: number; shadow: number; post: boolean; samples: number; ao: number; crop: number; low: number; far: number; puffs: number; trees: number; cell: number };
/** How much a device can draw. The engine steps down by itself when frames take too long. */
export const TIERS: Tier[] = [
  { name: "light", pixels: 0.8, shadow: 1024, post: false, samples: 0, ao: 0, crop: 5000, low: 3500, far: 1200, puffs: 130, trees: 420, cell: 5.4 },
  { name: "medium", pixels: 1, shadow: 2048, post: true, samples: 2, ao: 7, crop: 13000, low: 9000, far: 2600, puffs: 260, trees: 1100, cell: 4 },
  { name: "full", pixels: 1.5, shadow: 4096, post: true, samples: 4, ao: 12, crop: 30000, low: 20000, far: 5000, puffs: 420, trees: 3000, cell: 3.2 },
];

/** Shared by every material: the clock, the wind, the wave that builds the twin, and what has burnt. */
export const U = {
  uTime: { value: 0 }, uWind: { value: new THREE.Vector2(0, -1) }, uSun: { value: new THREE.Vector3(...SUN) },
  uFrom: { value: new THREE.Vector2() }, uReveal: { value: 1e5 }, // the wave: where it starts and how far it has come
  uBurn: { value: new THREE.Vector4(0, 0, 0, 0) }, // x, z, radius, glow
  uEye: { value: new THREE.Vector2() }, uGround: { value: new THREE.Vector4() }, tMask: { value: null as THREE.Texture | null }, tNoise: { value: null as THREE.Texture | null },
};
export const COMMON = /* glsl */ `
  uniform float uTime, uReveal; uniform vec2 uWind, uFrom, uEye; uniform vec4 uBurn, uGround; uniform sampler2D tMask, tNoise; uniform vec3 uSun;
  float reveal(vec2 p){ return clamp((uReveal - distance(p, uFrom)) / 80.0, 0.0, 1.0); }
  float grow(vec2 p){ float k = reveal(p) - 1.0; return k <= -1.0 ? 0.0 : 1.0 + 2.5 * k * k * k + 1.5 * k * k; }
  vec2 place(vec2 p){ return vec2(p.x - uGround.x, -p.y - uGround.y) / uGround.z; }
  float noise2(vec2 p){ return texture2D(tNoise, p).r; }
  float burnt(vec2 p){ float r = uBurn.z; if (r <= 0.0) return 0.0; vec2 d = p - uBurn.xy; float along = dot(d, uWind); d -= uWind * clamp(along, 0.0, r * 0.7); return 1.0 - smoothstep(r * 0.82, r * 1.06, length(d) + (texture2D(tNoise, p * 0.021).g - 0.5) * r * 0.9); }
  float gust(vec2 p){ float a = texture2D(tNoise, p * 0.0042 - uWind * uTime * 0.011).g, b = texture2D(tNoise, p * 0.017 - uWind * uTime * 0.034).r; return a * 0.75 + b * 0.35; }
`;
type Patch = { vertexHead?: string; vertex?: string; normal?: string; head?: string; color?: string; rough?: string; bump?: string; glow?: string; soft?: boolean; uniforms?: Record<string, THREE.IUniform>; key: string };
/** Standard lighting with our own shape and colour put in between. `vW` is the place in the world, `vK` how far the wave has built it. */
export function patched<T extends THREE.Material>(m: T, p: Patch): T {
  m.onBeforeCompile = (s) => {
    Object.assign(s.uniforms, U, p.uniforms);
    s.vertexShader = s.vertexShader.replace("#include <common>", `#include <common>\n${COMMON}\nvarying vec3 vW; varying float vK;\n${p.vertexHead ?? ""}`)
      .replace("#include <beginnormal_vertex>", `#include <beginnormal_vertex>\n${p.normal ?? ""}`)
      .replace("#include <begin_vertex>", `#include <begin_vertex>\nvK = 1.0;\n${p.vertex ?? ""}`)
      .replace("#include <project_vertex>", `#include <project_vertex>\n{ vec4 w = vec4(transformed, 1.0);\n#ifdef USE_INSTANCING\n w = instanceMatrix * w;\n#endif\n vW = (modelMatrix * w).xyz; }`);
    if (p.soft) s.fragmentShader = s.fragmentShader.replace("#include <normal_fragment_begin>", THREE.ShaderChunk.normal_fragment_begin.replace("gl_FrontFacing ? 1.0 : - 1.0", "1.0")); // a leaf is lit the same from both sides
    s.fragmentShader = s.fragmentShader.replace("#include <common>", `#include <common>\n${COMMON}\nvarying vec3 vW; varying float vK;\n${p.head ?? ""}`)
      .replace("#include <map_fragment>", `#include <map_fragment>\n${p.color ?? ""}`)
      .replace("#include <roughnessmap_fragment>", `#include <roughnessmap_fragment>\n${p.rough ?? ""}`)
      .replace("#include <normal_fragment_maps>", `#include <normal_fragment_maps>\n${p.bump ?? ""}`)
      .replace("#include <emissivemap_fragment>", `#include <emissivemap_fragment>\n${p.glow ?? ""}\ntotalEmissiveRadiance += vec3(0.10, 0.75, 0.95) * 2.2 * smoothstep(0.02, 0.2, vK) * (1.0 - smoothstep(0.35, 0.98, vK));`);
  };
  m.customProgramCacheKey = () => p.key + (p.soft ? "-soft" : "");
  return m;
}

const images = new THREE.ImageLoader();
/** A page that brings its own files keeps them in window.LOOK; the website loads them from the server. */
const own = () => (window as unknown as { LOOK?: Record<string, string> }).LOOK;
export const file = (path: string) => own()?.[path] ?? "/" + path;
export const image = (path: string): Promise<HTMLImageElement> => images.loadAsync(file(path));
/** The ground from above and what grows on it: two files, or freshly painted for a place that was not mapped by hand. */
const shown = new WeakMap<Site, Promise<Painted>>();
export function pictures(site: Site): Promise<Painted> {
  if (isMade(site)) return paintSite(site);
  let p = shown.get(site);
  if (!p) shown.set(site, (p = Promise.all([image(`sites/${site.name}/ground.jpg`), image(`sites/${site.name}/mask.png`)]).then(([ground, mask]) => ({ ground, mask }))));
  return p;
}
/** A tile that repeats for ever. */
export async function tile(name: string, colour = true): Promise<THREE.Texture> {
  const t = new THREE.Texture(await image(`look/${name}.webp`));
  t.wrapS = t.wrapT = THREE.RepeatWrapping; t.anisotropy = 8; t.generateMipmaps = true; t.minFilter = THREE.LinearMipmapLinearFilter;
  if (colour) t.colorSpace = THREE.SRGBColorSpace;
  t.needsUpdate = true;
  return t;
}
/** Plants keep their colour in the upper half of the picture and their outline in the lower half. */
export async function plant(name: string): Promise<THREE.DataTexture> {
  const img = await image(`look/${name}.webp`), w = img.width, h = img.height / 2, c = document.createElement("canvas");
  c.width = w; c.height = h * 2;
  const g = c.getContext("2d", { willReadFrequently: true })!;
  g.drawImage(img, 0, 0);
  const all = g.getImageData(0, 0, w, h * 2).data, d = new Uint8Array(w * h * 4);
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) { const o = ((h - 1 - y) * w + x) * 4, i = (y * w + x) * 4; d[o] = all[i]; d[o + 1] = all[i + 1]; d[o + 2] = all[i + 2]; d[o + 3] = all[(h * w) * 4 + i]; }
  const t = new THREE.DataTexture(d, w, h);
  t.colorSpace = THREE.SRGBColorSpace; t.magFilter = THREE.LinearFilter; t.minFilter = THREE.LinearMipmapLinearFilter; t.generateMipmaps = true; t.anisotropy = 4; t.needsUpdate = true;
  return t;
}
export function dice(seed: number) { let a = seed; return () => { a = (a * 16807) % 2147483647; return (a - 1) / 2147483646; }; }

/** Collects corners and faces into one geometry. */
export class Mesher {
  p: number[] = []; n: number[] = []; uv: number[] = []; c: number[] = []; e: number[] = []; i: number[] = [];
  quad(a: number[], b: number[], c: number[], d: number[], uv: number[][], rgb: number[], extra: number[] = [], normal?: number[]) { this.face([a, b, c, d], uv, rgb, extra, normal); }
  face(at: number[][], uv: number[][], rgb: number[], extra: number[] = [], normal?: number[]) {
    const o = this.p.length / 3, u = at[1].map((v, k) => v - at[0][k]), w = at[2].map((v, k) => v - at[0][k]);
    let n = normal ?? [u[1] * w[2] - u[2] * w[1], u[2] * w[0] - u[0] * w[2], u[0] * w[1] - u[1] * w[0]];
    const L = Math.hypot(...(n as [number, number, number])) || 1; n = n.map((v) => v / L);
    at.forEach((q, k) => { this.p.push(...q); this.n.push(...n); this.uv.push(...uv[k]); this.c.push(...rgb); this.e.push(...extra); });
    for (let k = 1; k < at.length - 1; k++) this.i.push(o, o + k, o + k + 1);
  }
  done(extra?: [string, number]): THREE.BufferGeometry {
    const g = new THREE.BufferGeometry(), f = (a: number[], n: number) => new THREE.Float32BufferAttribute(a, n);
    g.setAttribute("position", f(this.p, 3)); g.setAttribute("normal", f(this.n, 3)); g.setAttribute("uv", f(this.uv, 2)); g.setAttribute("color", f(this.c, 3));
    if (extra) g.setAttribute(extra[0], f(this.e, extra[1]));
    g.setIndex(this.i);
    return g;
  }
}
/** A flat strip along a line: roads, canals and the bed of the railway. */
export function ribbon(m: Mesher, line: Line, half: number, y: number, rgb: number[], every = 1): void {
  let run = 0;
  const side = line.map((_, i) => { const a = line[Math.max(0, i - 1)], b = line[Math.min(line.length - 1, i + 1)], L = Math.hypot(b[0] - a[0], b[1] - a[1]) || 1; return [-(b[1] - a[1]) / L, (b[0] - a[0]) / L]; });
  for (let i = 0; i < line.length - 1; i++) {
    const [a, b] = [line[i], line[i + 1]], [s, t] = [side[i], side[i + 1]], L = Math.hypot(b[0] - a[0], b[1] - a[1]);
    const at = (p: number[], q: number[], k: number) => [p[0] + q[0] * half * k, y, -(p[1] + q[1] * half * k)];
    m.quad(at(a, s, -1), at(b, t, -1), at(b, t, 1), at(a, s, 1), [[run * every, -half], [(run + L) * every, -half], [(run + L) * every, half], [run * every, half]], rgb, [], [0, 1, 0]);
    run += L;
  }
}
/** Walks along a line: where one is after so many meters, and which way one looks. */
export function walker(line: Line) {
  const sum = [0]; for (let i = 1; i < line.length; i++) sum.push(sum[i - 1] + Math.hypot(line[i][0] - line[i - 1][0], line[i][1] - line[i - 1][1]));
  const length = sum[sum.length - 1];
  return { length, at(s: number) { const q = Math.min(length, Math.max(0, s)); let i = 1; while (i < sum.length - 1 && sum[i] < q) i++; const k = (q - sum[i - 1]) / (sum[i] - sum[i - 1] || 1), a = line[i - 1], b = line[i]; return { x: a[0] + (b[0] - a[0]) * k, y: a[1] + (b[1] - a[1]) * k, turn: Math.atan2(b[1] - a[1], b[0] - a[0]) }; } };
}
