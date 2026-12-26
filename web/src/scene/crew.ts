import * as THREE from "three";
import { mergeGeometries } from "three/examples/jsm/utils/BufferGeometryUtils.js";
import type { Peat } from "../live";
import { POST } from "./field";
import { dice, hull, inkMaterial, place, toon } from "./toon";

const WHITE = 0xffffff, BOOT = 0x2b2547, TROUSERS = 0x3d3763, BAND = 0xf3f0a8, RED = 0xe5555f, DARK_RED = 0xb23c55, HAIR = 0x2a2040, NIGHT = 0x1d1638, BROWN = 0x8a4b3a, BLUSH = 0xe98a86;

/** One volunteer, drawn like an anime figure: large head, large eyes, hair, a helmet with a brim, and an ink line around it. Looks toward +z. */
function volunteer(): Record<"coat" | "skin" | "kit" | "face" | "line", THREE.BufferGeometry> {
  const part = (g: THREE.BufferGeometry, color: number, at: Parameters<typeof place>[0]) => {
    const c = new THREE.Color(color), n = g.getAttribute("position").count, colors = new Float32Array(n * 3);
    for (let i = 0; i < n; i++) c.toArray(colors, i * 3);
    return g.applyMatrix4(place(at)).setAttribute("color", new THREE.BufferAttribute(colors, 3));
  };
  const ball = (r: number, w = 18, h = 14) => new THREE.SphereGeometry(r, w, h), limb = (r: number, l: number) => new THREE.CapsuleGeometry(r, l, 4, 10), ring = (r: number, h: number) => new THREE.CylinderGeometry(r, r, h, 18), sides = [-1, 1];
  const coat = [part(new THREE.CylinderGeometry(0.135, 0.185, 0.42, 16), WHITE, { y: 0.66 }), part(ball(0.138), WHITE, { y: 0.86, s: [1, 0.5, 1] }), ...sides.map((x) => part(limb(0.052, 0.22), WHITE, { x: x * 0.2, y: 0.71, rz: x * 0.34 }))];
  const skin = [part(ball(0.25, 24, 18), WHITE, { y: 1.13, s: [1, 0.94, 0.96] }), ...sides.map((x) => part(ball(0.056), WHITE, { x: x * 0.262, y: 0.545 })), ...sides.map((x) => part(ball(0.05), WHITE, { x: x * 0.245, y: 1.1 }))];
  const kit = [
    ...sides.map((x) => part(new THREE.CylinderGeometry(0.075, 0.07, 0.3, 12), TROUSERS, { x: x * 0.085, y: 0.32 })), ...sides.map((x) => part(limb(0.08, 0.07), BOOT, { x: x * 0.09, y: 0.1, z: 0.035, rx: 1.57, s: [1, 1, 1.05] })),
    part(ring(0.183, 0.045), BAND, { y: 0.56 }), part(ring(0.166, 0.03), BAND, { y: 0.7 }),
    part(new THREE.SphereGeometry(0.268, 20, 14, 0, Math.PI * 2, 0, 1.9), HAIR, { y: 1.15, z: -0.022, rx: -0.62 }),
    ...[-0.15, -0.08, 0, 0.08, 0.15].map((x, i) => part(new THREE.ConeGeometry(0.05, 0.13, 8), HAIR, { x, y: 1.235, z: 0.222 - Math.abs(x) * 0.42, rx: 3.0, rz: (i - 2) * 0.12 })),
    part(new THREE.SphereGeometry(0.285, 22, 12, 0, Math.PI * 2, 0, 1.5), RED, { y: 1.24 }), part(new THREE.CylinderGeometry(0.335, 0.345, 0.028, 24), DARK_RED, { y: 1.262, z: 0.02 }), part(new THREE.BoxGeometry(0.06, 0.05, 0.56), BAND, { y: 1.497, s: [1, 1, 0.55] }),
  ];
  const face = sides.flatMap((x) => [
    part(ball(1), NIGHT, { x: x * 0.093, y: 1.105, z: 0.222, ry: x * 0.36, s: [0.043, 0.066, 0.018] }), part(ball(1), BROWN, { x: x * 0.095, y: 1.083, z: 0.231, ry: x * 0.36, s: [0.029, 0.034, 0.014] }),
    part(ball(1), WHITE, { x: x * 0.093 - 0.012, y: 1.132, z: 0.239, s: [0.016, 0.02, 0.008] }), part(ball(1), WHITE, { x: x * 0.093 + 0.016, y: 1.078, z: 0.242, s: [0.008, 0.01, 0.006] }),
    part(ball(1), HAIR, { x: x * 0.095, y: 1.19, z: 0.221, ry: x * 0.36, rz: x * 0.14, s: [0.05, 0.01, 0.014] }), part(ball(1), BLUSH, { x: x * 0.15, y: 1.035, z: 0.19, ry: x * 0.66, s: [0.034, 0.016, 0.01] }),
  ]).concat(part(ball(1), DARK_RED, { y: 1.012, z: 0.224, rx: 0.4, s: [0.026, 0.014, 0.008] }));
  const join = (all: THREE.BufferGeometry[]) => mergeGeometries(all)!;
  return { coat: join(coat), skin: join(skin), kit: join(kit), face: join(face), line: join([...coat, ...skin.slice(0, 3), ...kit].map(hull)) };
}

