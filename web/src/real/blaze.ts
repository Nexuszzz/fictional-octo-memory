// Fire, smoke and sparks. The lit puffs of smoke are adapted from novrand's "Gedung Sate Under Attack" (MIT, see THIRD_PARTY_NOTICES.md).
import * as THREE from "three";
import { DEEP } from "./film";
import { dice, image } from "./kit";
import { SUN, SUNLIGHT } from "./sun";

const DEPTH = `uniform sampler2D uDepth; uniform vec4 uRes; varying float vZ;
float gap(){
#ifdef SOFT
  float d = texture2D(uDepth, gl_FragCoord.xy * uRes.xy).r; return uRes.z * uRes.w / (uRes.w - (uRes.w - uRes.z) * d) - vZ;
#else
  return 99.0;
#endif
}
vec3 fin(vec3 c){
#ifdef TONE_MAPPING
  c = toneMapping(c);
#endif
  return linearToOutputTexel(vec4(c, 1.0)).rgb; }`;
const OVER = { transparent: true, depthWrite: false, blending: THREE.CustomBlending, blendSrc: THREE.OneFactor, blendDst: THREE.OneMinusSrcAlphaFactor } as const;
type Puff = { x: number; y: number; z: number; vx: number; vy: number; vz: number; t: number; life: number; s0: number; s1: number; shade: number; a: number; heat: number; rot: number; spin: number; pic: number; drift: number; d: number };
type Spark = { x: number; y: number; z: number; vx: number; vy: number; vz: number; t: number; life: number; turn: number };

