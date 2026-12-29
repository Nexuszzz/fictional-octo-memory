import { useEffect, useRef, useState } from "react";
import { Check, X } from "lucide-react";
import { FindPlace } from "../FindPlace";
import { about, isMapped, MAPPED, type PlaceId, pointOf, useLand } from "../places";
import { mercator, satelliteTile } from "../real/paint";
import { amiss, begin, finished, homesOf, LEAST, MOST, suggested, where, type Draft, type Row, type Spot } from "./draft";
import { Text } from "./Fields";
import { Ground } from "./Ground";
import { send, useMe, why, type Me } from "./session";

const STEPS = ["Village", "Homes", "Volunteers"];

/** After signing up: three short questions, with the map always in sight. The same page edits the village later. */
export function Setup() {
  const me = useMe();
  useEffect(() => { if (me === null) location.replace("/login/"); }, [me]);
  return me ? <Steps me={me} /> : null;
}

function Steps({ me }: { me: Me }) {
  const [d, setD] = useState<Draft>(() => begin(me)), [at, setAt] = useState(0), [chosen, setChosen] = useState<number | null>(null);
  const [tried, setTried] = useState(false), [busy, setBusy] = useState(false), [problem, setProblem] = useState("");
  const head = useRef<HTMLHeadingElement>(null), first = useRef(true), [had] = useState(me.village !== null);
  const ground = useLand(d.land), homes = ground.land ? homesOf(d) : [], change = (more: Partial<Draft>) => { setD((o) => ({ ...o, ...more })); setProblem(""); }, setHomes = (list: Spot[]) => change({ homes: { ...d.homes, [d.land]: list } });
  useEffect(() => {
    setTried(false); setChosen(null);
    if (first.current) { first.current = false; return; }
    head.current?.focus({ preventScroll: true }); head.current?.closest("main")?.scrollTo(0, 0); window.scrollTo(0, 0);
  }, [at]);

  const wrong = at === 0 ? (d.name.trim() ? (ground.land ? "" : ground.problem || "The map of this place is still being read.") : "Give your village a name.") : at === 1 ? (homes.length < LEAST ? `Halo needs at least ${LEAST} homes, because two lines have to cross.` : "") : d.crew.length === 0 ? "Halo needs at least one volunteer to call." : d.crew.map((_, i) => amiss(d.crew, i)).find(Boolean) ?? "";
  const next = async () => {
    setTried(true);
    if (wrong) return;
    if (at < 2) return setAt(at + 1);
    setBusy(true);
    const word = await send("village", finished(d));
    if (word) { setProblem(why(word)); setBusy(false); } else location.href = "/admin/";
  };
  const title = ["What is your village called?", "Where are the homes?", "Who can come and help?"][at];

  return (
    <div className="setup">
      <header className="top">
        <a className="brand" href="/" aria-label="Halo, how it works"><img src="/icon.svg" alt="" width="32" height="32" /><span>Halo</span></a>
        <ol className="progress" aria-label="Your village in three steps" style={{ "--of": '"\\00a0of 3"' } as React.CSSProperties}>{STEPS.map((name, i) => <li key={name} className={i < at ? "past" : ""} aria-current={i === at ? "step" : undefined}><b>{i < at ? <Check size={15} strokeWidth={3} /> : i + 1}</b><span>{name}</span></li>)}</ol>
        <div className="end"><a className="plain" href="/admin/">{had ? "Cancel" : "Do this later"}</a></div>
      </header>
      {!ground.land ? <div className="carto draw empty" role="status"><p>{ground.problem || "Reading the map of this place\u2026"}</p>{ground.problem && <button type="button" className="plain" onClick={ground.again}>Try again</button>}</div> : <Ground land={d.land} homes={homes} chosen={at === 1 ? chosen : null} choose={at === 1 ? setChosen : () => {}} change={at === 1 ? setHomes : undefined} />}
      <main>
        <form onSubmit={(e) => { e.preventDefault(); void next(); }} noValidate>
          <h1 ref={head} tabIndex={-1}>{title}</h1>
          {at === 0 && !had && <p>Welcome, {me.name.split(" ")[0]}. Three short steps, and your dashboard is ready.</p>}
          {at === 0 && <Village d={d} change={change} error={tried && !d.name.trim() ? wrong : ""} />}
          {at === 1 && <Homes land={d.land} homes={homes} set={setHomes} chosen={chosen} choose={setChosen} />}
          {at === 2 && <Crew rows={d.crew} set={(crew) => change({ crew })} tried={tried} examples={!had} />}
          <footer>
            <p className="problem" role="alert">{problem || (tried && (at > 0 || d.name.trim()) ? wrong : "")}</p>
            {at > 0 && <button type="button" className="plain" onClick={() => setAt(at - 1)}>Back</button>}
            <button className="go" disabled={busy}>{busy ? "Saving\u2026" : at === 0 ? "Next: homes" : at === 1 ? "Next: volunteers" : had ? "Save village" : "Open my dashboard"}</button>
          </footer>
        </form>
      </main>
    </div>
  );
}

/** The place from above, as one small picture. */
const aerial = (land: PlaceId) => { const [x, y] = mercator(...pointOf(land)!), n = 2 ** 14; return satelliteTile(14, Math.floor(x * n), Math.floor(y * n)); };

