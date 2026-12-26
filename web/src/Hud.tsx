import type { Drone, HomeState, HomeStatus, Said } from "./live";

/** What is known about a home, in one word and one sign: never by colour alone. */
export const STATUS: Record<HomeStatus, { sign: string; word: string }> = {
  help: { sign: "!", word: "Needs help" },
  inside: { sign: "!", word: "Someone inside" },
  no_answer: { sign: "?", word: "No answer" },
  calling: { sign: "", word: "Calling" },
  waiting: { sign: "", word: "Not called yet" },
  out: { sign: "\u2713", word: "Everyone out" },
  away: { sign: "\u2713", word: "Nobody home" },
};

function detail(h: HomeState): string {
  const notes = [];
  if ((h.status === "help" || h.status === "inside") && h.inside) notes.push(`${h.inside} inside`);
  if (h.status === "help") notes.push("cannot get out alone");
  if (h.room && (h.status === "help" || h.status === "inside")) notes.push(h.room);
  if (h.status === "no_answer") notes.push(`${h.people} ${h.people === 1 ? "lives" : "live"} there`, ...(h.needs === "cannot_hear" ? ["cannot hear the phone"] : h.needs === "cannot_walk" ? ["cannot walk"] : []));
  if (h.door === "outward" && (h.status === "help" || h.status === "inside" || h.status === "no_answer")) notes.push("door opens outward");
  return notes.join(", ");
}

/** The list a firefighter would want on a glove: who is not accounted for, the most urgent first. */
export function Homes({ drone }: { drone: Drone }) {
  const order = drone.homes; // the server sends them in the order in which it would read them out
  const out = drone.homes.length - drone.open;
  return (
    <section className="homes" aria-label="Homes">
      <h2><b>{drone.open}</b><span>{drone.open === 1 ? "home is" : "homes are"} still open</span></h2>
      <div className="bar" role="img" aria-label={`${out} of ${drone.homes.length} homes closed`}>{order.map((h) => <i key={h.n} className={h.status} />)}</div>
      <ol>
        {order.map((h) => (
          <li key={h.n} className={h.status}>
            <b>{h.n}</b>
            <div><strong>{STATUS[h.status].word}{h.n === drone.fire ? " \u00b7 fire" : h.n === drone.you ? " \u00b7 you" : ""}</strong>{detail(h) && <span>{detail(h)}</span>}</div>
          </li>
        ))}
      </ol>
      <p className="fine">Neighbours in training are simulated.</p>
    </section>
  );
}

/** The same status above each home in the 3D scene. The scene moves them; here they only get their look. */
export function Chips({ drone, box }: { drone: Drone; box: React.RefObject<HTMLDivElement | null> }) {
  return (
    <div ref={box} className="chips" aria-hidden="true">
      {[...drone.homes].sort((a, b) => a.n - b.n).map((h) => <div key={h.n} className={`${h.status}${h.n === drone.fire ? " fire" : ""}`}><b>{h.n}</b>{STATUS[h.status].sign && <i>{STATUS[h.status].sign}</i>}</div>)}
    </div>
  );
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
  return (
    <div className="subtitles" aria-live="polite">
      {caller && <p key={caller.id} className="caller"><span className="sr">Caller: </span>{caller.text}</p>}
      {thinking ? <p className="halo thinking"><span className="sr">Halo is thinking</span><i /><i /><i /></p> : answer && <p key={answer.id} className={answer.text.length > 70 ? "halo long" : "halo"}><span className="sr">Halo: </span>{answer.text}</p>}
      {flown.length > 0 && <ul>{flown.map((f) => <li key={f.id}>{f.text}</li>)}</ul>}
    </div>
  );
}
