import { Component, lazy, Suspense, useCallback, useEffect, useMemo, useRef, useState, useSyncExternalStore, type ReactNode } from "react";
import { Carto } from "./admin/Field";

import { DemoBar, Panel, Ring, Ringing, Tape, usePhase, Waiting } from "./Demo";
import { Chips } from "./Hud";
import { Landing } from "./Landing";
import { Live } from "./live";
import { TopBar } from "./Nav";
import { callFromBrowser, callMe, type BrowserCall } from "./phone";
import { isMapped, isPlace, mapped, type Mapped, usePlace, useLand } from "./places";
import { Story } from "./story";
import type { View } from "./Twin";
import { callVillage } from "./village";

const Twin = lazy(() => import("./Twin"));

const PROBLEM: Record<string, string> = {
  unknown: "No call has this code. Codes end when the call ends.",
  wait: "All training lines are busy right now. Wait a minute, then try again.",
  lost: "The live view was cut off. Type the code again.",
  cut: "The connection was cut off. Answer the call to start again.",
  busy: "Your phone was busy. Try again when you are off the phone.",
  "no-answer": "Nobody picked up. Try again, or answer in this page.",
  failed: "The call did not get through. Check the number, or answer in this page.",
};
/** What the stage can show while one leads the crew. */
type Sight = View | "map";
const LOOKS: [Sight, string][] = [["above", "From above"], ["orbit", "Free view"], ["map", "Map"]], FLYING: [Sight, string][] = [["chase", "Behind the drone"], ["eye", "Drone camera"], ["above", "From above"], ["map", "Map"]];
/** Still pictures for a browser that cannot draw the 3D field, one per chapter of the front page. */
const STILLS = ["hero", "home", "hero", "above", "above", "hero", "home"];

export default function App() {
  const live = useMemo(() => new Live(), []), story = useMemo(() => new Story(), []);
  const { status, drone, said } = useSyncExternalStore(live.subscribe, live.read);
  const demo = useHash() === "#demo";
  const [info, setInfo] = useState<{ number: string; browserCalls: boolean; callMe?: string[] }>({ number: "", browserCalls: false });
  const [call, setCall] = useState<BrowserCall | null>(null), [calling, setCalling] = useState(false), [typing, setTyping] = useState(false), [problem, setProblem] = useState("");
  const [flat, setFlat] = useState(false), [covered, setCovered] = useState(false), [chapter, setChapter] = useState(0);
  const pip = useRef<HTMLDivElement>(null), tag = useRef<HTMLDivElement>(null), chips = useRef<HTMLDivElement>(null), area = useRef<HTMLDivElement>(null);
  const calm = useCalm(), chosen = usePlace(), wanted = isPlace(drone?.site) ? drone.site : chosen; // whoever watches a phone call sees the place of that call
  const place = demo ? wanted : mapped(chosen), ground = useLand(place), { land } = ground; // the film on the front page only exists for the places mapped by hand
  const watching = demo && drone !== null && (status === "live" || status === "ended");
  const [phase, setPhase] = usePhase(watching ? drone : null, said);

  useEffect(() => { fetch("/api/info").then((r) => r.json()).then(setInfo).catch(() => {}); }, []);

  const reset = useCallback(() => { setCall((c) => { c?.hangUp(); return null; }); live.leave(); setTyping(false); setProblem(""); }, [live]);
  useEffect(() => { window.scrollTo(0, 0); if (!demo) reset(); }, [demo, reset]);
  const startTyping = () => { setProblem(""); setTyping(true); live.type(chosen); };
  const startCall = async () => {
    setCalling(true); setTyping(false); setProblem("");
    try {
      const c = await callFromBrowser(chosen, (why) => { setCall(null); if (why) setProblem(why); });
      setCall(c);
      live.join({ seat: c.seat });
    } catch (error) {
      setProblem(error instanceof Error ? error.message : "The call could not start.");
    }
    setCalling(false);
  };
  const askForCall = async (number: string, lang: "en" | "id") => {
    setCalling(true); setTyping(false); setProblem("");
    try { live.join({ seat: await callMe(number, chosen, lang) }); } catch (error) { setProblem((error as Error).message); }
    setCalling(false);
  };
  const join = (code: string) => { setProblem(""); setTyping(false); live.join({ code }); };

  const [picked, setPicked] = useState<Sight>("above"), up = drone?.airborne ?? false, looks = up ? FLYING : LOOKS;
  useEffect(() => { setPicked(up && phase !== "result" ? "chase" : "above"); }, [up, phase === "result"]); // eslint-disable-line react-hooks/exhaustive-deps
  const crossing = useCrossing(phase === "cross", calm);
  const sight: Sight = phase === "ring" || phase === "answer" ? "home" : phase === "cross" ? crossing : looks.some(([id]) => id === picked) ? picked : looks[0][0];
  const map = watching && (sight === "map" || (flat && phase !== "answer"));
  const view: View = !demo || sight === "map" ? "orbit" : sight;

  return (
    <div className={demo ? "app demo" : "app story"}>
      {demo ? <DemoBar phase={phase} live={watching} onLeave={() => { location.hash = ""; }} /> : <TopBar here="story" />}
      <div className="stage" style={isMapped(place) ? { backgroundImage: `url(/shots/${place}-${demo ? "home" : STILLS[chapter]}.jpg)` } : undefined}>
        {!flat && land && <Fallback onBroken={() => setFlat(true)}><Suspense fallback={null}><Twin onFlat={() => setFlat(true)} place={place} live={live} view={view} watching={watching} calm={calm} paused={map || (!demo && covered)} pip={pip} tag={tag} chips={chips} area={area} story={demo ? undefined : story} /></Suspense></Fallback>}
        {!demo && (flat ? <Reel story={story} place={mapped(chosen)} calm={calm} /> : <Tale story={story} chips={chips} area={area} />)}
        {map && land && <Carto key={place} village={callVillage(place)} peat={drone!.peat} sensor={land.alarm} you={drone!.you} satellite />}
        {watching && drone && !map && <>
          <Chips homes={drone.peat.homes} you={drone.you} box={chips} voices={phase === "cross"} />
          <div ref={area} className={drone.peat.fix.sure ? "area" : "area wide"}>{drone.peat.fix.hectares.toFixed(1)} ha</div>
          <div ref={tag} className="tag">{drone.height} cm</div>
          {up && view !== "eye" && <div ref={pip} className="pip"><span>Drone camera</span></div>}
        </>}
        {demo && land && sight === "home" && (!flat || isMapped(place)) && <Tape place={place} />}
        {demo && land?.made && flat && !map && <Carto key={place} village={callVillage(place)} peat={null} sensor={null} you={land.you} satellite />}
        {demo && land?.made && !flat && !map && <p className="credit">Map &copy; OpenStreetMap contributors, OpenMapTiles. Satellite: EOxCloudless 2016 by EOX</p>}
        {phase === "cross" && <p className="caption" key={String(crossing === "reveal")}>{crossing === "reveal" && !flat ? "This line is your answer." : "Where the lines cross, there is the fire."}</p>}
        {(phase === "lead" || phase === "result") && !flat && (
          <div className="pick looks" role="group" aria-label="View">{looks.map(([id, name]) => <button key={id} aria-pressed={sight === id} onClick={() => setPicked(id)}>{name}</button>)}</div>
        )}
      </div>
      {!demo ? <Landing calls={!!info.callMe?.length} story={story} onCover={setCovered} onChapter={setChapter} /> :
        !land ? <Waiting problem={ground.problem} onAgain={ground.again} /> :
        status === "ringing" ? <Ringing onStop={() => { reset(); startTyping(); }} /> :
        !watching ? <Ring number={info.number} voice={info.browserCalls} countries={info.callMe ?? []} onCall={askForCall} busy={status === "joining" || calling} problem={problem || PROBLEM[status === "lost" && typing ? "cut" : status] || ""} onAnswer={startTyping} onDial={startCall} onCode={join} /> :
        <Panel phase={phase} setPhase={setPhase} live={live} place={place} drone={drone!} said={said} typing={typing} call={call} over={status === "ended"} onAgain={reset} />}
    </div>
  );
}