function Village({ d, change, error }: { d: Draft; change: (more: Partial<Draft>) => void; error: string }) {
  const [finding, setFinding] = useState(false), other = isMapped(d.land) ? null : d.land;
  return (
    <>
      <Text label="Name of the village" value={d.name} onText={(name) => change({ name })} maxLength={60} autoFocus error={error} />
      <fieldset className="lands">
        <legend>Which land do you want to practise on?</legend>
        {MAPPED.map((id) => (
          <label key={id}><input type="radio" name="land" checked={d.land === id} onChange={() => change({ land: id })} /><img src={`/shots/${id}-home.jpg`} alt="" width="104" height="78" /><span><b>{about(id).region}</b>{id === "kalampangan" ? "Peat fields and canals, homes far apart" : "Sugarcane beside a railway, homes close together"}</span></label>
        ))}
        <label><input type="radio" name="land" checked={!!other} onChange={() => setFinding(true)} onClick={() => { if (other) setFinding(true); }} />{other ? <img src={aerial(other)} alt="" width="104" height="78" /> : <img src={satelliteTile(1, 1, 0)} alt="" width="104" height="78" />}<span><b>{other ? about(other).region : "Another place"}</b>{other ? "Click to pick a different one" : "Find your own village on the map"}</span></label>
      </fieldset>
      {finding && <FindPlace start={d.land} use="Use this land" onPick={(land) => { change({ land }); setFinding(false); }} onClose={() => setFinding(false)} />}
    </>
  );
}

function Homes({ land, homes, set, chosen, choose }: { land: PlaceId; homes: Spot[]; set: (homes: Spot[]) => void; chosen: number | null; choose: (i: number | null) => void }) {
  const list = useRef<HTMLOListElement>(null), start = JSON.stringify(homes) === JSON.stringify(suggested(land));
  useEffect(() => { if (chosen !== null) list.current?.children[chosen]?.scrollIntoView({ block: "nearest" }); }, [chosen]);
  return (
    <>
      <p>Halo calls every home and asks which way the smoke is. These {start ? "nine are a suggestion" : "are your homes"}: click the map to add one, or drag a number to move it.</p>
      <p>Homes on different sides of the fields help most, because their lines cross at a wide angle. The small diamonds are heat sensors.</p>
      <div className="count"><b>{homes.length} {homes.length === 1 ? "home" : "homes"}</b><button type="button" disabled={homes.length >= MOST} onClick={() => { set([...homes, { x: 0, y: 60 }]); choose(homes.length); }}>Add a home</button><button type="button" disabled={start} onClick={() => { set(suggested(land)); choose(null); }}>Back to the suggestion</button></div>
      <ol className="rows" ref={list}>{homes.map((p, i) => (
        <li key={i} className={chosen === i ? "on" : ""}>
          <button type="button" onClick={() => choose(chosen === i ? null : i)} aria-pressed={chosen === i}><b>{i + 1}</b>{where(p)}</button>
          <button type="button" className="off" aria-label={`Remove house ${i + 1}`} onClick={() => { set(homes.filter((_, j) => j !== i)); choose(null); }}><X /></button>
        </li>
      ))}</ol>
    </>
  );
}

function Crew({ rows, set, tried, examples }: { rows: Row[]; set: (rows: Row[]) => void; tried: boolean; examples: boolean }) {
  const box = useRef<HTMLTableSectionElement>(null), edit = (i: number, more: Partial<Row>) => set(rows.map((r, j) => (j === i ? { ...r, ...more } : r)));
  const add = () => { set([...rows, { name: "", away: "10", pump: false }]); setTimeout(() => box.current?.querySelector<HTMLInputElement>("tr:last-child input")?.focus()); };
  return (
    <>
      <p>As soon as one home sees smoke, Halo calls the nearest volunteers first, until enough people and a pump are coming.{examples && " These names are examples: change them to your own."}</p>
      <table>
        <thead><tr><th>Name</th><th>Minutes away</th><th>Has a pump</th><th><span className="sr">Remove</span></th></tr></thead>
        <tbody ref={box}>{rows.map((r, i) => {
          const bad = tried ? amiss(rows, i) : "";
          return (
            <tr key={i}>
              <td><input aria-label={`Name of volunteer ${i + 1}`} value={r.name} maxLength={40} autoComplete="off" aria-invalid={!!bad && !bad.startsWith("Minutes")} onChange={(e) => edit(i, { name: e.target.value })} /></td>
              <td><input aria-label={`Minutes until ${r.name || "they"} can be there`} value={r.away} inputMode="numeric" maxLength={3} aria-invalid={bad.startsWith("Minutes")} onChange={(e) => edit(i, { away: e.target.value })} /></td>
              <td><input type="checkbox" aria-label={`${r.name || "This volunteer"} has a pump`} checked={r.pump} onChange={(e) => edit(i, { pump: e.target.checked })} /></td>
              <td><button type="button" className="off" aria-label={`Remove ${r.name || "this volunteer"}`} onClick={() => set(rows.filter((_, j) => j !== i))}><X /></button></td>
            </tr>
          );
        })}</tbody>
      </table>
      <div className="count"><button type="button" disabled={rows.length >= MOST} onClick={add}>Add a volunteer</button></div>
      <p className="fine">Halo asks for no phone numbers here, so nobody can be called by mistake. In a practice alarm it plays the answers itself.</p>
    </>
  );
}
