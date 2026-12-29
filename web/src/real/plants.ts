import * as THREE from "three";
import { dice, Mesher, patched, plant, type Site, tile, type Tier } from "./kit";
import type { Painted } from "./paint";

const THROUGH = /* glsl */ `{ vec3 toEye = normalize(vViewPosition), sun = normalize((viewMatrix * vec4(uSun, 0.0)).xyz); float back = pow(max(0.0, dot(-toEye, sun)), 3.0); totalEmissiveRadiance += diffuseColor.rgb * vec3(1.9, 1.35, 0.55) * back * 0.85 * vK; }`; // the low sun shines through leaves

/** Plants all around the viewer: a carpet of tufts that moves along with the camera and never ends. */
function carpet(map: THREE.Texture, o: { key: string; count: number; step: number; high: number; wide: number; where: string; sway: number; rows?: number; spread?: number }): THREE.Mesh {
  const side = Math.floor(Math.sqrt(o.count)), W = side * o.step, g = new THREE.InstancedBufferGeometry(), p: number[] = [], uv: number[] = [], ix: number[] = [], r = dice(o.key.length * 97);
  for (let q = 0; q < 3; q++) { const a = (q / 3) * Math.PI, c = Math.cos(a) * 0.5, s = Math.sin(a) * 0.5, b = p.length / 3; for (let j = 0; j < 3; j++) for (const k of [-1, 1]) { p.push(c * k, j / 2, s * k); uv.push(k * 0.5 + 0.5, j / 2); } for (let j = 0; j < 2; j++) ix.push(b + j * 2, b + j * 2 + 1, b + j * 2 + 3, b + j * 2, b + j * 2 + 3, b + j * 2 + 2); }
  g.setAttribute("position", new THREE.Float32BufferAttribute(p, 3)); g.setAttribute("uv", new THREE.Float32BufferAttribute(uv, 2)); g.setAttribute("normal", new THREE.Float32BufferAttribute(p.map((_, i) => (i % 3 === 1 ? 1 : 0)), 3)); g.setIndex(ix);
  const spots = new Float32Array(side * side * 4);
  for (let i = 0; i < side * side; i++) { const x = i % side, z = Math.floor(i / side), loose = o.rows ? 0.25 : 1; spots.set([(x + 0.5 + (r() - 0.5) * loose) * o.step, (z + 0.5 + (r() - 0.5) * 0.9) * o.step, r(), r()], i * 4); }
  g.setAttribute("aSpot", new THREE.InstancedBufferAttribute(spots, 4)); g.instanceCount = side * side;
  const turn = o.rows ?? 0, m = patched(new THREE.MeshStandardMaterial({ map, alphaTest: 0.42, side: THREE.DoubleSide, roughness: 0.78 }), {
    key: "carpet-" + o.key, soft: true, vertexHead: "attribute vec4 aSpot; varying float vH; varying float vDry; varying float vC;",
    vertex: /* glsl */ `
      const float W = ${W.toFixed(2)}; const mat2 T = mat2(${Math.cos(turn).toFixed(5)}, ${Math.sin(turn).toFixed(5)}, ${(-Math.sin(turn)).toFixed(5)}, ${Math.cos(turn).toFixed(5)});
      vec2 c = uEye * T, p = T * (mod(aSpot.xy - c + W * 0.5, W) - W * 0.5 + c); vec4 m = texture2D(tMask, place(p)); float dist = distance(p, uEye) / (W * 0.5), room = ${o.where};
      vC = burnt(p); vK = reveal(p); vDry = texture2D(tNoise, p * 0.013).g;
      float size = step(aSpot.z, room) * (0.72 + 0.5 * aSpot.w) * (0.8 + 0.4 * texture2D(tNoise, p * 0.03).r) * smoothstep(1.0, 0.6, dist + (aSpot.w - 0.5) * 0.3) * grow(p) * (1.0 - vC * 0.92);
      float a = aSpot.w * 6.283; vH = position.y; vec3 q = vec3(position.x * cos(a) - position.z * sin(a), position.y, position.x * sin(a) + position.z * cos(a));
      q *= vec3(${o.wide.toFixed(2)}, ${o.high.toFixed(2)} * ${o.spread ? `mix(1.0, ${o.spread.toFixed(2)}, 1.0 - m.r)` : "1.0"}, ${o.wide.toFixed(2)}) * size;
      float g = gust(p); q.xz += uWind * (vH * vH) * size * ${o.sway.toFixed(3)} * (g * 2.2 - 0.5 + 0.22 * sin(uTime * 2.6 + aSpot.w * 40.0 + p.x * 0.4));
      size *= smoothstep(1.6, 4.5, distance(vec3(p.x, 1.6, p.y), cameraPosition)); // nothing right in front of the lens
      transformed = size > 0.02 ? vec3(p.x, 0.0, p.y) + q : vec3(p.x, -5.0, p.y);`,
    head: "varying float vH; varying float vDry; varying float vC;",
    color: "diffuseColor.rgb *= (0.34 + 0.72 * smoothstep(0.0, 0.75, vH)) * mix(vec3(0.84, 0.86, 0.80), vec3(1.16, 0.96, 0.74), vDry); diffuseColor.rgb = mix(diffuseColor.rgb, vec3(0.03, 0.025, 0.02), vC);", glow: THROUGH,
  });
  const mesh = new THREE.Mesh(g, m);
  mesh.frustumCulled = false; mesh.receiveShadow = true;
  return mesh;
}

