import { useEffect, useRef, useState, type FormEvent } from "react";
import { compass, report, type Desk, type Alarm, type View } from "./desk";

const QUICK = ["Bring masks and closed boots", "Meet at the fire post", "Wait for me, the ground is hot"];
const TRY = ["Well, something grey is coming up over the canal, quite far off", "Nggak kelihatan apa-apa, cuma baunya kayak orang bakar sampah", "Sorry, who is this? Is this a robot?"];

/** The one password of the fire post. Accounts have nothing to do with it: they can only practise. */
export function Login({ onIn }: { onIn: () => void }) {
  const [password, setPassword] = useState(""), [why, setWhy] = useState("");
  const send = async (e: FormEvent) => {
    e.preventDefault();
    const r = await fetch("/api/admin/login", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ password }) }).catch(() => null);
    if (r?.ok) onIn(); else setWhy(r?.status === 403 ? "That is not the password." : r?.status === 429 ? "Too many tries. Wait ten minutes." : "The server cannot be reached.");
  };
  return (
    <main className="alone">
      <h1>Open the real village</h1>
      <form onSubmit={send}>
        <p>From here real people are called, so it takes the password of the fire post. The password of your own account does not work here.</p>
        <label htmlFor="password">Password of the fire post</label>
        <div><input id="password" type="password" autoComplete="off" value={password} onChange={(e) => setPassword(e.target.value)} /><button className="go" disabled={!password}>Open</button></div>
        <p className="why" role="alert">{why}</p>
      </form>
    </main>
  );
}

export function Start({ desk, v, sensor, setSensor }: { desk: Desk; v: View; sensor: number | null; setSensor: (n: number | null) => void }) {
  const village = v.village!, [confirmed, setConfirmed] = useState(false), [drill, setDrill] = useState(true), ask = useRef<HTMLDialogElement>(null);
  const go = () => { desk.do("alarm", { node: sensor, confirmed, drill: village.real && drill }); ask.current?.close(); };
  return (
    <>
      <h2>{village.real ? "Start an alarm" : "Start a practice alarm"}</h2>
      <fieldset><legend>Sensor that reports heat</legend>
        <div className="picks">{village.nodes.map((n) => <button key={n.id} aria-pressed={sensor === n.id} onClick={() => setSensor(n.id)}>{n.id}</button>)}<button aria-pressed={sensor === null} onClick={() => setSensor(null)}>None</button></div>
      </fieldset>
      {v.wind !== null && <label className="slide">Wind from the {compass(v.wind)}<input type="range" min="0" max="355" step="5" value={v.wind} onChange={(e) => desk.do("wind", { from: Number(e.target.value) })} /></label>}
      <label className="check"><input type="checkbox" checked={confirmed} onChange={(e) => setConfirmed(e.target.checked)} /><span>The sensor smells smoke too, so call the crew at once</span></label>
      {village.real && <label className="check"><input type="checkbox" checked={drill} onChange={(e) => setDrill(e.target.checked)} /><span>This is a drill. Everyone hears that first.</span></label>}
      <button className={village.real && !drill ? "land" : "go"} onClick={() => (village.real ? ask.current?.showModal() : go())}>{village.real ? (drill ? "Start the drill" : "Start a real alarm") : "Start the practice alarm"}</button>
      <dialog ref={ask}><h2>{drill ? "Phone everyone for a drill?" : "Phone everyone now?"}</h2><p>Halo calls {village.homes.length} homes and up to {village.crew.length} helpers.{drill ? " Each call begins with: this is only a drill." : " Only do this for a real sign of fire."}</p><div><button className="plain" onClick={() => ask.current?.close()}>Back</button><button className={drill ? "go" : "land"} onClick={go}>{drill ? "Start the drill" : "Start the alarm"}</button></div></dialog>
    </>
  );
}

