import * as THREE from "three";
import type { Peat } from "../live";
import { dice, Mesher, patched, walker } from "./kit";

const tube = (m: Mesher, a: number[], b: number[], ra: number, rb: number, rgb: number[], n = 10, cap = true) => { // a limb: round, a little thinner at one end
  const d = new THREE.Vector3(b[0] - a[0], b[1] - a[1], b[2] - a[2]), u = d.clone().normalize(), s = new THREE.Vector3(Math.abs(u.y) > 0.9 ? 1 : 0, Math.abs(u.y) > 0.9 ? 0 : 1, 0).cross(u).normalize(), t = u.clone().cross(s), at = (p: number[], r: number, k: number, lift = 0) => { const q = (k / n) * 6.2832, c = Math.cos(q) * r, e = Math.sin(q) * r; return [p[0] + s.x * c + t.x * e + u.x * lift, p[1] + s.y * c + t.y * e + u.y * lift, p[2] + s.z * c + t.z * e + u.z * lift]; };
  const ring = (p: number[], r: number, q: number[], w: number, l0: number, l1: number) => { for (let k = 0; k < n; k++) m.face([at(p, r, k, l0), at(p, r, k + 1, l0), at(q, w, k + 1, l1), at(q, w, k, l1)], [[0, 0], [1, 0], [1, 1], [0, 1]], rgb, [], [Math.cos((k + 0.5) / n * 6.2832) * s.x + Math.sin((k + 0.5) / n * 6.2832) * t.x, Math.cos((k + 0.5) / n * 6.2832) * s.y + Math.sin((k + 0.5) / n * 6.2832) * t.y, Math.cos((k + 0.5) / n * 6.2832) * s.z + Math.sin((k + 0.5) / n * 6.2832) * t.z]); };
  ring(a, ra, b, rb, 0, 0); if (cap) { ring(b, rb, b, rb * 0.7, 0, rb * 0.7); ring(b, rb * 0.7, b, 0.001, rb * 0.7, rb); ring(a, ra * 0.7, a, ra, -ra * 0.7, 0); ring(a, 0.001, a, ra * 0.7, -ra, -ra * 0.7); }
};
/** A firefighter of ordinary build, 1.72 m tall, in a turnout coat. `step` is the phase of the stride. */
function figure(step: number, coat: number[]): THREE.BufferGeometry {
  const m = new Mesher(), dark = [0.035, 0.035, 0.05], band = [1.5, 1.45, 0.7], skin = [0.36, 0.2, 0.125], s = Math.sin(step) * 0.26;
  for (const k of [-1, 1]) { const f = s * k, hip = [k * 0.095, 0.9, 0], knee = [k * 0.105, 0.5, f * 0.55 + 0.03], foot = [k * 0.11, 0.1, f - (f < 0 ? 0.08 : 0)]; tube(m, hip, knee, 0.092, 0.07, coat.map((v) => v * 0.8)); tube(m, knee, foot, 0.074, 0.058, coat.map((v) => v * 0.8)); tube(m, [foot[0], 0.28, foot[2] + 0.004], [foot[0], 0.24, foot[2] + 0.002], 0.079, 0.079, band, 10, false); tube(m, [foot[0], 0.06, foot[2] - 0.05], [foot[0], 0.055, foot[2] + 0.17], 0.06, 0.05, dark);
    const sh = [k * 0.2, 1.4, 0], el = [k * 0.27, 1.13, -f * 0.5 + 0.02], ha = [k * 0.24, 0.89, -f * 0.8 + 0.12]; tube(m, sh, el, 0.066, 0.054, coat); tube(m, el, ha, 0.055, 0.045, coat); tube(m, [el[0], el[1] + 0.02, el[2]], [el[0], el[1] - 0.02, el[2] + 0.006], 0.062, 0.062, band, 10, false); tube(m, ha, [ha[0], ha[1] - 0.07, ha[2] + 0.03], 0.046, 0.035, dark); }
  tube(m, [0, 0.86, 0], [0, 1.18, 0.01], 0.175, 0.17, coat, 14); tube(m, [0, 1.16, 0.01], [0, 1.4, 0], 0.172, 0.15, coat, 14); for (const y of [0.9, 1.2]) tube(m, [0, y - 0.025, 0.004], [0, y + 0.025, 0.004], 0.184, 0.182, band, 14, false);
  tube(m, [0, 1.42, 0], [0, 1.52, 0.01], 0.058, 0.055, skin); tube(m, [0, 1.56, 0.012], [0, 1.64, 0.012], 0.088, 0.092, skin, 14); tube(m, [0, 1.63, 0], [0, 1.675, 0], 0.122, 0.112, [0.62, 0.05, 0.035], 16); tube(m, [0, 1.622, 0.012], [0, 1.634, 0.012], 0.168, 0.165, [0.42, 0.03, 0.025], 18, false);
  tube(m, [0, 1.0, -0.2], [0, 1.38, -0.19], 0.085, 0.085, [0.5, 0.42, 0.03], 12); // the bottle on the back
  return m.done();
}

