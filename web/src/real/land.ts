import * as THREE from "three";
import { dice, type Line, Mesher, patched, pictures, ribbon, tile, U, type Site, walker } from "./kit";
import { isMade } from "./paint";

/** The ground from the satellite picture, with grain where one comes close, scorched where it burnt, and blueprint-blue until the wave has built it. */
export async function buildGround(site: Site): Promise<THREE.Object3D> {
  const [{ ground: map, mask }, soil, soilN, grass, hard, noise] = await Promise.all([pictures(site), tile("soil"), tile("soil-n", false), tile("grass"), tile("asphalt"), tile("noise", false)]);
  const ground = new THREE.Texture(map as TexImageSource), m = new THREE.Texture(mask as TexImageSource);
  ground.colorSpace = THREE.SRGBColorSpace; ground.anisotropy = 8; m.minFilter = THREE.LinearFilter; m.generateMipmaps = false;
  for (const t of [ground, m]) { t.wrapS = t.wrapT = THREE.MirroredRepeatWrapping; t.needsUpdate = true; } // beyond the picture the land goes on
  U.tMask.value = m; U.tNoise.value = noise; U.uGround.value.set(site.x0, site.y0, site.half * 2, 0);
  const material = patched(new THREE.MeshStandardMaterial({ roughness: 0.96, color: 0xffffff }), {
    key: "ground", uniforms: { tGround: { value: ground }, tSoil: { value: soil }, tSoilN: { value: soilN }, tGrass: { value: grass }, tHard: { value: hard } },
    head: "uniform sampler2D tGround, tSoil, tSoilN, tGrass, tHard; float ash = 0.0; vec3 plan = vec3(0.0);",
    color: /* glsl */ `
      vec2 p = vW.xz, q = place(p); vec4 m = texture2D(tMask, q); float d = length(vViewPosition), near = 1.0 - smoothstep(30.0, 260.0, d);
      vec3 base = texture2D(tGround, q).rgb;
      vec3 grain = mix(texture2D(tSoil, p * 0.21).rgb * 1.32, texture2D(tGrass, p * 0.31).rgb * 1.3, smoothstep(0.25, 0.7, m.g)); grain = mix(grain, texture2D(tHard, p * 0.23).rgb * 1.18, m.b);
      float wide = texture2D(tNoise, p * 0.0071).g * 0.6 + texture2D(tNoise, p * 0.031).r * 0.4, wild = m.g * (1.0 - m.b);
      { vec3 t = texture2D(tGrass, p * 0.047).rgb, c = texture2D(tNoise, p * 0.083).rgb; base *= mix(1.0, (0.35 + 1.25 * smoothstep(0.25, 0.75, c.b)) * dot(t, vec3(0.45)) * 1.15, wild * 0.75 * smoothstep(20.0, 120.0, d)); }
      base *= mix(vec3(1.0), grain, 0.3 + 0.7 * near) * (0.84 + 0.32 * wide);
      ash = burnt(p); base = mix(base, vec3(0.022, 0.019, 0.017) * (0.6 + 1.3 * grain), ash * 0.94);
      float k = reveal(p), far = distance(p, uFrom); vec2 g50 = abs(fract(p / 50.0) - 0.5) * 50.0, g10 = abs(fract(p / 10.0) - 0.5) * 10.0; float px = max(0.12, fwidth(p.x) + fwidth(p.y));
      float line50 = 1.0 - smoothstep(0.0, px * 1.4, 25.0 - max(g50.x, g50.y)), line10 = 1.0 - smoothstep(0.0, px, 5.0 - max(g10.x, g10.y));
      float luma = dot(base, vec3(0.3, 0.59, 0.11));
      plan = (vec3(0.02, 0.10, 0.16) * (0.5 + 5.0 * luma) + vec3(0.05, 0.42, 0.55) * (line50 * 0.55 + line10 * 0.14 * (1.0 - smoothstep(200.0, 700.0, d)))) * (1.0 - smoothstep(700.0, 1500.0, far)) * (1.0 - k);
      plan += vec3(0.12, 0.85, 1.0) * 2.4 * exp(-pow((uReveal - far) / 9.0, 2.0)) * step(far, 1500.0);
      diffuseColor.rgb = base * mix(0.06, 1.0, k);`,
    bump: /* glsl */ `{ float nn = 1.0 - smoothstep(12.0, 120.0, length(vViewPosition)); vec3 t = texture2D(tSoilN, vW.xz * 0.21).xyz * 2.0 - 1.0; normal = normalize(normal + (viewMatrix * vec4(t.x, 0.0, -t.y, 0.0)).xyz * 0.75 * nn); }`,
    glow: /* glsl */ `totalEmissiveRadiance += plan; { float n = texture2D(tNoise, vW.xz * 0.09 + uTime * 0.004).r, e = smoothstep(0.62, 0.86, n) * ash * uBurn.w; totalEmissiveRadiance += vec3(2.6, 0.55, 0.07) * e * (0.6 + 0.4 * sin(uTime * 3.0 + n * 40.0)); }`,
  });
  const mesh = new THREE.Mesh(new THREE.PlaneGeometry(9000, 9000, 60, 60).rotateX(-Math.PI / 2), material);
  mesh.receiveShadow = true;
  return mesh;
}

