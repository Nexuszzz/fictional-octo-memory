import * as THREE from "three";
import { dice, toon } from "./toon";
import data from "../../../bridge/land.json";

/** A peat fire: a few low flames, and much smoke that creeps out of the ground and drifts away with the wind. */
export function buildFire(at: THREE.Vector3): { root: THREE.Group; tick: (time: number) => void } {
  const root = new THREE.Group(), r = dice(5), holes = data.things.find((t) => t.id === "holes")!, toward = ((data.wind_from + 180) * Math.PI) / 180;
  const pit = new THREE.Vector3(holes.x / 100 - at.x, 0, -holes.y / 100 - at.z);

  const spots: [number, number, number, number][] = [];
  for (let i = 0; i < 13; i++) spots.push([(r() - 0.5) * 1.5, 0.02, (r() - 0.5) * 1.0, 0.3 + r() * 0.3]);
  for (let i = 0; i < 4; i++) spots.push([-1.9 + r() * 1.0, 0.0, -0.5 + r() * 0.7, 0.18 + r() * 0.14]);
  const quad = new THREE.InstancedBufferGeometry().copy(new THREE.PlaneGeometry(1, 1.7).translate(0, 0.62, 0) as unknown as THREE.InstancedBufferGeometry);
  quad.instanceCount = spots.length;
  quad.setAttribute("spot", new THREE.InstancedBufferAttribute(new Float32Array(spots.flat()), 4));
  const flames = new THREE.Mesh(quad, new THREE.ShaderMaterial({
    side: THREE.DoubleSide, transparent: true, depthWrite: false, uniforms: { time: { value: 0 } },
    vertexShader: /* glsl */ `
      attribute vec4 spot; varying vec2 at; varying float seed;
      void main() {
        at = uv; seed = fract(spot.x * 7.31 + spot.z * 3.77 + spot.w * 5.1);
        vec4 middle = modelViewMatrix * vec4(spot.xyz, 1.0), top = modelViewMatrix * vec4(spot.xyz + vec3(0.0, 1.0, 0.0), 1.0);
        vec2 upward = normalize((top - middle).xy + vec2(0.0, 0.0001));
        vec2 side = vec2(upward.y, -upward.x);
        middle.xy += (side * position.x + upward * position.y) * spot.w;
        gl_Position = projectionMatrix * middle;
      }`,
    fragmentShader: /* glsl */ `
      varying vec2 at; varying float seed; uniform float time;
      vec3 rgb(int h) { return pow(vec3(float((h >> 16) & 255), float((h >> 8) & 255), float(h & 255)) / 255.0, vec3(2.2)); }
      void main() {
        float t = floor((time * 1.0 + seed * 9.0) * 11.0) / 11.0; // drawn on twos, like cel animation
        float y = at.y, sway = sin(y * 5.2 - t * 7.5 + seed * 20.0) * 0.15 * y + sin(y * 11.0 - t * 12.0 + seed * 7.0) * 0.05 * y;
        float x = abs(at.x - 0.5 + sway) * 2.0, tall = 0.80 + 0.17 * sin(t * 6.3 + seed * 30.0);
        float body = pow(max(0.0, 1.0 - y / tall), 0.62) * smoothstep(-0.05, 0.22, y) * 0.94;
        float in_ = body - x;
        if (in_ < 0.0) discard;
        vec3 c = rgb(0xe8413a);
        c = mix(c, rgb(0xff8a2b), step(0.13, in_ + (0.35 - y) * 0.10));
        c = mix(c, rgb(0xffd35c), step(0.34, in_ + (0.35 - y) * 0.22));
        c = mix(c, rgb(0xfff6cf), step(0.60, in_ + (0.25 - y) * 0.35));
        gl_FragColor = vec4(c, 1.0);
        #include <colorspace_fragment>
      }`,
  }));
  flames.frustumCulled = false;
  flames.renderOrder = 8; // above the search area

  const puffs = 64, smoke = new THREE.InstancedMesh(new THREE.IcosahedronGeometry(1, 2), toon({ color: 0xffffff }), puffs);
  smoke.frustumCulled = false;
  const phase = Array.from({ length: puffs }, (_, i) => {
    const from = i % 3 ? new THREE.Vector3((r() - 0.5) * 1.3, 0.1, (r() - 0.5) * 0.9) : pit.clone().add(new THREE.Vector3((r() - 0.5) * 0.9, 0.05, (r() - 0.5) * 0.8));
    return { start: i / puffs, from, turn: r() * 6, size: (i % 3 ? 0.3 : 0.17) + r() * 0.2, wide: (r() - 0.5) * 0.9 };
  });
  const hot = new THREE.Color(0xd9a08c), warm = new THREE.Color(0xa99cb0), cold = new THREE.Color(0x8783ab), o = new THREE.Object3D(), color = new THREE.Color();

  const glow = new THREE.PointLight(0xff7a30, 6, 6, 1.4), low = new THREE.PointLight(0xff9440, 2, 2.6, 1.4);
  glow.position.set(0, 0.45, 0.75);
  low.position.copy(pit).setY(0.32);
  root.add(smoke, flames, glow, low);
  root.position.copy(at);
  return {
    root,
    tick(time) {
      (flames.material as THREE.ShaderMaterial).uniforms.time.value = time;
      const flicker = 0.84 + 0.1 * Math.sin(Math.floor(time * 11) * 2.3) + 0.06 * Math.sin(time * 5);
      glow.intensity = 6 * flicker;
      low.intensity = 2 * (0.8 + 0.2 * Math.sin(time * 1.7));
      phase.forEach((p, i) => {
        const life = (p.start + time * 0.03) % 1, far = life ** 1.25 * 9.5, side = p.wide * far * 0.28 + Math.sin(life * 6 + p.turn) * 0.2;
        o.position.set(p.from.x + Math.sin(toward) * far + Math.cos(toward) * side, p.from.y + life ** 0.8 * 4.2, p.from.z - Math.cos(toward) * far + Math.sin(toward) * side);
        o.rotation.set(p.turn, time * 0.12 + p.turn, 0);
        o.scale.setScalar(p.size * (0.3 + life * 3.1) * Math.min(1, life * 10) * Math.min(1, (1 - life) * 3.2));
        o.updateMatrix();
        smoke.setMatrixAt(i, o.matrix);
        smoke.setColorAt(i, life < 0.1 ? color.copy(hot).lerp(warm, life / 0.1) : color.copy(warm).lerp(cold, Math.min(1, (life - 0.1) / 0.45)));
      });
      smoke.instanceMatrix.needsUpdate = true;
      if (smoke.instanceColor) smoke.instanceColor.needsUpdate = true;
    },
  };
}