/** The volunteers: they come along the road as their minutes run down, and then stand at the fire post, looking at the fire. */
export function buildCrew(count: number, arrive: [number, number][], fire: THREE.Vector3): { root: THREE.Group; update: (peat: Peat | null, dt: number, time: number, still: boolean) => void } {
  const root = new THREE.Group(), road = walker(arrive), r = dice(8), cloth = patched(new THREE.MeshStandardMaterial({ vertexColors: true, roughness: 0.82, side: THREE.DoubleSide }), { key: "crew", glow: "totalEmissiveRadiance += diffuseColor.rgb * step(1.2, diffuseColor.r + diffuseColor.g - diffuseColor.b * 0.5) * 0.12;", color: "diffuseColor.rgb *= 0.75 + 0.5 * texture2D(tNoise, vW.xy * 1.7 + vW.zz).b;" });
  const end = road.at(road.length), away = Math.atan2(end.y + fire.z, end.x - fire.x);
  const people = Array.from({ length: count }, (_, i) => {
    const coat = i % 3 === 1 ? [0.55, 0.40, 0.06] : [0.52, 0.19, 0.035], poses = [figure(0.25, coat), ...Array.from({ length: 8 }, (_x, k) => figure((k / 8) * 6.2832, coat))].map((g) => { const m = new THREE.Mesh(g, cloth); m.castShadow = m.receiveShadow = true; m.visible = false; return m; }), body = new THREE.Group();
    body.add(...poses); root.add(body);
    const side = (i - (count - 1) / 2) * 1.5, back = 1.6 + (i % 2) * 1.3;
    return { body, poses, at: 0, stand: [end.x + Math.cos(away) * back - Math.sin(away) * side, end.y + Math.sin(away) * back + Math.cos(away) * side], tall: 0.95 + r() * 0.1, turn: (r() - 0.5) * 0.7 };
  });
  return {
    root,
    update(peat, dt, time, still) {
      people.forEach((p, i) => {
        const h = peat?.crew[i], on = h?.status === "coming", goal = on && h.said !== null ? 1 - Math.min(1, (h.minutes ?? 0) / Math.max(1, h.said)) : 0;
        p.at = on ? p.at + (goal - p.at) * (still ? 1 : Math.min(1, dt * 0.9)) : 0; p.body.visible = on; if (!on) return;
        const there = p.at > 0.985, a = road.at(road.length * Math.min(1, p.at)), x = there ? p.stand[0] : a.x + (i % 2 ? 0.7 : -0.7), y = there ? p.stand[1] : a.y;
        p.body.position.set(x, 0, -y); p.body.scale.setScalar(p.tall); p.body.rotation.y = there ? Math.atan2(fire.x - x, fire.z + y) + p.turn : a.turn + Math.PI / 2;
        const pose = there || still ? 0 : 1 + (Math.floor(time * 11 + i * 3) % 8); p.poses.forEach((m, k) => { m.visible = k === pose; });
        if (there && !still) p.body.rotation.y += Math.sin(time * 0.5 + i * 2) * 0.12;
      });
    },
  };
}

