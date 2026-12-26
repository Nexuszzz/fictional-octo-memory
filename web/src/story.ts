import * as THREE from "three";
import type { Peat, Pose } from "./live";
import film from "./story.json";

/** The front page is one alarm, told by scrolling. What happens was recorded from the server (scripts/record-story.py); here it only gets its cameras. */
type Shot = { until: number; wide: [V, V]; tall: [V, V]; chips: boolean };
type V = [number, number, number];
export type Moment = { peat: Peat; pose: Pose; up: boolean; eye: THREE.Vector3; look: THREE.Vector3; chips: boolean; area: boolean };

const MOMENTS = film as unknown as { t: number; peat: Peat }[], END = 104, OVER: [V, V] = [[1.5, 27, 29], [0, 0, -16.5]], HIGH: [V, V] = [[0, 108, 21], [0, 0, -16.5]];
/** One per chapter: until when the film plays, and where the camera stands and looks. */
const SHOTS: Shot[] = [
  { until: END, wide: OVER, tall: HIGH, chips: true },
  { until: 0, wide: [[5.6, 1.5, 0.4], [1.9, 0.9, -5.2]], tall: [[4.4, 2.6, 5.2], [1.7, 0.9, -5.2]], chips: false }, // the sensor, close to the ground
  { until: 8.2, wide: [[-7.5, 3.0, -33.6], [-1.2, 1.9, -46]], tall: [[-5.5, 4.0, -32], [-3.2, 3.2, -46]], chips: true }, // from the field, the homes in a row
  { until: 22, wide: [[0, 70, -8], [0, 0, -20.6]], tall: [[0, 116, -5], [0, 0, -20.6]], chips: true }, // from above, where lines are lines
  { until: END, wide: [[1.5, 1.5, 6.9], [-1.3, 1.0, 2.0]], tall: [[1.2, 2.2, 8.4], [-0.5, 1.15, 2.2]], chips: false }, // the road to the fire post
  { until: END, wide: [[-0.95, 1.3, 1.3], [0.6, 0.85, -3.2]], tall: [[1.5, 1.9, 3.6], [0.4, 0.8, -3]], chips: false }, // behind the drone
  { until: END, wide: OVER, tall: HIGH, chips: true },
];
export const CHAPTERS = SHOTS.length;
const smooth = (t: number) => t * t * (3 - 2 * t), v = (a: V) => new THREE.Vector3(...a);

export class Story {
  /** How far down the page: 0 is the title, 1 the first chapter, and so on. */
  scroll = 0;
  peat: Peat = MOMENTS[0].peat;
  private t = 0; private chapter = -1; private since = 0; private flown = 0;
  private listeners = new Set<() => void>();
  subscribe = (f: () => void) => { this.listeners.add(f); return () => { this.listeners.delete(f); }; };
  read = () => this.peat;

  at(now: number, dt: number, roomy: boolean, calm: boolean): Moment {
    const p = Math.min(CHAPTERS - 1, Math.max(0, this.scroll)), k = Math.round(p), shot = SHOTS[k];
    if (k !== this.chapter) {
      const from = k ? SHOTS[k - 1].until : 0;
      if (k === 0) this.t = 0; else if (k !== CHAPTERS - 1 && (this.t > shot.until || this.t < from)) this.t = Math.min(from, shot.until);
      this.chapter = k; this.since = now; this.flown = 0;
    }
    if (calm) this.t = shot.until;
    else if (k === 0) this.t = (this.t + dt * (this.t > 26 ? 9 : 2.6)) % (END + 30); // the title plays the whole alarm again and again
    else this.t = Math.min(shot.until, this.t + dt * (k === 3 ? 3 : k === 4 ? 14 : 2.2));
    let i = MOMENTS.length - 1;
    while (i > 0 && MOMENTS[i].t > this.t) i--;

    if (this.peat !== MOMENTS[i].peat) { this.peat = MOMENTS[i].peat; this.listeners.forEach((f) => f()); }

    // the drone of chapter five: up, then two meters ahead
    const fly = k === 5 ? Math.max(0, (now - this.since) / 1000 - 0.5) : 0;
    this.flown = calm && k === 5 ? 9 : fly;
    const rise = smooth(Math.min(1, this.flown / 1.6)), ahead = smooth(Math.min(1, Math.max(0, this.flown - 1.7) / 3.4));
    const a = calm ? k : Math.floor(p), f = calm ? 0 : smooth(p - Math.floor(p)), b = Math.min(CHAPTERS - 1, a + 1), side = roomy ? "wide" : "tall";
    const drift = calm || k !== 0 ? 0 : Math.sin(now / 5200) * 0.9 * (1 - Math.min(1, p * 2));
    return {
      peat: this.peat, pose: { x: 22 * ahead, y: 170 * ahead, height: 95 * rise, heading: 8 * ahead }, up: this.flown > 0,
      eye: v(SHOTS[a][side][0]).lerp(v(SHOTS[b][side][0]), f).add(new THREE.Vector3(drift, 0, 0)), look: v(SHOTS[a][side][1]).lerp(v(SHOTS[b][side][1]), f),
      chips: shot.chips, area: k === 0 || k === 3 || k === CHAPTERS - 1,
    };
  }
}