/** The roof of leaves over a cane field, for everything that is too far away for single stalks. */
function canopy(site: Site, mask: ImageData, map: THREE.Texture, bump: THREE.Texture, high: number, turn: number, cell: number): THREE.Mesh {
  const n = Math.floor((site.half * 2) / cell), tall = (i: number, j: number) => { const u = Math.min(mask.width - 1, Math.max(0, Math.round((i / n) * mask.width))), v = Math.min(mask.height - 1, Math.max(0, Math.round((1 - j / n) * mask.height))); return mask.data[(v * mask.width + u) * 4] / 255; };
  const p: number[] = [], ix: number[] = [], id = new Map<number, number>(), r = dice(9);
  const at = (i: number, j: number) => { const k = j * (n + 1) + i; let o = id.get(k); if (o === undefined) { o = p.length / 3; id.set(k, o); const t = tall(i, j); p.push(site.x0 + i * cell + (r() - 0.5) * 0.9, t < 0.3 ? 0 : t * high * (0.93 + r() * 0.14), -(site.y0 + j * cell + (r() - 0.5) * 0.9)); } return o; };
  for (let j = 0; j < n; j++) for (let i = 0; i < n; i++) if (tall(i, j) + tall(i + 1, j) + tall(i, j + 1) + tall(i + 1, j + 1) > 0.5) { const a = at(i, j), b = at(i + 1, j), c = at(i + 1, j + 1), d = at(i, j + 1); ix.push(a, b, c, a, c, d); }
  const g = new THREE.BufferGeometry(); g.setAttribute("position", new THREE.Float32BufferAttribute(p, 3)); g.setIndex(ix); g.computeVertexNormals();
  const m = new THREE.Mesh(g, patched(new THREE.MeshStandardMaterial({ roughness: 0.86, side: THREE.DoubleSide }), {
    key: "canopy", soft: true, uniforms: { tMap: { value: map }, tBump: { value: bump } }, vertexHead: "varying float vH; varying float vC;",
    vertex: "vK = reveal(position.xz); vH = position.y; vC = burnt(position.xz); transformed.y *= 0.88 * mix(0.78, 1.0, smoothstep(14.0, 52.0, distance(position.xz, uEye))) * grow(position.xz) * (1.0 - vC * 0.97);",
    head: "uniform sampler2D tMap, tBump; varying float vH; varying float vC;",
    color: /* glsl */ `if (vK <= 0.0) discard; { const mat2 T = mat2(${Math.cos(turn).toFixed(5)}, ${-Math.sin(turn).toFixed(5)}, ${Math.sin(turn).toFixed(5)}, ${Math.cos(turn).toFixed(5)}); vec2 p = T * vW.xz; vec3 a = texture2D(tMap, p / 15.0).rgb, b = texture2D(tMap, p / 41.0 + 0.3).rgb; float far = smoothstep(90.0, 480.0, length(vViewPosition)), wide = texture2D(tNoise, vW.xz * 0.006).g, g = gust(vW.xz);
      vec3 c = mix(a * 2.3, mix(b * 2.2, vec3(0.27, 0.27, 0.085), 0.5), far); c *= mix(vec3(0.95, 1.0, 0.8), vec3(1.42, 1.14, 0.74), wide) * (0.78 + 0.6 * g); float stripe = 0.86 + 0.14 * sin(p.x * 6.2832 / 5.4) * (1.0 - far * 0.5); diffuseColor.rgb = mix(c * stripe * (0.45 + 0.55 * smoothstep(0.2, 2.0, vH)), vec3(0.025, 0.02, 0.018), vC); }`,
    bump: "{ vec3 t = texture2D(tBump, vW.xz / 15.0).xyz * 2.0 - 1.0; normal = normalize(normal + (viewMatrix * vec4(t.x, 0.0, -t.y, 0.0)).xyz * 0.8 * (1.0 - smoothstep(60.0, 500.0, length(vViewPosition)))); }", glow: THROUGH.replace("0.85", "0.4"),
  }));
  m.castShadow = m.receiveShadow = true; m.frustumCulled = false;
  return m;
}

