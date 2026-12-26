import { useSyncExternalStore } from "react";
import jambangan from "../../bridge/sites/jambangan.json";
import kalampangan from "../../bridge/sites/kalampangan.json";
import type { Play } from "./real/marks";

/** The real places one can train at. The same files tell the server who lives where and where it burns. */
export const LANDS = { kalampangan, jambangan };
export type PlaceId = keyof typeof LANDS;
export const PLACES: Record<PlaceId, { short: string; region: string; field: string; why: string }> = {
  kalampangan: { short: "Kalimantan", region: "Kalampangan, Central Kalimantan", field: "peat", why: "Peat burns under the surface. Little flame, a lot of smoke, and satellites pass over it. A sensor in the field wakes Halo." },
  jambangan: { short: "Sidoarjo", region: "Jambangan, Sidoarjo, East Java", field: "sugarcane", why: "Dry sugarcane burns fast, and here houses and a railway stand right beside it. A sensor in the field wakes Halo." },
};
export const isPlace = (id: string | null | undefined): id is PlaceId => !!id && id in LANDS;

const METERS = 0.15, m = (p: { x: number; y: number }) => ({ x: p.x * METERS, y: p.y * METERS }), pair = (a: number[]): [number, number] => [a[0] * METERS, a[1] * METERS];
export function playOf(id: PlaceId): Play {
  const l = LANDS[id], [fx, fy] = pair(l.fire);
  return { homes: l.homes.map((h) => ({ n: h.n, ...m(h) })), nodes: l.nodes.map((n) => ({ id: n.id, ...m(n) })), alarm: l.alarm, fire: { x: fx, y: fy }, hub: m(l.places.find((p) => p.id === "post")!), windFrom: l.wind_from, arrive: l.arrive.map(pair) };
}

let now: PlaceId = (() => { const asked = new URLSearchParams(location.search).get("place"); try { const kept = localStorage.getItem("halo-place"); return isPlace(asked) ? asked : isPlace(kept) ? kept : "kalampangan"; } catch { return isPlace(asked) ? asked : "kalampangan"; } })();
const listeners = new Set<() => void>();
export const choosePlace = (id: PlaceId) => { now = id; try { localStorage.setItem("halo-place", id); } catch { /* private window */ } listeners.forEach((f) => f()); };
export const placeNow = () => now;
/** The place somebody chose, on every page of this device. */
export const usePlace = (): PlaceId => useSyncExternalStore((f) => { listeners.add(f); return () => listeners.delete(f); }, placeNow);
