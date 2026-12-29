import { describe, expect, it } from "vitest";
import { amiss, begin, clamp, finished, homesOf, where } from "./draft";

const me = { name: "Wulan", email: "wulan@example.com", village: null };

describe("a village that is being drawn", () => {
  it("only needs a name at first", () => {
    const d = begin(me);
    expect(homesOf(d)).toHaveLength(9);
    expect(homesOf({ ...d, land: "jambangan" })).not.toEqual(homesOf(d));
    expect(d.crew.map((_, i) => amiss(d.crew, i)).join("")).toBe("");
    expect(finished({ ...d, name: " Sukamaju " })).toMatchObject({ name: "Sukamaju", land: "kalampangan", crew: [{ name: "Joko", away: 8, pump: true }, {}, {}, {}, {}] });
  });
  it("comes back as it was saved", () => {
    const village = { name: "V", land: "jambangan" as const, homes: [{ n: 1, x: 5, y: 6 }, { n: 2, x: 7, y: 8 }, { n: 3, x: 9, y: 1 }], crew: [{ name: "Sari", away: 3, pump: false }] };
    expect(finished(begin({ ...me, village }))).toEqual({ ...village, homes: village.homes.map(({ x, y }) => ({ x, y })) });
  });
  it("says what is wrong with a volunteer", () => {
    const row = (name: string, away = "5") => ({ name, away, pump: false });
    expect(amiss([row(" ")], 0)).toMatch("name is missing");
    expect(amiss([row("Joko"), row(" joko ")], 0)).toBe("");
    expect(amiss([row("Joko"), row(" joko ")], 1)).toMatch("two volunteers");
    for (const away of ["", "0", "241", "2.5", "-3", "x"]) expect(amiss([row("Joko", away)], 0)).toMatch("Minutes");
  });
  it("keeps homes on the map and says where they are", () => {
    expect(clamp({ x: 5000.4, y: -5000 }, "jambangan")).toEqual({ x: 800, y: -490 });
    expect(clamp({ x: 5000.4, y: -5000 }, "@1.0000,2.0000")).toEqual({ x: 760, y: -760 });
    expect(where({ x: 0, y: 5 })).toBe("at the fire post");
    expect(where({ x: -200, y: 200 })).toBe("280 m north west of the fire post");
  });
});