/** Four kinds of trees, each a stem and a crown of drawn leaves. */
function kinds(): { wood: THREE.BufferGeometry; crown: THREE.BufferGeometry; leaf: string }[] {
  const r = dice(33), stem = (m: Mesher, path: number[][], rgb: number[], n = 7) => { for (let i = 0; i < path.length - 1; i++) for (let k = 0; k < n; k++) { const a = (k / n) * 6.2832, b = ((k + 1) / n) * 6.2832, [x, y, z, R] = path[i], [X, Y, Z, S] = path[i + 1], c = Math.cos, s = Math.sin; m.face([[x + c(b) * R, y, z + s(b) * R], [x + c(a) * R, y, z + s(a) * R], [X + c(a) * S, Y, Z + s(a) * S], [X + c(b) * S, Y, Z + s(b) * S]], [[k / n * 2, y / 2], [(k + 1) / n * 2, y / 2], [(k + 1) / n * 2, Y / 2], [k / n * 2, Y / 2]], rgb, [], [c(a), 0.1, s(a)]); } };
  const tuft = (m: Mesher, x: number, y: number, z: number, size: number, cy: number, dark: number) => { const a = r() * 6.28, b = (r() - 0.5) * 1.7, u = [Math.cos(a), 0, Math.sin(a)], v = [-Math.sin(a) * Math.sin(b), Math.cos(b), Math.cos(a) * Math.sin(b)], q = (i: number, j: number) => [x + (u[0] * i + v[0] * j) * size, y + (u[1] * i + v[1] * j) * size, z + (u[2] * i + v[2] * j) * size]; m.face([q(-1, -1), q(1, -1), q(1, 1), q(-1, 1)], [[0, 0], [1, 0], [1, 1], [0, 1]], [dark, dark, dark], [], [x * 1.0, (y - cy) * 1.2 + 0.7, z * 1.0]); };
  const strip = (m: Mesher, a: number, y0: number, len: number, wide: number, up: number, droop: number, x0 = 0, z0 = 0, shade = 1) => { const n = 5; let x = x0, y = y0, z = z0, t = up; const c = Math.cos(a), s = Math.sin(a); for (let i = 0; i < n; i++) { const X = x + c * Math.cos(t) * len / n, Y = y + Math.sin(t) * len / n, Z = z + s * Math.cos(t) * len / n, w = wide / 2; m.face([[x - s * w, y, z + c * w], [x + s * w, y, z - c * w], [X + s * w, Y, Z - c * w], [X - s * w, Y, Z + c * w]], [[0, i / n], [1, i / n], [1, (i + 1) / n], [0, (i + 1) / n]], [shade, shade, shade], [], [-Math.sin(t) * c * 0.6, 1, -Math.sin(t) * s * 0.6]); x = X; y = Y; z = Z; t -= droop / n; } };
  const out: { wood: THREE.BufferGeometry; crown: THREE.BufferGeometry; leaf: string }[] = [];
  { const w = new Mesher(), c = new Mesher(); stem(w, [[0, 0, 0, 0.3], [0.1, 1.6, 0, 0.23], [0, 3.2, 0.1, 0.17]], [1, 1, 1]); for (let i = 0; i < 4; i++) { const a = i * 1.6 + 0.4; stem(w, [[0, 2.6, 0.1, 0.13], [Math.cos(a) * 1.4, 4.3, Math.sin(a) * 1.4, 0.05]], [1, 1, 1], 5); }
    for (let i = 0; i < 26; i++) { const u = r() * 6.28, v = Math.acos(1 - 1.55 * r()), R = 2.1 * (0.62 + 0.38 * r()), y = 4.9 + Math.cos(v) * R * 0.86; tuft(c, Math.sin(v) * Math.cos(u) * R, y, Math.sin(v) * Math.sin(u) * R, 1.15 + r() * 0.45, 4.6, 0.5 + 0.5 * Math.min(1, Math.max(0, (y - 3) / 3.2))); } out.push({ wood: w.done(), crown: c.done(), leaf: "leaves" }); }
  { const w = new Mesher(), c = new Mesher(); for (const [x, z, k] of [[0, 0, 1], [0.9, 0.5, 0.72]]) { stem(w, [[x, 0, z, 0.17 * k], [x, 2.5 * k, z, 0.11 * k]], [0.7, 0.85, 0.45]); for (let i = 0; i < 8; i++) strip(c, i * 2.4 + x, 2.4 * k, (2.5 + r() * 0.5) * k, 0.72 * k, 1.25 - (i / 8) * 0.75, 1.5 + r() * 0.5, x, z, 0.75 + r() * 0.3); } out.push({ wood: w.done(), crown: c.done(), leaf: "banana" }); }
  { const w = new Mesher(), c = new Mesher(); stem(w, [[0, 0, 0, 0.24], [0.12, 3, 0, 0.16], [0.5, 6.6, 0, 0.14], [1, 9.4, 0, 0.12]], [0.95, 0.9, 0.8]); for (let i = 0; i < 17; i++) strip(c, i * 2.399, 9.4, 3.9 + r() * 0.8, 1.35, 1.25 - (i / 17) * 1.35, 1.35 + r() * 0.5, 1, 0, 0.7 + r() * 0.35); out.push({ wood: w.done(), crown: c.done(), leaf: "frond" }); }
  { const w = new Mesher(), c = new Mesher(); stem(w, [[0, 0, 0, 0.13], [0.08, 4, 0, 0.1], [0, 8.6, 0.1, 0.04]], [1.9, 1.85, 1.7], 6); for (let i = 0; i < 15; i++) { const y = 3.6 + (i / 15) * 5.6, R = 1.1 * (1 - (i / 15) * 0.65), a = i * 2.4; tuft(c, Math.cos(a) * R, y, Math.sin(a) * R, 0.95 + r() * 0.3, 5.6, 0.6 + (i / 15) * 0.4); } out.push({ wood: w.done(), crown: c.done(), leaf: "needles" }); }
  return out;
}

