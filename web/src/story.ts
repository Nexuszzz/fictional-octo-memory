import * as THREE from "three";
import type { Peat, Pose } from "./live";
import type { Mapped } from "./places";
import jambangan from "./story-jambangan.json";
import kalampangan from "./story-kalampangan.json";

/** The front page is one alarm, told by scrolling. The title already shows the idea: lines from the homes that cross under the smoke. What happens was recorded from the server (scripts/record-story.py); here it only gets its cameras. */
type V = [number, number, number];
type View = { eye: V; look: V; fov: number; drift?: V };
type Shot = { until: number; wide: View; tall: View; chips: boolean; area: boolean };
export type Moment = { peat: Peat; pose: Pose; up: boolean; eye: THREE.Vector3; look: THREE.Vector3; fov: number; chips: boolean; area: boolean; marks: boolean };
type Film = { t: number; peat: Peat }[];
const FILMS = { kalampangan, jambangan } as unknown as Record<Mapped, Film>, END = 104;

/** One per chapter: until when the film plays, and where the camera stands and looks. Meters from the takeoff mat; x east, y up, z south. */
const SHOTS: Record<Mapped, Shot[]> = {
  jambangan: [
    { until: END, chips: false, area: false, wide: { eye: [-60, 56, 135], look: [36, 18, -80], fov: 48, drift: [22, 5, -8] }, tall: { eye: [-40, 74, 170], look: [30, -14, -90], fov: 54, drift: [16, 4, -6] } },
    { until: 0, chips: false, area: false, wide: { eye: [65, 5.4, -85], look: [48, 6.2, -58], fov: 48, drift: [3, 0.5, 2.4] }, tall: { eye: [58, 7, -88], look: [42, 5.2, -64], fov: 56, drift: [3, 0.4, 2] } },
    { until: 8.2, chips: true, area: false, wide: { eye: [-168, 96, 118], look: [40, 0, -190], fov: 48, drift: [24, 6, -14] }, tall: { eye: [-60, 210, 210], look: [50, 0, -170], fov: 56, drift: [16, 6, -10] } },
    { until: 22, chips: true, area: true, wide: { eye: [30, 640, -20], look: [30, 0, -96], fov: 50 }, tall: { eye: [70, 1240, 40], look: [70, 0, -90], fov: 56 } },
    { until: END, chips: false, area: false, wide: { eye: [-11, 2.5, 10.5], look: [0, 4.2, -26], fov: 46, drift: [2.4, 0.4, -1.6] }, tall: { eye: [-4, 3, 15], look: [5, 6, -30], fov: 56, drift: [2, 0.4, -2] } },
    { until: END, chips: false, area: false, wide: { eye: [-9, 15, 14], look: [20, 10, -56], fov: 52, drift: [5, 2, -6] }, tall: { eye: [-4, 17, 24], look: [14, 12, -56], fov: 60, drift: [3, 2, -6] } },
    { until: END, chips: true, area: true, wide: { eye: [-150, 170, 260], look: [30, 0, -110], fov: 46 }, tall: { eye: [40, 520, 420], look: [40, 0, -60], fov: 56 } },
  ],
  kalampangan: [
    { until: END, chips: false, area: false, wide: { eye: [-60, 54, 135], look: [36, 18, -80], fov: 48, drift: [22, 5, -8] }, tall: { eye: [-40, 74, 170], look: [30, -14, -90], fov: 54, drift: [16, 4, -6] } },
    { until: 0, chips: false, area: false, wide: { eye: [65, 4.0, -86], look: [48, 5.4, -58], fov: 48, drift: [3, 0.5, 2.4] }, tall: { eye: [60, 5, -90], look: [42, 4.6, -64], fov: 56, drift: [3, 0.4, 2] } },
    { until: 8.2, chips: true, area: false, wide: { eye: [-150, 90, 130], look: [30, 0, -170], fov: 48, drift: [24, 6, -14] }, tall: { eye: [-60, 210, 210], look: [20, 0, -170], fov: 56, drift: [16, 6, -10] } },
    { until: 22, chips: true, area: true, wide: { eye: [-20, 700, -20], look: [-20, 0, -120], fov: 50 }, tall: { eye: [-60, 1380, 0], look: [-60, 0, -130], fov: 56 } },
    { until: END, chips: false, area: false, wide: { eye: [-10, 2.5, 12.5], look: [-1, 4.2, -28], fov: 46, drift: [2.4, 0.4, -1.6] }, tall: { eye: [-4, 3, 17], look: [5, 6, -30], fov: 56, drift: [2, 0.4, -2] } },
    { until: END, chips: false, area: false, wide: { eye: [-9, 15, 14], look: [20, 10, -56], fov: 52, drift: [5, 2, -6] }, tall: { eye: [-4, 17, 24], look: [14, 12, -56], fov: 60, drift: [3, 2, -6] } },
    { until: END, chips: true, area: true, wide: { eye: [-150, 170, 260], look: [20, 0, -110], fov: 46 }, tall: { eye: [-20, 520, 420], look: [-20, 0, -60], fov: 56 } },
  ],
};
export const CHAPTERS = 7;
const smooth = (t: number) => t * t * t * (t * (t * 6 - 15) + 10), v = (a: V) => new THREE.Vector3(...a);

