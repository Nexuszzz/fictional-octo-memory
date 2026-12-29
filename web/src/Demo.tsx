import { lazy, Suspense, useEffect, useRef, useState, type FormEvent, type ReactNode } from "react";
import { createPortal } from "react-dom";
import { Check, Mic, Phone } from "lucide-react";
import { compass } from "./admin/desk";
import { Desk, replies, useVoice, type Lang } from "./Desk";
import { Flight, Sign } from "./Hud";
import type { Drone, HomeState, Live, Said } from "./live";
import { callable, type BrowserCall } from "./phone";
import { FindButton, PlacePicker } from "./PlacePicker";
import { about, choosePlace, landOf, usePlace, type PlaceId } from "./places";
import { callVillage, outcome } from "./village";

const CallDashboard = lazy(() => import("./admin/CallDashboard"));

/** One demo in four steps. The server only knows two roles, resident and leader; the rest is the pace at which a visitor can follow. */
export type Phase = "ring" | "answer" | "cross" | "lead" | "result";
const STEPS: [string, Phase[]][] = [["Answer the call", ["ring", "answer"]], ["See the lines cross", ["cross"]], ["Lead the crew", ["lead"]], ["See the result", ["result"]]];

export function usePhase(drone: Drone | null, said: Said[]): [Phase, (p: Phase) => void] {
  // ``since``: the last thing that was said as a neighbour. Whatever comes after it is said as the crew leader.
  const [step, setStep] = useState<Phase>("cross"), [since, setSince] = useState(Infinity), role = drone?.role;
  useEffect(() => {
    if (role === "leader") setSince(said.at(-1)?.id ?? 0); else { setSince(Infinity); setStep("cross"); }
  }, [role]); // eslint-disable-line react-hooks/exhaustive-deps
  const spoke = said.some((s) => s.who === "caller" && s.id > since);
  useEffect(() => { if (spoke) setStep((s) => (s === "cross" ? "lead" : s)); }, [spoke]); // on a real phone nobody presses a button to go on
  return [!drone ? "ring" : role === "resident" ? "answer" : step, setStep];
}

export function DemoBar({ phase, live, onLeave }: { phase: Phase; live: boolean; onLeave: () => void }) {
  const now = STEPS.findIndex(([, phases]) => phases.includes(phase));
  return (
    <header className="top">
      <a className="brand" href="/" aria-label="Halo, how it works" onClick={(e) => { e.preventDefault(); onLeave(); }}><img src="/icon.svg" alt="" width="32" height="32" /><span>Halo</span></a>
      <ol className="progress" aria-label="The demo in four steps">{STEPS.map(([name], i) => <li key={name} className={i < now ? "past" : ""} aria-current={i === now ? "step" : undefined}><b>{i < now ? <Check size={15} strokeWidth={3} /> : i + 1}</b><span>{name}</span></li>)}</ol>
      <div className="end"><em className="training">Simulation</em><button className="plain" onClick={onLeave}>{live ? "Leave" : "Back"}</button></div>
    </header>
  );
}

/** A strip of the compass over the view from the window, so that "which way?" has an answer one can see. */
export function Tape({ place }: { place: PlaceId }) {
  const l = landOf(place), you = l.homes.find((h) => h.n === l.you)!, heading = ((Math.atan2(l.fire[0] - you.x, l.fire[1] - you.y) * 180) / Math.PI + 360) % 360;
  const names: Record<number, string> = { 0: "North", 45: "NE", 90: "East", 135: "SE", 180: "South", 225: "SW", 270: "West", 315: "NW" }, marks: ReactNode[] = [];
  for (let d = Math.ceil((heading - 58) / 15) * 15; d <= heading + 58; d += 15) { const deg = ((d % 360) + 360) % 360; marks.push(<li key={d} style={{ left: `${50 + ((d - heading) / 116) * 100}%` }} className={deg % 45 ? "" : "named"}>{deg % 45 ? "" : names[deg]}</li>); }
  return <div className="window"><ol aria-hidden="true">{marks}</ol><p>The view from your window, looking {compass(heading)}</p></div>;
}

