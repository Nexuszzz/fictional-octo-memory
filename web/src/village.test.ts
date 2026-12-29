import { describe, expect, it } from "vitest";
import type { Peat } from "./live";
import { stand } from "./cameras";
import { LANDS, MAPPED } from "./places";
import { callVillage, outcome } from "./village";

const PLACES = MAPPED;

describe("the village of a call", () => {
  it.each(PLACES)("puts every home of %s inside its box, in meters", (place) => {
    const v = callVillage(place), [l, b, r, t] = v.box;
    expect(v.homes).toHaveLength(9);
    for (const h of v.homes) { expect(h.x).toBeGreaterThanOrEqual(l); expect(h.x).toBeLessThanOrEqual(r); expect(h.y).toBeGreaterThanOrEqual(b); expect(h.y).toBeLessThanOrEqual(t); }
    expect(v.homes[0].x).toBeCloseTo(LANDS[place].homes[0].x * 0.15);
  });

  it("measures the estimate against the simulated fire and counts only lines", () => {
    const fire = LANDS.kalampangan.fire, home = { spread: 9, close: false };
    const peat: Peat = {
      homes: [{ n: 1, status: "sees", toward: 90, ...home }, { n: 2, status: "sees", toward: null, ...home }, { n: 3, status: "smells", toward: 40, ...home }],
      crew: [{ name: "A", status: "coming", minutes: 9, said: 9, pump: false, told: false }, { name: "B", status: "coming", minutes: 4, said: 6, pump: true, told: false }, { name: "C", status: "cannot", minutes: null, said: null, pump: true, told: false }],
      needed: 4, enough: false, fire: null, widest: 69.1, fix: { x: fire[0] * 0.15 + 30, y: fire[1] * 0.15 - 40, radius: 100, hectares: 3.3, sure: true },
    };
    const o = outcome("kalampangan", peat);
    expect(o.off).toBeCloseTo(50);
    expect([o.lines, o.homes, o.coming, o.first, o.pump]).toEqual([1, 3, 2, 4, true]);
    expect(outcome("kalampangan", { ...peat, crew: [] }).first).toBeNull();
  });
});

describe("the demo's cameras", () => {
  it.each(PLACES)("see every home of %s from above, on a wide and on a tall screen", (place) => {
    for (const aspect of [1.6, 0.6]) {
      const { eye, look, fov } = stand(place, "above", aspect), half = Math.tan((fov * Math.PI) / 360) * eye[1];
      for (const h of LANDS[place].homes) { expect(Math.abs(h.x * 0.15 - look[0])).toBeLessThan(half * aspect); expect(Math.abs(-h.y * 0.15 - look[2])).toBeLessThan(half); }
    }
  });
  it.each(PLACES)("look at the smoke of %s from the house one plays", (place) => {
    const { eye, look } = stand(place, "home", 1.4), site = LANDS[place];
    expect(look[0]).toBeCloseTo(site.fire[0] * 0.15); expect(look[2]).toBeCloseTo(-site.fire[1] * 0.15);
    const you = site.homes.find((h) => h.n === site.you)!;
    expect(Math.hypot(eye[0] - you.x * 0.15, eye[2] + you.y * 0.15)).toBeCloseTo(4);
  });
});
