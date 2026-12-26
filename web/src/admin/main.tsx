import "@fontsource/m-plus-rounded-1c/latin-500.css";
import "@fontsource/m-plus-rounded-1c/latin-700.css";
import "@fontsource/m-plus-rounded-1c/latin-900.css";
import "./admin.css";
import { useEffect, useMemo, useRef, useState, useSyncExternalStore, type FormEvent } from "react";
import { createRoot } from "react-dom/client";
import { Nav } from "../Nav";
import { clock, compass, Desk, report, told, type Alarm, type View } from "./desk";
import { Map } from "./Map";

const HOME: Record<string, string> = { sees: "sees smoke", smells: "only smells it", clear: "notices nothing", no_answer: "no answer", calling: "calling", waiting: "not called yet" };
const CREW: Record<string, string> = { calling: "calling", no_answer: "no answer", cannot: "cannot come", waiting: "not needed yet" };
const QUICK = ["Bring masks and closed boots", "Meet at the fire post", "Wait for me, the ground is hot"];
const TRY = ["Well, something grey is coming up over the mosque, quite far off", "Nggak kelihatan apa-apa, cuma baunya kayak orang bakar sampah", "Sorry, who is this? Is this a robot?"];

function Room() {
  const desk = useMemo(() => new Desk(), []), v = useSyncExternalStore(desk.subscribe, desk.read);
  const [real, setReal] = useState(false), [door, setDoor] = useState({ set: false, in: false }), [tab, setTab] = useState<"alarm" | "crew" | "log" | "ear">("alarm");
  const look = () => fetch("/api/admin/me").then((r) => r.json()).then(setDoor).catch(() => {});
  useEffect(() => { void look(); }, []);
  useEffect(() => { if (!real || door.in) desk.open(real); else desk.close(); return () => desk.close(); }, [desk, real, door.in]);
  useEffect(() => { if (v.status === "locked") void look(); }, [v.status]);
  const outside = real && !door.in;
  return (
    <div className={`post tab-${tab}`}>
      <header>
        <h1><img src="/icon.svg" alt="" width="34" height="34" />Halo desk</h1>
        <p className={`mode ${real && v.village?.real ? "live" : ""}`}>{real && !outside ? (v.alarm?.drill ? "DRILL" : "REAL VILLAGE") : "TRAINING"}</p>
        <div className="which" role="group" aria-label="Village">
          <button aria-pressed={!real} onClick={() => setReal(false)}>Training</button><button aria-pressed={real} onClick={() => setReal(true)}>Real village</button>
        </div>
        {real && door.in && <button className="link" onClick={() => fetch("/api/admin/logout", { method: "POST" }).then(look)}>Sign out</button>}
        <Nav here="admin" />
      </header>
      {outside ? <Login set={door.set} onIn={look} /> : v.village && v.system ? <Open desk={desk} v={v} tab={tab} setTab={setTab} /> : (
        <p className="wait" role="status">{v.status === "joining" ? "Opening the desk\u2026" : v.status === "wait" ? "All training desks are taken right now. Try again in a few minutes." : <>The connection was cut off. <button className="link" onClick={() => desk.open(real)}>Open the desk again</button></>}</p>
      )}
    </div>
  );
}

function Login({ set, onIn }: { set: boolean; onIn: () => void }) {
  const [password, setPassword] = useState(""), [why, setWhy] = useState("");
  const send = async (e: FormEvent) => {
    e.preventDefault();
    const r = await fetch("/api/admin/login", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ password }) }).catch(() => null);
    if (r?.ok) onIn(); else setWhy(r?.status === 403 ? "That is not the password." : r?.status === 429 ? "Too many tries. Wait ten minutes." : "The server cannot be reached.");
  };
  return (
    <main className="login">
      <h2>The real village</h2>
      {set ? (
        <form onSubmit={send}>
          <p>Real people are phoned from here, so it takes the password of the fire post.</p>
          <label htmlFor="password">Password</label>
          <div><input id="password" type="password" autoComplete="current-password" value={password} onChange={(e) => setPassword(e.target.value)} /><button className="go" disabled={!password}>Sign in</button></div>
          <p className="why" role="alert">{why}</p>
        </form>
      ) : <p>This server has no real village yet. Whoever runs it sets VILLAGE_FILE, ALARM_TOKEN and ADMIN_PASSWORD. The training desk works the same way, with made-up people.</p>}
    </main>
  );
}