/** Everybody is taken to the top of what has just changed, also those who listen to the page. */
function Head({ title, children }: { title: string; children?: ReactNode }) {
  const h = useRef<HTMLHeadingElement>(null);
  useEffect(() => { h.current?.focus({ preventScroll: true }); h.current?.closest(".panel")?.scrollTo(0, 0); window.scrollTo(0, 0); }, [title]);
  return <div className="headword"><h1 ref={h} tabIndex={-1}>{title}</h1>{children}</div>;
}

/** What went wrong is always on the screen, also on a small one. */
function Problem({ children }: { children: string }) {
  const p = useRef<HTMLParagraphElement>(null);
  useEffect(() => { if (children) p.current?.scrollIntoView({ block: "nearest" }); }, [children]);
  return <p className="problem" role="status" ref={p}>{children}</p>;
}

let typed: { number: string; lang: Lang } = { number: "", lang: "en" }; // still there when nobody picked up; gone when the page is left
/** Halo phones the visitor's own phone: the shortest way to hear what a home in the village hears. */
function CallMe({ countries, busy, onCall }: { countries: string[]; busy: boolean; onCall: (number: string, lang: Lang) => void }) {
  const [number, setNumber] = useState(typed.number), [lang, setLang] = useState(typed.lang);
  const send = (e: FormEvent) => { e.preventDefault(); if (number.trim()) { typed = { number, lang }; onCall(number, lang); } };
  return (
    <form className="callme" onSubmit={send}>
      <label htmlFor="mine">Your phone number</label>
      <div><input id="mine" type="tel" value={number} onChange={(e) => setNumber(e.target.value)} maxLength={24} autoComplete="tel" placeholder={`${countries[0]} \u2026`} aria-describedby="mine-note" /><button className="go" disabled={busy || !number.trim()}><Phone /> {busy ? "Calling\u2026" : "Call me"}</button></div>
      <div className="tongue"><span id="tongue">Halo speaks</span><div className="pick" role="group" aria-labelledby="tongue">{(["en", "id"] as Lang[]).map((l) => <button key={l} type="button" aria-pressed={lang === l} onClick={() => setLang(l)}>{l === "en" ? "English" : "Indonesian"}</button>)}</div></div>
      <small id="mine-note">One free practice call to a phone in {callable(countries)}. Your number is not saved.</small>
    </form>
  );
}

/** While the phone on the table rings. */
export function Ringing({ onStop }: { onStop: () => void }) {
  return (
    <main className="panel ring" aria-busy="true">
      <Head title="Pick up your phone">
        <p>Halo is calling you now. It first asks whether you are ready: just say yes.</p>
        <p>Then you are a neighbor of the field in this picture. Answer in your own words, and interrupt Halo whenever you like. This page follows your call.</p>
      </Head>
      <button className="plain wide" onClick={onStop}>Answer in this page instead</button>
    </main>
  );
}

type RingProps = { number: string; voice: boolean; countries: string[]; busy: boolean; problem: string; onAnswer: () => void; onDial: () => void; onCode: (code: string) => void; onCall: (number: string, lang: Lang) => void };
export function Ring({ number, voice, countries, busy, problem, onAnswer, onDial, onCode, onCall }: RingProps) {
  const id = usePlace(), { you, made, mapped = 9, homes } = landOf(id), missing = homes.length - mapped;
  return (
    <main className="panel ring">
      <Head title="Your phone is ringing">
        <p>You live in house {you}, at the edge of a {about(id).field}. A sensor out there has just reported heat, and now Halo is calling you.</p>
        <p>After the call you see where your answer lands on the map, and then you lead the crew. It takes about two minutes.</p>
        {made && <p>{missing === 0 ? "The land and the houses are real, the fire is not." : missing === homes.length ? "The land is real, the fire is not. The map has no houses here, so Halo made up nine." : `The land is real, the fire is not. The map has only ${mapped} ${mapped === 1 ? "house" : "houses"} near this field, so Halo made up ${missing} more.`}</p>}
      </Head>
      <div className="answers">
        {voice && <button className="go" disabled={busy} onClick={onDial}><Mic className="shake" /> {busy ? "Connecting\u2026" : "Answer with my microphone"}</button>}
        <button className={voice ? "plain" : "go"} disabled={busy} onClick={onAnswer}>{!voice && <Phone className="shake" />} {busy && !voice ? "Connecting\u2026" : voice ? "Answer by tapping" : "Answer the call"}</button>
        <small>{voice ? "The microphone call runs over Twilio. By tapping, you have the same conversation without one." : "You tap or type your answers. Halo speaks through your browser."}</small>
      </div>
      {countries.length > 0 && <section className="own"><h2>Or let Halo call your phone</h2><CallMe countries={countries} busy={busy} onCall={onCall} /></section>}
      <Problem>{problem}</Problem>
      <div className="where"><span>Where it happens</span><PlacePicker /></div>
      {number && <details><summary>{countries.length ? "Or call Halo yourself" : "Use a real phone instead"}</summary><p>Call <a href={`tel:${number}`}>{number}</a>. Halo reads out a code that shows your call on this page.</p><CodeForm busy={busy} onCode={onCode} /></details>}
    </main>
  );
}

