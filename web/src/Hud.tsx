import type { CrewState, Drone, HomeState, HomeStatus, Said } from "./live";

/** What a home has said, in words: never by colour alone. */
const HOME: Record<HomeStatus, string> = { sees: "sees smoke", smells: "only smells it", clear: "notices nothing", no_answer: "no answer", calling: "calling", waiting: "not called yet" };

/** An arrow for a line of sight (north is up, as in the scene), or a sign for everything else. */
function Sign({ home }: { home: HomeState }) {
  if (home.status === "sees" && home.toward !== null) return <i style={{ rotate: `${home.toward}deg` }}>{"\u2191"}</i>;
  const sign = { sees: "!", smells: "~", clear: "\u2013", no_answer: "?", calling: "", waiting: "" }[home.status];
  return sign ? <i>{sign}</i> : null;
}

function helper(c: CrewState): string {
  if (c.status === "coming") return c.minutes === 0 ? "at the post" : c.said === null ? "coming" : `${c.minutes} min`;
  return { calling: "calling", no_answer: "no answer", cannot: "cannot come", waiting: "not needed yet" }[c.status];
}

/** What the crew leader needs: how small the search area is, who saw what, and who is on the way. */
export function Board({ drone }: { drone: Drone }) {
  const { fix, widest, homes, crew, needed } = drone.peat, coming = crew.filter((c) => c.status === "coming");
  const order = ["coming", "calling", "no_answer", "cannot", "waiting"];
  return (
    <section className="board" aria-label="The alarm">
      <h2><b>{fix.hectares.toFixed(fix.hectares < 10 ? 1 : 0)}</b><span>hectares<br />to search</span></h2>
      <div className="shrink" role="img" aria-label={`${fix.hectares.toFixed(1)} of ${widest.toFixed(1)} hectares left`}><i style={{ width: `${Math.max(2, Math.min(100, (fix.hectares / widest) * 100))}%` }} /></div>
      <ul className="seen" aria-label="Homes">
        {homes.map((h) => <li key={h.n} className={h.status} title={`House ${h.n} ${HOME[h.status]}`}><b>{h.n}</b><Sign home={h} /><span className="sr">House {h.n} {HOME[h.status]}{h.close ? ", fire is close" : ""}</span></li>)}
      </ul>
      <h3>{coming.length} of {needed} on the way</h3>
      <ol>
        {[...crew].sort((a, b) => order.indexOf(a.status) - order.indexOf(b.status) || (a.minutes ?? 0) - (b.minutes ?? 0)).map((c) => (
          <li key={c.name} className={c.status}><strong>{c.name}</strong><span>{c.pump && <em>pump</em>}{c.told && <em>told</em>}{helper(c)}</span></li>
        ))}
      </ol>
      <p className="fine">Everyone here is simulated. Their minutes pass ten times faster.</p>
    </section>
  );
}

/** The same homes in the 3D scene. The scene moves these; here they only get their look. */
export function Chips({ homes, you, box, voices }: { homes: HomeState[]; you?: number; box: React.RefObject<HTMLDivElement | null>; voices?: boolean }) {
  return <div ref={box} className="chips" aria-hidden="true">{homes.map((h) => <div key={h.n} className={`${h.status}${h.n === you ? " you" : ""}`}><b>{h.n}</b><Sign home={h} />{voices && says(h) && <q key={h.status}>{says(h)}</q>}</div>)}</div>;
}

const WAYS = ["north", "north east", "east", "south east", "south", "south west", "west", "north west"];
/** What somebody in this home has just said, in a bubble that goes away by itself. */
function says(h: HomeState): string {
  if (h.status === "sees") return h.toward === null ? "I see smoke!" : `Smoke, ${WAYS[Math.round(h.toward / 45) % 8]}!`;
  return { smells: "I only smell it", clear: "Nothing here", no_answer: "no answer", calling: "", waiting: "" }[h.status];
}

/** Where we are in the alarm. Five steps, the same as on the front page. */
export function Path({ drone }: { drone: Drone }) {
  const { homes, enough, fix } = drone.peat, asked = homes.some((h) => h.status !== "waiting"), lines = homes.filter((h) => h.toward !== null).length;
  const done = [asked, lines > 0, fix.sure, enough, drone.airborne || drone.distance > 0];
  return <ol className="path" aria-label="How far the alarm is">{["Calls", "First line", "Lines cross", "Crew coming", "Drone up"].map((name, i) => <li key={name} className={done[i] ? "done" : ""}>{name}<span className="sr">{done[i] ? ", done" : ", not yet"}</span></li>)}</ol>;
}

export function Flight({ drone }: { drone: Drone }) {
  return (
    <dl className="flight" aria-label="Drone">
      <div><dt>Height</dt><dd>{drone.height}<i>cm</i></dd></div>
      <div><dt>From start</dt><dd>{(drone.distance / 100).toFixed(1)}<i>m</i></dd></div>
      <div className={drone.battery <= 30 ? "low" : ""}><dt>Battery</dt><dd>{drone.battery}<i>%</i></dd></div>
    </dl>
  );
}

/** Like the subtitles of a film: what the caller said, what Halo answered, what the drone did. */
export function Subtitles({ said, thinking }: { said: Said[]; thinking: boolean }) {
  const caller = said.findLast((s) => s.who === "caller"), halo = said.findLast((s) => s.who === "halo");
  const flown = said.filter((s) => s.who === "flown" && s.id > (caller?.id ?? 0)).slice(-3);
  const answer = halo && halo.id > (caller?.id ?? 0) ? halo : undefined;
  const heard = said.findLast((s) => s.who === "understood" && s.id > (caller?.id ?? 0)); // the facts the AI took out of a free sentence
  return (
    <div className="subtitles" aria-live="polite">
      {caller && <p key={caller.id} className="caller"><span className="sr">Caller: </span>{caller.text}</p>}
      {heard && <ul key={heard.id} className="heard" aria-label="The AI understood"><li>AI heard</li>{heard.text.split(" \u00b7 ").map((f) => <li key={f}>{f}</li>)}</ul>}
      {thinking ? <p className="halo thinking"><span className="sr">Halo is thinking</span><i /><i /><i /></p> : answer && <p key={answer.id} className={answer.text.length > 70 ? "halo long" : "halo"}><span className="sr">Halo: </span>{answer.text}</p>}
      {flown.length > 0 && <ul>{flown.map((f) => <li key={f.id}>{f.text}</li>)}</ul>}
    </div>
  );
}
