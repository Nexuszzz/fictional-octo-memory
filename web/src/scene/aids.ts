import * as THREE from "three";
import { RADIUS } from "./field";

export const CYAN = 0x55d9ed, AMBER = 0xffc56f;

/** Five meters around the takeoff point: the drone never crosses this line. */
export function boundary(): THREE.Group {
  const group = new THREE.Group(), n = 90, dash = new THREE.InstancedMesh(new THREE.BoxGeometry(0.2, 0.02, 0.035), new THREE.MeshBasicMaterial({ color: CYAN }), n);
  const o = new THREE.Object3D();
  for (let i = 0; i < n; i++) {
    const a = (i / n) * Math.PI * 2;
    o.position.set(Math.sin(a) * RADIUS, 0.17, Math.cos(a) * RADIUS);
    o.rotation.y = a;
    o.scale.set(i % 15 === 0 ? 0.18 : 1, i % 15 === 0 ? 16 : 1, 1);
    o.updateMatrix();
    dash.setMatrixAt(i, o.matrix);
  }
  dash.frustumCulled = false;
  group.add(dash);
  return group;
}

/** A plumb line with a mark every fifty centimeters, and a ring where it meets the ground. */
export function measuringLines(): THREE.Group {
  const group = new THREE.Group(), material = new THREE.MeshBasicMaterial({ color: CYAN });
  const line = new THREE.Mesh(new THREE.CylinderGeometry(0.006, 0.006, 1, 5).translate(0, 0.5, 0), material);
  const ring = new THREE.Mesh(new THREE.TorusGeometry(0.2, 0.011, 5, 30).rotateX(Math.PI / 2), material);
  ring.position.y = 0.13;
  const marks = [0.5, 1, 1.5].map((y) => { const m = new THREE.Mesh(new THREE.BoxGeometry(0.13, 0.013, 0.013), material); m.position.y = y + 0.13; return m; });
  group.add(line, ring, ...marks);
  group.userData.height = (top: number) => {
    line.position.y = 0.13;
    line.scale.y = Math.max(0.01, top - 0.2);
    for (const m of marks) m.visible = m.position.y < top;
  };
  return group;
}
