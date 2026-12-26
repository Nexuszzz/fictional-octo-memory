import * as THREE from "three";
import { inkMaterial, Painter, toon } from "./toon";

const SHELL = 0xf4ecdf, TRIM = 0x55d9ed, DARK = 0x34304f, PETAL = 0xffb09a;

export type DroneModel = { root: THREE.Group; spin: (turns: number, power: number) => void };

/** Halo: a small round camera drone with a ring of light. Drawn about four times life size, or nobody would see it. */
export function buildDrone(): DroneModel {
  const root = new THREE.Group(), p = new Painter(), glow = new Painter();
  p.add(new THREE.SphereGeometry(0.17, 20, 12), SHELL, { s: [1, 0.52, 1.18] });
  p.add(new THREE.SphereGeometry(0.172, 20, 12, 0, Math.PI * 2, 0, 0.95), DARK, { y: 0.004, s: [0.98, 0.54, 1.1] }, false);
  p.box(0.1, 0.012, 0.13, TRIM, { y: 0.092, z: 0.02 }, false);
  // the eye looks ahead (-z)
  p.rod(0.062, 0.05, DARK, { z: -0.19, y: 0.005, rx: Math.PI / 2 }, 0.056, 18);
  glow.add(new THREE.SphereGeometry(0.034, 12, 8), 0xffffff, { z: -0.212, y: 0.005, s: [1, 1, 0.4] }, false);
  p.add(new THREE.SphereGeometry(0.022, 10, 8), DARK, { z: -0.222, y: 0.005, s: [1, 1, 0.5] }, false);
  for (const x of [-0.1, 0.1]) p.add(new THREE.SphereGeometry(0.018, 8, 6), PETAL, { x, y: -0.012, z: -0.158, s: [1, 0.6, 0.5] }, false); // blush
  const hubs: THREE.Vector3[] = [];
  for (const [x, z] of [[-1, -1], [1, -1], [1, 1], [-1, 1]] as const) {
    const at = new THREE.Vector3(x * 0.235, 0.045, z * 0.225);
    hubs.push(at);
    p.tube([[x * 0.09, 0.0, z * 0.09], [x * 0.17, 0.028, z * 0.165], [at.x, 0.022, at.z]], 0.02, SHELL);
    p.rod(0.034, 0.06, DARK, { x: at.x, y: 0.03, z: at.z }, 0.03, 12);
    p.add(new THREE.TorusGeometry(0.135, 0.0095, 6, 30).rotateX(Math.PI / 2), z < 0 ? TRIM : SHELL, { x: at.x, y: 0.045, z: at.z });
    for (const a of [0.4, 2.5, 4.6]) p.box(0.13, 0.008, 0.012, SHELL, { x: at.x + Math.cos(a) * 0.07, z: at.z - Math.sin(a) * 0.07, y: 0.03, ry: a }, false);
    p.rod(0.011, 0.06, DARK, { x: at.x * 0.85, y: -0.03, z: at.z * 0.85 }, 0.016, 7);
    glow.add(new THREE.SphereGeometry(0.013, 8, 6), z < 0 ? 0xbff6ff : 0xffc56f, { x: at.x * 1.02, y: 0.004, z: at.z * 1.02 }, false);
  }
  root.add(p.bake(), glow.bake(new THREE.MeshBasicMaterial({ vertexColors: true }), false));

  const blade = new THREE.Shape();
  blade.moveTo(0, -0.008);
  blade.quadraticCurveTo(0.06, -0.022, 0.122, -0.006);
  blade.quadraticCurveTo(0.128, 0.006, 0.11, 0.01);
  blade.quadraticCurveTo(0.05, 0.012, 0, 0.008);
  const bladeGeometry = new THREE.ShapeGeometry(blade).rotateX(-Math.PI / 2);
  const bladeMaterial = toon({ color: TRIM, side: THREE.DoubleSide });
  // drawn motion: two sweeping arcs instead of a grey blur
  const blur = new THREE.ShaderMaterial({
    transparent: true, depthWrite: false, side: THREE.DoubleSide, uniforms: { power: { value: 0 } },
    vertexShader: "varying vec2 at; void main() { at = position.xz / 0.128; gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.0); }",
    fragmentShader: /* glsl */ `varying vec2 at; uniform float power;
      void main() {
        float r = length(at), a = atan(at.y, at.x), sweep = fract(a / 3.14159 + 1.0);
        float arc = step(r, 1.0) * step(0.30, r) * (0.10 + 0.55 * step(sweep, 0.34) * step(0.55, r) + 0.3 * step(sweep, 0.2) * step(r, 0.52));
        gl_FragColor = vec4(0.80, 0.97, 1.0, arc * power);
      }`,
  });
  const disc = new THREE.CircleGeometry(0.128, 28).rotateX(-Math.PI / 2);
  const rotors = hubs.map((at, i) => {
    const rotor = new THREE.Group();
    rotor.position.copy(at).y += 0.022;
    const blades = [0, Math.PI].map((a) => { const m = new THREE.Mesh(bladeGeometry, bladeMaterial); m.rotation.y = a; rotor.add(m); return m; });
    rotor.add(new THREE.Mesh(disc, blur));
    rotor.rotation.y = i;
    root.add(rotor);
    return { rotor, blades, way: i % 2 ? 1 : -1 };
  });
  return {
    root,
    spin(turns, power) {
      blur.uniforms.power.value = Math.max(0, power * 1.4 - 0.4);
      for (const { rotor, blades, way } of rotors) {
        rotor.rotation.y += way * turns;
        for (const b of blades) b.visible = power < 0.75;
      }
    },
  };
}

export { inkMaterial };