/** Roads with sharp edges, water that mirrors the sky, and the railway. */
export async function buildLines(site: Site): Promise<{ root: THREE.Group; tick: (time: number, dt: number) => void }> {
  const root = new THREE.Group(), [hard, ripple, soil, noise] = await Promise.all([tile("asphalt"), tile("ripple", false), tile("soil"), tile("noise", false)]);
  const roads = new Mesher(), dirt = site.name === "kalampangan", unpaved = isMade(site) ? 3 : dirt ? 5 : 0; // meters
  for (const [w, l] of site.roads) ribbon(roads, l, w / 2, 0.035 + w * 0.002, w < unpaved ? [0.46, 0.35, 0.25] : [0.235, 0.23, 0.225]);
  for (const l of site.tracks) ribbon(roads, l, 1.5, 0.03, [0.5, 0.4, 0.28]);
  const road = new THREE.Mesh(roads.done(), patched(new THREE.MeshStandardMaterial({ vertexColors: true, roughness: 0.93, polygonOffset: true, polygonOffsetFactor: -2, polygonOffsetUnits: -2, transparent: true }), {
    key: "road", uniforms: { tHard: { value: hard } }, head: "uniform sampler2D tHard; varying vec2 vU;", vertexHead: "varying vec2 vU;", vertex: "vU = uv; vK = reveal(position.xz);",
    color: "diffuseColor.rgb *= texture2D(tHard, vW.xz * 0.3).rgb * 1.2 * (0.8 + 0.4 * texture2D(tNoise, vW.xz * 0.02).g); diffuseColor.a *= smoothstep(0.0, 0.25, vK) * smoothstep(0.0, 0.5, 2.0 - abs(vU.y) * 0.0);",
  }));
  road.receiveShadow = true; road.renderOrder = 1; root.add(road);

  const wet = new Mesher();
  for (const [w, l] of site.canals) ribbon(wet, l, w / 2, 0.05, [1, 1, 1]);
  const corners = (l: Line) => l.map(([x, y]) => new THREE.Vector2(x, y));
  const rivers = [...site.rivers.map((r) => [r]), ...(site.lakes ?? [])].map(([edge, ...islands]) => { const s = new THREE.Shape(corners(edge)); s.holes.push(...islands.map((l) => new THREE.Path(corners(l)))); return new THREE.ShapeGeometry(s).rotateX(-Math.PI / 2).translate(0, 0.05, 0); });
  const water = patched(new THREE.MeshStandardMaterial({ color: dirt ? 0x140d08 : 0x3a3a24, roughness: 0.07, metalness: 0, envMapIntensity: 1.5, transparent: true, polygonOffset: true, polygonOffsetFactor: -3, polygonOffsetUnits: -3 }), {
    key: "water", uniforms: { tRipple: { value: ripple } }, head: "uniform sampler2D tRipple;", vertex: "vK = reveal(position.xz);", color: "diffuseColor.a = smoothstep(0.0, 0.3, vK);",
    bump: "{ vec2 p = vW.xz * 0.11; vec3 a = texture2D(tRipple, p + uTime * vec2(0.012, 0.004)).xyz * 2.0 - 1.0, b = texture2D(tRipple, p * 2.7 - uTime * vec2(0.006, 0.017)).xyz * 2.0 - 1.0; vec2 t = (a.xy + b.xy * 0.6) * 0.16 / (1.0 + length(vViewPosition) * 0.006); normal = normalize((viewMatrix * vec4(t.x, 1.0, -t.y, 0.0)).xyz); }",
  });
  for (const g of [wet.done(), ...rivers]) { const m = new THREE.Mesh(g, water); m.renderOrder = 1; root.add(m); }

  let train: THREE.Group | null = null, run = 0;
  const way = site.rail && walker(site.rail);
  if (site.rail && way) {
    const bed = new Mesher(), steel = new Mesher(), r = dice(5);
    ribbon(bed, site.rail, 2.1, 0.55, [0.36, 0.34, 0.32]);
    for (const s of [-1, 1]) { // the sloping sides of the ballast
      const a = site.rail.map((p, i) => { const b = site.rail![Math.max(0, i - 1)], c = site.rail![Math.min(site.rail!.length - 1, i + 1)], L = Math.hypot(c[0] - b[0], c[1] - b[1]); return [p[0], p[1], -(c[1] - b[1]) / L * s, (c[0] - b[0]) / L * s]; });
      for (let i = 0; i < a.length - 1; i++) { const f = (q: number[], k: number, y: number) => [q[0] + q[2] * k, y, -(q[1] + q[3] * k)], u = [f(a[i], 3.5, 0), f(a[i + 1], 3.5, 0), f(a[i + 1], 2.1, 0.55), f(a[i], 2.1, 0.55)]; bed.face(s < 0 ? u : u.reverse(), [[0, 0], [1, 0], [1, 1], [0, 1]], [0.33, 0.31, 0.29]); }
      ribbon(steel, a.map((q) => [q[0] + q[2] * 0.53, q[1] + q[3] * 0.53] as [number, number]), 0.045, 0.86, [0.62, 0.56, 0.5]);
      for (const k of [0.485, 0.575]) for (let i = 0; i < a.length - 1; i++) { const f = (q: number[], y: number) => [q[0] + q[2] * k, y, -(q[1] + q[3] * k)]; steel.face([f(a[i], 0.7), f(a[i + 1], 0.7), f(a[i + 1], 0.86), f(a[i], 0.86)], [[0, 0], [1, 0], [1, 1], [0, 1]], [0.3, 0.2, 0.14]); }
    }
    const stones = new THREE.Mesh(bed.done(), patched(new THREE.MeshStandardMaterial({ vertexColors: true, roughness: 1, side: THREE.DoubleSide }), { key: "bed", uniforms: { tSoil: { value: soil } }, head: "uniform sampler2D tSoil;", vertex: "vK = reveal(position.xz); transformed.y *= grow(position.xz);", color: "{ float n = texture2D(tNoise, vW.xz * 0.9).b; diffuseColor.rgb *= 0.55 + n * 0.95; }" }));
    const rails = new THREE.Mesh(steel.done(), new THREE.MeshStandardMaterial({ vertexColors: true, metalness: 0.85, roughness: 0.32, side: THREE.DoubleSide }));
    const n = Math.floor(way.length / 0.62), sleepers = new THREE.InstancedMesh(new THREE.BoxGeometry(0.24, 0.16, 2), new THREE.MeshStandardMaterial({ color: 0x8d887e, roughness: 0.95 }), n), o = new THREE.Object3D();
    for (let i = 0; i < n; i++) { const a = way.at(i * 0.62); o.position.set(a.x, 0.62, -a.y); o.rotation.set(0, a.turn + (r() - 0.5) * 0.03, 0); o.updateMatrix(); sleepers.setMatrixAt(i, o.matrix); }
    for (const m of [stones, rails, sleepers]) { m.receiveShadow = true; root.add(m); }
    rails.userData.late = sleepers.userData.late = true; // they appear once the wave has passed
    train = buildTrain(); root.add(train);
  }
  void noise;
  return {
    root,
    tick(_time, dt) {
      const built = U.uReveal.value > 800;
      root.children.forEach((c) => { if (c.userData.late) c.visible = built; });
      if (!train || !way) return;
      run = (run + dt * 21) % (way.length + 900);
      train.visible = built;
      train.children.forEach((car, i) => { const s = run - 100 - i * 20.6, a = way.at(s); car.visible = s > -5 && s < way.length + 5; car.position.set(a.x, 0.86, -a.y); car.rotation.y = a.turn; });
    },
  };
}

