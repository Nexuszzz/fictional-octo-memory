import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { Desk } from "./desk";

class MockSocket {
  static OPEN = 1;
  static latest: MockSocket;
  readyState = MockSocket.OPEN;
  sent: object[] = [];
  onmessage?: (e: {data: string}) => void;
  constructor() { MockSocket.latest = this; }
  send(json: string) { this.sent.push(JSON.parse(json)); }
  close() { this.readyState = 3; }
  village(real: boolean, site = "kalampangan") {
    this.onmessage!({data:JSON.stringify({type:"village", real, site})});
  }
}

describe("dashboard training alarm", () => {
  beforeEach(() => {
    vi.stubGlobal("WebSocket", MockSocket);
    vi.stubGlobal("location", {protocol:"http:",host:"localhost"});
  });
  afterEach(() => vi.unstubAllGlobals());

  it("waits for the correct training desk and starts only once", () => {
    const desk = new Desk();
    desk.open("training","kalampangan",2);
    const socket = MockSocket.latest;
    socket.village(true);
    socket.village(false,"jambangan");
    expect(socket.sent).toEqual([]);
    socket.village(false);
    socket.village(false);
    expect(socket.sent).toEqual([{do:"alarm",node:2,confirmed:false,drill:false}]);
  });

  it("does not send automatic commands on a real connection or a late training reply", () => {
    const desk = new Desk();
    desk.open("training","kalampangan",2);
    const old = MockSocket.latest;
    desk.open("real","kalampangan",2);
    const real = MockSocket.latest;
    old.village(false);
    real.village(true);
    real.village(false);
    expect(real.sent).toEqual([]);
    expect(old.sent).toEqual([]);
  });

  it("leaves the first alarm in a village of one's own to its owner", () => {
    const desk = new Desk();
    desk.open("own","kalampangan",2);
    MockSocket.latest.village(false);
    expect(MockSocket.latest.sent).toEqual([]);
  });
});
