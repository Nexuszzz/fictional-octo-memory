import { useEffect, useRef } from "react";
import type { Drone, Said, Track } from "./live";
import data from "../../bridge/village.json";

const RADIUS = data.radius;

export function Instruments({ drone, track, ended }: { drone: Drone; track: Track; ended: boolean }) {
  const low = drone.battery <= 30;
  return (
    <section className="instruments" aria-label="Drone">
      <Map track={track} ended={ended} />
      <dl>
        <div><dt>Height</dt><dd>{drone.height}<i>cm</i></dd></div>
        <div><dt>From start</dt><dd>{(drone.distance / 100).toFixed(1)}<i>m</i></dd></div>
        <div className={low ? "low" : ""}><dt>Battery</dt><dd>{drone.battery}<i>%</i></dd></div>
        <div className="time"><dt>Time left</dt><dd>{Math.floor(drone.left / 60)}:{String(drone.left % 60).padStart(2, "0")}</dd></div>
      </dl>
    </section>
  );
}

/** The training area from above: five meters around the start, the way flown, and where the camera points. */
function Map({ track, ended }: { track: Track; ended: boolean }) {
  const drone = useRef<SVGGElement>(null), line = useRef<SVGPolylineElement>(null);
  useEffect(() => {
    const flown: string[] = [];
    let last = "", frame = 0;
    const draw = () => {
      const p = track.at(performance.now()), at = `${p.x.toFixed(0)},${(-p.y).toFixed(0)}`;
      drone.current?.setAttribute("transform", `translate(${p.x} ${-p.y}) rotate(${p.heading})`);
      if (at !== last && p.height > 5) { flown.push((last = at)); if (flown.length > 1500) flown.shift(); line.current?.setAttribute("points", flown.join(" ")); }
      if (!ended) frame = requestAnimationFrame(draw);
    };
    draw();
    return () => cancelAnimationFrame(frame);
  }, [track, ended]);
  const spot = (id: string, x: number, y: number, turn: number, i: number) => {
    if (Math.hypot(x, y) > RADIUS + 60) return null;
    const [w, h] = { fence: [240, 12], bridge: [100, 170], branch: [200, 26], boat: [230, 80], sandbags: [230, 40] }[id] ?? [90, 90];
    return <rect key={i} x={-w / 2} y={-h / 2} width={w} height={h} rx={12} transform={`translate(${x} ${-y}) rotate(${turn})`} />;
  };
  return (
    <svg className="map" viewBox="-560 -560 1120 1120" role="img" aria-label={`Map of the training area, ${RADIUS / 100} meters around the start`}>
      <circle r={RADIUS + 45} className="water" />
      <path d="M-125,560 V-372 H125 V560 Z M-125,-560 V-490 H125 V-560 Z" className="road" clipPath="circle(545px at 0 0)" />
      <g className="things">{data.things.map((t, i) => spot(t.id, t.x, t.y, t.turn, i))}</g>
      <circle r={RADIUS} className="edge" />
      <circle r="34" className="start" />
      <polyline ref={line} className="flown" />
      <g ref={drone}><path d="M0,0 L-150,-215 A262,262 0 0 1 150,-215 Z" className="sight" /><path d="M0,-52 L38,40 L0,20 L-38,40 Z" className="arrow" /></g>
    </svg>
  );
}

/** Like the subtitles of a film: what the caller said, what the drone answered, what it did. */
export function Subtitles({ said, thinking }: { said: Said[]; thinking: boolean }) {
  const caller = said.findLast((s) => s.who === "caller"), drone = said.findLast((s) => s.who === "drone");
  const flown = said.filter((s) => s.who === "flown" && s.id > (caller?.id ?? 0)).slice(-3);
  // the greeting is three sentences at once: show the one that asks where to fly
  const greeting = !caller && drone && drone.id <= 3 ? said.find((s) => s.who === "drone") : undefined;
  const answer = greeting ?? (drone && drone.id > (caller?.id ?? 0) ? drone : undefined);
  return (
    <div className="subtitles" aria-live="polite">
      {caller && <p key={caller.id} className="caller"><span className="sr">Caller: </span>{caller.text}</p>}
      {thinking ? <p className="drone thinking"><span className="sr">The drone is thinking</span><i /><i /><i /></p> : answer && <p key={answer.id} className={answer.text.length > 70 ? "drone long" : "drone"}><span className="sr">Drone: </span>{answer.text}</p>}
      {flown.length > 0 && <ul>{flown.map((f) => <li key={f.id}>{f.text}</li>)}</ul>}
    </div>
  );
}