export class Blaze {
  readonly smoke: THREE.Mesh; readonly sparks: THREE.Mesh; readonly glow = new THREE.PointLight(0xff7a2a, 0, 90, 1.6);
  private puffs: Puff[] = []; private bits: Spark[] = []; private rnd = dice(77); private due = [0, 0, 0]; private uSunV = { value: new THREE.Vector3() }; private uUpV = { value: new THREE.Vector3() };
  private P; private C; private Q; private A; private B; private pic = { value: null as THREE.Texture | null };
  constructor(private max: number, soft: boolean, private at: THREE.Vector3, private wind: THREE.Vector2) {
    const quad = () => { const g = new THREE.InstancedBufferGeometry(); g.setAttribute("position", new THREE.Float32BufferAttribute([-1, -1, 0, 1, -1, 0, 1, 1, 0, -1, 1, 0], 3)); g.setAttribute("uv", new THREE.Float32BufferAttribute([0, 0, 1, 0, 1, 1, 0, 1], 2)); g.setIndex([0, 1, 2, 0, 2, 3]); return g; };
    const many = (g: THREE.BufferGeometry, name: string, n: number, size: number) => { const a = new THREE.InstancedBufferAttribute(new Float32Array(n * size), size); a.setUsage(THREE.DynamicDrawUsage); g.setAttribute(name, a); return a; };
    const g = quad(); this.P = many(g, "iP", max, 4); this.C = many(g, "iC", max, 4); this.Q = many(g, "iQ", max, 4);
    this.smoke = new THREE.Mesh(g, new THREE.ShaderMaterial({
      ...OVER, depthTest: !soft, defines: soft ? { SOFT: 1 } : {}, uniforms: { ...DEEP, uM: this.pic, uSunV: this.uSunV, uUpV: this.uUpV },
      vertexShader: "attribute vec4 iP, iC, iQ; varying vec2 v; varying vec4 vC, vQ; varying vec2 vR; varying float vZ, vS; void main(){ v = uv; vC = iC; vQ = iQ; float c = cos(iQ.x), s = sin(iQ.x); vR = vec2(c, s); vS = iP.w; vec4 m = modelViewMatrix * vec4(iP.xyz, 1.0); m.xy += mat2(c, s, -s, c) * position.xy * iP.w; vC.a *= smoothstep(0.3, 1.0 + iP.w * 0.9, -m.z); vZ = -m.z; gl_Position = projectionMatrix * m; }",
      fragmentShader: `${DEPTH} uniform sampler2D uM; uniform vec3 uSunV, uUpV; varying vec2 v; varying vec4 vC, vQ; varying vec2 vR; varying float vS;
        void main(){ vec2 k = vec2(mod(vQ.y, 2.0), floor(vQ.y * 0.5)), u = (v * 0.96 + 0.02 + k) * 0.5; vec4 t = vec4(texture2D(uM, vec2(u.x, 0.5 + u.y * 0.5)).rgb, texture2D(uM, vec2(u.x, u.y * 0.5)).r);
          float d = t.a * (0.5 + t.b), a = smoothstep(vQ.w * 0.8, vQ.w * 0.8 + 0.62, d) * vC.a; a *= smoothstep(0.0, clamp(vS * 0.5, 0.1, 6.0), gap()); if (a < 0.004) discard;
          vec2 q = t.xy * 2.0 - 1.0; q = mat2(vR.x, vR.y, -vR.y, vR.x) * q * 0.7 + (v * 2.0 - 1.0) * mat2(vR.x, -vR.y, vR.y, vR.x) * 0.42; vec3 N = vec3(q, sqrt(max(0.04, 1.0 - dot(q, q)))); float w = clamp(dot(N, uSunV) * 0.5 + 0.5, 0.0, 1.0), up = dot(N, uUpV) * 0.5 + 0.5;
          vec3 lit = vC.r * (vec3(0.50, 0.60, 0.82) * (0.34 + 0.6 * up) * (0.7 + 0.5 * t.b) + vec3(${SUNLIGHT.map((x) => x.toFixed(2)).join(",")}) * w * w * w * 0.44) + vC.g * vec3(1.0, 0.36, 0.08) * (1.1 - up);
          float T = vQ.z * smoothstep(0.05, 1.15, d + (vQ.z - 1.0) * 0.3) * (0.62 + 0.85 * t.b); vec3 E = vec3(pow(T, 1.5) * 1.55, pow(T, 2.6) * 0.50, pow(T, 4.4) * 0.085);
          #ifdef TONE_MAPPING
            E *= vec3(1.4, 2.1, 1.6);
          #endif
          gl_FragColor = vec4(fin(lit * (1.0 - min(1.0, T))) * a + fin(E) * a * step(0.001, T), a * (1.0 - min(0.72, T * 0.55))); }`,
    }));
    this.smoke.frustumCulled = false; this.smoke.renderOrder = 5;
    const l = new THREE.InstancedBufferGeometry(); l.setAttribute("position", new THREE.Float32BufferAttribute([0, -1, 0, 1, -1, 0, 1, 1, 0, 0, 1, 0], 3)); l.setIndex([0, 1, 2, 0, 2, 3]);
    this.A = many(l, "iA", 160, 4); this.B = many(l, "iB", 160, 4);
    this.sparks = new THREE.Mesh(l, new THREE.ShaderMaterial({
      ...OVER, side: THREE.DoubleSide, depthTest: !soft, defines: soft ? { SOFT: 1 } : {}, uniforms: DEEP,
      vertexShader: "attribute vec4 iA, iB; varying vec2 v; varying float a; varying float vZ; void main(){ v = position.xy; a = iB.w; vec4 p = modelViewMatrix * vec4(iA.xyz, 1.0), q = modelViewMatrix * vec4(iB.xyz, 1.0), m = mix(p, q, position.x); vec3 d = normalize(q.xyz - p.xyz + vec3(1e-5)), s = normalize(cross(d, normalize(m.xyz))); m.xyz += s * position.y * (iA.w + 0.0010 * -m.z); vZ = -m.z; gl_Position = projectionMatrix * m; }",
      fragmentShader: `${DEPTH} varying vec2 v; varying float a; void main(){ float k = (1.0 - abs(v.y)) * (0.3 + 0.7 * v.x); gl_FragColor = vec4(fin(vec3(7.0, 2.7, 0.7) * a * k) * a * k * step(-0.1, gap()), 0.0); }`,
    }));
    this.sparks.frustumCulled = false; this.sparks.renderOrder = 6;
    this.glow.position.copy(at).setY(4);
  }
  async load() { const t = new THREE.Texture(await image("look/puffs.webp")); t.minFilter = THREE.LinearFilter; t.generateMipmaps = false; t.needsUpdate = true; this.pic.value = t; }

