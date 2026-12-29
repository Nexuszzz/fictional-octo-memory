import * as THREE from "three";
import type { Peat, Pose } from "../live";
import { Blaze } from "./blaze";
import { Film } from "./film";
import { madeSite, type PlaceId } from "../places";
import { file, pictures, type Site, TIERS, U } from "./kit";
import { buildGround, buildLines } from "./land";
import { buildMarks, type Play } from "./marks";
import { buildCrew, buildDrone, buildMasts, buildTruck } from "./people";
import { buildPlants } from "./plants";
import { buildSky, haze, sunlight } from "./sky";
import { SUN } from "./sun";
import { buildTown } from "./town";

export type { Play } from "./marks";
/** One centimeter of the drone's world is 15 centimeters of the land. */
export const METERS = 0.15;
export type Look = { eye: THREE.Vector3; look: THREE.Vector3; fov: number; shift?: { x: number; y: number } };
export type Scene = { peat: Peat | null; pose: Pose; up: boolean; calm: boolean; faint: boolean; marks: boolean; fire: number; pip: { x: number; y: number; w: number; h: number } | null; behind?: Look };
const LIGHTS = 1; // Halo's own light over the land; the drone's camera does not see it

export async function loadSite(name: PlaceId): Promise<Site> { if (name.startsWith("@")) return madeSite(name); const own = (window as unknown as { SITES?: Record<string, Site> }).SITES?.[name]; return own ?? (await fetch(file(`sites/${name}/site.json`))).json(); }

/** A real place in three dimensions, in the last sun of a dry day. */
export class World {
  readonly camera = new THREE.PerspectiveCamera(46, 1, 0.3, 6000); readonly eye = new THREE.PerspectiveCamera(62, 640 / 480, 0.2, 6000);
  private gl: THREE.WebGLRenderer; private scene = new THREE.Scene(); private over = new THREE.Scene(); private film: Film | null = null; private sun = new THREE.DirectionalLight(sunlight, 1);
  private ticks: ((time: number, dt: number) => void)[] = []; private blaze!: Blaze; private marks!: ReturnType<typeof buildMarks>; private crew!: ReturnType<typeof buildCrew>; private drone = buildDrone(); private dome!: THREE.Mesh;
  private time = 0; private frames = 0; private slow = 0; private crawl = 0; private power = 0; private tilt = new THREE.Vector2(); private sharp = 1; private fireAt: THREE.Vector3; private shadowStep = 0; private lastFit = 0;
  onSlow: (() => void) | null = null;
  readonly homes: Play["homes"];

  private constructor(private canvas: HTMLCanvasElement, play: Play, private tier: (typeof TIERS)[number]) {
    this.gl = new THREE.WebGLRenderer({ canvas, antialias: !tier.post, powerPreference: "high-performance", stencil: false });
    const g = this.gl; g.toneMapping = THREE.ACESFilmicToneMapping; g.toneMappingExposure = 0.86; g.shadowMap.enabled = true; g.shadowMap.type = THREE.PCFShadowMap; g.shadowMap.autoUpdate = false;
    this.fireAt = new THREE.Vector3(play.fire.x, 0, -play.fire.y); this.homes = play.homes;
  }

  static async open(canvas: HTMLCanvasElement, site: Site, play: Play, level: number, step: (done: number) => void = () => {}): Promise<World> {
    haze();
    const w = new World(canvas, play, TIERS[level]), s = w.scene, t = w.tier, blow = ((play.windFrom + 180) * Math.PI) / 180;
    U.uWind.value.set(Math.sin(blow), -Math.cos(blow));
    s.fog = new THREE.FogExp2(0xffffff, 0.0003);
    let n = 0; const count = <T,>(p: Promise<T>) => p.then((v) => { step(++n / 6); return v; });
    const { mask } = await pictures(site); // also plants the trees of a land that was made just now
    const [ground, sky, lines, town] = await Promise.all([count(buildGround(site)), count(buildSky(w.gl)), count(buildLines(site)), count(buildTown(site))]);
    const plants = await count(buildPlants(site, t, mask));
    s.add(ground, lines.root, town, plants.root, (w.dome = sky.dome));
    s.environment = sky.light; s.environmentIntensity = 0.62; w.over.environment = null;
    w.sun.intensity = 1.0; w.sun.castShadow = true; w.sun.shadow.mapSize.set(t.shadow, t.shadow); w.sun.shadow.radius = 1.4; s.add(w.sun, w.sun.target);
    w.ticks.push(lines.tick);
    w.crew = buildCrew(7, play.arrive, w.fireAt); s.add(w.crew.root);
    const truck = buildTruck(), last = play.arrive[play.arrive.length - 2], end = play.arrive[play.arrive.length - 1], back = Math.atan2(end[1] - last[1], end[0] - last[0]); truck.root.position.set(end[0] - Math.cos(back) * 9 - Math.sin(back) * 2.4, 0, -(end[1] - Math.sin(back) * 9 + Math.cos(back) * 2.4)); truck.root.rotation.y = back; s.add(truck.root); w.ticks.push((time) => truck.tick(time));
    s.add(w.drone.root, buildMasts(play.nodes, play.alarm, w.ticks));
    w.blaze = new Blaze(t.puffs, t.post, w.fireAt, U.uWind.value); await count(w.blaze.load()); s.add(w.blaze.glow);
    w.marks = buildMarks(play); w.marks.root.traverse((o) => o.layers.set(LIGHTS));
    for (const o of [w.blaze.smoke, w.blaze.sparks, w.marks.root]) (t.post ? w.over : s).add(o);
    w.camera.layers.enable(LIGHTS);
    if (t.post) w.film = new Film(w.gl, s, w.over, w.camera, t);
    for (let i = 0; i < 210; i++) w.blaze.tick(0.1, w.camera, 9, 1, false); // it has been burning for a while
    w.resize();
    return w;
  }

