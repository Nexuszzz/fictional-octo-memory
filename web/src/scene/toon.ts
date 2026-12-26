import * as THREE from "three";
import { mergeGeometries, mergeVertices } from "three/addons/utils/BufferGeometryUtils.js";

/** The painter's rules of this world: three flat light steps, violet ink lines, violet haze far away. */
export const INK = 0x140f2c;
export const HAZE = new THREE.Color(0x4a3f7d);

const ramp = new THREE.DataTexture(new Uint8Array([96, 96, 168, 255]), 4, 1, THREE.RedFormat);
ramp.minFilter = ramp.magFilter = THREE.NearestFilter;
ramp.needsUpdate = true;

export const toon = (options: THREE.MeshToonMaterialParameters = {}) => new THREE.MeshToonMaterial({ gradientMap: ramp, ...options });

/** Lines stay about equally thick on screen, like a pen, and fade into the haze. */
export const inkMaterial = (thickness = 1) =>
  new THREE.ShaderMaterial({
    side: THREE.BackSide,
    uniforms: { ink: { value: new THREE.Color(INK) }, haze: { value: HAZE }, thickness: { value: thickness } },
    vertexShader: /* glsl */ `
      uniform float thickness; varying float far;
      void main() {
        #ifdef USE_INSTANCING
          mat4 one = instanceMatrix;
        #else
          mat4 one = mat4(1.0);
        #endif
        vec4 seen = modelViewMatrix * one * vec4(position, 1.0);
        far = -seen.z;
        float width = clamp(far * 0.0021, 0.0035, 0.03) * thickness;
        seen.xyz += normalize(normalMatrix * mat3(one) * normal + 1e-6) * width;
        gl_Position = projectionMatrix * seen;
      }`,
    fragmentShader: /* glsl */ `
      uniform vec3 ink, haze; varying float far;
      void main() {
        gl_FragColor = vec4(mix(ink, haze, smoothstep(16.0, 60.0, far) * 0.8), 1.0);
        #include <colorspace_fragment>
      }`,
  });

/** A copy of the geometry with shared corners, so that the ink line has no gaps at hard edges. */
export function hull(geometry: THREE.BufferGeometry): THREE.BufferGeometry {
  const bare = new THREE.BufferGeometry();
  bare.setAttribute("position", geometry.getAttribute("position").clone());
  if (geometry.index) bare.setIndex(geometry.index.clone());
  const merged = mergeVertices(bare, 1e-3);
  merged.computeVertexNormals();
  return merged;
}

type At = { x?: number; y?: number; z?: number; rx?: number; ry?: number; rz?: number; s?: number | [number, number, number] };

export function place({ x = 0, y = 0, z = 0, rx = 0, ry = 0, rz = 0, s = 1 }: At): THREE.Matrix4 {
  const scale = typeof s === "number" ? new THREE.Vector3(s, s, s) : new THREE.Vector3(...s);
  return new THREE.Matrix4().compose(new THREE.Vector3(x, y, z), new THREE.Quaternion().setFromEuler(new THREE.Euler(rx, ry, rz, "YXZ")), scale);
}

/** Collects painted parts and bakes them into two meshes: the paint and its ink. */
export class Painter {
  private paint: THREE.BufferGeometry[] = [];
  private lines: THREE.BufferGeometry[] = [];
  private stack = [new THREE.Matrix4()];

  /** Everything added inside ``draw`` is placed relative to ``at``. */
  group(at: At, draw: () => void) {
    this.stack.push(this.stack[this.stack.length - 1].clone().multiply(place(at)));
    draw();
    this.stack.pop();
  }

  add(geometry: THREE.BufferGeometry, color: number, at: At = {}, ink = true) {
    const g = (geometry.index ? geometry.toNonIndexed() : geometry.clone()).applyMatrix4(this.stack[this.stack.length - 1].clone().multiply(place(at)));
    for (const name of Object.keys(g.attributes)) if (name !== "position" && name !== "normal") g.deleteAttribute(name);
    if (!g.getAttribute("normal")) g.computeVertexNormals();
    const c = new THREE.Color(color), n = g.getAttribute("position").count, colors = new Float32Array(n * 3);
    for (let i = 0; i < n; i++) c.toArray(colors, i * 3);
    g.setAttribute("color", new THREE.BufferAttribute(colors, 3));
    this.paint.push(g);
    if (ink) this.lines.push(hull(g));
  }

  box(w: number, h: number, d: number, color: number, at: At = {}, ink = true) { this.add(new THREE.BoxGeometry(w, h, d), color, at, ink); }
  rod(r: number, length: number, color: number, at: At = {}, r2 = r, sides = 8, ink = true) { this.add(new THREE.CylinderGeometry(r2, r, length, sides), color, at, ink); }
  tube(points: [number, number, number][], r: number, color: number, at: At = {}, ink = true) {
    const curve = new THREE.CatmullRomCurve3(points.map((p) => new THREE.Vector3(...p)));
    this.add(new THREE.TubeGeometry(curve, points.length * 5, r, 7), color, at, ink);
  }

  bake(material: THREE.Material = toon({ vertexColors: true }), shadows = true): THREE.Group {
    const group = new THREE.Group();
    const paint = new THREE.Mesh(mergeGeometries(this.paint), material);
    paint.castShadow = paint.receiveShadow = shadows;
    group.add(paint);
    if (this.lines.length) group.add(new THREE.Mesh(mergeGeometries(this.lines), inkMaterial()));
    return group;
  }
}

/** The same "random" field on every computer. */
export function dice(seed: number) {
  return () => {
    seed = (seed + 0x6d2b79f5) | 0;
    let t = Math.imul(seed ^ (seed >>> 15), 1 | seed);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}
