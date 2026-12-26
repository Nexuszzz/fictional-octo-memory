import * as THREE from "three";
import data from "../../../bridge/alley.json";
import type { HomeState } from "../live";
import { HOMES, MEETING } from "./alley";
import { dice, toon } from "./toon";

type Person = { home: number; member: number; path: THREE.Vector3[]; length: number; gone: number; pace: number; tall: number };

/** Small paper-doll neighbours. One runs out for every person that somebody has said is out; nobody else is drawn. */
export function buildPeople(): { root: THREE.Group; update: (homes: HomeState[] | null, dt: number, time: number, still: boolean) => void } {
  const r = dice(3), root = new THREE.Group(), people: Person[] = [];
  const fire = HOMES.find((h) => h.n === data.fire)!;
  let near = 0, far = 0;
  for (const h of HOMES) for (let k = 0; k < h.people; k++) {
    const door = new THREE.Vector3(h.side * 1.45, 0, h.z + (r() - 0.5) * 0.5), lane = (r() - 0.5) * 1.1, behind = h.z < fire.z; // nobody runs past the fire
    const spot = behind ? new THREE.Vector3(-0.9 + (far % 4) * 0.6, 0, -23.6 - Math.floor(far++ / 4) * 0.6) : new THREE.Vector3(MEETING.x - 2.1 + (near % 7) * 0.62 + r() * 0.2, 0, MEETING.z - 1.2 + Math.floor(near++ / 7) * 0.62);
    const path = [door, new THREE.Vector3(lane, 0, h.z + (behind ? -0.8 : 0.8)), new THREE.Vector3(lane * 0.8, 0, behind ? -23 : 0.4), spot];
    people.push({ home: h.n, member: k, path, length: path.slice(1).reduce((sum, p, i) => sum + p.distanceTo(path[i]), 0), gone: 0, pace: 2.6 + r() * 0.9, tall: k > 1 ? 0.68 + r() * 0.2 : 0.95 + r() * 0.1 });
  }
  const make = (g: THREE.BufferGeometry, m = toon({ color: 0xffffff })) => { const i = new THREE.InstancedMesh(g, m, people.length); i.frustumCulled = false; i.castShadow = true; root.add(i); return i; };
  const body = make(new THREE.CapsuleGeometry(0.15, 0.42, 4, 10).translate(0, 0.72, 0)), legs = make(new THREE.CylinderGeometry(0.1, 0.085, 0.5, 8).translate(0, 0.25, 0));
  const head = make(new THREE.SphereGeometry(0.155, 14, 10).translate(0, 1.27, 0)), hair = make(new THREE.SphereGeometry(0.17, 14, 8, 0, Math.PI * 2, 0, 1.75).translate(0, 1.3, -0.015));
  const cloth = [0xe8695a, 0x4f8fd0, 0xf2c04e, 0x6fb07a, 0xd58fc0, 0xf3ecea, 0x8a6fc0], c = new THREE.Color(), o = new THREE.Object3D(), at = new THREE.Vector3(), next = new THREE.Vector3();
  people.forEach((_, i) => {
    body.setColorAt(i, c.setHex(cloth[Math.floor(r() * cloth.length)]));
    legs.setColorAt(i, c.setHex([0x34304f, 0x4b5590, 0x6a5a7a][Math.floor(r() * 3)]));
    head.setColorAt(i, c.setHex([0xe0ab86, 0xcf9670, 0xeec09c][Math.floor(r() * 3)]));
    hair.setColorAt(i, c.setHex([0x272244, 0x3a2a48, 0xb9b4cc][Math.floor(r() * 2.3)]));
  });
  const along = (p: Person, d: number, out: THREE.Vector3) => {
    let i = 0;
    while (i < p.path.length - 2 && d > p.path[i].distanceTo(p.path[i + 1])) d -= p.path[i].distanceTo(p.path[++i - 1]);
    const step = p.path[i].distanceTo(p.path[i + 1]);
    return out.copy(p.path[i]).lerp(p.path[i + 1], Math.min(1, d / step));
  };
  return {
    root,
    update(homes, dt, time, still) {
      people.forEach((p, i) => {
        const h = homes?.find((x) => x.n === p.home);
        const known = h && (h.status === "out" || ((h.status === "inside" || h.status === "help") && h.inside !== null && h.inside < h.people));
        const out = known && p.member < h.people - (h.inside ?? 0);
        p.gone = out ? (still ? p.length : Math.min(p.length, p.gone + p.pace * dt)) : 0;
        const running = p.gone > 0 && p.gone < p.length;
        along(p, p.gone, at);
        along(p, Math.min(p.length, p.gone + 0.2), next);
        o.position.copy(at);
        if (running) { o.position.y = Math.abs(Math.sin(time * 11 + i)) * 0.09; o.rotation.set(0.16, Math.atan2(next.x - at.x, next.z - at.z), 0, "YXZ"); }
        else o.rotation.set(0, p.path[3].z < 0 ? 0 : Math.PI + Math.sin(i * 3.1) * 0.5, still ? 0 : Math.sin(time * 1.3 + i) * 0.025, "YXZ");
        o.scale.setScalar(p.gone > 0 ? p.tall : 0);
        o.updateMatrix();
        for (const m of [body, legs, head, hair]) m.setMatrixAt(i, o.matrix);
      });
      for (const m of [body, legs, head, hair]) m.instanceMatrix.needsUpdate = true;
    },
  };
}
