import { describe, expect, it } from "vitest";
import { Live, mixAngle, Track, type Drone } from "./live";

const pose = (y: number, heading = 0) => ({ x: 0, y, height: 80, heading });
const drone = (y: number): Drone => ({ ...pose(y), airborne: true, moving: true, landing: false, thinking: false, doing: "", battery: 90, distance: y, left: 200, role: "leader", you: 4, peat: { homes: [], crew: [], needed: 4, enough: false, fire: null, widest: 9, fix: { x: 0, y: 0, radius: 1, hectares: 1, sure: false } } });

describe("the browser only follows the server", () => {
  it("moves smoothly between two samples and never past the last one", () => {
    const track = new Track();
    track.push(1000, pose(0), 51000);
    track.push(1100, pose(10), 51100);
    track.push(1200, pose(20), 51290); // a late message does not make the drone jump
    expect(track.at(51000 + Track.DELAY + 50).y).toBeCloseTo(5);
    expect(track.at(51000 + Track.DELAY + 150).y).toBeCloseTo(15);
    expect(track.at(99000).y).toBe(20);
  });
  it("stands at the start point before the first message", () => expect(new Track().at(5)).toEqual({ x: 0, y: 0, height: 0, heading: 0 }));
  it("turns the short way around", () => {
    expect(mixAngle(350, 10, 0.5)).toBeCloseTo(0);
    expect(mixAngle(10, 350, 0.5)).toBeCloseTo(0);
    expect(mixAngle(90, 180, 0.5)).toBeCloseTo(135);
  });
  it("collects what was said, and stops when the call ends", () => {
    const live = new Live();
    live.hear({ type: "live", at: 1, drone: drone(0), events: [{ id: 1, who: "caller", text: "take off" }] }, 1);
    live.hear({ type: "live", at: 101, drone: drone(5), events: [] }, 101);
    expect(live.view.said).toHaveLength(1);
    live.hear({ type: "ended", events: [{ id: 2, who: "halo", text: "Goodbye." }] }, 200);
    expect(live.view).toMatchObject({ status: "ended", said: [{ id: 1 }, { id: 2 }] });
  });
  it("says so when a code is unknown", () => {
    const live = new Live();
    live.hear({ type: "unknown" }, 0);
    expect(live.view.status).toBe("unknown");
  });
});
