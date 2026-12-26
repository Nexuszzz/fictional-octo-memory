import { Component, lazy, Suspense, useEffect, useMemo, useRef, useState, useSyncExternalStore, type ReactNode } from "react";
import { Desk } from "./Desk";
import { Board, Chips, Flight, Path, Subtitles } from "./Hud";
import { CodeForm, Landing } from "./Landing";
import { Live } from "./live";
import { Nav } from "./Nav";
import { callFromBrowser, type BrowserCall } from "./phone";
import { isPlace, usePlace } from "./places";
import { PlacePicker } from "./Places";
import type { View } from "./Twin";
import { Story } from "./story";

const Twin = lazy(() => import("./Twin"));
const VIEWS: [View, string][] = [["orbit", "Field"], ["chase", "Drone"], ["eye", "Drone's eye"]];

const PROBLEM: Record<string, string> = {
  unknown: "No call has this code. Codes end when the call ends.",
  wait: "Too many tries right now. Wait a minute, then try again.",
  lost: "The live view was cut off. Type the code again.",
  cut: "The connection was cut off. Press the button to start again.",
};

export default function App() {
  const live = useMemo(() => new Live(), []), story = useMemo(() => new Story(), []);
  const { status, drone, said } = useSyncExternalStore(live.subscribe, live.read);
  const [info, setInfo] = useState({ number: "", browserCalls: false });
  const [view, setView] = useState<View>("orbit");
  const [call, setCall] = useState<BrowserCall | null>(null);
  const [calling, setCalling] = useState(false);
  const [typing, setTyping] = useState(false);
  const [problem, setProblem] = useState("");
  const pip = useRef<HTMLDivElement>(null), tag = useRef<HTMLDivElement>(null), chips = useRef<HTMLDivElement>(null), area = useRef<HTMLDivElement>(null);
  const calm = useCalm(), chosen = usePlace(), place = isPlace(drone?.site) ? drone.site : chosen; // whoever watches a phone call sees the place of that call
  const watching = status === "live" || (status === "ended" && drone !== null);

  useEffect(() => { fetch("/api/info").then((r) => r.json()).then(setInfo).catch(() => {}); }, []);
  useEffect(() => { if (watching && !call) (document.activeElement as HTMLElement | null)?.blur(); }, [watching, call]);

  const startTyping = () => { setProblem(""); setTyping(true); setView("orbit"); live.type(chosen); };
  const startCall = async () => {
    setCalling(true);
    setTyping(false);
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

  const busy = status === "joining", ringing = calling || (call !== null && busy), wrong = problem || PROBLEM[status === "lost" && typing ? "cut" : status] || "";
  const ways = (
    <div className="ways">
      {info.number && <a className="number" href={`tel:${info.number}`}>{pretty(info.number)}</a>}
      {info.browserCalls && <button className="go" onClick={startCall} disabled={ringing}>{ringing ? "Calling\u2026" : "Call from this browser"}</button>}
      <button className={info.browserCalls ? "plain" : "go"} onClick={startTyping} disabled={busy}>{busy && !ringing ? "Connecting\u2026" : "Try it without a phone"}</button>
    </div>
  );

  return (
    <div className={`app ${watching ? "watching" : ""} ${watching && typing ? "typing" : ""}`}>
      <div className="stage" aria-hidden="true">
        <Fallback><Suspense fallback={null}><Twin place={place} live={live} view={watching ? view : "orbit"} watching={watching} calm={calm} pip={pip} tag={tag} chips={chips} area={area} story={story} /></Suspense></Fallback>
      </div>

      <header>
        <h1><img src="/icon.svg" alt="" width="34" height="34" />Halo</h1>
        <p className="mode">TRAINING</p>
        {!watching && <PlacePicker />}
        {!watching && <Nav here="user" />}
        {watching && drone && <p className="role">{drone.role === "resident" ? <><span>You live in </span>house {drone.you}</> : <><span>You lead the </span>crew</>}</p>}
        {watching && drone?.role === "leader" && (
          <div className="views" role="group" aria-label="Camera">
            {VIEWS.map(([id, name]) => <button key={id} aria-pressed={view === id} onClick={() => setView(id)}>{name}</button>)}
          </div>
        )}
      </header>

      {!watching && (
        <>
          <Tale story={story} chips={chips} area={area} />
          <Landing place={place} story={story} actions={ways} roles={
            <div className="roles">
              <article><h4>Be the village</h4><p>You see smoke, then you lead the crew. Two minutes, by phone or on this page.</p>{ways}<CodeForm busy={busy} onCode={(code) => { setProblem(""); setTyping(false); live.join({ code }); }} /></article>
              <article><h4>Take the desk</h4><p>Admin mode: start an alarm, see who says what, send the crew a message.</p><a className="go" href="/admin/">Open the desk</a></article>
              <article><h4>Fly the drone</h4><p>Two sticks and a live camera, or watch somebody else&rsquo;s drone with a code.</p><a className="go" href="/control/">Open the control room</a></article>
            </div>
          } />
          <p className="problem" role="status">{wrong}</p>
        </>
      )}

      {watching && drone && (
        <>
          <Chips homes={drone.peat.homes} you={drone.you} box={chips} voices />
          <Path drone={drone} />
          <div ref={area} className={`area ${drone.peat.fix.sure ? "sure" : ""}`} aria-hidden="true">{drone.peat.fix.hectares.toFixed(1)} ha</div>
          <div ref={tag} className="tag" aria-hidden="true"><b>{drone.height} cm</b>{drone.landing ? "Landing" : drone.doing}</div>
          <Board drone={drone} />
          {drone.airborne && view !== "eye" && <div ref={pip} className="pip"><span>Drone camera</span></div>}
          <Subtitles said={said} thinking={drone.thinking} />
          {typing && status === "live" && <Desk drone={drone} said={said} place={place} onSay={(t) => live.say(t)} onKey={(d) => live.key(d)} />}
          <div className="actions">
            {status === "ended" ? (
              <button className="plain" onClick={() => live.leave()}>Call ended. Start again</button>
            ) : (
              <>
                {drone.airborne && <Flight drone={drone} />}
                {(call || typing) && drone.airborne && <button className="plain" onClick={() => (call ?? live).key("0")}>Stop</button>}
                {drone.airborne && <button className="land" disabled={drone.landing} onClick={() => live.land()}>{drone.landing ? "Landing" : "Land"}</button>}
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

/** What the homes say while the story plays. */
function Tale({ story, chips, area }: { story: Story; chips: React.RefObject<HTMLDivElement | null>; area: React.RefObject<HTMLDivElement | null> }) {
  const { homes, fix } = useSyncExternalStore(story.subscribe, story.read);
  return <><Chips homes={homes} box={chips} voices /><div ref={area} className={`area ${fix.sure ? "sure" : ""}`} aria-hidden="true">{fix.hectares.toFixed(1)} ha</div></>;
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
  render() { return this.state.broken ? <p className="flat">This browser cannot draw the 3D field. The list still works.</p> : this.props.children; }
}
