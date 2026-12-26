import { isPlace } from "../places";
import { file } from "../real/kit";
import type { Alarm, Village } from "./desk";

/** Where the satellite picture of a place begins and how wide it is, in meters (web/public/sites, scripts/make-site.py). */
const GROUND = { jambangan: { x0: -775.2, y0: -506.2, size: 1600 }, kalampangan: { x0: -981.8, y0: -693.8, size: 1800 } };

type Props = { village: Village; alarm: Alarm | null; wind: number | null; sensor: number | null; onSensor?: (id: number) => void };

/** The village from above, north up: who sees smoke, in which direction, and where the lines cross. */
export function Map({ village, alarm, wind, sensor, onSensor }: Props) {
  const [left, bottom, right, top] = village.box, size = Math.max(right - left, top - bottom), pad = size * 0.13, u = size / 100; // one percent of the village, for everything that is drawn
  const x = (v: number) => v - left + pad, y = (v: number) => top - v + pad, w = right - left + 2 * pad, h = top - bottom + 2 * pad;
  const ray = (px: number, py: number, degrees: number, far: number) => { const a = (degrees * Math.PI) / 180; return `${x(px + Math.sin(a) * far)},${y(py + Math.cos(a) * far)}`; };
  const step = [10, 20, 50, 100, 200, 500, 1000, 2000].find((s) => s >= size / 7) ?? 5000, lines = (from: number, to: number) => { const out = []; for (let v = Math.ceil(from / step) * step; v <= to; v += step) out.push(v); return out; };
  return (
    <svg className="map" viewBox={`0 0 ${w} ${h}`} style={{ "--u": `${u}px` } as React.CSSProperties} role="img" aria-label={alarm ? `Map: the search area is ${alarm.fix.hectares.toFixed(1)} hectares, ${alarm.near.meters} meters from the ${alarm.near.place}` : "Map of the village"}>
      {isPlace(village.site) && (() => { const g = GROUND[village.site]; return <image href={file(`sites/${village.site}/ground.jpg`)} x={x(g.x0)} y={y(g.y0 + g.size)} width={g.size} height={g.size} preserveAspectRatio="none" className="earth" />; })()}
      <g className="grid">{lines(left - w, right + w).map((v) => <line key={`x${v}`} x1={x(v)} x2={x(v)} y1={-h} y2={2 * h} />)}{lines(bottom - h, top + h).map((v) => <line key={`y${v}`} y1={y(v)} y2={y(v)} x1={-w} x2={2 * w} />)}</g>
      {alarm?.homes.map((s) => {
        const home = village.homes.find((q) => q.n === s.n);
        if (!home || s.toward === null) return null;
        const wide = s.status === "sees" ? Math.min(s.spread ?? 9, 9) : 26, far = size * 1.5;
        return <g key={s.n} className={`sight ${s.status}`}><path d={`M${x(home.x)},${y(home.y)}L${ray(home.x, home.y, s.toward - wide, far)}L${ray(home.x, home.y, s.toward + wide, far)}Z`} />{s.status === "sees" && <path className="line" pathLength={1} d={`M${x(home.x)},${y(home.y)}L${ray(home.x, home.y, s.toward, far)}`} />}</g>;
      })}
      {alarm && <circle className={`search ${alarm.fix.sure ? "sure" : ""}`} cx={x(alarm.fix.x)} cy={y(alarm.fix.y)} r={alarm.fix.radius} />}
      {village.places.map((p) => <g key={p.id} className="place" transform={`translate(${x(p.x)} ${y(p.y)})`}><circle r={u * 0.7} /><text y={u * 3.4}>{p.name}</text></g>)}
      {village.nodes.map((n) => (
        <g key={n.id} className={`sensor ${(alarm ? alarm.node : sensor) === n.id ? "on" : ""}`} transform={`translate(${x(n.x)} ${y(n.y)})`} onClick={onSensor ? () => onSensor(n.id) : undefined}>
          <circle r={u * 3.4} className="halo" /><path d={`M0 ${-u * 1.9}L${u * 1.9} 0L0 ${u * 1.9}L${-u * 1.9} 0Z`} /><title>Sensor {n.id}</title>
        </g>
      ))}
      {village.homes.map((q) => { const s = alarm?.homes.find((z) => z.n === q.n)?.status ?? "waiting"; return <g key={q.n} className={`home ${s}`} transform={`translate(${x(q.x)} ${y(q.y)})`}><rect x={-u * 2.5} y={-u * 2.5} width={u * 5} height={u * 5} rx={u * 1.3} /><text y={u * 1.15}>{q.n}</text></g>; })}
      {wind !== null && <g className="wind" transform={`translate(${w - u * 9} ${u * 9})`}><circle r={u * 5.2} /><path transform={`rotate(${wind + 180})`} d={`M0 ${-u * 3.6}L${u * 1.9} ${u * 2.4}L0 ${u * 1.2}L${-u * 1.9} ${u * 2.4}Z`} /><text y={u * 8.4}>wind</text></g>}
      {isPlace(village.site) && <text className="credit" x={w - u * 2} y={h - u * 2}>&copy; OpenStreetMap contributors, Overture Maps, Copernicus Sentinel-2</text>}
      <g className="scale" transform={`translate(${u * 4} ${h - u * 4})`}><path d={`M0 ${-u}V0H${step}V${-u}`} /><text x={step / 2} y={-u * 1.4}>{step} m</text></g>
    </svg>
  );
}
