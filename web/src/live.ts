/** The server is the only source of truth. This file only listens, and smooths ten messages a second into motion. */

export type Drone = {
  airborne: boolean; moving: boolean; landing: boolean; thinking: boolean; doing: string;
  x: number; y: number; height: number; heading: number; battery: number; distance: number; left: number;
  role: "resident" | "leader"; you: number; site?: string; peat: Peat;
};
export type HomeStatus = "waiting" | "calling" | "no_answer" | "sees" | "smells" | "clear";
export type CrewStatus = "waiting" | "calling" | "no_answer" | "coming" | "cannot";
/** ``toward`` and ``spread`` are degrees on a compass; null when this home adds no line. */
export type HomeState = { n: number; status: HomeStatus; toward: number | null; spread: number | null; close: boolean; help?: boolean };
export type CrewState = { name: string; status: CrewStatus; minutes: number | null; said: number | null; pump: boolean; told: boolean };
/** ``fix`` is in meters, east and north of the drone's takeoff mat. ``widest`` is the area before the first call, in hectares. */
export type Peat = { homes: HomeState[]; crew: CrewState[]; needed: number; enough: boolean; fire: boolean | null; widest: number; fix: { x: number; y: number; radius: number; hectares: number; sure: boolean } };
export type Said = { id: number; who: "caller" | "halo" | "flown" | "viewer" | "understood"; text: string };
export type Pose = { x: number; y: number; height: number; heading: number };
/** ``ringing``: Halo is phoning this visitor. The three after it say why nobody picked up. */
export type Status = "idle" | "joining" | "live" | "ended" | "unknown" | "wait" | "lost" | "ringing" | "busy" | "no-answer" | "failed";
type Message = { type: "live"; at: number; drone: Drone; events: Said[] } | { type: "ended"; events: Said[] } | { type: "unknown" } | { type: "wait" } | { type: "ringing" } | { type: "missed"; why: "busy" | "no-answer" | "failed" };

const mix = (a: number, b: number, t: number) => a + (b - a) * t;
/** Shortest way around the circle, so 350 to 10 degrees turns by 20 and not by 340. */
export const mixAngle = (a: number, b: number, t: number) => (a + (((b - a + 540) % 360) - 180) * t + 360) % 360;

/** Plays the server's samples slightly late, so there is always a next one to move toward. */
export class Track {
  static readonly DELAY = 170;
  private samples: (Pose & { at: number })[] = [];
  private offset = Infinity;

  push(at: number, pose: Pose, now: number) {
    this.offset = Math.min(this.offset, now - at); // the fastest message seen tells the two clocks apart
    this.samples.push({ at, x: pose.x, y: pose.y, height: pose.height, heading: pose.heading });
    if (this.samples.length > 40) this.samples.shift();
  }

  at(now: number): Pose {
    const s = this.samples;
    if (!s.length) return { x: 0, y: 0, height: 0, heading: 0 };
    const t = now - this.offset - Track.DELAY;
    let i = s.length - 1;
    while (i > 0 && s[i].at > t) i--;
    const a = s[i], b = s[Math.min(i + 1, s.length - 1)];
    const f = b.at > a.at ? Math.min(1, Math.max(0, (t - a.at) / (b.at - a.at))) : 0;
    return { x: mix(a.x, b.x, f), y: mix(a.y, b.y, f), height: mix(a.height, b.height, f), heading: mixAngle(a.heading, b.heading, f) };
  }
}

export type LiveView = { status: Status; drone: Drone | null; said: Said[] };

export class Live {
  track = new Track();
  view: LiveView = { status: "idle", drone: null, said: [] };
  private socket: WebSocket | null = null;
  private listeners = new Set<() => void>();

  subscribe = (listener: () => void) => { this.listeners.add(listener); return () => { this.listeners.delete(listener); }; };
  read = () => this.view;
  private set(change: Partial<LiveView>) { this.view = { ...this.view, ...change }; this.listeners.forEach((l) => l()); }

  /** Watch a phone call, by its code or by the seat of a call from this browser. */
  join(ask: { code: string } | { seat: string }) { this.open("/watch", JSON.stringify(ask)); }
  /** Train without a phone: the same server, typed instead of spoken. */
  type(place: string) { this.open(`/type?site=${place}`); }
  say(text: string) { this.send({ type: "say", text }); }
  key(digit: string) { this.send({ type: digit === "language" ? "language" : "key", digit }); }
  land() { this.send({ type: "land" }); }
  private send(message: object) { if (this.socket?.readyState === WebSocket.OPEN) this.socket.send(JSON.stringify(message)); }

  private open(path: string, hello = "") {
    this.socket?.close();
    this.track = new Track();
    this.set({ status: "joining", drone: null, said: [] });
    const socket = new WebSocket(`${location.protocol === "https:" ? "wss" : "ws"}://${location.host}${path}`);
    this.socket = socket;
    socket.onopen = () => { if (hello) socket.send(hello); };
    socket.onmessage = (e) => { if (this.socket === socket) this.hear(JSON.parse(e.data), performance.now()); };
    socket.onclose = () => { if (this.socket === socket && ["joining", "ringing", "live"].includes(this.view.status)) this.set({ status: "lost" }); };
  }

  hear(m: Message, now: number) {
    if (m.type === "live") {
      this.track.push(m.at, m.drone, now);
      this.set({ status: "live", drone: m.drone, said: m.events.length ? [...this.view.said, ...m.events].slice(-60) : this.view.said });
    } else if (m.type === "ended") this.set({ status: "ended", said: [...this.view.said, ...m.events].slice(-60) });
    else this.set({ status: m.type === "missed" ? m.why : m.type });
  }

  leave() { const s = this.socket; this.socket = null; s?.close(); this.track = new Track(); this.set({ status: "idle", drone: null, said: [] }); }
}
