import "@fontsource/m-plus-rounded-1c/latin-500.css";
import "@fontsource/m-plus-rounded-1c/latin-700.css";
import "@fontsource/m-plus-rounded-1c/latin-900.css";
import "./control.css";
import { useEffect, useMemo, useState, useSyncExternalStore, type FormEvent } from "react";
import { createRoot } from "react-dom/client";
import { Nav } from "../Nav";
import { Cockpit } from "./Cockpit";
import { Link } from "./link";

const WHY: Partial<Record<string, string>> = {
  unknown: "No drone is shared with this code. It ends when the pilot stops sharing.", wait: "Too many tries right now. Wait a minute, then try again.", full: "This room is full. Twelve people can watch at once.",
  closed: "The pilot has stopped sharing.", over: "This training flight has ended after ten minutes.", lost: "The connection was cut off. Try again.",
};

function Room() {
  const link = useMemo(() => new Link(), []), v = useSyncExternalStore(link.subscribe, link.read);
  const [code, setCode] = useState("");
  useEffect(() => { const given = location.hash.replace(/\D/g, ""); if (given.length === 6) link.watch(given); return () => link.leave(); }, [link]);
  if (v.status === "live") return <Cockpit link={link} />;
  const busy = v.status === "joining", send = (e: FormEvent) => { e.preventDefault(); if (code.length === 6) link.watch(code); };
  return (
    <main className="lobby">
      <header><h1><img src="/icon.svg" alt="" width="34" height="34" />Control room</h1><Nav here="drone" /></header>
      <div className="doors">
        <section>
          <h2>Watch a drone</h2>
          <p>See what the pilot sees, from anywhere. Type the six digits that the pilot's screen shows.</p>
          <form onSubmit={send}>
            <label htmlFor="code">Watch code</label>
            <div><input id="code" value={code} onChange={(e) => setCode(e.target.value.replace(/\D/g, "").slice(0, 6))} inputMode="numeric" autoComplete="off" placeholder="000000" aria-describedby="why" /><button className="go" disabled={busy || code.length !== 6}>{busy && v.role === "viewer" ? "Looking\u2026" : "Watch"}</button></div>
          </form>
          <p id="why" className="problem" role="status">{WHY[v.status] ?? ""}</p>
        </section>
        <section>
          <h2>Fly the training drone</h2>
          <p>Two sticks, a live camera and a peat field to explore. Others can watch you with a code. Nothing real moves.</p>
          <button className="go big" disabled={busy} onClick={() => link.fly()}>{busy && v.role === "pilot" ? "Getting ready\u2026" : "Fly"}</button>
          <dl>
            <div><dt>W S</dt><dd>up, down</dd></div><div><dt>A D</dt><dd>turn</dd></div><div><dt>Arrows</dt><dd>move</dd></div><div><dt>T L</dt><dd>take off, land</dd></div><div><dt>Space</dt><dd>stop</dd></div><div><dt>H C P</dt><dd>home, camera, photo</dd></div>
          </dl>
        </section>
      </div>
      <p className="fine">A real drone is flown only by its operator on site, in the SKOM DRONE app. This page can show its camera, never take it over.</p>
    </main>
  );
}

createRoot(document.getElementById("root")!).render(<Room />);
