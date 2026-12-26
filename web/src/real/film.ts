// The camera's film: contact shadows, glow, and a warm print. The contact shadows and the print are adapted from novrand's
// "Gedung Sate Under Attack" (MIT, see THIRD_PARTY_NOTICES.md).
import * as THREE from "three";
import { EffectComposer } from "three/addons/postprocessing/EffectComposer.js";
import { FullScreenQuad, Pass } from "three/addons/postprocessing/Pass.js";
import { RenderPass } from "three/addons/postprocessing/RenderPass.js";
import { ShaderPass } from "three/addons/postprocessing/ShaderPass.js";
import { UnrealBloomPass } from "three/addons/postprocessing/UnrealBloomPass.js";
import type { Tier } from "./kit";

/** What soft smoke needs to know about the picture behind it. */
export const DEEP = { uDepth: { value: null as THREE.Texture | null }, uRes: { value: new THREE.Vector4(1, 1, 0.1, 5000) } };
const FLAT = "varying vec2 v; void main(){ v = uv; gl_Position = vec4(position.xy, 0.0, 1.0); }";

class Contact extends Pass {
  private half = new THREE.WebGLRenderTarget(4, 4, { type: THREE.HalfFloatType, depthBuffer: false });
  private u = { tD: { value: null as THREE.Texture | null }, uRes: DEEP.uRes, uP: { value: new THREE.Vector4() } };
  private find: FullScreenQuad; private lay: FullScreenQuad; private w = 1; private h = 1;
  constructor(private cam: THREE.PerspectiveCamera, n: number) {
    super();
    this.find = new FullScreenQuad(new THREE.ShaderMaterial({ depthTest: false, depthWrite: false, defines: { N: n }, uniforms: this.u, vertexShader: FLAT, fragmentShader: `
      varying vec2 v; uniform sampler2D tD; uniform vec4 uRes, uP;
      vec3 P(vec2 u){ float d = texture2D(tD, u).r, z = uRes.z * uRes.w / (uRes.w - (uRes.w - uRes.z) * d); return vec3((u * 2.0 - 1.0) * uP.xy * z, -z); }
      void main(){ vec3 p = P(v); float z = -p.z; if (z > 900.0) { gl_FragColor = vec4(1.0, z, 0.0, 1.0); return; }
        vec2 e = uRes.xy; vec3 r = P(v + vec2(e.x, 0.0)) - p, l = p - P(v - vec2(e.x, 0.0)), t = P(v + vec2(0.0, e.y)) - p, b = p - P(v - vec2(0.0, e.y)); vec3 n = normalize(cross(abs(r.z) < abs(l.z) ? r : l, abs(t.z) < abs(b.z) ? t : b));
        float R = 0.9 + z * 0.018, k = min(R / (2.0 * z * uP.y), 0.14), ph = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715)))) * 6.2832, s = 0.0;
        for (int i = 0; i < N; i++) { float f = (float(i) + 0.6) / float(N), a = ph + f * 13.2; vec3 q = P(v + vec2(cos(a) * uP.y / uP.x, sin(a)) * (f * k)) - p; float d2 = dot(q, q) / (R * R); s += max(0.0, dot(q, n) / R - 0.02 - 0.0011 * z) / (d2 + 0.03) * sqrt(d2) * max(0.0, 1.0 - d2); }
        gl_FragColor = vec4(mix(clamp(1.0 - s * 2.0 / float(N), 0.0, 1.0), 1.0, smoothstep(500.0, 900.0, z)), z, 0.0, 1.0); }` }));
    this.lay = new FullScreenQuad(new THREE.ShaderMaterial({ depthTest: false, depthWrite: false, uniforms: { tC: { value: null }, tA: { value: this.half.texture }, uRes: DEEP.uRes }, vertexShader: FLAT, fragmentShader: `
      varying vec2 v; uniform sampler2D tC, tA; uniform vec4 uRes;
      void main(){ vec4 c = texture2D(tC, v); vec2 a0 = texture2D(tA, v).rg; float s = a0.r * 0.3, w = 0.3; for (int i = 0; i < 4; i++) { vec2 a = texture2D(tA, v + (vec2(i < 2 ? -1.0 : 1.0, (i == 0 || i == 2) ? -1.0 : 1.0)) * uRes.xy * 2.0).rg; float k = max(0.0, 1.0 - abs(a.g - a0.g) * 8.0 / (0.6 + a0.g * 0.12)); s += a.r * k; w += k; }
        float o = s / w, l = dot(c.rgb, vec3(0.3, 0.59, 0.11)); o = mix(o, 1.0, smoothstep(0.6, 2.4, l) * 0.6); gl_FragColor = vec4(c.rgb * mix(vec3(o), vec3(1.0), vec3(0.10, 0.05, 0.0) * (1.0 - o)), c.a); }` }));
  }
  override setSize(w: number, h: number) { this.w = w; this.h = h; this.half.setSize(Math.ceil(w / 2), Math.ceil(h / 2)); }
  override render(r: THREE.WebGLRenderer, to: THREE.WebGLRenderTarget, from: THREE.WebGLRenderTarget) {
    const c = this.cam, t = Math.tan((c.fov * Math.PI) / 360), clear = r.autoClear;
    DEEP.uDepth.value = this.u.tD.value = from.depthTexture; DEEP.uRes.value.set(1 / this.w, 1 / this.h, c.near, c.far); this.u.uP.value.set(t * c.aspect, t, 0, 0);
    r.autoClear = false; r.setRenderTarget(this.half); this.find.render(r);
    (this.lay.material as THREE.ShaderMaterial).uniforms.tC.value = from.texture; r.setRenderTarget(this.renderToScreen ? null : to); this.lay.render(r); r.autoClear = clear;
  }
}