export function Running({ desk, a, coming, real }: { desk: Desk; a: Alarm; coming: number; real: boolean }) {
  const [text, setText] = useState(""), ask = useRef<HTMLDialogElement>(null), name = real ? (a.drill ? "drill" : "alarm") : "practice alarm";
  const send = (e: FormEvent) => { e.preventDefault(); if (text.trim()) { desk.do("tell", { text: text.trim() }); setText(""); } };
  return (
    <>
      <h2>Speak to the crew</h2>
      <p>{coming ? `Halo calls the ${coming === 1 ? "volunteer" : `${coming} volunteers`} on the way and reads this out.` : "Nobody is on the way yet. As soon as somebody is, Halo can read a message out to them."}</p>
      <form onSubmit={send}>
        <textarea aria-label="Voice message to responding crew" id="tell" rows={2} maxLength={200} value={text} onChange={(e) => setText(e.target.value)} placeholder={coming ? "Your message" : ""} disabled={!coming} />
        <div className="picks">{QUICK.map((q) => <button key={q} type="button" disabled={!coming} onClick={() => setText(q)}>{q}</button>)}</div>
        <button className="go" disabled={!text.trim() || !coming}>Call them with this message</button>
      </form>
      {a.messages.length > 0 && <p role="status">Last message: &ldquo;{a.messages[a.messages.length - 1]}&rdquo;</p>}
      <div className="last"><button className="plain" disabled={a.needed >= a.crew.length} onClick={() => desk.do("more")}>Call one more volunteer</button><button className="end" onClick={() => ask.current?.showModal()}>End the {name}</button></div>
      <dialog ref={ask}><h2>End the {name}?</h2><p>No more calls go out. {real ? "Tell the crew first: people who are on the way are not sent home by this." : "You can start again at any time."}</p><div><button className="plain" onClick={() => ask.current?.close()}>Back</button><button className="land" onClick={() => { desk.do("over", { sure: true }); ask.current?.close(); }}>End it</button></div></dialog>
    </>
  );
}

export function EarTest({ desk, v }: { desk: Desk; v: View }) {
  const [text, setText] = useState(""), [busy, setBusy] = useState(false), s = v.system!;
  useEffect(() => { setBusy(false); }, [v.ear]);
  const ask = (t: string) => { setText(t); setBusy(true); desk.do("hear", { text: t, lang: /\b(nggak|tidak|asap|ada|saya|apa|kayak|cuma)\b/i.test(t) ? "id" : "en" }); };
  return (
    <>
      <h2>What does the AI hear?</h2>
      <p>{s.model ? "Type a sentence the way people talk. Below it you see the facts Halo would take from it on a call." : "No AI model is set up on this server, so Halo only knows plain answers and keys."}</p>
      {s.model && <form onSubmit={(e) => { e.preventDefault(); if (text.trim()) ask(text.trim()); }}>
        <label htmlFor="ear">What a resident might say</label>
        <textarea id="ear" rows={2} maxLength={300} value={text} onChange={(e) => setText(e.target.value)} disabled={!s.model} />
        <div className="picks">{TRY.map((t) => <button key={t} type="button" disabled={!s.model || busy} onClick={() => ask(t)}>{t.length > 44 ? `${t.slice(0, 42)}\u2026` : t}</button>)}</div>
        <button className="go" disabled={!s.model || !text.trim() || busy}>{busy ? "Listening\u2026" : "Listen"}</button>
      </form>}
      {v.ear && !busy && <div className="heard" role="status">{v.ear.facts.length ? <ul>{v.ear.facts.map((f) => <li key={f}>{f}</li>)}</ul> : <p>{v.ear.why === "slow" ? "The model took too long." : "No fact in it, so Halo would ask again."}</p>}{v.ear.seconds !== undefined && <small>{v.ear.seconds.toFixed(1)} s</small>}</div>}
      <dl>{s.model && <div><dt>{s.local ? "Open model on this server" : "Hosted model"}</dt><dd>{s.model}</dd></div>}<div><dt>Phone line</dt><dd>{s.number || "not set up"}</dd></div><div><dt>Practice minutes by phone today</dt><dd>{s.minutes} of {s.cap}</dd></div><div><dt>Practice calls right now</dt><dd>{s.calls}</dd></div></dl>
    </>
  );
}

export function Save({ v }: { v: View }) {
  const save = () => { const a = document.createElement("a"); a.href = URL.createObjectURL(new Blob([report(v)], { type: "text/plain" })); a.download = `halo-report-${new Date().toISOString().slice(0, 16).replace(/[T:]/g, "-")}.txt`; a.click(); setTimeout(() => URL.revokeObjectURL(a.href), 4000); };
  return <button className="plain file" onClick={save}>Save the report</button>;
}
