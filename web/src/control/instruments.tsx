import { landOf, type PlaceId } from "../places";
import type { State } from "./link";

const NAMES: Record<number, string> = { 0: "N", 45: "NE", 90: "E", 135: "SE", 180: "S", 225: "SW", 270: "W", 315: "NW" };

/** A strip of the compass; the middle is where the camera looks. */
export function Tape({ heading }: { heading: number }) {
  const marks = [];
  for (let d = Math.floor((heading - 60) / 15) * 15; d <= heading + 60; d += 15) {
    const deg = ((d % 360) + 360) % 360, x = 150 + (d - heading) * 2.5;
    marks.push(<g key={d} transform={`translate(${x} 0)`}><line y1={deg % 45 ? 24 : 21} y2="31" />{deg % 45 === 0 && <text y="15">{NAMES[deg]}</text>}</g>);
  }
  return <svg className="tape" viewBox="0 0 300 40" role="img" aria-label={`Heading ${Math.round(heading)} degrees`}>{marks}<path d="M150 32l6 8h-12z" /></svg>;
}

/** Height from the ground to the limit, with the floor below which the drone only lands. */
export function Height({ height, limit }: { height: number; limit?: string }) {
  const y = (h: number) => 182 - (Math.min(h, 160) / 160) * 164;
  return (
    <svg className={`height ${limit === "top" || limit === "bottom" ? "held" : ""}`} viewBox="0 0 74 200" role="img" aria-label={`Height ${Math.round(height)} centimeters`}>
      <rect x="8" y={y(150)} width="10" height={y(30) - y(150)} rx="5" className="range" /><line x1="13" x2="13" y1={y(0)} y2={y(height)} className="now" />
      {[0, 50, 100, 150].map((h) => <g key={h}><line x1="24" x2="31" y1={y(h)} y2={y(h)} /><text x="36" y={y(h) + 4.5}>{h}</text></g>)}
      <path d={`M21 ${y(height)}l-10-7v14z`} />
    </svg>
  );
}

/** Seen from above, north up: the five-meter circle, the way flown, the drone. */
export function FieldMap({ place, state, trail }: { place: PlaceId; state: State; trail: [number, number][] }) {
  const p = (x: number, y: number) => `${100 + x * 0.17},${100 - y * 0.17}`, [dx, dy] = p(state.x ?? 0, state.y ?? 0).split(",");
  const fires = landOf(place).things.filter((t) => t.id === "flames" || t.id === "holes");
  return (
    <svg className={`map ${state.limit === "edge" ? "held" : ""}`} viewBox="0 0 200 200" role="img" aria-label={`${((state.distance ?? 0) / 100).toFixed(1)} meters from the start`}>
      <circle cx="100" cy="100" r="98" className="ground" />
      <circle cx="100" cy="100" r="42" className="grid" /><circle cx="100" cy="100" r="85" className="edge" />
      <path d="M100 6l5 9h-10z" className="north" />
      {fires.map((t) => { const [x, y] = p(t.x, t.y).split(","); return <circle key={t.id} cx={x} cy={y} r="7" className="fire" />; })}
      <path d="M94 94h12v12h-12z" className="start" />
      {trail.length > 1 && <polyline points={trail.map(([x, y]) => p(x, y)).join(" ")} />}
      <g transform={`translate(${dx} ${dy}) rotate(${state.heading ?? 0})`}><path d="M0 0L-26-46A53 53 0 0 1 26-46Z" className="sight" /><path d="M0-10L8 8 0 4-8 8Z" className="drone" /></g>
    </svg>
  );
}
