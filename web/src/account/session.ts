import { useSyncExternalStore } from "react";
import type { PlaceId } from "../places";

export type Helper = { name: string; away: number; pump: boolean };
/** A village as its owner drew it. Meters east and north of the fire post. */
export type Drawn = { name: string; land: PlaceId; homes: { n?: number; x: number; y: number }[]; crew: Helper[] };
export type Me = { name: string; email: string; village: Drawn | null };

/** undefined: the server has not answered yet. null: nobody is signed in. */
let now: Me | null | undefined, asked = false;
const listeners = new Set<() => void>();
const set = (me: Me | null) => { now = me; listeners.forEach((f) => f()); };
const read = (m: { in?: boolean } & Partial<Me>) => (m.in ? { name: m.name!, email: m.email!, village: m.village ?? null } : null);

export async function look(): Promise<void> {
  try { set(read(await (await fetch("/api/account")).json())); } catch { set(null); }
}
export function useMe() {
  return useSyncExternalStore((f) => { listeners.add(f); if (!asked) { asked = true; void look(); } return () => { listeners.delete(f); }; }, () => now);
}

/** Returns "" when it worked, or the word with which the server refused. */
export async function send(what: "signup" | "login" | "logout" | "village" | "password" | "delete", body: object = {}): Promise<string> {
  const r = await fetch(`/api/account/${what}`, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) }).catch(() => null);
  if (!r) return "offline";
  const m = r.status === 204 ? null : await r.json().catch(() => null);
  if (!r.ok) return m?.error ?? "offline";
  if (m) set(read(m)); // after "logout" and "delete" the page is left anyway
  return "";
}

const WHY: Record<string, string> = {
  name: "Please write your name.",
  email: "This does not look like an email address.",
  short: "Use at least 8 characters.",
  password: "This one is too easy to guess. Use more different characters.",
  taken: "This email already has an account.",
  wrong: "The email or the password is wrong.",
  later: "Too many tries. Wait ten minutes, then try again.",
  full: "This server has no room for more accounts.",
  out: "You are no longer logged in. Log in again to save this.",
  village: "Something in this village is not complete yet.",
  land: "The map of this place cannot be read right now. Try again in a moment, or pick another place.",
};
export const why = (word: string) => WHY[word] ?? "The server cannot be reached. Try again in a moment.";
/** Where somebody goes after signing in: a village first, then the dashboard. */
export const home = (me: Me) => (me.village ? "/admin/" : "/setup/");
