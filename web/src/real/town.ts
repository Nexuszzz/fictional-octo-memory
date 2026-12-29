import * as THREE from "three";
import { dice, Mesher, patched, type Site, tile } from "./kit";

const ROOFS = [[0.50, 0.205, 0.115], [0.30, 0.27, 0.25], [0.66, 0.67, 0.68], [0.13, 0.27, 0.50], [0.23, 0.15, 0.115]];
const WALLS = [[0.80, 0.75, 0.64], [0.83, 0.81, 0.76], [0.74, 0.77, 0.72], [0.66, 0.74, 0.60], [0.60, 0.71, 0.76], [0.80, 0.68, 0.54], [0.78, 0.62, 0.58], [0.70, 0.66, 0.60], [0.86, 0.84, 0.80]];

/** Every building of the map as a house: walls with doors and windows, and a tiled or sheet roof over them. */
export async function buildTown(site: Site): Promise<THREE.Group> {
  const root = new THREE.Group(), [plaster, roof, roofN, sheet, sheetN] = await Promise.all([tile("plaster"), tile("roof"), tile("roof-n", false), tile("sheet"), tile("sheet-n", false)]);
  const wall = new Mesher(), tiles = new Mesher(), sheets = new Mesher(), r = dice(21), cold = Math.abs(site.center?.[1] ?? 0) > 35;
  for (const [X, Y, w0, d0, turn, h, kind] of site.buildings) {
    const seed = r(), big = w0 * d0 > 420, w = w0 - 0.5, d = d0 - 0.5, a = (turn * Math.PI) / 180, cs = Math.cos(a), sn = Math.sin(a), hx = w / 2, hz = d / 2;
    const at = (x: number, y: number, z: number) => [X + x * cs - z * sn, y, -(Y + x * sn + z * cs)], c = [X, -Y];
    const paint = WALLS[Math.floor(seed * WALLS.length)].map((v) => v * (0.86 + r() * 0.2)), side = (x0: number, z0: number, x1: number, z1: number, L: number) => wall.face([at(x0, 0, z0), at(x1, 0, z1), at(x1, h, z1), at(x0, h, z0)], [[0, 0], [L, 0], [L, h], [0, h]], big ? paint.map((v) => v * 0.9) : paint, [L, h, seed, big ? 1 : 0, ...c]);
    side(-hx, -hz, hx, -hz, w); side(hx, -hz, hx, hz, d); side(hx, hz, -hx, hz, w); side(-hx, hz, -hx, -hz, d);
    const metal = kind === 2 || kind === 3 || big, m = metal ? sheets : tiles, o = big ? 0.3 : 0.62, W = hx + o, D = hz + o, slope = big ? 0.2 : metal ? 0.34 : 0.56, e = h - o * slope + 0.02, top = e + D * slope, hip = !metal && r() < 0.62 && w > d + 1;
    const rgb = ROOFS[kind].map((v) => v * (0.74 + r() * 0.5)), run = Math.hypot(D, D * slope), k = hip ? Math.max(0.2, W - D * 0.92) : W, x = [...c, seed];
    m.face([at(-W, e, -D), at(W, e, -D), at(k, top, 0), at(-k, top, 0)], [[-W, 0], [W, 0], [k, run], [-k, run]], rgb, x);
    m.face([at(W, e, D), at(-W, e, D), at(-k, top, 0), at(k, top, 0)], [[-W, 0], [W, 0], [k, run], [-k, run]], rgb, x);
    if (hip) { m.face([at(W, e, -D), at(W, e, D), at(k, top, 0)], [[-D, 0], [D, 0], [0, run]], rgb, x); m.face([at(-W, e, D), at(-W, e, -D), at(-k, top, 0)], [[-D, 0], [D, 0], [0, run]], rgb, x); }
    else for (const s of [-1, 1]) { const q = [at(s * hx, h - 0.05, -hz), at(s * hx, h - 0.05, hz), at(s * hx, h - 0.05 + hz * slope, 0)]; wall.face(s > 0 ? q : [q[1], q[0], q[2]], [[0, 0], [0, 0], [0, 0]], paint, [0, 0, seed, 1, ...c]); }
    if (!big && h > 5.4) m.face([at(-W * 0.8, 3.05, -hz - 1.5), at(W * 0.8, 3.05, -hz - 1.5), at(W * 0.8, 3.65, -hz), at(-W * 0.8, 3.65, -hz)], [[-W, 0], [W, 0], [W, 1.6], [-W, 1.6]], rgb, x); // an awning over the door
    if (!big && r() < 0.42) { const p = hx * 0.55 * (r() - 0.5), t = cold ? at(p, top - 0.45, 0) : at(p, h + 0.9 + D * slope * 0.55, D * 0.3); const g = (dx: number, dy: number, dz: number) => [t[0] + dx, t[1] + dy, t[2] + dz], or = cold ? [0.36, 0.2, 0.15] : r() < 0.6 ? [0.62, 0.26, 0.05] : [0.12, 0.22, 0.36]; // the water tank on so many roofs, or a chimney where it gets cold
      const N = site.window && Math.hypot(X - site.window[0], Y - site.window[1]) < 16 ? 0 : cold ? 4 : 8, tip = cold ? 1.1 : 1.32; /* none in front of the window one looks out of */ for (let i = 0; i < N; i++) { const u = (i / N) * 6.2832, v = ((i + 1) / N) * 6.2832, R = 0.55; wall.face([g(Math.cos(v) * R, 0, Math.sin(v) * R), g(Math.cos(u) * R, 0, Math.sin(u) * R), g(Math.cos(u) * R, 1.1, Math.sin(u) * R), g(Math.cos(v) * R, 1.1, Math.sin(v) * R)], [[0, 0], [0, 0], [0, 0], [0, 0]], or, [0, 0, seed, 1, ...c]); wall.face([g(Math.cos(v) * R, 1.1, Math.sin(v) * R), g(Math.cos(u) * R, 1.1, Math.sin(u) * R), g(0, tip, 0)], [[0, 0], [0, 0], [0, 0]], or, [0, 0, seed, 1, ...c]); } }
  }
  const split = (g: THREE.BufferGeometry, names: [string, number][]) => { const all = g.getAttribute("extra"), n = all.itemSize; let o = 0; for (const [name, k] of names) { const a = new Float32Array(all.count * k); for (let i = 0; i < all.count; i++) for (let j = 0; j < k; j++) a[i * k + j] = (all.array as Float32Array)[i * n + o + j]; g.setAttribute(name, new THREE.BufferAttribute(a, k)); o += k; } g.deleteAttribute("extra"); return g; };
  const rise = "vK = reveal(aAt); transformed.y *= grow(aAt); transformed.y += (1.0 - vK) * step(0.001, vK) * 0.0;";
  const walls = patched(new THREE.MeshStandardMaterial({ vertexColors: true, roughness: 0.9 }), {
    key: "wall", uniforms: { tPlaster: { value: plaster } }, vertexHead: "attribute vec4 aWall; attribute vec2 aAt; varying vec4 vWall; varying vec2 vU;", vertex: `vWall = aWall; vU = uv; ${rise}`,
    head: "uniform sampler2D tPlaster; varying vec4 vWall; varying vec2 vU; float glass = 0.0, lamp = 0.0; float h11(float n){ return fract(sin(n * 91.3458) * 47453.5453); }",
    color: /* glsl */ `{ float L = vWall.x, seed = vWall.z; diffuseColor.rgb *= texture2D(tPlaster, vec2(vU.x, vU.y) * 0.24 + seed).rgb; diffuseColor.rgb *= mix(vec3(0.62, 0.58, 0.52), vec3(1.0), smoothstep(0.0, 0.55, vU.y)); // splashes of rain and mud at the foot
      if (L > 2.4 && vWall.w < 0.5) { float n = max(1.0, floor(L / 2.9)), c = L / n, i = floor(vU.x / c), x = vU.x - i * c - c * 0.5, f = floor(vU.y / 3.1), y = vU.y - f * 3.1, id = h11(seed * 37.0 + i * 3.7 + f * 11.0 + floor(L * 10.0));
        bool door = f < 0.5 && abs(i - floor(n * 0.5)) < 0.5 && L > 4.6; vec2 a = door ? vec2(0.46, 2.08) : vec2(0.66, 2.2); float lo = door ? 0.0 : 0.95, in1 = step(abs(x), a.x) * step(lo, y) * step(y, a.y), fr = step(abs(x), a.x + 0.09) * step(lo - 0.09, y) * step(y, a.y + 0.09) - in1, aa = clamp(0.35 / (fwidth(vU.x) + 0.02), 0.0, 1.0);
        float bar = max(step(abs(abs(x) - a.x * 0.5) , 0.028), step(abs(abs(x)), 0.03)); if (door) { diffuseColor.rgb = mix(diffuseColor.rgb, id < 0.5 ? vec3(0.20, 0.10, 0.05) : vec3(0.42, 0.40, 0.36), in1 * aa); } else { glass = in1 * (1.0 - bar) * aa * step(0.12, id); diffuseColor.rgb = mix(diffuseColor.rgb, vec3(0.025, 0.032, 0.04), glass); diffuseColor.rgb = mix(diffuseColor.rgb, vec3(0.5, 0.48, 0.44), in1 * bar * aa); lamp = glass * step(0.72, id); }
        diffuseColor.rgb = mix(diffuseColor.rgb, vec3(0.62, 0.60, 0.56), fr * aa * 0.8); } }`,
    rough: "roughnessFactor = mix(roughnessFactor, 0.12, glass);", glow: "totalEmissiveRadiance += vec3(1.0, 0.62, 0.28) * lamp * 0.85;",
  });
  const cover = (map: THREE.Texture, bump: THREE.Texture, key: string, size: number, rough: number, metal: number) => patched(new THREE.MeshStandardMaterial({ vertexColors: true, roughness: rough, metalness: metal, side: THREE.DoubleSide }), {
    key, uniforms: { tMap: { value: map }, tBump: { value: bump } }, vertexHead: "attribute vec3 aRoof; varying vec2 vU; varying float vS; varying vec3 vT; varying vec3 vB;",
    vertex: `vec2 aAt = aRoof.xy; vU = uv; vS = aRoof.z; vB = normalize(vec3(0.0, 1.0, 0.0) - normal * normal.y); vT = cross(vB, normal); ${rise}`,
    head: "uniform sampler2D tMap, tBump; varying vec2 vU; varying float vS; varying vec3 vT; varying vec3 vB;",
    color: `{ vec2 u = vU / ${size.toFixed(1)} + vS; vec3 t = texture2D(tMap, u).rgb; float far = 1.0 - smoothstep(60.0, 420.0, length(vViewPosition)); diffuseColor.rgb *= mix(vec3(0.72), t * 1.18, 0.35 + 0.65 * far) * (0.78 + 0.44 * texture2D(tNoise, vW.xz * 0.05 + vS).r); }`,
    bump: `{ vec3 t = texture2D(tBump, vU / ${size.toFixed(1)} + vS).xyz * 2.0 - 1.0; float n = 1.0 - smoothstep(20.0, 180.0, length(vViewPosition)); normal = normalize(normal + (viewMatrix * vec4(vT * t.x + vB * t.y, 0.0)).xyz * n * 0.9); }`,
  });
  const add = (m: Mesher, names: [string, number][], material: THREE.Material) => { if (!m.i.length) return; const mesh = new THREE.Mesh(split(m.done(["extra", m.e.length / (m.p.length / 3)]), names), material); mesh.castShadow = mesh.receiveShadow = true; mesh.frustumCulled = false; root.add(mesh); };
  add(wall, [["aWall", 4], ["aAt", 2]], walls);
  add(tiles, [["aRoof", 3]], cover(roof, roofN, "tiles", 3.4, 0.82, 0));
  add(sheets, [["aRoof", 3]], cover(sheet, sheetN, "sheets", 2.4, 0.46, 0.35));
  return root;
}