  /** `size` is how far it has burnt in meters, `strength` how fiercely it burns from 0 to 1. */
  tick(dt: number, cam: THREE.Camera, size: number, strength: number, sort = true): void {
    const r = this.rnd, { x, z } = this.at, w = this.wind, room = this.max;
    const spot = (edge: number) => { const a = r() * 6.283, q = size * (edge + (1 - edge) * Math.sqrt(r())), k = r() * 0.6 * size; return [x + Math.cos(a) * q * 0.9 + w.x * k, z + Math.sin(a) * q * 0.9 + w.y * k]; };
    const rate = [strength * room * 0.105, strength * room * 0.052, strength * 26];
    this.due = this.due.map((d, i) => Math.min(9, d + rate[i] * dt));
    while (this.due[0] >= 1) { this.due[0]--; const [a, b] = spot(0.55), k = 0.7 + r() * 0.9; this.add({ x: a, y: 0.9, z: b, vx: w.x * 1.1 + (r() - 0.5), vy: 4.6 + r() * 4.2, vz: w.y * 1.1 + (r() - 0.5), life: 0.8 + r() * 0.9, s0: 0.9 * k, s1: 2.7 * k, shade: 0.12, a: 0.9, heat: 1.35 + r() * 0.4, drift: 0.5 }); }
    while (this.due[1] >= 1) { this.due[1]--; const [a, b] = spot(0.2), k = 0.75 + r() * 0.6; this.add({ x: a, y: 2.4 + r() * 2, z: b, vx: w.x * 1.5, vy: 5.2 + r() * 2.6, vz: w.y * 1.5, life: 15 + r() * 7, s0: 2.0 * k, s1: 23 * k, shade: 0.12 + r() * 0.13, a: 0.62, heat: 0, drift: 3.6 }); }
    while (this.due[2] >= 1 && this.bits.length < 150) { this.due[2]--; const [a, b] = spot(0.4); this.bits.push({ x: a, y: 1, z: b, vx: w.x * 2 + (r() - 0.5) * 3, vy: 4 + r() * 7, vz: w.y * 2 + (r() - 0.5) * 3, t: 0, life: 1.2 + r() * 2.4, turn: r() * 6 }); }

    let n = 0; const e = (cam as THREE.PerspectiveCamera).position;
    for (const p of this.puffs) { p.t += dt; if (p.t >= p.life) continue; const lift = Math.exp(-dt * (p.heat ? 0.4 : 0.17)), k = 1 - Math.exp(-dt * 0.5); p.vy *= lift; p.vx += (w.x * p.drift - p.vx) * k; p.vz += (w.y * p.drift - p.vz) * k; p.x += p.vx * dt; p.y += p.vy * dt; p.z += p.vz * dt; p.rot += p.spin * dt; p.d = (p.x - e.x) ** 2 + (p.y - e.y) ** 2 + (p.z - e.z) ** 2; this.puffs[n++] = p; }
    this.puffs.length = n; if (sort) this.puffs.sort((a, b) => b.d - a.d);
    const P = this.P.array, C = this.C.array, Q = this.Q.array;
    this.puffs.forEach((p, i) => { const k = p.t / p.life, j = i * 4, out = k < 0.35 ? 1 : (1 - k) / 0.65, size_ = p.s0 + (p.s1 - p.s0) * (p.heat ? k : 1 - Math.exp(-2.1 * k) + k * 0.12); P[j] = p.x; P[j + 1] = p.y; P[j + 2] = p.z; P[j + 3] = size_; C[j] = p.shade * (1 + k * 0.9); C[j + 1] = p.heat ? 0 : 0.5 * Math.exp(-p.t * 0.75) * strength; C[j + 3] = p.a * Math.min(1, p.t / (p.heat ? 0.08 : 0.9)) * Math.min(1, out * 1.25); Q[j] = p.rot; Q[j + 1] = p.pic; Q[j + 2] = p.heat * Math.exp(-1.15 * p.t); Q[j + 3] = 0.55 * (1 - out) ** 0.8; });
    const g = this.smoke.geometry as THREE.InstancedBufferGeometry; g.instanceCount = n; this.smoke.visible = n > 0; for (const a of [this.P, this.C, this.Q]) a.needsUpdate = true;

    n = 0; const A = this.A.array, B = this.B.array;
    for (const s of this.bits) { s.t += dt; if (s.t >= s.life) continue; s.vy -= 1.6 * dt; s.vx += (w.x * 5 - s.vx) * dt * 0.6 + Math.sin(s.t * 6 + s.turn) * 5 * dt; s.vz += (w.y * 5 - s.vz) * dt * 0.6 + Math.cos(s.t * 5 + s.turn) * 5 * dt; s.x += s.vx * dt; s.y += s.vy * dt; s.z += s.vz * dt; const j = n * 4; A.set([s.x - s.vx * 0.035, s.y - s.vy * 0.035, s.z - s.vz * 0.035, 0.03], j); B.set([s.x, s.y, s.z, 1 - s.t / s.life], j); this.bits[n++] = s; }
    this.bits.length = n; const h = this.sparks.geometry as THREE.InstancedBufferGeometry; h.instanceCount = n; this.sparks.visible = n > 0; this.A.needsUpdate = this.B.needsUpdate = true;
    this.uSunV.value.set(...SUN).transformDirection(cam.matrixWorldInverse); this.uUpV.value.set(0, 1, 0).transformDirection(cam.matrixWorldInverse);
    this.glow.intensity = strength * (420 + 140 * Math.sin(performance.now() / 83) * Math.sin(performance.now() / 47));
  }
  private add(p: Omit<Puff, "t" | "rot" | "spin" | "pic" | "d">) { if (this.puffs.length >= this.max) return; const r = this.rnd; this.puffs.push({ ...p, t: 0, rot: r() * 6.283, spin: (r() - 0.5) * (p.heat ? 2 : 0.22), pic: Math.floor(r() * 4), d: 0 }); }
}