/** A small fire engine with its lights going. */
export function buildTruck(): { root: THREE.Group; tick: (time: number) => void } {
  const root = new THREE.Group(), m = new Mesher(), red = [0.52, 0.03, 0.022], white = [0.8, 0.8, 0.78], dark = [0.03, 0.03, 0.035], steel = [0.42, 0.43, 0.45];
  const box = (x0: number, y0: number, z0: number, x1: number, y1: number, z1: number, c: number[], slant = 0) => { const p = (x: number, y: number, z: number) => [x - (x > 0 && y > y0 && slant ? slant : 0), y, z], u = [[0, 0], [1, 0], [1, 1], [0, 1]]; m.face([p(x0, y0, z1), p(x1, y0, z1), p(x1, y1, z1), p(x0, y1, z1)], u, c); m.face([p(x1, y0, z0), p(x0, y0, z0), p(x0, y1, z0), p(x1, y1, z0)], u, c); m.face([p(x1, y0, z1), p(x1, y0, z0), p(x1, y1, z0), p(x1, y1, z1)], u, c); m.face([p(x0, y0, z0), p(x0, y0, z1), p(x0, y1, z1), p(x0, y1, z0)], u, c); m.face([p(x0, y1, z1), p(x1, y1, z1), p(x1, y1, z0), p(x0, y1, z0)], u, c); };
  box(-3.2, 0.55, -1.05, 3, 0.8, 1.05, dark); box(1.35, 0.7, -1.05, 3.05, 1.55, 1.05, red); box(1.35, 1.55, -1.0, 2.98, 2.35, 1.0, dark, 0.42); box(1.4, 2.35, -1.0, 2.5, 2.42, 1.0, red); box(-3.2, 0.8, -1.08, 1.2, 2.15, 1.08, red); box(-3.21, 1.12, -1.095, 3.06, 1.27, 1.095, white); for (let i = 0; i < 4; i++) box(-3 + i * 1.05, 1.36, -1.1, -2.1 + i * 1.05, 2.02, 1.1, steel); for (const z of [-0.35, 0.35]) box(-3.3, 2.28, z - 0.03, 1.6, 2.34, z + 0.03, steel); for (let i = 0; i < 12; i++) box(-3.2 + i * 0.4, 2.28, -0.35, -3.16 + i * 0.4, 2.32, 0.35, steel); box(3.02, 0.62, -1.0, 3.14, 0.92, 1.0, white);
  const body = new THREE.Mesh(m.done(), new THREE.MeshStandardMaterial({ vertexColors: true, roughness: 0.32, metalness: 0.25, side: THREE.DoubleSide })), tyre = new THREE.CylinderGeometry(0.46, 0.46, 0.34, 20).rotateX(Math.PI / 2), rubber = new THREE.MeshStandardMaterial({ color: 0x121212, roughness: 0.95 });
  root.add(body); for (const x of [-2, 2.1]) for (const z of [-0.95, 0.95]) { const w = new THREE.Mesh(tyre, rubber); w.position.set(x, 0.46, z); root.add(w); }
  const lamps = [-0.55, 0.55].map((z, i) => { const l = new THREE.Mesh(new THREE.BoxGeometry(0.22, 0.16, 0.7), new THREE.MeshBasicMaterial({ color: i ? 0x2244ff : 0xff2211 })); l.position.set(1.8, 2.52, z); root.add(l); return l; });
  const flash = new THREE.PointLight(0xff3020, 0, 26, 1.8); flash.position.set(1.8, 3.2, 0); root.add(flash);
  root.traverse((c) => { if (c instanceof THREE.Mesh) c.castShadow = c.receiveShadow = true; });
  return { root, tick(time) { const a = Math.sin(time * 9) > 0; lamps.forEach((l, i) => ((l.material as THREE.MeshBasicMaterial).color.setRGB(...(i ? [0.3, 0.7, 12] : [14, 0.6, 0.3]) as [number, number, number]).multiplyScalar((i === 1) === a ? 1 : 0.04))); flash.color.setHex(a ? 0x3355ff : 0xff3020); flash.intensity = 55; } };
}