/** Develops one picture: the world, contact shadows, smoke and light on top, glow, print. */
export class Film {
  private composer: EffectComposer; private a: THREE.WebGLRenderTarget; private b: THREE.WebGLRenderTarget; private print: ShaderPass;
  constructor(private gl: THREE.WebGLRenderer, world: THREE.Scene, over: THREE.Scene, cam: THREE.PerspectiveCamera, tier: Tier) {
    const c = (this.composer = new EffectComposer(gl, new THREE.WebGLRenderTarget(4, 4, { type: THREE.HalfFloatType, samples: tier.samples, depthTexture: new THREE.DepthTexture(4, 4) })));
    this.a = c.renderTarget2; this.b = c.renderTarget1; this.b.depthTexture = null; this.b.samples = Math.min(2, tier.samples);
    c.addPass(new RenderPass(world, cam)); c.addPass(new Contact(cam, tier.ao));
    const top = new RenderPass(over, cam); top.clear = false; c.addPass(top);
    c.addPass(new UnrealBloomPass(new THREE.Vector2(4, 4), 0.2, 0.5, 1.15));
    c.addPass((this.print = new ShaderPass({
      uniforms: { tDiffuse: { value: null }, uT: { value: 0 } }, vertexShader: "varying vec2 vv; void main(){ vv = uv; gl_Position = vec4(position.xy, 0.0, 1.0); }",
      fragmentShader: `uniform sampler2D tDiffuse; uniform float uT; varying vec2 vv;
        void main(){ vec2 d = vv - 0.5; float r = dot(d, d); vec2 o = d * r * 0.005; vec3 c = vec3(texture2D(tDiffuse, vv + o).r, texture2D(tDiffuse, vv).g, texture2D(tDiffuse, vv - o).b);
          #ifdef TONE_MAPPING
            c = toneMapping(c);
          #endif
          c = clamp(linearToOutputTexel(vec4(c, 1.0)).rgb, 0.0, 1.0); float l = dot(c, vec3(0.3, 0.59, 0.11)); c = mix(vec3(l), c, 1.16); c = mix(c, c * c * (3.0 - 2.0 * c), 0.26);
          c *= mix(vec3(0.94, 0.99, 1.08), vec3(1.035, 1.005, 0.95), smoothstep(0.08, 0.72, l)); c *= 1.0 - r * 0.5; c += (fract(sin(dot(vv * vec2(1920.0, 1080.0) + uT, vec2(12.9898, 78.233))) * 43758.5453) - 0.5) * 0.014; gl_FragColor = vec4(c, 1.0); }`,
    })));
  }
  size(w: number, h: number) { this.composer.setPixelRatio(this.gl.getPixelRatio()); this.composer.setSize(w, h); }
  draw(time: number) { this.composer.readBuffer = this.a; this.composer.writeBuffer = this.b; this.print.uniforms.uT.value = time % 10; this.composer.render(); }
}
