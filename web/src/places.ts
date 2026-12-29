import { useEffect, useState, useSyncExternalStore } from "react";
import jambangan from "../../bridge/sites/jambangan.json";
import kalampangan from "../../bridge/sites/kalampangan.json";
import type { Site } from "./real/kit";
import type { Play } from "./real/marks";

type At = { x: number; y: number };
/** What a training needs to know about a place: who lives where, and where it burns. Centimeters of the drone's world. */
export type Land = {
  id: string; name: string; made?: boolean; /** So many of the homes are real houses; Halo made up the others. */ mapped?: number;
  scale: number; alarm: number; wind_from: number; you: number; /** How high its window is, in meters. */ window?: number; fire: number[]; arrive: number[][]; views: { eye: number; fov: number };
  homes: ({ n: number; faces: number } & At)[]; nodes: ({ id: number } & At)[]; places: ({ id: string } & At)[]; things: ({ id: string } & At)[]; crew: { name: string; away: number; pump?: boolean }[];
};
/** The two places that were mapped by hand. The same files tell the server who lives where and where it burns. */
export const LANDS = { kalampangan, jambangan };
export type Mapped = keyof typeof LANDS;
/** Any other place is called by its coordinates, "@-7.4665,112.6812", and the server makes its land from the open map. */
export type PlaceId = Mapped | `@${string}`;
export const PLACES: Record<Mapped, { short: string; region: string; village: string; field: string; sign: string; why: string; quote: string }> = {
  kalampangan: {
    short: "Kalimantan", region: "Kalampangan, Central Kalimantan", village: "Kalampangan", field: "peat",
    sign: "Peat burns under the ground",
    why: "It can smoulder for a long time before anybody knows where it is. Satellites struggle with fires that are small, covered by smoke or below the surface.",
    quote: "Toward the canal.",
  },
  jambangan: {
    short: "Sidoarjo", region: "Jambangan, Sidoarjo, East Java", village: "Jambangan", field: "sugarcane",
    sign: "Dry sugarcane burns fast",
    why: "Here houses and a railway stand right beside the field, so the crew has to know quickly where to go.",
    quote: "Behind the railway.",
  },
};
const HAND = Object.keys(LANDS) as Mapped[], ANY = /^@-?\d{1,2}\.\d{4},-?\d{1,3}\.\d{4}$/;
export const MAPPED = HAND;
export const isMapped = (id: string | null | undefined): id is Mapped => HAND.includes(id as Mapped);
export const isPlace = (id: string | null | undefined): id is PlaceId => isMapped(id) || ANY.test(id ?? "");
/** The film on the front page exists for the two places that were mapped by hand. */
export const mapped = (id: PlaceId): Mapped => (isMapped(id) ? id : "kalampangan");
/** The name of the square around a point. Four digits are about ten meters. */
export const named = (lat: number, lon: number): PlaceId => `@${lat.toFixed(4)},${((((lon + 180) % 360) + 360) % 360 - 180).toFixed(4)}`;
export const pointOf = (id: PlaceId): [number, number] | null => { const [lat, lon] = id.slice(1).split(",").map(Number); return isMapped(id) ? null : [lat, lon]; };

const made = new Map<PlaceId, { land: Land; site: Site }>(), asking = new Map<PlaceId, Promise<{ land: Land; site: Site }>>();
export const known = (id: PlaceId) => isMapped(id) || made.has(id);
/** The land of a place. One that was not mapped by hand has to be fetched before. */
export function landOf(id: PlaceId): Land {
  const land = isMapped(id) ? LANDS[id] : made.get(id)?.land;
  if (!land) throw new Error(`The land of ${id} has not been fetched.`);
  return land;
}
/** Asks the server for the land around a point. Rejects with the word for what went wrong: "water", "map", "later", "where". */
export function fetchLand(id: PlaceId): Promise<{ land: Land; site: Site }> {
  const old = asking.get(id);
  if (old) return old;
  const job = (async () => {
    const r = await fetch(`/api/land/${id}`).catch(() => null), m = await r?.json().catch(() => null);
    if (!r?.ok || !m?.land) throw new Error(m?.error ?? "offline");
    made.set(id, m);
    return m as { land: Land; site: Site };
  })();
  asking.set(id, job);
  job.catch(() => asking.delete(id));
  return job;
}
const PROBLEM: Record<string, string> = {
  water: "There is only water here. Move the map until the square lies on land.",
  where: "Halo cannot go this far north or south. Pick a place closer to the equator.",
  later: "Too many new places were opened just now. Wait a few minutes, then try again.",
  map: "The map service does not answer right now. Try again in a moment.",
};
export const landProblem = (e: unknown) => PROBLEM[e instanceof Error ? e.message : ""] ?? "The server cannot be reached. Try again in a moment.";
/** ``land`` is null until it is here. If it cannot be had, ``problem`` says why, in words. */
export function useLand(id: PlaceId): { land: Land | null; problem: string; again: () => void } {
  const [bad, setBad] = useState<{ id: PlaceId; problem: string } | null>(null), [tries, setTries] = useState(0), [, here] = useState(0);
  useEffect(() => {
    if (known(id)) return;
    let gone = false;
    fetchLand(id).then(() => { if (!gone) here((n) => n + 1); }, (e) => { if (!gone) setBad({ id, problem: landProblem(e) }); });
    return () => { gone = true; };
  }, [id, tries]);
  return { land: known(id) ? landOf(id) : null, problem: bad?.id === id ? bad.problem : "", again: () => { setBad(null); setTries((n) => n + 1); } };
}
/** What the open map draws at a place. */
export const madeSite = async (id: PlaceId): Promise<Site> => (await fetchLand(id)).site;

/** How one talks about a place. */
export function about(id: PlaceId): { short: string; region: string; village: string; /** "a peat field in Kalampangan" */ field: string } {
  if (isMapped(id)) { const p = PLACES[id]; return { short: p.short, region: p.region, village: p.village, field: `${p.field} field in ${p.village}` }; }
  const name = made.get(id)?.land.name ?? "the place you picked";
  return { short: made.get(id)?.land.name ?? "Your place", region: name, village: name, field: `dry field near ${name}` };
}

const METERS = 0.15, m = (p: At) => ({ x: p.x * METERS, y: p.y * METERS }), pair = (a: number[]): [number, number] => [a[0] * METERS, a[1] * METERS];
export function playOf(id: PlaceId): Play {
  const l = landOf(id), [fx, fy] = pair(l.fire);
  return { homes: l.homes.map((h) => ({ n: h.n, ...m(h) })), nodes: l.nodes.map((n) => ({ id: n.id, ...m(n) })), alarm: l.alarm, fire: { x: fx, y: fy }, hub: m(l.places.find((p) => p.id === "post")!), windFrom: l.wind_from, arrive: l.arrive.map(pair) };
}

let now: PlaceId = (() => { const asked = new URLSearchParams(globalThis.location?.search).get("place"); try { const kept = localStorage.getItem("halo-place"); return isPlace(asked) ? asked : isPlace(kept) ? kept : "kalampangan"; } catch { return isPlace(asked) ? asked : "kalampangan"; } })();
const listeners = new Set<() => void>();
export const choosePlace = (id: PlaceId) => { now = id; try { localStorage.setItem("halo-place", id); } catch { /* private window */ } listeners.forEach((f) => f()); };
export const placeNow = () => now;
/** The place somebody chose, on every page of this device. */
export const usePlace = (): PlaceId => useSyncExternalStore((f) => { listeners.add(f); return () => listeners.delete(f); }, placeNow);