export async function buildPlants(site: Site, tier: Tier, mask: Painted["mask"]): Promise<{ root: THREE.Group; near: THREE.Object3D[] }> {
  const root = new THREE.Group(), peat = site.name !== "jambangan" /* no tall crop */, turn = peat ? 0.36 : -0.06;
  const [cane, tuft, fern, bark, leaves, needles, frond, banana, map, bump] = await Promise.all([plant("cane"), plant("tuft"), plant("fern"), tile("bark"), plant("leaves"), plant("needles"), plant("frond"), plant("banana"), tile("canopy"), tile("canopy-n", false)]);
  const near: THREE.Object3D[] = [];
  if (!peat) {
    const c = document.createElement("canvas"); c.width = mask.width; c.height = mask.height; const g = c.getContext("2d", { willReadFrequently: true })!; g.drawImage(mask, 0, 0);
    root.add(canopy(site, g.getImageData(0, 0, mask.width, mask.height), map, bump, 2.9, turn, tier.cell));
    near.push(carpet(cane, { key: "cane", count: tier.crop, step: 0.92, high: 3.35, wide: 1.75, where: "m.r * 1.02", sway: 0.16, rows: turn, spread: 0.72 }));
  } else {
    near.push(carpet(fern, { key: "fern", count: tier.crop, step: 1.05, high: 1.25, wide: 1.9, where: "m.g * (0.35 + 0.9 * texture2D(tNoise, p * 0.019).g)", sway: 0.1 }));
    near.push(carpet(needles, { key: "shrub", count: tier.far, step: 4.6, high: 2.7, wide: 2.6, where: "m.g * smoothstep(0.42, 0.7, texture2D(tNoise, p * 0.011 + 0.4).g)", sway: 0.1 }));
  }
  near.push(carpet(tuft, { key: "tuft", count: tier.low, step: 0.62, high: 0.62, wide: 0.95, where: "m.g * 0.95 * (1.0 - step(0.5, m.r))", sway: 0.16 }));
  root.add(...near);
  const maps: Record<string, THREE.Texture> = { leaves, needles, frond, banana }, r = dice(4), o = new THREE.Object3D(), tint = new THREE.Color();
  kinds().forEach((k, i) => {
    const all = site.trees.filter((t) => t[3] === i).slice(0, tier.trees); if (!all.length) return;
    const grown = "{ vec2 b = vec2(instanceMatrix[3].x, instanceMatrix[3].z); vK = reveal(b); transformed *= grow(b); ", wood = patched(new THREE.MeshStandardMaterial({ map: bark, vertexColors: true, roughness: 0.95 }), { key: "wood", vertex: grown + "}" });
    const crown = patched(new THREE.MeshStandardMaterial({ map: maps[k.leaf], vertexColors: true, alphaTest: 0.42, side: THREE.DoubleSide, roughness: 0.72 }), { key: "crown", soft: true, vertex: grown + "float g = gust(b); transformed.xz += uWind * (g * 1.4 - 0.4 + 0.18 * sin(uTime * 2.1 + b.x + position.x * 1.7)) * 0.05 * position.y; }", color: "", glow: THROUGH });
    for (const [g, m] of [[k.wood, wood], [k.crown, crown]] as const) {
      const mesh = new THREE.InstancedMesh(g, m, all.length);
      all.forEach(([x, y, s], j) => { o.position.set(x, 0, -y); o.rotation.y = r() * 6.28; o.scale.set(s, s * (0.88 + r() * 0.3), s); o.updateMatrix(); mesh.setMatrixAt(j, o.matrix); mesh.setColorAt(j, tint.setHSL(0.2 + r() * 0.08, 0.16, 0.42 + r() * 0.2).multiplyScalar(1.28)); });
      mesh.castShadow = mesh.receiveShadow = true; mesh.frustumCulled = false; root.add(mesh);
    }
  });
  return { root, near };
}