  resize(): void {
    const w = this.canvas.clientWidth || 1, h = this.canvas.clientHeight || 1;
    this.gl.setPixelRatio(Math.min(window.devicePixelRatio, this.tier.pixels) * this.sharp); this.gl.setSize(w, h, false); this.film?.size(w, h);
    this.camera.aspect = w / h; this.camera.updateProjectionMatrix();
  }
  /** Where a place in the world is on the screen, or null when it is behind the viewer. */
  onScreen(v: THREE.Vector3): { x: number; y: number } | null { const p = v.clone().project(this.camera); return p.z > 1 ? null : { x: (p.x * 0.5 + 0.5) * this.canvas.clientWidth, y: (0.5 - p.y * 0.5) * this.canvas.clientHeight }; }
  get area(): THREE.Vector3 { return this.marks.area; }
  /** How far the drone leans forward, in radians. */
  get lean(): number { return this.tilt.x; }
  get droneAt(): THREE.Vector3 { return this.drone.root.position; }

  draw(dt: number, look: Look, o: Scene): void {
    const step = Math.min(dt, 0.1), still = o.calm, cam = this.camera;
    if (!still) this.time += step; U.uTime.value = this.time;
    // the drone: where the server says it is, leaning into its movement
    const p = o.pose, d = this.drone.root, before = d.position.clone(), up = o.up ? 1 : 0; this.power += (up - this.power) * Math.min(1, step * 3.5 + (still ? 1 : 0));
    d.position.set(p.x * METERS, 0.3 + p.height * METERS, -p.y * METERS); if (o.up && !still) d.position.y += Math.sin(this.time * 2.1) * 0.12;
    const yaw = (-p.heading * Math.PI) / 180, v = d.position.clone().sub(before).divideScalar(Math.max(step, 0.001)).applyAxisAngle(new THREE.Vector3(0, 1, 0), -yaw);
    this.tilt.lerp(new THREE.Vector2(THREE.MathUtils.clamp(v.z * 0.03, -0.32, 0.32), THREE.MathUtils.clamp(-v.x * 0.03, -0.32, 0.32)), Math.min(1, step * 4)); d.rotation.set(this.tilt.x, yaw, this.tilt.y, "YXZ");
    this.drone.spin(still ? 0 : step * 46 * this.power, this.power, this.time);

    cam.position.copy(look.eye); cam.lookAt(look.look); cam.fov = look.fov; const W = this.canvas.clientWidth, H = this.canvas.clientHeight;
    if (look.shift && (Math.abs(look.shift.x) > 0.001 || Math.abs(look.shift.y) > 0.001)) cam.setViewOffset(W, H, look.shift.x * W, look.shift.y * H, W, H); else { cam.clearViewOffset(); cam.updateProjectionMatrix(); } cam.updateMatrixWorld();
    const far = cam.position.distanceTo(d.position); d.scale.setScalar(1.7 * Math.max(1, far / 26)); d.visible = far > 0.8;
    // plants grow where one looks: under the camera when it is low, in front of it when it is high
    const ahead = look.look.clone().sub(look.eye).setY(0), low = Math.max(0, 1 - cam.position.y / 70); ahead.setLength(Math.min(ahead.length(), 30 + 26 * low)); U.uEye.value.set(cam.position.x + ahead.x, cam.position.z + ahead.z);
    U.uBurn.value.set(this.fireAt.x, this.fireAt.z, 3 + 9 * o.fire, o.fire);
    this.light(look); (this.scene.fog as THREE.FogExp2).density = 0.0003 / (1 + Math.max(0, look.eye.y - 60) / 260); // from high up one looks through less haze
    this.ticks.forEach((t) => t(this.time, still ? 0 : step));
    this.crew.update(o.peat, step, this.time, still); this.marks.root.visible = o.marks; this.marks.update(o.peat, step, this.time, still, cam.position, o.faint);
    this.marks.drone(d.position, o.up && o.marks, Math.hypot(p.x, p.y) > 410);
    if (!still || this.frames < 2) this.blaze.tick(still ? 0 : step, cam, 3 + 8 * o.fire, o.fire);
    this.dome.position.copy(cam.position);

    if (this.film) this.film.draw(this.time); else { this.gl.setRenderTarget(null); this.gl.setScissorTest(false); this.gl.setViewport(0, 0, this.canvas.clientWidth, this.canvas.clientHeight); this.gl.render(this.scene, cam); }
    if (o.pip) this.corner(o.pip, d, yaw, o.behind);
    this.pace(dt);
  }
  /** What the drone's camera sees, drawn into a corner of the screen. */
  private corner(r: { x: number; y: number; w: number; h: number }, d: THREE.Object3D, yaw: number, behind?: Look): void {
    const g = this.gl, e = this.eye, H = this.canvas.clientHeight; if (behind) { e.position.copy(behind.eye); e.lookAt(behind.look); e.fov = behind.fov; } else { e.position.copy(d.position).add(new THREE.Vector3(0, -0.2, 0)); e.rotation.set(-0.12, yaw, 0, "YXZ"); e.fov = 62; } e.aspect = r.w / r.h; e.updateProjectionMatrix();
    const clear = g.autoClear; g.autoClear = true; d.visible = !!behind; g.setRenderTarget(null); g.setViewport(r.x, H - r.y - r.h, r.w, r.h); g.setScissor(r.x, H - r.y - r.h, r.w, r.h); g.setScissorTest(true); this.dome.position.copy(e.position); g.render(this.scene, e);
    g.setScissorTest(false); g.setViewport(0, 0, this.canvas.clientWidth, H); g.autoClear = clear; d.visible = true;
  }
  /** The window of sharp shadows follows the view and grows with the distance. */
  private light(look: Look): void {
    const s = this.sun, c = s.shadow.camera, dist = look.eye.distanceTo(look.look), size = THREE.MathUtils.clamp(Math.max(dist * 0.95, look.eye.y * 1.1), 42, 640), fit = Math.round(Math.log2(size) * 3) / 3, E = 2 ** fit, D = new THREE.Vector3(...SUN);
    const at = look.eye.clone().lerp(look.look, 0.6).setY(0), X = new THREE.Vector3(0, 1, 0).cross(D).normalize(), Y = D.clone().cross(X), px = (2 * E) / this.tier.shadow, a = at.dot(X), b = at.dot(Y); at.addScaledVector(X, Math.round(a / px) * px - a).addScaledVector(Y, Math.round(b / px) * px - b);
    s.target.position.copy(at); s.position.copy(at).addScaledVector(D, 900); s.target.updateMatrixWorld();
    if (fit !== this.lastFit) { this.lastFit = fit; c.left = c.bottom = -E; c.right = c.top = E; c.near = 100; c.far = 1900; s.shadow.bias = -0.00012 - px * 0.00035; s.shadow.normalBias = px * 1.3; c.updateProjectionMatrix(); this.gl.shadowMap.needsUpdate = true; }
    if (this.shadowStep++ % (this.tier.post ? 2 : 6) === 0) this.gl.shadowMap.needsUpdate = true;
  }
  /** Slow device: fewer pixels first; if that is not enough, the page opens a lighter world. */
  private pace(dt: number): void {
    if (++this.frames < 8 || dt > 1) return;
    this.crawl = this.crawl * 0.8 + (dt > 0.11 ? 0.2 : 0); if (this.crawl > 0.7 && this.onSlow) { this.crawl = 0; return this.onSlow(); } // far too much for this device
    this.slow = this.slow * 0.96 + (dt > 0.034 ? 0.04 : 0);
    if (this.slow > 0.62) { this.slow = 0; this.frames = 0; if (this.sharp > 0.7) { this.sharp -= 0.2; this.resize(); } else this.onSlow?.(); }
  }
  /** The picture just drawn, as a file. */
  photo(): Promise<Blob | null> { return new Promise((ok) => this.canvas.toBlob(ok, "image/jpeg", 0.88)); }
  close(): void { this.gl.dispose(); this.scene.traverse((o) => { const m = o as THREE.Mesh; m.geometry?.dispose?.(); }); }
}
