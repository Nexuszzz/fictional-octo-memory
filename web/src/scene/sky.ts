import * as THREE from "three";

/** Direction of the moon: high, ahead and to the right of the field. */
export const MOON = new THREE.Vector3(0.42, 0.5, -1).normalize();

/** Night over the city as a background painter would do it: warm at the roofs, violet clouds lit from below, a flat moon. */
export function buildSky(): THREE.Mesh {
  const material = new THREE.ShaderMaterial({
    side: THREE.BackSide,
    depthWrite: false,
    uniforms: { time: { value: 0 }, moon: { value: MOON } },
    vertexShader: /* glsl */ `varying vec3 dir; void main() { dir = position; gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.0); }`,
    fragmentShader: /* glsl */ `
      varying vec3 dir; uniform vec3 moon; uniform float time;
      float hash(vec2 p) { p = fract(p * vec2(123.34, 456.21)); p += dot(p, p + 45.32); return fract(p.x * p.y); }
      float noise(vec2 p) {
        vec2 i = floor(p), f = fract(p); f = f * f * (3.0 - 2.0 * f);
        return mix(mix(hash(i), hash(i + vec2(1, 0)), f.x), mix(hash(i + vec2(0, 1)), hash(i + vec2(1, 1)), f.x), f.y);
      }
      float fbm(vec2 p) { float v = 0.0, a = 0.5; for (int i = 0; i < 5; i++) { v += a * noise(p); p = p * 2.03 + 17.1; a *= 0.5; } return v; }
      vec3 rgb(int h) { return pow(vec3(float((h >> 16) & 255), float((h >> 8) & 255), float(h & 255)) / 255.0, vec3(2.2)); }
      void main() {
        vec3 d = normalize(dir);
        float up = d.y, around = atan(d.x, -d.z), toMoon = dot(d, moon);
        vec3 c = mix(rgb(0xd0637a), rgb(0x8a4f93), smoothstep(-0.02, 0.10, up));
        c = mix(c, rgb(0x4b3f8f), smoothstep(0.07, 0.26, up));
        c = mix(c, rgb(0x262a6b), smoothstep(0.22, 0.52, up));
        c = mix(c, rgb(0x121642), smoothstep(0.48, 1.0, up));

        c = mix(c, rgb(0x7f8fe0), smoothstep(0.9700, 0.9704, toMoon) * 0.16 + smoothstep(0.9860, 0.9864, toMoon) * 0.18);
        c = mix(c, rgb(0xfdf3cf), smoothstep(0.9948, 0.9951, toMoon));

        for (int k = 0; k < 2; k++) {
          vec2 cell = vec2(around * (22.0 + float(k) * 17.0), up * (30.0 + float(k) * 21.0)), id = floor(cell);
          float size = k == 0 ? 0.13 : 0.10;
          float star = step(0.93, hash(id + float(k) * 9.0)) * smoothstep(size, size * 0.35, length(fract(cell) - 0.5));
          c += star * smoothstep(0.20, 0.45, up) * (0.6 + 0.4 * sin(time * 1.4 + hash(id + 3.0) * 40.0)) * vec3(0.9, 0.92, 1.0);
        }

        // the clouds run around the sky and back, so they meet without a seam
        float across = abs(mod(around + 4.5, 6.28319) - 3.14159);
        for (int layer = 0; layer < 2; layer++) {
          float l = float(layer);
          vec2 p = vec2(across * (3.6 + l * 1.5) + l * 11.0 + time * 0.006 * (1.0 + l), up * (6.4 + l * 2.6));
          float base = 0.12 + 0.12 * noise(vec2(across * 1.7 + l * 7.0, 2.0));
          float here = fbm(p) - smoothstep(base, base + 0.16, p.y * 0.14) * 0.9;
          float soft = fwidth(here) * 1.5 + 0.002;
          float cover = smoothstep(0.46, 0.46 + soft, here) * smoothstep(-0.02, 0.03, up);
          float below = here - fbm(p - vec2(0.05, 0.24)) + smoothstep(base, base + 0.16, (p.y - 0.24) * 0.14) * 0.9;
          float edge = fwidth(below) * 1.2 + 0.002;
          vec3 tone = mix(mix(rgb(0x6a4a97), rgb(0x3f3a83), smoothstep(0.03, 0.3, up)), rgb(0xb65f8e), smoothstep(0.03, 0.03 + edge, below) * (1.0 - smoothstep(0.12, 0.36, up)));
          c = mix(c, tone, cover * 0.95);
        }
        gl_FragColor = vec4(c, 1.0);
        #include <colorspace_fragment>
      }`,
  });
  const sky = new THREE.Mesh(new THREE.SphereGeometry(180, 48, 24), material);
  sky.frustumCulled = false;
  sky.renderOrder = -10;
  return sky;
}
