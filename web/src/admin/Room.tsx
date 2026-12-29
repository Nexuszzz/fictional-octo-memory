import { useEffect, useMemo, useRef, useState, useSyncExternalStore } from "react";
import { X } from "lucide-react";
import { look as lookAgain, useMe } from "../account/session";
import { TopBar } from "../Nav";
import { PlacePicker } from "../PlacePicker";
import { choosePlace, isPlace, known, landOf, usePlace, useLand } from "../places";
import { clock, Desk, told, type Note, type View } from "./desk";
import { EarTest, Login, Running, Save, Start } from "./Actions";
import { Overview } from "./Overview";

export function Room() {
  const desk = useMemo(() => new Desk(), []), v = useSyncExternalStore(desk.subscribe, desk.read);
  const [real, setReal] = useState(false), [door, setDoor] = useState({ set: false, in: false });
  const me = useMe(), mine = !!me?.village, chosen = usePlace(), place = mine ? me.village!.land : chosen, outside = real && !door.in;
  const mode = real ? "real" : mine ? "own" : "training", asking = me === undefined; // first find out whose desk this is
  const ground = useLand(real ? "kalampangan" : place), alarm = ground.land?.alarm; // the real village does not wait for a practice land
  const look = () => fetch("/api/admin/me").then((r) => r.json()).then(setDoor).catch(() => {});
  useEffect(() => { void look(); }, []);
  useEffect(() => {
    if (!outside && !asking && alarm !== undefined) desk.open(mode, place, alarm);
    return () => desk.close();
  }, [desk, mode, outside, asking, place, alarm]);
  useEffect(() => { if (v.status === "locked") void (real ? look() : lookAgain()); }, [v.status, real]);
  return (
    <div className="ops">
      <TopBar here="desk" locked={real}>
        {real && door.in && <button className="plain lock" onClick={() => fetch("/api/admin/logout", { method: "POST" }).then(look)}>Lock</button>}
        {door.set && <div className="pick" role="group" aria-label="Which village">
          <button aria-pressed={!real} onClick={() => setReal(false)}>Practice</button>
          <button aria-pressed={real} onClick={() => setReal(true)}>Real village</button>
        </div>}
      </TopBar>
      {outside ? <Login onIn={look} /> :
        ground.land && v.status === "open" && v.village?.real === real && v.system ? <Open key={`${mode} ${v.village.site} ${v.village.name}`} account={!!me} desk={desk} v={v} /> :
        <main className="alone" role="status">
          {ground.problem ? <>
            <h1>This place could not be opened</h1>
            <p>{ground.problem}</p>
            <button className="go" onClick={ground.again}>Try again</button>
            {!mine && <button className="plain" onClick={() => choosePlace("kalampangan")}>Practise in Kalimantan</button>}
          </> : !ground.land ? <p>Reading the map of this place{"\u2026"}</p> : v.status === "joining" || v.status === "open" ? <p>Opening the dashboard{"\u2026"}</p> : <>
            <h1>{v.status === "wait" ? "All practice desks are busy" : "The connection was lost"}</h1>
            <p>{v.status === "wait" ? "Somebody else is practising right now. Try again in a minute." : "The dashboard no longer hears from the server."}</p>
            <button className="go" onClick={() => desk.open(mode, place, alarm!)}>Try again</button>
          </>}
        </main>}
    </div>
  );
}

function Open({ desk, v, account }: { desk: Desk; v: View; account: boolean }) {
  const village = v.village!, a = v.alarm, running = a && !a.over, real = village.real, land = landOf(isPlace(village.site) && known(village.site) ? village.site : "kalampangan");
  const [sensor, setSensor] = useState<number | null>(real ? village.nodes[0]?.id ?? null : land.alarm), modal = useRef<HTMLDialogElement>(null);
  const seconds = a?.over ? v.notes.find((n) => n.what === "over")?.at ?? a.seconds : a?.seconds;
  return (
    <main>
      <Overview village={village} peat={a} wind={v.wind} sensor={running ? a.node : sensor} select={running ? undefined : setSensor} spot={a?.fix.sure ? a.near : undefined} over={a?.over} seconds={seconds}
        note={real
          ? <><strong className={running && !a.drill ? "live" : ""}>{running ? (a.drill ? "Drill" : "Live alarm") : "Real village"}</strong> {village.name}. {v.system!.dialer ? "The phone line works." : "There is no phone line, so nobody can be called."}</>
          : village.own ? <><strong>Practice</strong> Halo plays the answers of your homes and volunteers. Nobody real is called. <a href="/setup/">Edit your village</a></>
          : <><strong>Practice</strong> {land.made ? <>The people around {land.name} are made up, so nobody real is called.</> : "A made-up village, so nobody real is called."} <PlacePicker /> <a href={account ? "/setup/" : "/signup/"}>{account ? "Set up your own village" : "Sign up to use your own village"}</a></>}
        tools={<>{(real || v.system!.model) && <button className="plain" onClick={() => modal.current?.showModal()}>Test the AI</button>}{a && <Save v={v} />}</>}
        log={<Log v={v} />}
        actions={running ? <Running desk={desk} a={a} coming={a.crew.filter((c) => c.status === "coming").length} real={real} /> : <Start desk={desk} v={v} sensor={sensor} setSensor={setSensor} />} />
      <dialog ref={modal} aria-label="Test the AI">
        <button className="shut" aria-label="Close" onClick={() => modal.current?.close()}><X /></button>
        <EarTest desk={desk} v={v} />
      </dialog>
    </main>
  );
}

/** Blue for what a resident said, orange for the fire, green for the crew: the colours of the map. */
const TONE: Record<string, string> = { alarm: "fire", fix: "fire", saw: "sight", crew: "crew", enough: "crew", told: "crew" };
const SHOW: Record<string, string[] | null> = { Everything: null, Homes: ["saw", "silent", "fix"], Volunteers: ["crew", "enough", "more", "tell", "told"] };
function Log({ v }: { v: View }) {
  const [filter, setFilter] = useState("Everything"), a = v.alarm, wanted = SHOW[filter];
  const notes = v.notes.filter((n: Note) => !wanted || wanted.includes(n.what)).reverse();
  return (
    <>
      <div className="pane-head"><h2>Log</h2><div className="filter" role="group" aria-label="Show in the log">{Object.keys(SHOW).map((name) => <button key={name} aria-pressed={filter === name} onClick={() => setFilter(name)}>{name}</button>)}</div></div>
      <div className="entries" key={filter} tabIndex={0} aria-label="Newest first">
        {!wanted && a?.calls?.map((c) => <div className="talking" key={c.who}><b>{c.who} is on the line</b>{c.said.map((s, i) => <p key={i}>{s.text}</p>)}</div>)}
        {notes.length === 0 && <p className="empty">{a ? `Nothing yet from the ${filter === "Volunteers" ? "volunteers" : "homes"}.` : "The log starts with the next alarm."}</p>}
        <ol>{notes.map((n, i) => <li key={notes.length - i} className={TONE[n.what] ?? ""}><time>{clock(n.at)}</time><p>{told(n, v.village!.places)}</p></li>)}</ol>
      </div>
    </>
  );
}