export class Story {
  /** How far down the page: 0 is the title, 1 the first chapter, and so on. */
  scroll = 0;
  peat: Peat = FILMS.kalampangan[0].peat;
  private place: Mapped = "kalampangan"; private t = 0; private chapter = -1; private since = 0; private flown = 0;
  private listeners = new Set<() => void>();
  subscribe = (f: () => void) => { this.listeners.add(f); return () => { this.listeners.delete(f); }; };
  read = () => this.peat;
  /** The search area before the first call and at the end, in hectares. */
  static shrinks = (place: Mapped) => [FILMS[place][0].peat.fix.hectares, FILMS[place][FILMS[place].length - 1].peat.fix.hectares];

  at(place: Mapped, now: number, dt: number, roomy: boolean, calm: boolean): Moment {
    if (place !== this.place) { this.place = place; this.chapter = -1; this.t = 0; }
    const film = FILMS[place], shots = SHOTS[place], p = Math.min(CHAPTERS - 1, Math.max(0, this.scroll)), k = Math.round(p), shot = shots[k];
    if (k !== this.chapter) {
      const from = k ? shots[k - 1].until : 0;
      if (k === 0) this.t = 0; else if (k !== CHAPTERS - 1 && (this.t > shot.until || this.t < from)) this.t = Math.min(from, shot.until);
      this.chapter = k; this.since = now; this.flown = 0;
    }
    if (calm) this.t = shot.until;
    else if (k === 0) this.t = (this.t + dt * 2.6) % (END + 30); // the title plays the alarm again and again
    else this.t = Math.min(shot.until, this.t + dt * (k === 3 ? 3 : k === 4 ? 14 : 2.2));
    let i = film.length - 1;
    while (i > 0 && film[i].t > this.t) i--;
    if (this.peat !== film[i].peat) { this.peat = film[i].peat; this.listeners.forEach((f) => f()); }

    // the drone of chapter five: up, then toward the smoke
    this.flown = k === 5 ? (calm ? 9 : Math.max(0, (now - this.since) / 1000 - 0.6)) : 0;
    const rise = smooth(Math.min(1, this.flown / 2.2)), ahead = smooth(Math.min(1, Math.max(0, this.flown - 1.8) / 5));
    const a = calm ? k : Math.floor(p), f = calm ? 0 : smooth(p - Math.floor(p)), b = Math.min(CHAPTERS - 1, a + 1), side = roomy ? "wide" : "tall", A = shots[a][side], B = shots[b][side];
    // the camera is never quite still, like one that hangs under a drone
    const wave = calm ? 0 : Math.sin(now / 9000), float = (x: View) => v(x.eye).addScaledVector(v(x.drift ?? [0, 0, 0]), wave);
    return {
      peat: this.peat, pose: { x: 40 * ahead, y: 175 * ahead, height: 90 * rise, heading: 26 * ahead }, up: this.flown > 0,
      eye: float(A).lerp(float(B), f), look: v(A.look).lerp(v(B.look), f), fov: A.fov + (B.fov - A.fov) * f, chips: shot.chips, area: shot.area, marks: k !== 1 && k !== 4,
    };
  }
}