function Open({ desk, v, tab, setTab }: { desk: Desk; v: View; tab: string; setTab: (t: "alarm" | "crew" | "log" | "ear") => void }) {
  const village = v.village!, a = v.alarm, running = a !== null && !a.over, [sensor, setSensor] = useState<number | null>(village.nodes[0]?.id ?? null);
  const log = useRef<HTMLOListElement>(null), seen = a?.homes.filter((h) => h.status === "sees").length ?? 0, coming = a?.crew.filter((c) => c.status === "coming") ?? [];
  useEffect(() => { log.current?.scrollTo({ top: 0 }); }, [v.notes.length]);
  return (
    <>
      <section className="field">
        <Map village={village} alarm={a} wind={v.wind} sensor={sensor} onSensor={running ? undefined : setSensor} />
        {a && (
          <div className={`estimate ${a.fix.sure ? "sure" : ""}`}>
            <p><b>{a.fix.hectares.toFixed(a.fix.hectares < 10 ? 1 : 0)}</b><span>hectares<br />to search</span></p>
            <p className="near">{seen ? <>My estimate: {a.near.meters} m {compass(a.near.degrees)} of the {a.near.place}{a.fix.sure ? "" : ". The lines do not cross yet."}</> : "Nobody has seen smoke yet"}</p>
          </div>
        )}
      </section>

      <div className="tabs" role="tablist">{([["alarm", "Alarm"], ["crew", "People"], ["log", "Journal"], ["ear", "AI"]] as const).map(([id, name]) => <button key={id} role="tab" aria-selected={tab === id} onClick={() => setTab(id)}>{name}</button>)}</div>

      <section className="side alarm">
        {running ? <Running desk={desk} a={a} coming={coming.length} real={village.real} /> : <Start desk={desk} v={v} sensor={sensor} setSensor={setSensor} />}
      </section>

      <section className="side people">
        <h2>People</h2>
        <h3>{coming.length} of {a?.needed ?? 4} helpers on the way</h3>
        <ul className="crew">{village.crew.map((c) => { const s = a?.crew.find((z) => z.name === c.name); return (
          <li key={c.name} className={s?.status ?? "waiting"}><strong>{c.name}</strong>{c.phones.length > 0 && <small>{c.phones[0]}</small>}<span>{s?.pump && <em>pump</em>}{s?.told && <em>told</em>}{s?.status === "coming" ? (s.minutes === 0 ? "at the post" : s.minutes === null || s.said === null ? "coming" : `${s.minutes} min`) : CREW[s?.status ?? "waiting"]}</span></li>); })}</ul>
        <h3>Homes</h3>
        <ul className="homes">{village.homes.map((h) => { const s = a?.homes.find((z) => z.n === h.n); return (
          <li key={h.n} className={s?.status ?? "waiting"}><b>{h.n}</b><span>{HOME[s?.status ?? "waiting"]}{s?.status === "sees" && s.toward !== null ? `, ${compass(s.toward)}` : ""}{s?.close ? ", close!" : ""}</span>{h.phones.length > 0 && <small>{h.phones.join("  ")}</small>}</li>); })}</ul>
      </section>

      <section className="side journal">
        <h2>Journal</h2>
        {v.notes.length === 0 && <p className="quiet">Everything that happens during an alarm is written down here.</p>}
        {a?.calls?.map((c) => <div key={c.who} className="oncall"><strong>{c.who} is on the line</strong>{c.said.map((s, i) => <p key={i} className={s.who}>{s.text}</p>)}</div>)}
        <ol ref={log}>{[...v.notes].reverse().map((n, i) => <li key={v.notes.length - i} className={`${n.what} ${n.status ?? ""}`}><time>{clock(n.at)}</time>{told(n, village.places)}</li>)}</ol>
        {a?.over && <Save v={v} />}
      </section>

      <section className="side ear">
        <EarTest desk={desk} v={v} />
      </section>
    </>
  );
}

function Start({ desk, v, sensor, setSensor }: { desk: Desk; v: View; sensor: number | null; setSensor: (n: number | null) => void }) {
  const village = v.village!, [confirmed, setConfirmed] = useState(false), [drill, setDrill] = useState(true), ask = useRef<HTMLDialogElement>(null);
  const go = () => { desk.do("alarm", { node: sensor, confirmed, drill: village.real && drill }); ask.current?.close(); };
  return (
    <>
      <h2>{v.alarm?.over ? "The alarm is over" : "All quiet"}</h2>
      <p>{village.real ? "Halo phones the people on the village list." : "Your own village with made-up people. Nobody is phoned."}</p>
      <fieldset><legend>Which sensor reports heat?</legend>
        <div className="picks">{village.nodes.map((n) => <button key={n.id} aria-pressed={sensor === n.id} onClick={() => setSensor(n.id)}>{n.id}</button>)}<button aria-pressed={sensor === null} onClick={() => setSensor(null)}>None</button></div>
      </fieldset>
      {v.wind !== null && <label className="slide">Wind from the {compass(v.wind)}<input type="range" min="0" max="355" step="5" value={v.wind} onChange={(e) => desk.do("wind", { from: Number(e.target.value) })} /></label>}
      <label className="check"><input type="checkbox" checked={confirmed} onChange={(e) => setConfirmed(e.target.checked)} /><span>Heat and smoke: call the crew at once</span></label>
      {village.real && <label className="check"><input type="checkbox" checked={drill} onChange={(e) => setDrill(e.target.checked)} /><span>This is a drill. Everyone hears that first.</span></label>}
      <button className={village.real && !drill ? "land" : "go"} onClick={() => (village.real ? ask.current?.showModal() : go())}>{village.real ? (drill ? "Start the drill" : "Start a real alarm") : "Start the alarm"}</button>
      <dialog ref={ask}><h2>{drill ? "Phone everyone for a drill?" : "Phone everyone now?"}</h2><p>Halo calls {village.homes.length} homes and up to {village.crew.length} helpers.{drill ? " Each call begins with: this is only a drill." : " Only do this for a real sign of fire."}</p><div><button className="plain" onClick={() => ask.current?.close()}>Back</button><button className={drill ? "go" : "land"} onClick={go}>{drill ? "Start the drill" : "Start the alarm"}</button></div></dialog>
    </>
  );
}

