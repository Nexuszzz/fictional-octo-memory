import * as THREE from "three";
import type { Peat } from "../live";
import { HOMES, SCALE } from "./field";

const SEES = new THREE.Color(0x55d9ed), SMELLS = new THREE.Color(0xffc56f), LONG = 25;

/** What every phone call adds: a line from the home toward the smoke, and the search area where the lines cross. */
export function buildSights(): { root: THREE.Group; area: THREE.Vector3; update: (peat: Peat | null, dt: number, time: number, still: boolean, faint: boolean) => void } {
  const root = new THREE.Group();
  const beams = HOMES.map((h) => {
    const uniforms = { color: { value: SEES.clone() }, spread: { value: 0.2 }, reach: { value: 0 }, time: { value: 0 }, line: { value: 1 }, strength: { value: 1 } };
    const fan = new THREE.Mesh(
      new THREE.PlaneGeometry(1, 1, 1, 24).translate(0, 0.5, 0).rotateX(-Math.PI / 2), // from the home (z = 0) away to -z
      new THREE.ShaderMaterial({
        transparent: true, depthWrite: false, side: THREE.DoubleSide, uniforms,
        vertexShader: /* glsl */ `
          uniform float spread; varying vec2 at; varying float far, side;
          void main() {
            at = vec2(position.x * 2.0, -position.z); far = at.y * ${LONG.toFixed(1)};
            vec3 p = vec3(position.x * 2.0 * (0.12 + far * tan(spread)), 0.0, -far);
            side = p.x;
            gl_Position = projectionMatrix * modelViewMatrix * vec4(p, 1.0);
          }`,
        fragmentShader: /* glsl */ `
          uniform vec3 color; uniform float reach, time, line, spread, strength; varying vec2 at; varying float far, side;
          void main() {
            if (at.y > reach) discard;
            float across = abs(side), edge = across / (0.12 + far * tan(spread));
            float fade = smoothstep(1.0, 0.45, at.y) * smoothstep(0.0, 0.03, at.y);
            float core = line * smoothstep(0.075, 0.045, across), pulse = line * step(across, 0.14) * step(0.86, fract(far * 0.16 - time * 0.55));
            float wash = max(0.0, 1.0 - edge) * mix(0.13, 0.22, line) + 0.03, tip = line * smoothstep(reach - 0.02, reach, at.y) * step(reach, 0.995);
            float a = max(max(core * 0.95, pulse), max(wash, tip)) * fade;
            gl_FragColor = vec4(color, a * strength);
            #include <colorspace_fragment>
          }`,
      }),
    );
    fan.position.set(h.x, 0.34, h.z);
    fan.frustumCulled = false;
    fan.renderOrder = 5;
    root.add(fan);
    return { n: h.n, fan, uniforms };
  });

  const ringMaterial = new THREE.ShaderMaterial({
    transparent: true, depthWrite: false, uniforms: { time: { value: 0 }, sure: { value: 0 }, strength: { value: 1 } },
    vertexShader: /* glsl */ `varying vec2 at; void main() { at = position.xz; gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.0); }`,
    fragmentShader: /* glsl */ `
      varying vec2 at; uniform float time, sure, strength;
      void main() {
        float d = length(at), w = fwidth(d) * 2.2, angle = atan(at.y, at.x);
        if (d > 1.0) discard;
        float edge = smoothstep(1.0 - w * 2.0, 1.0 - w * 1.6, d) * max(sure, step(0.5, fract(angle * 5.093 + time * 0.12)));
        float wave = smoothstep(0.045, 0.0, abs(d - fract(time * 0.32))) * 0.4 * (1.0 - d);
        float a = max(edge, (0.07 + 0.04 * sure + wave) * strength);
        gl_FragColor = vec4(mix(vec3(0.33, 0.70, 0.84), vec3(1.0, 1.0, 1.0), edge * 0.75), a);
        #include <colorspace_fragment>
      }`,
  });
  const ring = new THREE.Mesh(new THREE.CircleGeometry(1, 72).rotateX(-Math.PI / 2), ringMaterial);
  ring.position.y = 0.42;
  ring.renderOrder = 6;
  root.add(ring);

  const area = new THREE.Vector3(), seen = { size: 0, strength: 1 };
  return {
    root,
    area,
    update(peat, dt, time, still, faint) {
      const ease = still ? 1 : Math.min(1, dt * 2.2);
      seen.strength += ((faint ? 0.22 : 1) - seen.strength) * ease; // while the drone flies, the ground matters more than the map
      ringMaterial.uniforms.strength.value = seen.strength;
      for (const b of beams) {
        const h = peat?.homes.find((x) => x.n === b.n), on = h && h.toward !== null;
        b.uniforms.time.value = still ? 0 : time;
        b.uniforms.strength.value = seen.strength;
        b.uniforms.reach.value += ((on ? 1 : 0) - b.uniforms.reach.value) * (on ? ease : 1);
        b.fan.visible = b.uniforms.reach.value > 0.01;
        if (!on) continue;
        const eyes = h.status === "sees";
        b.uniforms.color.value.copy(eyes ? SEES : SMELLS);
        b.uniforms.spread.value = (Math.min(h.spread ?? 14, eyes ? 9 : 26) * Math.PI) / 180;
        b.uniforms.line.value = eyes ? 1 : 0;
        b.fan.rotation.y = (-h.toward! * Math.PI) / 180;
      }
      ring.visible = peat !== null;
      if (!peat) { seen.size = 0; return; }
      const goal = new THREE.Vector3(peat.fix.x / SCALE, 0, -peat.fix.y / SCALE), size = peat.fix.radius / SCALE;
      if (!seen.size) { area.copy(goal); seen.size = size; }
      area.lerp(goal, ease);
      seen.size += (size - seen.size) * ease;
      ring.position.set(area.x, 0.42, area.z);
      ring.scale.set(seen.size, 1, seen.size);
      ringMaterial.uniforms.time.value = still ? 0 : time;
      ringMaterial.uniforms.sure.value += ((peat.fix.sure ? 1 : 0) - ringMaterial.uniforms.sure.value) * ease;
    },
  };
}
