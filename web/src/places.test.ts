import { afterEach, describe, expect, it, vi } from "vitest";
import { pointing, replies } from "./Desk";
import { about, fetchLand, isPlace, known, landOf, landProblem, LANDS, mapped, named, type PlaceId, playOf, pointOf } from "./places";
import { mercator, satelliteTile, unmercator } from "./real/paint";
import { callVillage } from "./village";

const answer = (status: number, body: unknown) => vi.fn(async () => new Response(JSON.stringify(body), { status }));
const land = (id: PlaceId, fire = [240, 393]) => ({ land: { ...LANDS.jambangan, id, name: "Testfeld", made: true, mapped: 7, alarm: 1, fire }, site: { name: id } });
afterEach(() => vi.unstubAllGlobals());

describe("any place in the world", () => {
  it("is called by its coordinates, the way the server reads them", () => {
    expect(named(-7.46651, 112.68118)).toBe("@-7.4665,112.6812");
    expect(named(0.00001, 181.5)).toBe("@0.0000,-178.5000");
    for (const id of [named(-7.4, 112.6), named(64.9, -20)]) { expect(isPlace(id)).toBe(true); expect(pointOf(id)).toHaveLength(2); }
    for (const no of ["", null, "bandung", "@1,2", "@1.00000,2.0000", "@-7.4665,112.6812x", "toString"]) expect(isPlace(no)).toBe(false);
    expect([mapped("jambangan"), mapped("@1.0000,2.0000")]).toEqual(["jambangan", "kalampangan"]);
  });

  it("has to be fetched, but only once", async () => {
    const id = "@10.0000,20.0000", get = answer(200, land(id));
    vi.stubGlobal("fetch", get);
    expect(known(id)).toBe(false); expect(() => landOf(id)).toThrow();
    await Promise.all([fetchLand(id), fetchLand(id)]); await fetchLand(id);
    expect(get).toHaveBeenCalledTimes(1);
    expect(known(id)).toBe(true); expect(about(id)).toMatchObject({ short: "Testfeld", field: "dry field near Testfeld" });
    expect(playOf(id).homes).toHaveLength(9); expect(callVillage(id)).toMatchObject({ site: id, name: "Testfeld", real: false });
  });

  it("says why it could not be read, and may be asked again", async () => {
    const id = "@11.0000,20.0000";
    vi.stubGlobal("fetch", answer(422, { error: "water" }));
    const wrong = await fetchLand(id).catch((e) => e);
    expect(landProblem(wrong)).toMatch("only water"); expect(landProblem(new TypeError("x"))).toMatch("cannot be reached");
    vi.stubGlobal("fetch", answer(200, land(id)));
    await expect(fetchLand(id)).resolves.toMatchObject({ land: { name: "Testfeld" } });
  });

  it("suggests the direction in which its smoke really is", async () => {
    const you = LANDS.jambangan.homes.find((h) => h.n === LANDS.jambangan.you)!;
    for (const [i, [dx, dy, en, id]] of ([[0, 900, "in the north", "ke utara"], [900, 900, "in the north east", "ke timur laut"], [-900, 0, "in the west", "ke barat"], [600, -700, "in the south east", "ke tenggara"]] as const).entries()) {
      const place = named(12, 20 + i);
      vi.stubGlobal("fetch", answer(200, land(place, [you.x + dx, you.y + dy])));
      await fetchLand(place);
      expect(pointing(place, "en")[0]).toBe(en); expect(pointing(place, "id")[1]).toBe(id);
      expect(replies(place, [{ id: 1, who: "halo", text: "Which way is it?" }])[0]).toBe(en);
    }
  });
});

describe("the map of the world", () => {
  it("finds the picture of a place and the way back", () => {
    const [x, y] = mercator(-7.4665, 112.6812), n = 2 ** 14;
    expect(satelliteTile(14, Math.floor(x * n), Math.floor(y * n))).toMatch(/\/14\/8532\/13320\.jpg$/);
    const [lat, lon] = unmercator(x, y);
    expect(lat).toBeCloseTo(-7.4665); expect(lon).toBeCloseTo(112.6812);
  });
});