/** A place that was not mapped by hand is read from the open map first. */
export function Waiting({ problem, onAgain }: { problem: string; onAgain: () => void }) {
  return (
    <main className="panel ring" aria-busy={!problem}>
      <Head title={problem ? "This place could not be opened" : "Reading the map of this place"}>
        <p role="status">{problem || "Halo gets the houses, roads and water around it from the open map, and lights a simulated fire in the middle."}</p>
      </Head>
      {problem && <div className="answers"><FindButton main>Pick another place</FindButton><button className="plain" onClick={onAgain}>Try again</button></div>}
      <div className="where"><span>Where it happens</span><PlacePicker /></div>
    </main>
  );
}

/** Whoever is on the phone already watches their own village with the code they heard. */
function CodeForm({ busy, onCode }: { busy: boolean; onCode: (code: string) => void }) {
  const [code, setCode] = useState("");
  const send = (e: FormEvent) => { e.preventDefault(); if (code.length === 4) onCode(code); };
  return (
    <form className="code" onSubmit={send}>
      <label htmlFor="code">The four digits Halo reads out</label>
      <div><input id="code" value={code} onChange={(e) => setCode(e.target.value.replace(/\D/g, "").slice(0, 4))} inputMode="numeric" autoComplete="off" placeholder="0000" /><button className="plain" disabled={code.length !== 4 || busy}>{busy ? "Looking\u2026" : "Show my call"}</button></div>
    </form>
  );
}

type Task = { id: string; label: string; say: Record<Lang, string>; done: RegExp; extra?: boolean };
const TASKS: Task[] = [
  { id: "where", label: "Where is the fire?", say: { en: "where is the fire?", id: "di mana apinya?" }, done: /where.*(fire|burn)|di\s?mana.*(api|kebakaran)/i },
  { id: "who", label: "Who is coming?", say: { en: "who is coming?", id: "siapa yang datang?" }, done: /who.*(com|way)|siapa.*(datang|jalan)/i },
  { id: "tell", label: "Tell the crew to bring masks", say: { en: "tell the crew to bring masks", id: "bilang ke regu, bawa masker" }, done: /tell (the crew|them|everyone)|bilang/i },
  { id: "drone", label: "Send the drone ahead", say: { en: "go forward two meters and look", id: "maju dua meter lalu lihat" }, done: /forward|take off|maju|terbang/i, extra: true },
];

