import * as THREE from "three";
import type { Pose } from "../live";
import { AMBER, boundary, CYAN, measuringLines } from "../scene/aids";
import { buildDrone } from "../scene/drone";
import { buildField, RADIUS } from "../scene/field";

export const FOV = 62; // of the drone's camera, up and down
const TWIN = 1; // the drone cannot see itself
const onLayer = <T extends THREE.Object3D>(o: T): T => { o.traverse((c) => c.layers.set(TWIN)); return o; };

/** The training field through the drone's camera, and from behind the drone. One of them fills the page, the other a small window. */
export class FieldView {
  outside = false; // which of the two is large
  private renderer: THREE.WebGLRenderer;
  private scene = new THREE.Scene();
  private field = buildField();
  private drone = buildDrone();
  private lines = onLayer(measuringLines());
  private edge = onLayer(boundary());
  private eye = new THREE.PerspectiveCamera(FOV, 1, 0.05, 420);
  private back = new THREE.PerspectiveCamera(50, 1, 0.05, 420);
  private path = onLayer(new THREE.InstancedMesh(new THREE.BoxGeometry(0.03, 0.014, 0.075), new THREE.MeshBasicMaterial({ color: CYAN }), 700));
  private power = 0; private tilt = new THREE.Vector2(); private last: THREE.Vector3 | null = null; private time = 0; private before = 0; private slow = 0;
  private photo: ((b: Blob | null) => void) | null = null;

  constructor(private canvas: HTMLCanvasElement, private small: () => HTMLElement | null, private calm: boolean) {
    this.renderer = new THREE.WebGLRenderer({ canvas, antialias: true, powerPreference: "high-performance" });
    this.renderer.shadowMap.enabled = true;
    this.renderer.setPixelRatio(Math.min(window.devicePixelRatio, 1.75));
    this.path.count = 0;
    this.path.frustumCulled = false;
    this.scene.add(this.field.root, onLayer(this.drone.root), this.lines, this.edge, this.path);
    this.back.layers.enable(TWIN);
    this.back.position.set(0, 1.4, 3);
  }

  /** The next picture of the drone's camera, 1280 pixels wide, without anything drawn over it. */
  take(): Promise<Blob | null> { return new Promise((ok) => { this.photo = ok; }); }
  clear() { this.path.count = 0; this.last = null; }
  dispose() { this.renderer.dispose(); }

  draw(pose: Pose, up: boolean, near: boolean, now: number) {
    const dt = Math.min((now - this.before) / 1000, 0.05), w = this.canvas.clientWidth, h = this.canvas.clientHeight;
    if (this.before && now - this.before > 34 && ++this.slow === 45) this.renderer.setPixelRatio(1);
    this.before = now;
    if (!this.calm) this.time += dt;
    const size = this.renderer.getSize(new THREE.Vector2());
    if (size.x !== w || size.y !== h) this.renderer.setSize(w, h, false);

    const at = new THREE.Vector3(pose.x / 100, 0.17 + pose.height / 100, -pose.y / 100), yaw = (-pose.heading * Math.PI) / 180, axis = new THREE.Vector3(0, 1, 0);
    const moved = at.clone().sub(this.drone.root.position).divideScalar(Math.max(dt, 0.001)).applyAxisAngle(axis, -yaw);
    this.power += ((up ? 1 : 0) - this.power) * Math.min(1, dt * 3.5);
    this.drone.spin(this.calm ? 0 : dt * 46 * this.power, this.power);
    this.tilt.lerp(new THREE.Vector2(THREE.MathUtils.clamp(moved.z * 0.3, -0.3, 0.3), THREE.MathUtils.clamp(-moved.x * 0.3, -0.3, 0.3)), Math.min(1, dt * 5));
    this.drone.root.position.copy(at);
    this.drone.root.rotation.set(this.tilt.x, yaw, this.tilt.y, "YXZ");
    this.field.tick(this.time, { x: at.x, z: at.z, low: Math.max(0, Math.min(1, this.power * (1.5 - pose.height / 170))) });
    if (up && (!this.last || this.last.distanceTo(at) > 0.12) && this.path.count < 700) {
      if (this.last) { const dash = new THREE.Object3D(); dash.position.copy(at); dash.lookAt(at.clone().multiplyScalar(2).sub(this.last)); dash.updateMatrix(); this.path.setMatrixAt(this.path.count++, dash.matrix); this.path.instanceMatrix.needsUpdate = true; }
      this.last = at.clone();
    }
    this.lines.visible = pose.height > 4;
    this.lines.position.set(at.x, 0, at.z);
    this.lines.userData.height(at.y);
    this.edge.visible = up;
    ((this.edge.children[0] as THREE.Mesh).material as THREE.MeshBasicMaterial).color.setHex(near || Math.hypot(at.x, at.z) > RADIUS - 0.9 ? AMBER : CYAN);

    // the camera hangs level under the drone, like a gimbal, but follows a little of the lean so that motion can be felt
    this.eye.position.copy(at).add(new THREE.Vector3(0, 0.04, 0));
    this.eye.rotation.set(-0.08 + this.tilt.x * 0.18, yaw, this.tilt.y * 0.22, "YXZ");
    const behind = new THREE.Vector3(0, 0.75, 2.3).applyAxisAngle(axis, yaw).add(at);
    this.back.position.lerp(behind, this.calm ? 1 : Math.min(1, dt * 4));
    this.back.lookAt(new THREE.Vector3(0, 0.05, -1.4).applyAxisAngle(axis, yaw).add(at));

    if (this.photo) {
      const done = this.photo, ratio = this.renderer.getPixelRatio();
      this.photo = null;
      this.renderer.setPixelRatio(1);
      this.renderer.setSize(1280, 960, false);
      this.frame(this.eye, 0, 0, 1280, 960);
      this.canvas.toBlob(done, "image/jpeg", 0.92);
      this.renderer.setPixelRatio(ratio);
      this.renderer.setSize(w, h, false);
    }
    this.renderer.setScissorTest(false);
    this.frame(this.outside ? this.back : this.eye, 0, 0, w, h);
    const box = this.small()?.getBoundingClientRect();
    if (box && box.width > 0) {
      const page = this.canvas.getBoundingClientRect(), left = box.left - page.left, bottom = page.bottom - box.bottom, auto = this.renderer.shadowMap.autoUpdate;
      this.renderer.setScissorTest(true);
      this.renderer.setScissor(left, bottom, box.width, box.height);
      this.renderer.shadowMap.autoUpdate = false;
      this.frame(this.outside ? this.eye : this.back, left, bottom, box.width, box.height);
      this.renderer.shadowMap.autoUpdate = auto;
      this.renderer.setScissorTest(false);
    }
  }

  private frame(camera: THREE.PerspectiveCamera, x: number, y: number, w: number, h: number) {
    camera.aspect = w / h;
    camera.updateProjectionMatrix();
    this.renderer.setViewport(x, y, w, h);
    this.renderer.render(this.scene, camera);
  }
}
