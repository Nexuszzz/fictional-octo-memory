import * as THREE from "three";
import { NOISE, SUN } from "./sky";

export type Ripple = { x: number; z: number; r: number };
const MAX = 40;

/** Flood water in flat tones: drawn foam lines, a rim around everything that stands in it, the sun's road. */
export function buildWater(stands: Ripple[]): THREE.Mesh<THREE.CircleGeometry, THREE.ShaderMaterial> {
  const things = Array.from({ length: MAX }, (_, i) => (stands[i] ? new THREE.Vector3(stands[i].x, stands[i].z, stands[i].r) : new THREE.Vector3(0, 0, -100)));
  const material = new THREE.ShaderMaterial({
    uniforms: { time: { value: 0 }, sun: { value: SUN }, things: { value: things }, drone: { value: new THREE.Vector4(0, 0, 0, 0) } },
    vertexShader: /* glsl */ `varying vec3 at; void main() { vec4 w = modelMatrix * vec4(position, 1.0); at = w.xyz; gl_Position = projectionMatrix * viewMatrix * w; }`,
    fragmentShader: /* glsl */ `
      varying vec3 at; uniform vec3 sun, things[${MAX}]; uniform vec4 drone; uniform float time;
      ${NOISE}
      vec3 rgb(int h) { return pow(vec3(float((h >> 16) & 255), float((h >> 8) & 255), float(h & 255)) / 255.0, vec3(2.2)); }
      float cells(vec2 p) {
        vec2 i = floor(p), f = fract(p); float a = 8.0, b = 8.0;
        for (int y = -1; y <= 1; y++) for (int x = -1; x <= 1; x++) {
          vec2 g = vec2(x, y); float h = hash(i + g);
          vec2 o = 0.5 + 0.42 * sin(time * 0.5 + 6.2831 * vec2(h, hash(i + g + 9.0)));
          float d = length(g + o - f);
          if (d < a) { b = a; a = d; } else if (d < b) b = d;
        }
        return b - a;
      }
      void main() {
        vec2 p = at.xz; vec3 view = at - cameraPosition; float far = length(view); vec3 v = view / far;
        float flat_ = 1.0 - clamp(-v.y * 2.4, 0.0, 1.0); // 1 when looking along the surface
        float wave = fbm(p * 0.55 + vec2(time * 0.05, time * 0.03));

        vec3 c = mix(rgb(0x1f5566), rgb(0x2b6f7c), step(0.5, wave));
        c = mix(c, rgb(0x5d5f8f), smoothstep(0.35, 0.75, flat_ + (wave - 0.5) * 0.35));
        c = mix(c, rgb(0xc87b86), smoothstep(0.70, 0.93, flat_ + (wave - 0.5) * 0.22));
        c = mix(c, rgb(0xf7a883), smoothstep(0.92, 1.0, flat_));

        // foam drawn as thin loops, only near the viewer
        float line = 1.0 - smoothstep(0.02, 0.055, cells(p * 0.95 + wave * 0.6));
        c = mix(c, rgb(0x7fc4c6), line * 0.5 * (1.0 - smoothstep(5.0, 17.0, far)));

        // the sun's road: short horizontal dashes
        vec2 s = normalize(sun.xz), q = normalize(v.xz); float road = smoothstep(0.955, 0.999, dot(s, q));
        vec2 k = vec2(dot(p, vec2(-s.y, s.x)) * 1.1, dot(p, s) * 5.5);
        float n = noise(k + vec2(0.0, time * 0.9)), cut = 0.74 - road * 0.18, wide = fwidth(n) + 0.01;
        c = mix(c, rgb(0xffd9a6), smoothstep(cut, cut + wide, n) * road * smoothstep(3.0, 12.0, far) * 0.85);

        // a rim and one travelling ring around whatever stands in the water
        float rim = 0.0, wobble = (noise(p * 5.0 + time * 0.4) - 0.5) * 0.07;
        for (int i = 0; i < ${MAX}; i++) {
          vec3 t = things[i]; if (t.z < -50.0) break;
          float d = length(p - t.xy) - t.z + wobble;
          float age = fract(time * 0.16 + float(i) * 0.37);
          rim = max(rim, 1.0 - smoothstep(0.02, 0.05, abs(d - 0.05)));
          rim = max(rim, (1.0 - smoothstep(0.008, 0.028, abs(d - 0.08 - age * 0.55))) * (1.0 - age) * 0.8);
        }
        // the drone's downwash
        float d = length(p - drone.xy);
        for (int i = 0; i < 3; i++) {
          float age = fract(time * 0.9 + float(i) / 3.0);
          rim = max(rim, (1.0 - smoothstep(0.012, 0.035, abs(d - 0.18 - age * 0.95))) * (1.0 - age) * drone.w);
        }
        c = mix(c, rgb(0xe9f6ee), rim * 0.85 * (1.0 - smoothstep(14.0, 30.0, far)));
        c *= 1.0 - 0.42 * drone.w * (1.0 - smoothstep(0.24, 0.27, d)); // its shadow

        c = mix(c, rgb(0xf3a184), smoothstep(26.0, 95.0, far) * 0.85);
        gl_FragColor = vec4(c, 1.0);
        #include <colorspace_fragment>
      }`,
  });
  const water = new THREE.Mesh(new THREE.CircleGeometry(170, 64).rotateX(-Math.PI / 2), material);
  water.frustumCulled = false;
  return water;
}
