import type { Village } from "./admin/desk";
import type { Peat } from "./live";
import { landOf, type PlaceId } from "./places";

/** The training village of a call, in meters, for the map and the dashboard. Opening a separate training desk would start a different alarm. */
export function callVillage(place: PlaceId): Village {
  const site = landOf(place), M = site.scale / 100;
  const meters = <T extends { x: number; y: number }>(p: T) => ({ ...p, x: p.x * M, y: p.y * M });
  const homes = site.homes.map(meters), nodes = site.nodes.map(meters);
  const places = site.places.map((p) => ({ ...meters(p), name: p.id === "post" ? "fire post" : p.id.replaceAll("_", " ") }));
  const all = [...homes, ...nodes, ...places], xs = all.map((p) => p.x), ys = all.map((p) => p.y);
  return {
    site: place, name: site.name, real: false, nodes, places, box: [Math.min(...xs), Math.min(...ys), Math.max(...xs), Math.max(...ys)],
    homes: homes.map((h) => ({ ...h, phones: [] })), crew: site.crew.map((c) => ({ ...c, pump: !!c.pump, phones: [] })),
  };
}

/** What came out of an alarm, for the last page of the demo. ``off`` is how far the estimate is from the simulated fire. */
export function outcome(place: PlaceId, peat: Peat) {
  const site = landOf(place), M = site.scale / 100, coming = peat.crew.filter((c) => c.status === "coming");
  const minutes = coming.map((c) => c.minutes).filter((m): m is number => m !== null);
  return {
    sure: peat.fix.sure, from: peat.widest, to: peat.fix.hectares, off: Math.hypot(peat.fix.x - site.fire[0] * M, peat.fix.y - site.fire[1] * M),
    lines: peat.homes.filter((h) => h.status === "sees" && h.toward !== null).length, homes: peat.homes.length,
    coming: coming.length, needed: peat.needed, first: minutes.length ? Math.min(...minutes) : null, pump: coming.some((c) => c.pump),
  };
}
