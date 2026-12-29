import { landOf, type PlaceId } from "./places";

/** Where the camera stands during the guided demo. Meters from the takeoff mat; x east, y up, z south, as in the 3D scene. */
export type V = [number, number, number];
export type Stand = { eye: V; look: V; fov: number };
/** ``home``: out of the window of the house one plays. ``reveal``: from behind that house, so its line can be followed to the smoke. ``above``: the whole field, north up. */
export type Fixed = "home" | "reveal" | "above";
export const isFixed = (view: string): view is Fixed => view === "home" || view === "reveal" || view === "above";

const M = 0.15;
const TOP = 46;

export function stand(place: PlaceId, kind: Fixed, aspect: number): Stand {
  const l = landOf(place), you = l.homes.find((h) => h.n === l.you)!;
  const hx = you.x * M, hz = -you.y * M, fx = l.fire[0] * M, fz = -l.fire[1] * M;
  const far = Math.hypot(fx - hx, fz - hz), dx = (fx - hx) / far, dz = (fz - hz) / far;
  if (kind === "home") return { eye: [hx - dx * 4, l.window ?? 6.4, hz - dz * 4], look: [fx, 9, fz], fov: aspect < 1 ? 62 : 50 };
  if (kind === "reveal") return { eye: [hx - dx * 118, 94, hz - dz * 118], look: [hx + dx * far * 0.86, 4, hz + dz * far * 0.86], fov: aspect < 1 ? 60 : 47 };
  // every home inside the frame, with room for the labels
  const xs = [...l.homes.map((h) => h.x * M), fx], zs = [...l.homes.map((h) => -h.y * M), fz];
  const left = Math.min(...xs), right = Math.max(...xs), top = Math.min(...zs), bottom = Math.max(...zs), half = Math.tan((TOP / 2) * (Math.PI / 180));
  const up = Math.max((bottom - top + 150) / 2 / half, (right - left + 110) / 2 / half / aspect), x = (left + right) / 2, z = (top + bottom) / 2;
  return { eye: [x, up, z + up * 0.06], look: [x, 0, z], fov: TOP };
}