/** An inspection drone: four arms, blurred rotors, a camera underneath and position lights. */
export function buildDrone(): { root: THREE.Group; spin: (turn: number, power: number, time: number) => void } {
  const root = new THREE.Group(), shell = new THREE.MeshStandardMaterial({ color: 0xd9dcdf, roughness: 0.38, metalness: 0.1 }), dark = new THREE.MeshStandardMaterial({ color: 0x17191c, roughness: 0.5, metalness: 0.45 }), glass = new THREE.MeshStandardMaterial({ color: 0x05070a, roughness: 0.05, metalness: 0.9 });
  const put = (g: THREE.BufferGeometry, m: THREE.Material, x = 0, y = 0, z = 0) => { const o = new THREE.Mesh(g, m); o.position.set(x, y, z); o.castShadow = true; root.add(o); return o; };
  const hull = new THREE.SphereGeometry(0.2, 28, 18); hull.scale(0.82, 0.42, 1.35); put(hull, shell, 0, 0.02); const lid = new THREE.SphereGeometry(0.15, 24, 12, 0, Math.PI * 2, 0, 1.3); lid.scale(0.8, 0.5, 1.2); put(lid, dark, 0, 0.045, 0.02);
  const discs = [[-1, -1], [1, -1], [-1, 1], [1, 1]].map(([sx, sz], i) => {
    const x = sx * 0.4, z = sz * 0.36, arm = new THREE.CylinderGeometry(0.022, 0.03, 0.4, 10).rotateZ(Math.PI / 2); const a = put(arm, shell, x * 0.6, 0.02, z * 0.62); a.rotation.y = Math.atan2(-z, x);
    put(new THREE.CylinderGeometry(0.045, 0.04, 0.085, 18), dark, x, 0.055, z); put(new THREE.CylinderGeometry(0.012, 0.008, 0.16, 8), dark, x, -0.07, z);
    const led = put(new THREE.SphereGeometry(0.017, 10, 8), new THREE.MeshBasicMaterial({ color: i < 2 ? new THREE.Color(9, 0.5, 0.3) : new THREE.Color(0.3, 9, 1.4) }), x, -0.005, z); led.castShadow = false;
    const disc = new THREE.Mesh(new THREE.CircleGeometry(0.265, 40).rotateX(-Math.PI / 2), new THREE.ShaderMaterial({ transparent: true, depthWrite: false, side: THREE.DoubleSide, uniforms: { turn: { value: 0 }, power: { value: 0 } }, vertexShader: "varying vec2 p; void main(){ p = position.xz / 0.265; gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.0); }", fragmentShader: "uniform float turn, power; varying vec2 p; void main(){ float d = length(p), a = atan(p.y, p.x) + turn; float slow = smoothstep(0.985, 1.0, abs(cos(a))) , fast = 0.20 + 0.16 * pow(abs(cos(a)), 6.0); float k = mix(slow * 0.95, fast, power) * smoothstep(1.0, 0.94, d) * smoothstep(0.05, 0.12, d); gl_FragColor = vec4(vec3(0.05), k); }" }));
    disc.position.set(x, 0.105, z); root.add(disc); return disc.material as THREE.ShaderMaterial;
  });
  put(new THREE.BoxGeometry(0.05, 0.07, 0.05), dark, 0, -0.075, -0.17); const eye = put(new THREE.SphereGeometry(0.052, 20, 14), dark, 0, -0.115, -0.185); void eye; put(new THREE.CylinderGeometry(0.03, 0.032, 0.05, 18).rotateX(Math.PI / 2), glass, 0, -0.115, -0.232);
  const beacon = put(new THREE.SphereGeometry(0.018, 10, 8), new THREE.MeshBasicMaterial(), 0, 0.105, 0.12); beacon.castShadow = false;
  return { root, spin(turn, power, time) { discs.forEach((d, i) => { d.uniforms.turn.value += turn * (i % 3 ? -1 : 1); d.uniforms.power.value = power; }); (beacon.material as THREE.MeshBasicMaterial).color.setRGB(...(time % 1.2 < 0.09 ? [12, 12, 12] : [0.1, 0.1, 0.1]) as [number, number, number]); } };
}

/** The sensors: a thin mast with a small solar panel, and a lamp that turns amber when the ground gets hot. */
export function buildMasts(nodes: { id: number; x: number; y: number }[], alarm: number, ticks: ((time: number, dt: number) => void)[]): THREE.Group {
  const root = new THREE.Group(), steel = new THREE.MeshStandardMaterial({ color: 0xb9bdc0, metalness: 0.7, roughness: 0.35 }), white = new THREE.MeshStandardMaterial({ color: 0xe9ecee, roughness: 0.5 }), cell = new THREE.MeshStandardMaterial({ color: 0x0a1836, roughness: 0.12, metalness: 0.6 });
  for (const n of nodes) {
    const m = new THREE.Group(), put = (g: THREE.BufferGeometry, k: THREE.Material, x = 0, y = 0, z = 0) => { const o = new THREE.Mesh(g, k); o.position.set(x, y, z); o.castShadow = o.receiveShadow = true; m.add(o); return o; };
    put(new THREE.CylinderGeometry(0.045, 0.06, 5.2, 12).translate(0, 2.6, 0), steel); put(new THREE.BoxGeometry(0.42, 0.56, 0.26), white, 0, 4.2, 0.13); put(new THREE.BoxGeometry(1.15, 0.05, 0.75), steel, 0, 5.3, 0).rotation.x = 0.35; put(new THREE.BoxGeometry(1.08, 0.055, 0.68), cell, 0, 5.32, 0.005).rotation.x = 0.35; put(new THREE.CylinderGeometry(0.012, 0.012, 0.9, 6), steel, 0.3, 5.0, -0.1); put(new THREE.CylinderGeometry(0.11, 0.13, 0.5, 16), white, 0, 3.55, 0.05);
    const hot = n.id === alarm, lamp = put(new THREE.SphereGeometry(0.1, 16, 12), new THREE.MeshBasicMaterial(), 0, 4.36, 0.3), glow = new THREE.PointLight(hot ? 0xff8a20 : 0x40ffb0, 0, 14, 1.8); glow.position.set(0, 4.4, 0.8); lamp.castShadow = false; if (hot) m.add(glow);
    ticks.push((time) => { const on = hot ? 0.35 + 0.65 * Math.pow(Math.max(0, Math.sin(time * 5)), 2) : 0.5; (lamp.material as THREE.MeshBasicMaterial).color.setRGB(hot ? 14 * on : 0.3, hot ? 4.6 * on : 3, hot ? 0.6 * on : 1.6); glow.intensity = 26 * on; });
    m.position.set(n.x, 0, -n.y); m.rotation.y = 0.6; root.add(m);
  }
  return root;
}
