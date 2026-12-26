import * as THREE from "three";
import { dice, toon } from "./toon";

/** Drawn fire: flat tongues in three colours, round smoke lit from below, sparks. ``at`` is the front of the burning home. */
export function buildFire(at: THREE.Vector3): { root: THREE.Group; tick: (time: number) => void } {
  const root = new THREE.Group(), r = dice(5);

  // where flames come out: windows and door at the front, then the roof
  const spots: [number, number, number, number][] = [];
  for (const [y, z, s] of [[0.9, -0.95, 1.05], [1.25, 0.75, 0.95], [3.05, -0.8, 1.15], [3.0, 0.75, 1.2]] as const) for (let i = 0; i < 3; i++) spots.push([0.05 + r() * 0.2, y + r() * 0.2, z + (r() - 0.5) * 0.55, s * (0.8 + r() * 0.45)]);
  for (let i = 0; i < 20; i++) spots.push([-0.35 - r() * 2.7, 4.0 + r() * 0.5, (r() - 0.5) * 2.9, 1.5 + r() * 1.35]);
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
  flames.renderOrder = 3;

  const puffs = 46, smoke = new THREE.InstancedMesh(new THREE.IcosahedronGeometry(1, 2), toon({ color: 0xffffff }), puffs);
  smoke.frustumCulled = false;
  const phase = Array.from({ length: puffs }, (_, i) => ({ start: i / puffs, x: -0.6 - r() * 2.2, z: (r() - 0.5) * 2.2, turn: r() * 6, size: 0.85 + r() * 0.75 }));
  const hot = new THREE.Color(0xff8b4a), warm = new THREE.Color(0x7d4468), cold = new THREE.Color(0x433d73), o = new THREE.Object3D(), color = new THREE.Color();

  const sparks = new THREE.Points(
    new THREE.BufferGeometry().setAttribute("position", new THREE.Float32BufferAttribute(Array.from({ length: 70 }, () => [-r() * 3, r(), (r() - 0.5) * 3]).flat(), 3)),
    new THREE.ShaderMaterial({
      transparent: true, depthWrite: false, uniforms: { time: { value: 0 } },
      vertexShader: /* glsl */ `uniform float time; varying float life;
        void main() {
          life = fract(position.y + time * (0.10 + fract(position.x * 13.7) * 0.10));
          vec3 p = vec3(position.x + sin(life * 9.0 + position.z * 5.0) * 0.5 + life * 1.4, 3.2 + life * 6.5, position.z + cos(life * 7.0 + position.x * 4.0) * 0.5);
          vec4 seen = modelViewMatrix * vec4(p, 1.0);
          gl_Position = projectionMatrix * seen; gl_PointSize = (1.0 - life) * 95.0 / -seen.z + 1.0;
        }`,
      fragmentShader: /* glsl */ `varying float life; void main() { vec2 d = abs(gl_PointCoord - 0.5); if (d.x + d.y > 0.5) discard; gl_FragColor = vec4(1.0, 0.72 - life * 0.4, 0.28, 1.0 - life); }`,
    }),
  );
  sparks.frustumCulled = false;

  const glow = new THREE.PointLight(0xff7a30, 60, 17, 1.5), low = new THREE.PointLight(0xff9440, 22, 9, 1.5);
  glow.position.set(1.0, 4.6, 0);
  low.position.set(1.3, 1.5, 0.1);
  root.add(smoke, flames, sparks, glow, low);
  root.position.copy(at);
  return {
    root,
    tick(time) {
      (flames.material as THREE.ShaderMaterial).uniforms.time.value = (sparks.material as THREE.ShaderMaterial).uniforms.time.value = time;
      const flicker = 0.86 + 0.09 * Math.sin(Math.floor(time * 11) * 2.3) + 0.05 * Math.sin(time * 5);
      glow.intensity = 60 * flicker;
      low.intensity = 22 * flicker;
      phase.forEach((p, i) => {
        const life = (p.start + time * 0.045) % 1, rise = life ** 0.8;
        o.position.set(p.x + rise * 4.6 + Math.sin(life * 7 + p.turn) * 0.35, 4.9 + rise * 13, p.z - rise * 1.5);
        o.rotation.set(p.turn, time * 0.15 + p.turn, 0);
        o.scale.setScalar(p.size * (0.35 + rise * 2.1) * Math.min(1, life * 9) * Math.min(1, (1 - life) * 4));
        o.updateMatrix();
        smoke.setMatrixAt(i, o.matrix);
        smoke.setColorAt(i, life < 0.16 ? color.copy(hot).lerp(warm, life / 0.16) : color.copy(warm).lerp(cold, Math.min(1, (life - 0.16) / 0.3)));
      });
      smoke.instanceMatrix.needsUpdate = true;
      if (smoke.instanceColor) smoke.instanceColor.needsUpdate = true;
    },
  };
}