function Running({ desk, a, coming, real }: { desk: Desk; a: Alarm; coming: number; real: boolean }) {
  const [text, setText] = useState(""), ask = useRef<HTMLDialogElement>(null);
  const send = (e: FormEvent) => { e.preventDefault(); if (text.trim()) { desk.do("tell", { text: text.trim() }); setText(""); } };
  return (
    <>
      <h2>{a.drill ? "Drill" : "Alarm"} <time>{clock(a.seconds)}</time></h2>
      <p>{a.enough ? `Enough people are on the way: ${coming}.` : `Looking for ${a.needed} helpers with a pump, ${coming} so far.`}</p>
      <button className="plain" onClick={() => desk.do("more")}>Call one more helper</button>
      <form onSubmit={send}>
        <label htmlFor="tell">Message to everyone on the way</label>
        <textarea id="tell" rows={2} maxLength={200} value={text} onChange={(e) => setText(e.target.value)} placeholder={coming ? "Halo calls them and reads this out" : "Nobody is on the way yet"} disabled={!coming} />
        <div className="picks">{QUICK.map((q) => <button key={q} type="button" disabled={!coming} onClick={() => setText(q)}>{q}</button>)}</div>
        <button className="go" disabled={!text.trim() || !coming}>Send by phone</button>
      </form>
      <button className="end" onClick={() => ask.current?.showModal()}>End the {a.drill ? "drill" : "alarm"}</button>
      <dialog ref={ask}><h2>End the {a.drill ? "drill" : "alarm"}?</h2><p>No more calls go out. {real ? "Tell the crew first: people who are on the way are not sent home by this." : "You can start again at any time."}</p><div><button className="plain" onClick={() => ask.current?.close()}>Back</button><button className="land" onClick={() => { desk.do("over", { sure: true }); ask.current?.close(); }}>End it</button></div></dialog>
    </>
  );
}

function EarTest({ desk, v }: { desk: Desk; v: View }) {
  const [text, setText] = useState(""), [busy, setBusy] = useState(false), s = v.system!;
  useEffect(() => { setBusy(false); }, [v.ear]);
  const ask = (t: string) => { setText(t); setBusy(true); desk.do("hear", { text: t, lang: /\b(nggak|tidak|asap|ada|saya|apa|kayak|cuma)\b/i.test(t) ? "id" : "en" }); };
  return (
    <>
      <h2>How the AI listens</h2>
      <p>{s.model ? <>{s.local ? "An open model on this server" : "A hosted model"}: <b>{s.model}</b>. Say it the way people do.</> : "No AI model is set up here, so Halo only knows plain answers and keys."}</p>
      <form onSubmit={(e) => { e.preventDefault(); if (text.trim()) ask(text.trim()); }}>
        <label htmlFor="ear">What a resident might say</label>
        <textarea id="ear" rows={2} maxLength={300} value={text} onChange={(e) => setText(e.target.value)} disabled={!s.model} />
        <div className="picks">{TRY.map((t) => <button key={t} type="button" disabled={!s.model || busy} onClick={() => ask(t)}>{t.length > 44 ? `${t.slice(0, 42)}\u2026` : t}</button>)}</div>
        <button className="go" disabled={!s.model || !text.trim() || busy}>{busy ? "Listening\u2026" : "Listen"}</button>
      </form>
      {v.ear && !busy && <div className="heard" role="status">{v.ear.facts.length ? <ul>{v.ear.facts.map((f) => <li key={f}>{f}</li>)}</ul> : <p>{v.ear.why === "slow" ? "The model took too long." : "No fact in it, so Halo would ask again."}</p>}{v.ear.seconds !== undefined && <small>{v.ear.seconds.toFixed(1)} s</small>}</div>}
      <dl><div><dt>Phone line</dt><dd>{s.number || "not set up"}</dd></div><div><dt>Training minutes today</dt><dd>{s.minutes} of {s.cap}</dd></div><div><dt>Training calls right now</dt><dd>{s.calls}</dd></div></dl>
    </>
  );
}

function Save({ v }: { v: View }) {
  const save = () => { const a = document.createElement("a"); a.href = URL.createObjectURL(new Blob([report(v)], { type: "text/plain" })); a.download = `halo-report-${new Date().toISOString().slice(0, 16).replace(/[T:]/g, "-")}.txt`; a.click(); setTimeout(() => URL.revokeObjectURL(a.href), 4000); };
  return <button className="plain" onClick={save}>Save the report</button>;
}

createRoot(document.getElementById("root")!).render(<Room />);
