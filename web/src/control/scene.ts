import * as THREE from "three";
import type { Pose } from "../live";
import { type PlaceId, playOf } from "../places";
import { loadSite, type Look, METERS, World } from "../real/world";
import { level } from "../Twin";

/** A real place through the training drone's camera, and from behind the drone. One of them fills the page, the other a small window. */
export class FieldView {
  outside = false; // which of the two is large
  readonly ready: Promise<void>;
  private world: World | null = null; private behind = new THREE.Vector3(0, 6, 20); private tilt = 0; private before = 0; private gone = false; private fit: ResizeObserver;
  private photo: ((b: Blob | null) => void) | null = null;

  constructor(canvas: HTMLCanvasElement, private small: () => HTMLElement | null, private calm: boolean, place: PlaceId) {
    this.fit = new ResizeObserver(() => this.world?.resize()); this.fit.observe(canvas);
    this.ready = loadSite(place).then((site) => World.open(canvas, site, playOf(place), level())).then((w) => { if (this.gone) w.close(); else this.world = w; });
    this.canvas = canvas;
  }
  private canvas: HTMLCanvasElement;
  /** The next picture of the drone's camera, without anything drawn over it. */
  take(): Promise<Blob | null> { return new Promise((ok) => { this.photo = ok; }); }
  clear() { /* the way flown is on the small map */ }
  dispose() { this.gone = true; this.fit.disconnect(); this.world?.close(); }

  draw(pose: Pose, up: boolean, _near: boolean, now: number) {
    const w = this.world; if (!w) return;
    const dt = this.before ? (now - this.before) / 1000 : 0.016, yaw = (-pose.heading * Math.PI) / 180, at = new THREE.Vector3(pose.x * METERS, 0.3 + pose.height * METERS, -pose.y * METERS); this.before = now;
    const turned = (x: number, y: number, z: number) => new THREE.Vector3(x, y, z).applyAxisAngle(new THREE.Vector3(0, 1, 0), yaw).add(at);
    // the camera hangs level under the drone, like a gimbal, but follows a little of the lean so that motion can be felt
    const lean = w.lean; this.tilt += (lean - this.tilt) * Math.min(1, dt * 5);
    const eye: Look = { eye: at.clone().setY(Math.max(1.1, at.y - 0.2)), look: turned(0, -1.5 + this.tilt * 2.4, -12), fov: 62 };
    this.behind.lerp(turned(0, 4.6, 14), this.calm ? 1 : Math.min(1, dt * 4)); const back: Look = { eye: this.behind.clone(), look: turned(0, 0.3, -9), fov: 52 };
    const box = this.small()?.getBoundingClientRect(), page = this.canvas.getBoundingClientRect(), pip = box && box.width > 0 ? { x: box.left - page.left, y: box.top - page.top, w: box.width, h: box.height } : null, scene = { peat: null, pose, up, calm: this.calm, faint: true, fire: 1 };
    if (this.photo) { const done = this.photo; this.photo = null; w.draw(0, eye, { ...scene, marks: false, pip: null }); void w.photo().then(done); }
    w.draw(dt, this.outside ? back : eye, { ...scene, marks: this.outside, pip, behind: this.outside ? undefined : back });
  }
}
