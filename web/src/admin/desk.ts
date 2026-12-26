import type { Peat } from "../live";

export type Place = { id: string; name: string; x: number; y: number };
export type Village = {
  real: boolean; name: string; site?: string; box: [number, number, number, number]; homes: { n: number; x: number; y: number; faces: number; phones: string[] }[];
  crew: { name: string; away: number; pump: boolean; phones: string[] }[]; places: Place[]; nodes: { id: number; x: number; y: number }[];
};
export type Note = { at: number; what: string; who?: string; status?: string; toward?: number | null; place?: string | null; close?: boolean; by?: string; minutes?: number | null; pump?: boolean; people?: number; hectares?: number; text?: string; node?: number | null; confirmed?: boolean; time?: number };
export type Alarm = Peat & {
  seconds: number; node: number | null; confirmed: boolean; drill: boolean; over: boolean; messages: string[]; near: { place: string; meters: number; degrees: number };
  calls?: { who: string; purpose: string; said: { who: string; text: string }[] }[];
};
export type System = { model: string; local: boolean; minutes: number; cap: number; number: string; calls: number; dialer: boolean; app: boolean | null };
export type Ear = { text: string; facts: string[]; why?: string; seconds?: number };
export type View = { status: "joining" | "open" | "locked" | "wait" | "lost"; village: Village | null; alarm: Alarm | null; notes: Note[]; wind: number | null; system: System | null; ear: Ear | null };
const EMPTY: View = { status: "joining", village: null, alarm: null, notes: [], wind: null, system: null, ear: null };

/** One open desk. The server decides everything; this shows it and passes wishes on. */
export class Desk {
  view: View = EMPTY;
  private socket: WebSocket | null = null;
  private listeners = new Set<() => void>();
  subscribe = (f: () => void) => { this.listeners.add(f); return () => { this.listeners.delete(f); }; };
  read = () => this.view;
  private set(change: Partial<View>) { this.view = { ...this.view, ...change }; this.listeners.forEach((f) => f()); }

  open(real: boolean, place: string) {
    this.close();
    this.view = EMPTY;
    this.set({});
    const socket = new WebSocket(`${location.protocol === "https:" ? "wss" : "ws"}://${location.host}/desk`);
    this.socket = socket;
    socket.onopen = () => socket.send(JSON.stringify({ mode: real ? "real" : "training", site: place }));
    socket.onmessage = (e) => { if (this.socket === socket) this.hear(JSON.parse(e.data as string)); };
    socket.onclose = () => { if (this.socket === socket && this.view.status !== "locked" && this.view.status !== "wait") this.set({ status: "lost" }); };
  }
  close() { const s = this.socket; this.socket = null; s?.close(); }
  do(what: string, more: object = {}) { if (this.socket?.readyState === WebSocket.OPEN) this.socket.send(JSON.stringify({ do: what, ...more })); }

  hear(m: { type: string } & Record<string, unknown>) {
    if (m.type === "village") this.set({ status: "open", village: m as unknown as Village });
    else if (m.type === "ear") this.set({ ear: m as unknown as Ear });
    else if (m.type === "desk") {
      const { journal, ...alarm } = (m.alarm ?? { journal: [] }) as Alarm & { journal: Note[] }, fresh = journal[0]?.what === "alarm"; // a new alarm starts a new page
      this.set({ alarm: m.alarm ? (alarm as Alarm) : null, wind: m.wind as number | null, system: m.system as System, notes: m.alarm ? [...(fresh ? [] : this.view.notes), ...journal] : this.view.notes });
    } else this.set({ status: m.type as View["status"] });
  }
}

const WAYS = ["north", "north east", "east", "south east", "south", "south west", "west", "north west"];
export const compass = (degrees: number) => WAYS[Math.round((((degrees % 360) + 360) % 360) / 45) % 8];
export const clock = (s: number) => `${Math.floor(s / 60)}:${String(Math.floor(s % 60)).padStart(2, "0")}`;

/** One line of the journal in plain words. */
export function told(n: Note, places: Place[]): string {
  const where = n.place ? `toward the ${places.find((p) => p.id === n.place)?.name ?? n.place}` : n.toward !== null && n.toward !== undefined ? `to the ${compass(n.toward)}` : "";
  switch (n.what) {
    case "alarm": return `${n.node ? `Sensor ${n.node} reports heat` : "Alarm started"}${n.confirmed ? ", crew called at once" : ""}`;
    case "call": return `Calling ${n.who}${(n.time ?? 1) > 1 ? `, try ${n.time}` : ""}`;
    case "silent": return `${n.who} does not answer`;
    case "saw": return `${n.who} ${{ sees: `sees smoke${where && ` ${where}`}`, smells: "only smells it", clear: "notices nothing" }[n.status ?? ""] ?? n.status}${n.close ? ", close to the house" : ""}${n.by === "model" ? " (understood by the AI)" : ""}`;
    case "crew": return n.status === "coming" ? `${n.who} is coming${n.minutes !== null && n.minutes !== undefined ? ` in ${n.minutes} min` : ""}${n.pump ? " with a pump" : ""}` : `${n.who} cannot come`;
    case "fix": return `The lines cross: ${n.hectares} hectares left to search`;
    case "enough": return `Enough people are on the way: ${n.people}`;
    case "more": return "One more helper wanted";
    case "tell": return `Message to the crew: \u201c${n.text}\u201d`;
    case "told": return `${n.who} has heard the message`;
    case "over": return "The alarm is over";
    default: return n.what;
  }
}

/** The whole alarm as a text file, for the logbook. No phone numbers. */
export function report(v: View): string {
  const a = v.alarm, village = v.village;
  if (!a || !village) return "";
  return [`Halo report: ${village.name}${village.real ? (a.drill ? " (drill)" : "") : " (training, everyone is simulated)"}`, new Date().toLocaleString(), "",
    `Estimate: ${a.near.meters} m ${compass(a.near.degrees)} of the ${a.near.place}, ${a.fix.hectares} hectares to search`, `Homes that see smoke: ${a.homes.filter((h) => h.status === "sees").map((h) => h.n).join(", ") || "none"}`,
    `On the way: ${a.crew.filter((c) => c.status === "coming").map((c) => c.name).join(", ") || "nobody"}`, "", ...v.notes.map((n) => `${clock(n.at).padStart(5)}  ${told(n, village.places)}`), ""].join("\n");
}