/** After the first call the camera first follows one's own line, then rises until every home is in sight. */
function useCrossing(on: boolean, calm: boolean): Extract<Sight, "reveal" | "above"> {
  const [high, setHigh] = useState(false);
  useEffect(() => { if (!on) { setHigh(false); return; } const t = setTimeout(() => setHigh(true), calm ? 0 : 4600); return () => clearTimeout(t); }, [on, calm]);
  return high || calm ? "above" : "reveal";
}

/** What the homes say while the story plays. */
function Tale({ story, chips, area }: { story: Story; chips: React.RefObject<HTMLDivElement | null>; area: React.RefObject<HTMLDivElement | null> }) {
  const { homes, fix } = useSyncExternalStore(story.subscribe, story.read);
  return <><Chips homes={homes} box={chips} voices /><div ref={area} className={fix.sure ? "area" : "area wide"}>{fix.hectares.toFixed(1)} ha</div></>;
}
/** Without the 3D field the pictures stand still, but the numbers of the story still run. */
function Reel({ story, place, calm }: { story: Story; place: Mapped; calm: boolean }) {
  useEffect(() => { const t = setInterval(() => story.at(place, performance.now(), 0.1, true, calm), 100); return () => clearInterval(t); }, [story, place, calm]);
  return null;
}

function useHash() {
  return useSyncExternalStore((f) => { window.addEventListener("hashchange", f); return () => window.removeEventListener("hashchange", f); }, () => location.hash);
}
function useCalm() {
  const query = useMemo(() => window.matchMedia("(prefers-reduced-motion: reduce)"), []);
  return useSyncExternalStore((f) => { query.addEventListener("change", f); return () => query.removeEventListener("change", f); }, () => query.matches);
}

/** Without WebGL the call, the numbers and the map still work. */
class Fallback extends Component<{ children: ReactNode; onBroken: () => void }, { broken: boolean }> {
  state = { broken: false };
  static getDerivedStateFromError() { return { broken: true }; }
  componentDidCatch() { this.props.onBroken(); }
  render() { return this.state.broken ? null : this.props.children; }
}