type PanelProps = { phase: Phase; setPhase: (p: Phase) => void; live: Live; place: PlaceId; drone: Drone; said: Said[]; typing: boolean; call: BrowserCall | null; over: boolean; onAgain: () => void };
export function Panel({ phase, setPhase, live, place, drone, said, typing, call, over, onAgain }: PanelProps) {
  const [lang, setLang] = useState<Lang>("en"), [aloud, setAloud] = useState(true), [board, setBoard] = useState(false);
  const speaking = useVoice(said, typing && aloud, lang), { peat } = drone;
  const say = (t: string) => live.say(t), press = (digit: string) => (call ?? live).key(digit);
  const desk = (options: string[]) => typing && !over
    ? <Desk options={options} lang={lang} aloud={aloud} onSay={say} onLang={() => { setLang(lang === "en" ? "id" : "en"); live.key("language"); }} onAloud={() => setAloud(!aloud)} />
    : <p className="hint">{over ? "The call has ended." : call ? "Speak into your microphone." : "Go on speaking on your phone."}</p>;
  const asked = said.filter((s) => s.who === "caller").map((s) => s.text), open = TASKS.filter((t) => !t.extra && !asked.some((a) => t.done.test(a)));
  const options = replies(place, said), end = over && phase !== "result";

  return (
    <main className={`panel ${phase}`}>
      {phase === "answer" && <>
        <Head title="Tell Halo what you see"><p>You are in house {drone.you}. Look at the smoke outside and answer the way you would on the phone.</p></Head>
        <Conversation said={said} thinking={drone.thinking} speaking={speaking} />
        {desk(options)}
      </>}

      {phase === "cross" && <>
        <Landed you={peat.homes.find((h) => h.n === drone.you)} />
        <Tally peat={peat} />
        <ul className="homes" aria-label="What the homes say">{[...peat.homes].sort((a, b) => Number(b.n === drone.you) - Number(a.n === drone.you) || a.n - b.n).map((h) => <li key={h.n} className={h.status}><b>{h.n}</b><span>{h.n === drone.you ? "You" : `House ${h.n}`}</span><em>{words(h)}</em><Sign home={h} /></li>)}</ul>
        <button className="go wide" disabled={!peat.fix.sure} onClick={() => setPhase("lead")}>{peat.fix.sure ? "Go to the fire post" : "Waiting for lines that cross\u2026"}</button>
        {!typing && <p className="hint">Halo now asks you to lead the crew. You can speak at any time.</p>}
      </>}

      {phase === "lead" && <>
        <Head title="Now you lead the crew">{!drone.airborne && <p>You call the same number, now from the fire post. Ask what you need to know before anybody goes in.</p>}</Head>
        <Tally peat={peat} />
        {drone.airborne && <div className="safety"><Flight drone={drone} /><div>{(call || typing) && <button className="plain" onClick={() => press("0")}>Stop</button>}<button className="land" disabled={drone.landing} onClick={() => live.land()}>{drone.landing ? "Landing\u2026" : "Land"}</button></div></div>}
        <ul className="tasks" aria-label="Ask Halo">{TASKS.map((t) => {
          const done = asked.some((a) => t.done.test(a)), next = t === open[0];
          return <li key={t.id}><button className={next ? "next" : done ? "done" : ""} disabled={!typing || over} onClick={() => say(t.say[lang])}><strong>{t.label}</strong><span>{done ? "asked" : t.extra ? "optional" : ""}</span></button></li>;
        })}</ul>
        <Conversation said={said} thinking={drone.thinking} speaking={speaking} short />
        {desk(options)}
        <button className={open.length ? "plain wide" : "go wide"} onClick={() => setPhase("result")}>{open.length ? "Skip to the result" : "See the result"}</button>
      </>}

      {phase === "result" && <Result place={place} drone={drone} onBoard={() => setBoard(true)} onAgain={onAgain} onBack={over ? undefined : () => setPhase("lead")} />}
      {end && <button className="go wide" onClick={phase === "answer" ? onAgain : () => setPhase("result")}>{phase === "answer" ? "The call has ended. Start again" : "See the result"}</button>}
      {board && createPortal(<Suspense fallback={null}><CallDashboard village={callVillage(place)} peat={peat} said={said} site={landOf(place)} close={() => setBoard(false)} /></Suspense>, document.body)}
    </main>
  );
}

/** What became of the visitor's own answer. Not everybody gives a line, and the page must not claim it. */
function Landed({ you }: { you?: HomeState }) {
  if (you?.help) return <Head title="Your house comes first"><p>In a real alarm you would now be talking to the crew leader. Your house is marked for everybody, and Halo goes on calling the other homes.</p></Head>;
  if (you?.status === "sees" && you.toward !== null) return <Head title="Your answer is now a line"><p>Halo is calling the other homes at the same time. One line is only a direction. Two or more give a place.</p></Head>;
  return <Head title="Now the other homes answer"><p>You gave no direction, and that is fine: Halo calls the other homes at the same time. One line is only a direction. Two or more give a place.</p></Head>;
}

const words = (h: HomeState) => h.help ? "needs help" : ({ sees: h.toward === null ? "sees smoke" : `smoke to the ${compass(h.toward)}`, smells: "only smells it", clear: "sees nothing", no_answer: "no answer, will be called again", calling: "phone is ringing\u2026", waiting: "will be called next" })[h.status];

