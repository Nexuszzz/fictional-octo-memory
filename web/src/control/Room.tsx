import { useEffect, useMemo, useState, useSyncExternalStore, type FormEvent } from "react";
import { TopBar } from "../Nav";
import { about, mapped, placeNow, useLand, usePlace } from "../places";
import { PlacePicker } from "../PlacePicker";
import { Cockpit } from "./Cockpit";
import { Link } from "./link";

const WHY: Partial<Record<string, string>> = {
  unknown: "No drone is shared with this code. It ends when the pilot stops sharing.", wait: "Too many tries right now. Wait a minute, then try again.", full: "This room is full. Twelve people can watch at once.",
  closed: "The pilot has stopped sharing.", over: "Practice flights end after ten minutes. You can start another one.", lost: "The connection was cut off. Try again.",
};

export function Room() {
  const link = useMemo(() => new Link(), []), v = useSyncExternalStore(link.subscribe, link.read);
  const [code, setCode] = useState(""), place = usePlace(), ground = useLand(place);
  useEffect(() => { const given = location.hash.replace(/\D/g, ""); if (given.length === 6) link.watch(given); return () => link.leave(); }, [link]);
  if (v.status === "live") return <Cockpit link={link} />;
  const busy = v.status === "joining", send = (e: FormEvent) => { e.preventDefault(); if (code.length === 6) link.watch(code); };
  const why = WHY[v.status] ?? "";
  return (
    <div className="lobby">
      <TopBar here="drone" />
      <figure><img src={`/shots/${mapped(place)}-drone.jpg`} alt="The simulated drone over the field, with the smoke ahead." /></figure>
      <main>
        <h1>Look before anybody walks in</h1>
        <p>Peat can burn under ground that looks safe. So before the crew takes the last meters, a small drone goes ahead and shows what is there.</p>
        <section>
          <button className="go" disabled={busy || !ground.land} onClick={() => link.fly(placeNow())}>{!ground.land && !ground.problem ? "Reading the map\u2026" : busy && v.role === "pilot" ? "Getting ready\u2026" : "Fly the practice drone"}</button>
          {v.role === "pilot" && why && <p className="problem" role="status">{why}</p>}
          {ground.problem && <p className="problem" role="status">{ground.problem}</p>}
          <div className="where"><span>Over {about(place).region}</span><PlacePicker /></div>
          <div className="keys" aria-label="Keys">
            <div><p><kbd>W</kbd><kbd>A</kbd><kbd>S</kbd><kbd>D</kbd></p><span>up, down and turn</span></div>
            <div><p><kbd>{"\u2191"}</kbd><kbd>{"\u2190"}</kbd><kbd>{"\u2193"}</kbd><kbd>{"\u2192"}</kbd></p><span>fly in any direction</span></div>
            <div className="row"><kbd>T</kbd> take off <kbd>L</kbd> land <kbd className="long">Space</kbd> stop</div>
          </div>
          <p className="touch">On a phone or tablet you use the two sticks on the screen.</p>
        </section>
        <form onSubmit={send}>
          <h2>Watch somebody else fly</h2>
          <label htmlFor="code">The six digits on the pilot&rsquo;s screen</label>
          <div><input id="code" value={code} onChange={(e) => setCode(e.target.value.replace(/\D/g, "").slice(0, 6))} inputMode="numeric" autoComplete="off" placeholder="000000" aria-describedby="why" /><button className="plain" disabled={busy || code.length !== 6}>{busy && v.role === "viewer" ? "Looking\u2026" : "Watch"}</button></div>
          <p id="why" className="problem" role="status">{v.role === "viewer" ? why : ""}</p>
          <p className="fine">This also works for a real drone. Its pilot stands in the field, and this page only shows the camera.</p>
        </form>
      </main>
    </div>
  );
}
