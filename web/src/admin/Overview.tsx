import type { ReactNode } from "react";
import type { CrewState, HomeState, Peat } from "../live";
import { Field } from "./Field";
import { clock, compass, type Village } from "./desk";
import "./desk.css";


type Spot = { place: string; meters: number; degrees: number };
type Props = {
  village: Village; peat: Peat | null; wind: number | null; sensor: number | null; select?: (id: number) => void;
  /** The place nearest to the estimate, when the server has already worked it out. */
  spot?: Spot; over?: boolean; seconds?: number;
  note: ReactNode; tools: ReactNode; log: ReactNode; actions: ReactNode;
};

/** One alarm on one screen: a sentence that says how things stand, the map, the log, and what can be done now. */
const phoned = (list: { phones: string[] }[]) => list.some((p) => p.phones.length > 0);

export function Overview({ village, peat, spot, over, seconds, note, tools, log, actions, ...map }: Props) {
  return (
    <>
      <header className="situation">
        <div>
          <Situation village={village} peat={peat} over={over} spot={spot ?? (peat?.fix.sure ? nearest(peat, village) : undefined)} sensor={map.sensor} />
          <div className="note">{note}</div>
        </div>
        {seconds !== undefined && <p className="elapsed"><time>{clock(seconds)}</time> {over ? "in total" : "since the alarm"}</p>}
        <div className="tools">{tools}</div>
      </header>
      <div className="floor">
        <Field village={village} peat={peat} {...map} />
        <aside><section className="log-pane">{log}</section><section className="controls">{actions}</section></aside>
      </div>
      <div className="people">
        <Homes village={village} peat={peat} />
        <Crew village={village} peat={peat} />
      </div>
    </>
  );
}

const nearest = (peat: Peat, village: Village): Spot | undefined =>
  village.places.map((p) => ({ place: p.name, meters: Math.round(Math.hypot(peat.fix.x - p.x, peat.fix.y - p.y)), degrees: (Math.atan2(peat.fix.x - p.x, peat.fix.y - p.y) * 180) / Math.PI })).sort((a, b) => a.meters - b.meters)[0];

function Situation({ village, peat, spot, over, sensor }: { village: Village; peat: Peat | null; spot?: Spot; over?: boolean; sensor: number | null }) {
  if (!peat) return <><h1>All quiet in {village.name.split(",")[0]}</h1><p>{village.homes.length} homes and {village.crew.length} volunteers are on Halo&rsquo;s list. As soon as a sensor reports heat, or somebody calls, Halo starts asking them.</p></>;
  const { fix, widest, homes, crew, needed } = peat, lines = homes.filter((h) => h.status === "sees" && h.toward !== null).length, coming = crew.filter((c) => c.status === "coming");
  const soon = Math.min(...coming.filter((c) => c.said !== null).map((c) => c.minutes ?? Infinity));
  const people = <><b>{coming.length} of {needed}</b> volunteers {coming.length === 1 ? "is" : "are"} coming{coming.some((c) => c.pump) && ", with a pump"}{Number.isFinite(soon) && (soon === 0 ? ", and the first is at the post" : `, the first in ${soon} min`)}.</>;
  const danger = homes.filter((h) => h.help).map((h) => h.n);
  if (danger.length && !over) return <><h1 className="alert">{danger.length === 1 ? `House ${danger[0]} needs help` : `Houses ${danger.join(", ")} need help`}</h1><p>Somebody there told Halo that they are in danger. {fix.sure && spot && <>The fire is about <b>{spot.meters} m {compass(spot.degrees)} of the {spot.place}</b>. </>}{people}</p></>;
  if (!fix.sure) return <><h1>{sensor === null ? "Smoke was reported" : `Sensor ${sensor} reports heat`}. Halo is calling the homes.</h1><p>{lines === 0 ? "Nobody has pointed at smoke yet, so the place is still unknown." : <><b>{lines} {lines === 1 ? "home has" : "homes have"}</b> pointed at smoke. The place is known once two lines cross.</>} {people}</p></>;
  return <><h1>{over ? "Alarm over. The estimate was" : "Halo estimates the fire"} {spot ? `${spot.meters} m ${compass(spot.degrees)} of the ${spot.place}` : "where the lines cross"}</h1><p><b>{lines} of {homes.length}</b> homes gave a line, which leaves <b>{fix.hectares.toFixed(1)} of {widest.toFixed(0)}</b> hectares to search. {people}</p></>;
}

const SAYS: Record<HomeState["status"], string> = { sees: "sees smoke", smells: "only smells it", clear: "sees nothing", calling: "phone is ringing", no_answer: "no answer, will be called again", waiting: "not called yet" };
function Homes({ village, peat }: Pick<Props, "village" | "peat">) {
  return (
    <section>
      <h2>What the homes say</h2>
      <table>
        <thead><tr><th>House</th><th>Answer</th><th>Direction</th>{phoned(village.homes) && <th className="phone">Phone</th>}</tr></thead>
        <tbody>{village.homes.map((h) => {
          const s = peat?.homes.find((o) => o.n === h.n), status = s?.status ?? "waiting";
          return <tr key={h.n} className={status}><td><b className="dot">{h.n}</b></td><td>{s?.help ? <strong className="alert">needs help, call them</strong> : <>{SAYS[status]}{s?.close && ", close to the house"}</>}</td><td>{s?.toward != null && <><i style={{ rotate: `${s.toward}deg` }}>&uarr;</i> {compass(s.toward)}</>}</td>{phoned(village.homes) && <td className="phone">{h.phones.join(", ")}</td>}</tr>;
        })}</tbody>
      </table>
    </section>
  );
}

const DOES: Record<CrewState["status"], string> = { calling: "phone is ringing", no_answer: "no answer", cannot: "cannot come", waiting: "not needed yet", coming: "on the way" };
function Crew({ village, peat }: Pick<Props, "village" | "peat">) {
  return (
    <section>
      <h2>Volunteers</h2>
      <table>
        <thead><tr><th>Name</th><th>Answer</th><th>Arrives</th>{phoned(village.crew) && <th className="phone">Phone</th>}</tr></thead>
        <tbody>{village.crew.map((c) => {
          const s = peat?.crew.find((o) => o.name === c.name), status = s?.status ?? "waiting", there = status === "coming" && s?.minutes === 0 && s.said !== null;
          return <tr key={c.name} className={status}><td><b>{c.name}</b>{(s?.pump ?? c.pump) && <small> has a pump</small>}</td><td>{there ? "at the post" : DOES[status]}{s?.told && ", heard the message"}</td><td>{status === "coming" && s?.minutes != null && s.said !== null ? (s.minutes === 0 ? "now" : `in ${s.minutes} min`) : ""}</td>{phoned(village.crew) && <td className="phone">{c.phones[0]}</td>}</tr>;
        })}</tbody>
      </table>
    </section>
  );
}