/** What a crew leader needs to know, the same in every step: how much ground is left, and who says so. */
function Tally({ peat }: { peat: Drone["peat"] }) {
  const { fix, widest, homes, crew, needed } = peat, lines = homes.filter((h) => h.status === "sees" && h.toward !== null).length;
  const coming = crew.filter((c) => c.status === "coming"), left = fix.sure ? Math.min(fix.hectares, widest) : widest;
  return (
    <div className="tally">
      <p className="left"><b>{left.toFixed(1)}</b> hectares to search{fix.sure && <span>, down from {widest.toFixed(0)}</span>}</p>
      <div className="gauge" aria-hidden="true"><i style={{ width: `${Math.max(1.5, (left / widest) * 100)}%` }} /></div>
      <p>{lines} of {homes.length} homes gave a line. {coming.length} of {needed} volunteers are coming{coming.some((c) => c.pump) && ", with a pump"}.</p>
    </div>
  );
}

function Result({ place, drone, onBoard, onAgain, onBack }: { place: PlaceId; drone: Drone; onBoard: () => void; onAgain: () => void; onBack?: () => void }) {
  const o = outcome(place, drone.peat), other: PlaceId = place === "kalampangan" ? "jambangan" : "kalampangan";
  return <>
    <Head title={o.sure ? `From ${o.from.toFixed(0)} hectares to ${o.to.toFixed(1)}` : "The lines have not crossed yet"} />
    <div className="shrunk">
      {o.sure && <div aria-hidden="true"><i /><i style={{ width: `${Math.max(9, Math.sqrt(o.to / o.from) * 100)}%` }} /></div>}
      <p>{o.sure ? "The small circle is the ground the crew still has to search, drawn to scale inside the field they started with. The difference is what people could see from home." : "Not enough homes saw smoke, so Halo only knows a direction, and says so."}</p>
    </div>
    <table className="outcome"><tbody>
      {o.sure && <tr><th scope="row">From Halo&rsquo;s estimate to the simulated fire</th><td>{Math.round(o.off)} m</td></tr>}
      <tr><th scope="row">Homes that gave a line, by ordinary phone</th><td>{o.lines} of {o.homes}</td></tr>
      <tr><th scope="row">Volunteers on the way{o.pump && ", with a pump"}</th><td>{o.coming}</td></tr>
      {o.first !== null && <tr><th scope="row">The first one arrives</th><td>{o.first === 0 ? "now" : `in ${o.first} min`}</td></tr>}
    </tbody></table>
    <div className="onward">
      <button className="go" onClick={onBoard}>See this alarm on the dashboard</button>
      <button className="plain" onClick={() => { onAgain(); choosePlace(other); }}>Play again in {about(other).short}</button>
      {onBack && <button className="quiet" onClick={onBack}>Back to the call</button>}
      <a className="quiet" href="#">How it works</a>
    </div>
    <p className="hint">The land is real. The people, the calls and the fire are simulated, and the volunteers&rsquo; minutes pass ten times faster.</p>
  </>;
}

const WHO: Record<Said["who"], string> = { caller: "You", halo: "Halo", understood: "Noted", viewer: "Viewer", flown: "Drone" };
export function Conversation({ said, thinking, speaking, short }: { said: Said[]; thinking: boolean; speaking: boolean; short?: boolean }) {
  const log = useRef<HTMLDivElement>(null);
  useEffect(() => { const el = log.current!; el.scrollTop = el.scrollHeight; const resize = new ResizeObserver(() => { el.scrollTop = el.scrollHeight; }); resize.observe(el); return () => resize.disconnect(); }, [said, thinking]);
  return (
    <div className={short ? "talk short" : "talk"}>
      <p className={speaking ? "line speaking" : "line"}><i aria-hidden="true"><b /><b /><b /><b /></i>{speaking ? "Halo is speaking" : thinking ? "Halo is thinking" : "On the line with Halo"}</p>
      <div ref={log} className="log" role="log" aria-label="Conversation" tabIndex={0}>
        {said.map((s) => s.who === "understood" ? <p key={s.id} className="understood"><b>{WHO[s.who]}</b><span>{s.text.split(" \u00b7 ").join(", ")}</span></p> : <p key={s.id} className={s.who}><b>{WHO[s.who]}</b><span>{s.text}</span></p>)}
      </div>
    </div>
  );
}
