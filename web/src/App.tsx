import { Component, lazy, Suspense, useEffect, useMemo, useRef, useState, useSyncExternalStore, type FormEvent, type ReactNode } from "react";
import { Chips, Flight, Homes, Subtitles } from "./Hud";
import { Live } from "./live";
import { callFromBrowser, type BrowserCall } from "./phone";
import type { View } from "./scene/Twin";

const Twin = lazy(() => import("./scene/Twin"));
const VIEWS: [View, string][] = [["orbit", "Alley"], ["chase", "Drone"], ["eye", "Drone's eye"]];

const PROBLEM: Record<string, string> = {
  unknown: "No call has this code. Codes end when the call ends.",
  wait: "Too many wrong codes. Wait a minute, then try again.",
  lost: "The live view was cut off. Type the code again.",
};

export default function App() {
  const live = useMemo(() => new Live(), []);
  const { status, drone, said } = useSyncExternalStore(live.subscribe, live.read);
  const [info, setInfo] = useState({ number: "", browserCalls: false });
  const [view, setView] = useState<View>("orbit");
  const [call, setCall] = useState<BrowserCall | null>(null);
  const [calling, setCalling] = useState(false);
  const [problem, setProblem] = useState("");
  const pip = useRef<HTMLDivElement>(null), tag = useRef<HTMLDivElement>(null), chips = useRef<HTMLDivElement>(null);
  const calm = useCalm();
  const watching = status === "live" || (status === "ended" && drone !== null);

  useEffect(() => { fetch("/api/info").then((r) => r.json()).then(setInfo).catch(() => {}); }, []);
  useEffect(() => { if (watching && !call) (document.activeElement as HTMLElement | null)?.blur(); }, [watching, call]);

  const startCall = async () => {
    setCalling(true);
    setProblem("");
    try {
      const c = await callFromBrowser((why) => { setCall(null); if (why) setProblem(why); });
      setCall(c);
      live.join({ seat: c.seat });
    } catch (error) {
      setProblem(error instanceof Error ? error.message : "The call could not start.");
    }
    setCalling(false);
  };

  return (
    <div className={`app ${watching ? "watching" : ""}`}>
      <div className="stage" aria-hidden="true">
        <Fallback><Suspense fallback={null}><Twin live={live} view={watching ? view : "orbit"} watching={watching} calm={calm} pip={pip} tag={tag} chips={chips} /></Suspense></Fallback>
      </div>

      <header>
        <h1><img src="/icon.svg" alt="" width="34" height="34" />Halo</h1>
        <p className="mode">TRAINING</p>
        {watching && drone && <p className="role">{drone.role === "resident" ? <><span>You live in </span>house {drone.you}</> : <><span>You are the </span>firefighter</>}</p>}
        {watching && drone?.role === "firefighter" && (
          <div className="views" role="group" aria-label="Camera">
            {VIEWS.map(([id, name]) => <button key={id} aria-pressed={view === id} onClick={() => setView(id)}>{name}</button>)}
          </div>
        )}
      </header>

      {!watching && (
        <Door number={info.number} busy={status === "joining"} problem={problem || PROBLEM[status] || ""} onCode={(code) => { setProblem(""); live.join({ code }); }}
          onCall={info.browserCalls ? startCall : undefined} calling={calling || (call !== null && status === "joining")} />
      )}

      {watching && drone && (
        <>
          <Chips drone={drone} box={chips} />
          <div ref={tag} className="tag" aria-hidden="true"><b>{drone.height} cm</b>{drone.landing ? "Landing" : drone.doing}</div>
          <Homes drone={drone} />
          {drone.airborne && view !== "eye" && <div ref={pip} className="pip"><span>Drone camera</span></div>}
          <Subtitles said={said} thinking={drone.thinking} />
          <div className="actions">
            {status === "ended" ? (
              <button className="plain" onClick={() => live.leave()}>Call ended. Watch another</button>
            ) : (
              <>
                {drone.airborne && <Flight drone={drone} />}
                {call && drone.airborne && <button className="plain" onClick={() => call.key("0")}>Stop</button>}
                {drone.airborne && <button className="land" disabled={drone.landing} onClick={() => live.land()}>{drone.landing ? "Landing" : "Land the drone"}</button>}
                {call && <button className="plain" onClick={call.hangUp}>Hang up</button>}
              </>
            )}
          </div>
          {!calm && drone.airborne && drone.doing && !drone.landing && drone.height < 12 && <div className="rush" aria-hidden="true" />}
        </>
      )}
    </div>
  );
}

function Door({ number, busy, problem, onCode, onCall, calling }: { number: string; busy: boolean; problem: string; onCode: (code: string) => void; onCall?: () => void; calling: boolean }) {
  const [code, setCode] = useState("");
  const send = (e: FormEvent) => { e.preventDefault(); if (code.length === 4) onCode(code); };
  return (
    <main className="door">
      <h2>Who's still inside?</h2>
      <p className="lead">When a fire starts, Halo phones every home at once, asks who is out, and tells the firefighters who is not.</p>
      {number ? <a className="number" href={`tel:${number}`}>{pretty(number)}</a> : <p className="number missing">Phone number not set up yet</p>}
      <p>Call and play a neighbour. Then ask what a firefighter would ask: <q>who is still inside?</q></p>
      {onCall && <button className="plain wide" onClick={onCall} disabled={calling}>{calling ? "Calling…" : "Call from this browser"}</button>}
      <form onSubmit={send}>
        <label htmlFor="code">On the phone already? Type your view code</label>
        <div>
          <input id="code" value={code} onChange={(e) => setCode(e.target.value.replace(/\D/g, "").slice(0, 4))} inputMode="numeric" autoComplete="off" placeholder="0000" aria-describedby="problem" />
          <button className="go" disabled={code.length !== 4 || busy}>{busy && !calling ? "Looking…" : "Watch my call"}</button>
        </div>
      </form>
      <p id="problem" className="problem" role="status">{problem}</p>
    </main>
  );
}

const pretty = (n: string) => n.replace(/^\+1(\d{3})(\d{3})(\d{4})$/, "+1 $1 $2 $3").replace(/^\+62(\d{3})(\d{4})(\d+)$/, "+62 $1 $2 $3");

function useCalm() {
  const query = useMemo(() => window.matchMedia("(prefers-reduced-motion: reduce)"), []);
  return useSyncExternalStore((f) => { query.addEventListener("change", f); return () => query.removeEventListener("change", f); }, () => query.matches);
}

/** Without WebGL the phone, the numbers and the conversation still work. */
class Fallback extends Component<{ children: ReactNode }, { broken: boolean }> {
  state = { broken: false };
  static getDerivedStateFromError() { return { broken: true }; }
  render() { return this.state.broken ? <p className="flat">This browser cannot draw the 3D alley. The list of homes still works.</p> : this.props.children; }
}