function buildTrain(): THREE.Group { // a diesel railcar set, as they run between Sidoarjo and Mojokerto
  const root = new THREE.Group(), shape = new THREE.Shape(), w = 1.42, h = 2.75;
  shape.moveTo(-w, 0); shape.lineTo(w, 0); shape.lineTo(w, h - 0.7); shape.quadraticCurveTo(w, h, w - 0.75, h); shape.lineTo(-w + 0.75, h); shape.quadraticCurveTo(-w, h, -w, h - 0.7);
  const body = new THREE.ExtrudeGeometry(shape, { depth: 19.8, bevelEnabled: true, bevelSize: 0.12, bevelThickness: 0.16, bevelSegments: 2 }).translate(0, 0.95, -9.9).rotateY(Math.PI / 2);
  const paint = patched(new THREE.MeshStandardMaterial({ color: 0xffffff, roughness: 0.32, metalness: 0.25 }), {
    key: "train", vertexHead: "varying vec3 vP;", vertex: "vP = position;", head: "varying vec3 vP; float glass = 0.0;",
    color: /* glsl */ `{ float side = step(1.3, abs(vP.z)), x = vP.x + 9.9; vec3 c = vec3(0.80, 0.81, 0.82); c = mix(c, vec3(0.05, 0.16, 0.36), step(vP.y, 1.62)); c = mix(c, vec3(0.86, 0.34, 0.06), smoothstep(0.02, 0.0, abs(vP.y - 1.72) - 0.08)); c = mix(c, vec3(0.42), step(3.35, vP.y));
      float door = side * step(abs(fract(x / 6.6) - 0.5), 0.1), win = side * step(2.05, vP.y) * step(vP.y, 2.95) * step(0.12, fract(x / 1.65)) * step(fract(x / 1.65), 0.88); float front = step(9.85, abs(vP.x)) * step(2.05, vP.y) * step(vP.y, 3.05) * step(abs(vP.z), 1.1);
      c = mix(c, vec3(0.55, 0.57, 0.6), door); glass = max(win, front); diffuseColor.rgb = mix(c, vec3(0.03, 0.04, 0.05), glass); }`,
    rough: "roughnessFactor = mix(roughnessFactor, 0.08, glass);", glow: "totalEmissiveRadiance += vec3(1.0, 0.78, 0.45) * 0.5 * glass * step(abs(vP.x), 9.8);",
  });
  const dark = new THREE.MeshStandardMaterial({ color: 0x1c1b1a, roughness: 0.8, metalness: 0.4 }), wheel = new THREE.CylinderGeometry(0.42, 0.42, 1.15, 14).rotateX(Math.PI / 2);
  for (let i = 0; i < 5; i++) {
    const car = new THREE.Group(), under = new THREE.Mesh(new THREE.BoxGeometry(17, 0.55, 2.1).translate(0, 0.68, 0), dark), b = new THREE.Mesh(body, paint);
    car.add(b, under);
    for (const x of [-7.6, -5.4, 5.4, 7.6]) { const q = new THREE.Mesh(wheel, dark); q.position.set(x, 0.42, 0); car.add(q); }
    if (i === 0) for (const z of [-0.85, 0.85]) { const l = new THREE.Mesh(new THREE.SphereGeometry(0.16, 10, 8), new THREE.MeshBasicMaterial({ color: new THREE.Color(9, 8, 6) })); l.position.set(10.05, 1.6, z); car.add(l); }
    car.traverse((c) => { c.castShadow = true; c.receiveShadow = true; });
    root.add(car);
  }
  return root;
}