/** Small paper-doll helpers. Each one who has said yes comes along the village road to the fire post, as fast as they said. */
export function buildCrew(count: number): { root: THREE.Group; update: (peat: Peat | null, dt: number, time: number, still: boolean) => void } {
  const r = dice(3), root = new THREE.Group();
  const left = new THREE.CatmullRomCurve3([[-26.9, -17], [-22, -4], [-14, 3.2], [-6, 3.9], [-3, 3.6]].map(([x, z]) => new THREE.Vector3(x, 0, z)));
  const right = new THREE.CatmullRomCurve3([[27, -17], [23, -5], [14.5, 3], [5.2, 4.2], [0.5, 3.7], [-1, 3.2]].map(([x, z]) => new THREE.Vector3(x, 0, z)));
  const people = Array.from({ length: count }, (_, i) => ({
    road: i % 2 ? right : left, stand: new THREE.Vector3(POST.x + 1.0 + (i % 4) * 0.62, 0, POST.z + 0.5 + Math.floor(i / 4) * 0.6), at: 0, tall: 0.92 + r() * 0.12,
  }));
  const make = (g: THREE.BufferGeometry, m: THREE.Material = toon({ color: 0xffffff, vertexColors: true })) => { const mesh = new THREE.InstancedMesh(g, m, count); mesh.frustumCulled = false; mesh.castShadow = true; root.add(mesh); return mesh; };
  const figure = volunteer(), coat = make(figure.coat), skin = make(figure.skin), kit = make(figure.kit), face = make(figure.face, new THREE.MeshBasicMaterial({ vertexColors: true })), line = make(figure.line, inkMaterial(0.8)), parts = [coat, skin, kit, face, line];
  line.castShadow = face.castShadow = false;
  const pump = make(new THREE.BoxGeometry(0.34, 0.34, 0.18).translate(0, 0.68, -0.27), toon({ color: 0xffffff }));
  const c = new THREE.Color(), o = new THREE.Object3D(), next = new THREE.Vector3(), at = new THREE.Vector3();
  people.forEach((_, i) => {
    coat.setColorAt(i, c.setHex([0xe98a4a, 0xf2c04e][i % 2]));
    skin.setColorAt(i, c.setHex([0xf0bd98, 0xd9a27a, 0xf7d0b0][i % 3]));
    pump.setColorAt(i, c.setHex(0x55d9ed));
  });
  return {
    root,
    update(peat, dt, time, still) {
      people.forEach((p, i) => {
        const h = peat?.crew[i], on = h?.status === "coming";
        const goal = on && h.said !== null ? 1 - Math.min(1, (h.minutes ?? 0) / Math.max(1, h.said)) : 0;
        p.at = on ? p.at + (goal - p.at) * (still ? 1 : Math.min(1, dt * 0.9)) : 0;
        const t = Math.min(1, p.at), there = t > 0.985, walking = on && !there && !still;
        if (there) at.copy(p.stand);
        else { p.road.getPointAt(t, at); p.road.getPointAt(Math.min(1, t + 0.02), next); }
        o.position.copy(at);
        o.position.y = walking ? Math.abs(Math.sin(time * 9 + i)) * 0.08 : 0;
        o.rotation.set(walking ? 0.12 : 0, there ? Math.PI + Math.sin(i * 3.1) * 0.6 : Math.atan2(next.x - at.x, next.z - at.z), there && !still ? Math.sin(time * 1.3 + i) * 0.025 : 0, "YXZ");
        o.scale.setScalar(on ? p.tall : 0);
        o.updateMatrix();
        for (const m of parts) m.setMatrixAt(i, o.matrix);
        if (!h?.pump) { o.scale.setScalar(0); o.updateMatrix(); }
        pump.setMatrixAt(i, o.matrix);
      });
      for (const m of [...parts, pump]) m.instanceMatrix.needsUpdate = true;
    },
  };
}
