import { compass } from "../admin/desk";
import { isMapped, LANDS, playOf, type PlaceId } from "../places";
import type { Drawn, Helper, Me } from "./session";

export type Spot = { x: number; y: number };
export type Row = Omit<Helper, "away"> & { away: string };
/** What is being filled in. Every land keeps its own homes, so that looking at another one loses nothing. */
export type Draft = { name: string; land: PlaceId; homes: Partial<Record<PlaceId, Spot[]>>; crew: Row[] };

export const LEAST = 3, MOST = 30;
/** The part of the ground that both maps show, in meters. */
const EDGE = { x: [-760, 800], y: [-490, 890] } as const, SQUARE = { x: [-760, 760], y: [-760, 760] } as const;
const inside = (v: number, [low, high]: readonly [number, number]) => Math.round(Math.min(high, Math.max(low, v)));
export const clamp = (p: Spot, land: PlaceId): Spot => { const e = isMapped(land) ? EDGE : SQUARE; return { x: inside(p.x, e.x), y: inside(p.y, e.y) }; };

export const suggested = (land: PlaceId): Spot[] => playOf(land).homes.map(({ x, y }) => ({ x: Math.round(x), y: Math.round(y) }));

/** The homes on the chosen land: the nine that Halo suggests, until somebody moves one. A land that is not mapped by hand has to be fetched before. */
export const homesOf = (d: Draft): Spot[] => d.homes[d.land] ?? suggested(d.land);

/** The village somebody has already, or one that only needs a name. */
export function begin(me: Me): Draft {
  const v = me.village, land = v?.land ?? "kalampangan", homes: Draft["homes"] = v ? { [land]: v.homes.map(({ x, y }) => ({ x, y })) } : {};
  const crew = v?.crew ?? LANDS.kalampangan.crew.slice(0, 5).map((c) => ({ name: c.name, away: c.away, pump: "pump" in c && c.pump === true }));
  return { name: v?.name ?? "", land, homes, crew: crew.map((c) => ({ ...c, away: String(c.away) })) };
}

/** What is wrong with a row, in words, or "". */
export function amiss(rows: Row[], i: number): string {
  const { name, away } = rows[i], minutes = Number(away);
  if (!name.trim()) return "A name is missing.";
  if (rows.some((r, j) => j < i && r.name.trim().toLowerCase() === name.trim().toLowerCase())) return `There are two volunteers called ${name.trim()}. Halo tells them apart by name.`;
  if (!/^\d+$/.test(away.trim()) || minutes < 1 || minutes > 240) return "Minutes must be a number from 1 to 240.";
  return "";
}

export const finished = (d: Draft): Drawn => ({ name: d.name.trim(), land: d.land, homes: homesOf(d), crew: d.crew.map((c) => ({ name: c.name.trim(), away: Number(c.away), pump: c.pump })) });

/** "290 m north west of the fire post": the fire post is the middle of every map. */
export function where({ x, y }: Spot): string {
  const meters = Math.round(Math.hypot(x, y) / 10) * 10;
  return meters < 20 ? "at the fire post" : `${meters} m ${compass((Math.atan2(x, y) * 180) / Math.PI)} of the fire post`;
}
