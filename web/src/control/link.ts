import { Track } from "../live";

/** What the server says about the drone. A real drone sends less: it does not know where it is. */
export type State = {
  airborne?: boolean; phase?: "ground" | "rising" | "flying" | "home" | "landing"; x?: number; y?: number; height?: number; heading?: number;
  battery?: number; speed?: number; distance?: number; mode?: string; site?: string; limit?: string; why?: string; fps?: number;
  /** Seconds from the operator's phone to this screen, measured with every picture. */
  delay?: number;
};
export type Ask = { id: number; what: string; x?: number; y?: number };
export type Status = "idle" | "joining" | "live" | "over" | "closed" | "unknown" | "wait" | "full" | "lost";
export type View = {
  status: Status; role: "pilot" | "viewer"; code: string; kind: "training" | "real"; name: string; viewers: number; online: boolean;
  /** Seconds since the server got the newest picture of a real drone; null before the first one. */
  picture: number | null; state: State; asks: Ask[]; note: string;
};
const EMPTY: View = { status: "idle", role: "pilot", code: "", kind: "training", name: "", viewers: 0, online: true, picture: null, state: {}, asks: [], note: "" };
const WHY: Record<string, string> = { battery_low: "The battery is too low to take off.", battery: "The battery is low, so the drone lands." };

/** One connection to the control room, as a pilot or as a viewer. The server decides everything; this only passes it on. */
export class Link {
  view: View = EMPTY;
  track = new Track();
  trail: [number, number][] = [];
  onPicture: ((jpeg: Blob) => void) | null = null;
  private socket: WebSocket | null = null;
  private listeners = new Set<() => void>();
  private lastAsk = 0;

  subscribe = (f: () => void) => { this.listeners.add(f); return () => { this.listeners.delete(f); }; };
  read = () => this.view;
  private set(change: Partial<View>) { this.view = { ...this.view, ...change }; this.listeners.forEach((f) => f()); }

  fly(place: string) { this.open(`/fly?site=${place}`, { ...EMPTY, status: "joining", role: "pilot" }); }
  watch(code: string) { this.open("/view", { ...EMPTY, status: "joining", role: "viewer", code }, { code }); }
  leave() { const s = this.socket; this.socket = null; s?.close(); this.view = EMPTY; this.set({}); }
  sticks(side: number, ahead: number, turn: number, lift: number) { this.send({ type: "sticks", side, ahead, turn, lift }); }
  do(what: string) { this.send({ type: "do", what }); }
  look() { this.send({ type: "look" }); }
  ask(what: string, x?: number, y?: number) { this.send({ type: "ask", what, x, y }); }
  note(text: string) { this.set({ note: text }); }
  private send(message: object) { if (this.socket?.readyState === WebSocket.OPEN) this.socket.send(JSON.stringify(message)); }

  private open(path: string, view: View, hello?: object) {
    this.socket?.close();
    this.track = new Track();
    this.trail = [];
    this.view = view;
    this.set({});
    const socket = new WebSocket(`${location.protocol === "https:" ? "wss" : "ws"}://${location.host}${path}`);
    socket.binaryType = "blob";
    this.socket = socket;
    socket.onopen = () => { if (hello) socket.send(JSON.stringify(hello)); };
    socket.onmessage = (e) => {
      if (this.socket !== socket) return;
      if (typeof e.data === "string") this.hear(JSON.parse(e.data), performance.now());
      else { this.onPicture?.(e.data as Blob); this.send({ type: "got" }); }
    };
    socket.onclose = () => { if (this.socket === socket && (this.view.status === "live" || this.view.status === "joining")) this.set({ status: "lost" }); };
  }

  hear(m: { type: string } & Record<string, unknown>, now: number) {
    if (m.type === "room") this.set({ code: m.code as string });
    else if (m.type === "state" || m.type === "view") {
      const { type: _, at, viewers, asks, kind, name, online, picture, ...rest } = m;
      const state = rest as State, fresh = ((asks as { what: string; x?: number; y?: number }[]) ?? []).map((a) => ({ ...a, id: ++this.lastAsk }));
      if (state.x !== undefined) {
        this.track.push(at as number, { x: state.x, y: state.y ?? 0, height: state.height ?? 0, heading: state.heading ?? 0 }, now);
        const last = this.trail[this.trail.length - 1];
        if (state.phase === "rising" && this.view.state.phase === "ground") this.trail = [];
        if (state.airborne && (!last || Math.hypot(last[0] - state.x, last[1] - (state.y ?? 0)) > 10)) this.trail = [...this.trail.slice(-600), [state.x, state.y ?? 0]];
      }
      this.set({
        status: "live", state, viewers: (viewers as number) ?? 0, asks: fresh.length ? [...this.view.asks, ...fresh].slice(-6) : this.view.asks,
        ...(m.type === "view" ? { kind: kind as View["kind"], name: name as string, online: online as boolean, picture: picture as number | null } : {}),
        ...(state.why && state.why !== this.view.state.why ? { note: WHY[state.why] ?? "" } : {}),
      });
    } else if (m.type === "seen") this.set({ note: m.text as string });
    else if (m.type === "refused") this.set({ note: WHY[m.why as string] ?? "The drone refused that." });
    else this.set({ status: m.type as Status });
  }
}
