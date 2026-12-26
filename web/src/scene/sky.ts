import * as THREE from "three";

/** Direction of the low sun: ahead and to the left of the takeoff point. */
export const SUN = new THREE.Vector3(-0.5, 0.13, -1).normalize();

export const NOISE = /* glsl */ `
  float hash(vec2 p) { p = fract(p * vec2(123.34, 456.21)); p += dot(p, p + 45.32); return fract(p.x * p.y); }
  float noise(vec2 p) {
    vec2 i = floor(p), f = fract(p); f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + vec2(1, 0)), f.x), mix(hash(i + vec2(0, 1)), hash(i + vec2(1, 1)), f.x), f.y);
  }
  float fbm(vec2 p) { float v = 0.0, a = 0.5; for (int i = 0; i < 5; i++) { v += a * noise(p); p = p * 2.03 + 17.1; a *= 0.5; } return v; }`;

/** Dusk as a background painter would do it: a warm horizon, stacked clouds in three tones, a flat sun. */
export function buildSky(): THREE.Mesh {
  const material = new THREE.ShaderMaterial({
    side: THREE.BackSide,
    depthWrite: false,
    uniforms: { time: { value: 0 }, sun: { value: SUN } },
    vertexShader: /* glsl */ `varying vec3 dir; void main() { dir = position; gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.0); }`,
    fragmentShader: /* glsl */ `
      varying vec3 dir; uniform vec3 sun; uniform float time;
      ${NOISE}
      vec3 rgb(int h) { return pow(vec3(float((h >> 16) & 255), float((h >> 8) & 255), float(h & 255)) / 255.0, vec3(2.2)); }
      float bank(vec2 p, float base, float rise) {
        float puff = fbm(p * vec2(1.0, 1.35));
        float bumps = 1.0 - abs(noise(p * 3.1 + 4.0) * 2.0 - 1.0);
        return puff + bumps * 0.10 - smoothstep(base, base + rise, p.y * 0.14) * 0.95;
      }
      void main() {
        vec3 d = normalize(dir);
        float up = d.y, around = atan(d.x, -d.z), toSun = dot(d, sun);
        vec3 c = mix(rgb(0xffc98a), rgb(0xf58f77), smoothstep(0.0, 0.10, up));
        c = mix(c, rgb(0xb4699a), smoothstep(0.08, 0.27, up));
        c = mix(c, rgb(0x5b4b95), smoothstep(0.22, 0.52, up));
        c = mix(c, rgb(0x27285f), smoothstep(0.45, 0.95, up));

        // the sun and two flat rings of light around it
        float ring = smoothstep(0.9873, 0.9877, toSun) * 0.10 + smoothstep(0.9934, 0.9936, toSun) * 0.14;
        c = mix(c, rgb(0xffe3a6), ring + smoothstep(0.80, 1.0, toSun) * 0.22);
        c = mix(c, rgb(0xfff3cf), smoothstep(0.9977, 0.9979, toSun));

        // first stars, high up
        vec2 cell = vec2(around * 26.0, up * 34.0), id = floor(cell);
        float star = step(0.955, hash(id)) * smoothstep(0.16, 0.04, length(fract(cell) - 0.5));
        c += star * smoothstep(0.38, 0.62, up) * (0.55 + 0.45 * sin(time * 1.4 + hash(id + 3.0) * 40.0)) * 0.8;

        // cloud banks: lit rim on the sun's side, body, shade below
        float side = around - atan(sun.x, -sun.z);
        // the clouds run around the sky and back, so they meet without a seam
        float turn = mod(around + 4.5, 6.28319) - 3.14159, across = abs(turn), way = turn < 0.0 ? -1.0 : 1.0;
        vec2 drift = vec2(time * 0.006, 0.0);
        for (int layer = 0; layer < 2; layer++) {
          float l = float(layer);
          vec2 p = vec2(across * (4.6 + l * 1.6) + 5.0 + l * 11.0, up * (6.6 + l * 2.6)) + drift * (1.0 + l);
          float high = 0.10 + 0.13 * noise(vec2(across * 1.7 + l * 7.0, 2.0)) + l * -0.03;
          float here = bank(p, high * (0.9 + l * 0.4), 0.14);
          float soft = fwidth(here) * 1.5 + 0.002;
          float cover = smoothstep(0.50, 0.50 + soft, here) * smoothstep(-0.02, 0.02, up);
          vec2 sunward = normalize(vec2(-clamp(side * 2.5, -1.0, 1.0) * way * 0.7, 0.8)) * 0.24;
          float lit = here - bank(p + sunward, high * (0.9 + l * 0.4), 0.14);
          vec3 body = mix(rgb(0xc7708f), rgb(0x8d5c9e), smoothstep(0.03, 0.32, up));
          float edge = fwidth(lit) * 1.2 + 0.002;
          vec3 tone = mix(body, rgb(0xee9489), smoothstep(0.015, 0.015 + edge, lit));
          tone = mix(tone, rgb(0xffd3a0), smoothstep(0.105, 0.105 + edge, lit));
          tone = mix(tone, rgb(0xffc48c), (1.0 - smoothstep(0.0, 0.07, up)) * 0.55);
          c = mix(c, tone, cover * (l == 0.0 ? 0.92 : 1.0));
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
