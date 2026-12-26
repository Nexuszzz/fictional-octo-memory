import * as THREE from "three";
import type { Peat } from "../live";
import { POST } from "./field";
import { dice, toon } from "./toon";

/** Small paper-doll helpers. Each one who has said yes comes along the village road to the fire post, as fast as they said. */
export function buildCrew(count: number): { root: THREE.Group; update: (peat: Peat | null, dt: number, time: number, still: boolean) => void } {
  const r = dice(3), root = new THREE.Group();
  const left = new THREE.CatmullRomCurve3([[-9.7, -9], [-9.7, -1], [-9.4, 4.6], [-6, 4.2], [-3, 3.6]].map(([x, z]) => new THREE.Vector3(x, 0, z)));
  const right = new THREE.CatmullRomCurve3([[9.8, -9], [9.8, -1], [9.4, 4.4], [5.2, 4.2], [0.5, 3.7], [-1, 3.2]].map(([x, z]) => new THREE.Vector3(x, 0, z)));
  const people = Array.from({ length: count }, (_, i) => ({
    road: i % 2 ? right : left, stand: new THREE.Vector3(POST.x + 1.0 + (i % 4) * 0.62, 0, POST.z + 0.5 + Math.floor(i / 4) * 0.6), at: 0, tall: 0.92 + r() * 0.12,
  }));
  const make = (g: THREE.BufferGeometry) => { const m = new THREE.InstancedMesh(g, toon({ color: 0xffffff }), count); m.frustumCulled = false; m.castShadow = true; root.add(m); return m; };
  const body = make(new THREE.CapsuleGeometry(0.15, 0.42, 4, 10).translate(0, 0.72, 0)), legs = make(new THREE.CylinderGeometry(0.1, 0.085, 0.5, 8).translate(0, 0.25, 0));
  const head = make(new THREE.SphereGeometry(0.155, 14, 10).translate(0, 1.27, 0)), helmet = make(new THREE.SphereGeometry(0.185, 14, 8, 0, Math.PI * 2, 0, 1.5).translate(0, 1.32, 0));
  const pump = make(new THREE.BoxGeometry(0.34, 0.3, 0.2).translate(0, 0.78, -0.26));
  const c = new THREE.Color(), o = new THREE.Object3D(), next = new THREE.Vector3(), at = new THREE.Vector3();
  people.forEach((_, i) => {
    body.setColorAt(i, c.setHex([0xe98a4a, 0xf2c04e][i % 2]));
    legs.setColorAt(i, c.setHex(0x34304f));
    head.setColorAt(i, c.setHex([0xe0ab86, 0xcf9670, 0xeec09c][i % 3]));
    helmet.setColorAt(i, c.setHex(0xe5555f));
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
        for (const m of [body, legs, head, helmet]) m.setMatrixAt(i, o.matrix);
        if (!h?.pump) { o.scale.setScalar(0); o.updateMatrix(); }
        pump.setMatrixAt(i, o.matrix);
      });
      for (const m of [body, legs, head, helmet, pump]) m.instanceMatrix.needsUpdate = true;
    },
  };
}
