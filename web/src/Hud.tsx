import type { Drone, HomeState } from "./live";

/** An arrow for a line of sight (north is up, as in the scene), or a sign for everything else: never colour alone. */
export function Sign({ home }: { home: HomeState }) {
  if (home.status === "sees" && home.toward !== null) return <i style={{ rotate: `${home.toward}deg` }}>{"\u2191"}</i>;
  const sign = { sees: "!", smells: "~", clear: "\u2013", no_answer: "?", calling: "", waiting: "" }[home.status];
  return sign ? <i>{sign}</i> : null;
}

/** A number above every home in the 3D scene. The scene moves these; here they only get their look. */
export function Chips({ homes, you, box, voices }: { homes: HomeState[]; you?: number; box: React.RefObject<HTMLDivElement | null>; voices?: boolean }) {
  return <div ref={box} className="chips" aria-hidden="true">{homes.map((h) => <div key={h.n} className={`${h.help ? "help" : h.status}${h.n === you ? " you" : ""}`}>{h.n === you ? "You" : h.n}<Sign home={h} />{voices && says(h) && <q key={h.status}>{says(h)}</q>}</div>)}</div>;
}

const WAYS = ["north", "north east", "east", "south east", "south", "south west", "west", "north west"];
/** What somebody in this home has just said, in a bubble that goes away by itself. */
function says(h: HomeState): string {
  if (h.status === "sees") return h.toward === null ? "I see smoke!" : `Smoke, to the ${WAYS[Math.round(h.toward / 45) % 8]}!`;
  return { smells: "I only smell it", clear: "Nothing here", no_answer: "", calling: "", waiting: "" }[h.status];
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
