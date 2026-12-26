import * as THREE from "three";
import type { Peat } from "../live";

/** One of the places of a training, in meters from the takeoff mat. */
export type Spot = { x: number; y: number };
export type Play = { homes: (Spot & { n: number })[]; nodes: (Spot & { id: number })[]; alarm: number; fire: Spot; hub: Spot; windFrom: number; arrive: [number, number][] };
const CYAN = new THREE.Color(0.10, 0.80, 1.0), AMBER = new THREE.Color(1.0, 0.56, 0.13), WHITE = new THREE.Color(0.85, 0.97, 1.0), HIGH = 5.2;

/** Light over the land: what every phone call adds. Lines of sight, the search area where they cross, calls on their way, and the drone's own marks. */
export function buildMarks(play: Play): { root: THREE.Group; area: THREE.Vector3; update: (peat: Peat | null, dt: number, time: number, still: boolean, cam: THREE.Vector3, faint: boolean) => void; drone: (at: THREE.Vector3, on: boolean, near: boolean) => void } {
  const root = new THREE.Group(), add = { transparent: true, depthWrite: false, side: THREE.DoubleSide, blending: THREE.CustomBlending, blendSrc: THREE.OneFactor, blendDst: THREE.OneMinusSrcAlphaFactor } as const;
  const OUT = "vec3 fin(vec3 c){\n#ifdef TONE_MAPPING\n c = toneMapping(c);\n#endif\n return linearToOutputTexel(vec4(c, 1.0)).rgb; }";
  const homes = play.homes.map((h) => {
    const u = { color: { value: CYAN.clone() }, spread: { value: 0.15 }, reach: { value: 0 }, time: { value: 0 }, line: { value: 1 }, strength: { value: 1 }, wide: { value: 1 }, ring: { value: 0 }, call: { value: 0 } };
    const fan = new THREE.Mesh(new THREE.PlaneGeometry(1, 1, 1, 30).translate(0, 0.5, 0).rotateX(-Math.PI / 2), new THREE.ShaderMaterial({ ...add, uniforms: u,
      vertexShader: "uniform float spread; varying vec3 vP; varying float far, side, along; void main(){ along = -position.z; far = along * 900.0; vec3 p = vec3(position.x * 2.0 * (2.0 + far * tan(spread)), 0.0, -far); side = p.x; vP = (modelMatrix * vec4(p, 1.0)).xyz; gl_Position = projectionMatrix * modelViewMatrix * vec4(p, 1.0); }",
      fragmentShader: `${OUT} uniform vec3 color; uniform float reach, time, line, spread, strength; varying vec3 vP; varying float far, side, along; void main(){ if (along > reach) discard; float wide = clamp(distance(vP, cameraPosition) * 0.0017, 0.10, 4.5); float across = abs(side), edge = across / (2.0 + far * tan(spread)), fade = smoothstep(1.0, 0.35, along) * smoothstep(0.0, 0.02, along);
        float core = line * smoothstep(1.6 * wide, 0.5 * wide, across), halo = line * exp(-across / (3.2 * wide)) * 0.55, beat = line * smoothstep(2.4 * wide, 1.2 * wide, across) * pow(max(0.0, 1.0 - abs(fract(far / 90.0 - time * 0.55) - 0.5) * 7.0), 2.0) * 2.2, wash = pow(max(0.0, 1.0 - edge), 1.4) * mix(0.16, 0.045, line), tip = line * smoothstep(reach - 0.015, reach, along) * step(reach, 0.995) * smoothstep(5.0 * wide, 0.0, across) * 4.0;
        float a = (core * 0.9 + wash) * fade * strength; gl_FragColor = vec4(fin(color * (core * 1.25 + halo * 0.8 + beat + wash * 1.1 + tip) * fade * strength), min(1.0, a)); }` }));
    fan.position.set(h.x, HIGH, -h.y); fan.frustumCulled = false; fan.renderOrder = 7;
    // a pillar of light over the house, and rings while the phone rings
    const post = new THREE.Mesh(new THREE.CylinderGeometry(1, 1, 1, 20, 1, true).translate(0, 0.5, 0), new THREE.ShaderMaterial({ ...add, uniforms: u, vertexShader: "uniform float wide; varying float y; varying vec3 n; void main(){ y = uv.y; n = normalMatrix * normal; gl_Position = projectionMatrix * modelViewMatrix * vec4(position.x * 1.1 * wide, position.y * 34.0, position.z * 1.1 * wide, 1.0); }", fragmentShader: `${OUT} uniform vec3 color; uniform float call, reach; varying float y; varying vec3 n; void main(){ float k = pow(1.0 - y, 2.2) * (0.25 + 0.75 * pow(abs(normalize(n).z), 2.0)) * max(call, step(0.01, reach) * 0.8); gl_FragColor = vec4(fin(color * k * 1.5), k * 0.12); }` }));
    post.position.set(h.x, 0, -h.y); post.renderOrder = 7;
    const ring = new THREE.Mesh(new THREE.CircleGeometry(1, 48).rotateX(-Math.PI / 2), new THREE.ShaderMaterial({ ...add, uniforms: u, vertexShader: "varying vec2 p; void main(){ p = position.xz; gl_Position = projectionMatrix * modelViewMatrix * vec4(position * 36.0, 1.0); }", fragmentShader: `${OUT} uniform vec3 color; uniform float time, call; varying vec2 p; void main(){ float d = length(p), w = 0.0; for (int i = 0; i < 3; i++) { float r = fract(time * 0.5 + float(i) / 3.0); w += smoothstep(0.05, 0.0, abs(d - r)) * (1.0 - r); } w *= call; gl_FragColor = vec4(fin(color * w * 1.8), w * 0.3); }` }));
    ring.position.set(h.x, 7.5, -h.y); ring.renderOrder = 8;
    // the call itself: an arc from Halo to the house
    const a = new THREE.Vector3(play.hub.x, 6, -play.hub.y), b = new THREE.Vector3(h.x, 7, -h.y), mid = a.clone().add(b).multiplyScalar(0.5).setY(40 + a.distanceTo(b) * 0.3);
    const arc = new THREE.Mesh(new THREE.TubeGeometry(new THREE.QuadraticBezierCurve3(a, mid, b), 48, 1, 6), new THREE.ShaderMaterial({ ...add, uniforms: u, vertexShader: "uniform float wide; varying float t; void main(){ t = uv.x; vec3 p = position + normal * (wide * 0.75 - 1.0); gl_Position = projectionMatrix * modelViewMatrix * vec4(p, 1.0); }", fragmentShader: `${OUT} uniform float time, call; varying float t; void main(){ float beat = pow(max(0.0, 1.0 - abs(fract(t * 1.5 - time * 0.9) - 0.5) * 4.0), 2.0), k = call * (0.16 + beat * 1.9) * smoothstep(0.0, 0.05, t); gl_FragColor = vec4(fin(vec3(0.55, 0.92, 1.0) * k), k * 0.25); }` }));
    arc.frustumCulled = false; arc.renderOrder = 8;
    root.add(fan, post, ring, arc);
    return { n: h.n, at: b, fan, post, ring, arc, u };
  });

  const ringU = { time: { value: 0 }, sure: { value: 0 }, strength: { value: 1 }, wide: { value: 1 }, size: { value: 1 } };
  const area = new THREE.Vector3(), circle = new THREE.Mesh(new THREE.CircleGeometry(1.06, 128).rotateX(-Math.PI / 2), new THREE.ShaderMaterial({ ...add, uniforms: ringU,
    vertexShader: "varying vec2 p; varying vec3 vP; void main(){ p = position.xz; vP = (modelMatrix * vec4(position, 1.0)).xyz; gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.0); }",
    fragmentShader: `${OUT} varying vec2 p; varying vec3 vP; uniform float time, sure, strength, size; void main(){ float wide = clamp(distance(vP, cameraPosition) * 0.0019, 0.10, 4.5); float d = length(p), m = (d - 1.0) * size, ang = atan(p.y, p.x), dash = max(sure, smoothstep(0.42, 0.5, abs(fract(ang * 6.366 + time * 0.15) - 0.5) * 2.0));
      float edge = smoothstep(1.5 * wide, 0.4 * wide, abs(m)) * dash, halo = exp(-abs(m) / (3.0 * wide)) * mix(0.16, 0.5, sure), wave = smoothstep(0.05, 0.0, abs(d - fract(time * 0.3))) * 0.5 * (1.0 - d), sweep = pow(fract(ang / 6.2832 - time * 0.12), 8.0) * 0.16, in1 = step(d, 1.0), fill = in1 * (0.02 + sweep * 0.7 + wave * 0.5) * strength;
      gl_FragColor = vec4(fin(vec3(0.75, 0.96, 1.0) * (edge * 1.6 + halo) + vec3(0.12, 0.75, 1.0) * fill * 1.5), min(1.0, edge * 0.9 + fill)); }` }));
  circle.renderOrder = 6; circle.frustumCulled = false; root.add(circle);

  const nodes = play.nodes.map((n) => { const u = { time: ringU.time, wide: ringU.wide, hot: { value: 0 } }, m = new THREE.Mesh(new THREE.CircleGeometry(1, 40).rotateX(-Math.PI / 2), new THREE.ShaderMaterial({ ...add, uniforms: u, vertexShader: "uniform float hot, wide; varying vec2 p; void main(){ p = position.xz; gl_Position = projectionMatrix * modelViewMatrix * vec4(position * (6.0 + 30.0 * hot) * (0.6 + 0.4 * wide), 1.0); }", fragmentShader: `${OUT} uniform float time, hot; varying vec2 p; void main(){ float d = length(p), dot1 = smoothstep(0.16, 0.10, d), w = 0.0; for (int i = 0; i < 2; i++) { float r = fract(time * 0.8 + float(i) * 0.5); w += smoothstep(0.07, 0.0, abs(d - r)) * (1.0 - r); } float k = dot1 * mix(0.35, 1.4, hot) + w * hot * 1.4; gl_FragColor = vec4(fin(mix(vec3(0.3, 0.85, 0.7), vec3(1.0, 0.5, 0.1), hot) * k), k * 0.5); }` })); m.position.set(n.x, 5.4, -n.y); m.renderOrder = 7; root.add(m); return { id: n.id, u }; });

  const own = new THREE.Group(), thin = new THREE.MeshBasicMaterial({ color: new THREE.Color(0.2, 1.5, 1.9), transparent: true, opacity: 0.75, depthWrite: false }), plumb = new THREE.Mesh(new THREE.CylinderGeometry(0.035, 0.035, 1, 6).translate(0, 0.5, 0), thin), foot = new THREE.Mesh(new THREE.RingGeometry(1.7, 1.95, 48).rotateX(-Math.PI / 2), thin);
  const limit = new THREE.Mesh(new THREE.CylinderGeometry(75, 75, 3, 160, 1, true).translate(0, 4, 0), new THREE.ShaderMaterial({ ...add, uniforms: { time: ringU.time, near: { value: 0 } }, vertexShader: "varying vec2 u; void main(){ u = uv; gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.0); }", fragmentShader: `${OUT} uniform float near; varying vec2 u; void main(){ float bar = step(0.4, fract(u.x * 90.0)), k = (smoothstep(0.12, 0.0, u.y) * 1.2 + (1.0 - u.y) * 0.08) * bar * mix(0.5, 1.6, near); gl_FragColor = vec4(fin(mix(vec3(0.12, 0.8, 1.0), vec3(1.0, 0.55, 0.12), near) * k), k * 0.35); }` }));
  own.add(plumb, foot); root.add(own, limit); foot.renderOrder = plumb.renderOrder = limit.renderOrder = 6;
  const seen = { size: 0, strength: 1 };
  return {
    root, area,
    update(peat, dt, time, still, cam, faint) {
      const ease = still ? 1 : Math.min(1, dt * 2.2), clock = still ? 0.4 : time;
      seen.strength += ((faint ? 0.3 : 1) - seen.strength) * ease; ringU.strength.value = seen.strength; ringU.time.value = clock;
      for (const b of homes) {
        const h = peat?.homes.find((x) => x.n === b.n), on = !!h && h.toward !== null, call = h?.status === "calling" ? 1 : 0, u = b.u;
        u.time.value = clock; u.strength.value = seen.strength; u.wide.value = Math.min(5, Math.max(0.35, cam.distanceTo(b.at) * 0.0021));
        u.call.value += (call - u.call.value) * Math.min(1, dt * 4 + (still ? 1 : 0)); u.reach.value += ((on ? 1 : 0) - u.reach.value) * (on ? ease : 1);
        const eyes = h?.status === "sees"; u.color.value.copy(call ? WHITE : eyes ? CYAN : AMBER); u.line.value = eyes ? 1 : 0;
        b.fan.visible = u.reach.value > 0.01; b.ring.visible = b.arc.visible = u.call.value > 0.02; b.post.visible = b.ring.visible || b.fan.visible;
        if (on) { u.spread.value = (Math.min(h.spread ?? 14, eyes ? 7 : 26) * Math.PI) / 180; b.fan.rotation.y = (-h.toward! * Math.PI) / 180; }
      }
      for (const n of nodes) n.u.hot.value = peat && n.id === play.alarm ? 1 : 0;
      circle.visible = peat !== null; if (!peat) { seen.size = 0; return; }
      const goal = new THREE.Vector3(peat.fix.x, 0, -peat.fix.y); if (!seen.size) { area.copy(goal); seen.size = peat.fix.radius; }
      area.lerp(goal, ease); seen.size += (peat.fix.radius - seen.size) * ease; circle.position.set(area.x, 5.6, area.z); circle.scale.setScalar(seen.size); ringU.size.value = seen.size;
      ringU.wide.value = Math.min(5, Math.max(0.4, cam.distanceTo(circle.position) * 0.0021)); ringU.sure.value += ((peat.fix.sure ? 1 : 0) - ringU.sure.value) * ease;
    },
    drone(at, on, near) { own.visible = limit.visible = on && at.y > 1; own.position.set(at.x, 0, at.z); plumb.scale.y = Math.max(0.1, at.y - 0.5); foot.position.y = 0.3; (limit.material as THREE.ShaderMaterial).uniforms.near.value = near ? 1 : 0; },
  };
}
