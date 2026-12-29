import { useEffect, useRef, useState } from "react";
import { Crosshair, Layers, Minus, Plus } from "lucide-react";
import { Basemap } from "../admin/Basemap";
import { sources } from "../admin/Field";
import { isMapped, landOf, playOf, type PlaceId } from "../places";
import { clamp, MOST, type Spot } from "./draft";
import "../admin/carto.css";

const FIT = { x: 0, y: 0, k: 1 }, at = (x: number, y: number) => `translate(${x} ${y})`;
const NAMES: Record<string, string> = { post: "Fire post", farm: "Farm house", forest: "Gelam forest", canal: "Canal", bridge: "Bridge", estate: "Housing estate", crossing: "Railway crossing", mosque: "Mosque", river: "River", warehouse: "Warehouse", woods: "Woods", stream: "Stream", lake: "Lake", sea: "Sea", church: "Church", temple: "Temple", school: "School", station: "Station", railway: "Railway", main_road: "Main road" };

type Props = { land: PlaceId; homes: Spot[]; chosen: number | null; choose: (i: number | null) => void; /** Left out: the homes can only be looked at. */ change?: (homes: Spot[]) => void };

/** The satellite map on which somebody puts their homes: click to add, drag to move. */
export function Ground({ land, homes, chosen, choose, change }: Props) {
  const box = useRef<SVGSVGElement>(null), [size, setSize] = useState({ w: 800, h: 600 }), [view, setView] = useState(FIT), [satellite, setSatellite] = useState(true);
  const drag = useRef<{ home: number | null; x: number; y: number; far: boolean } | null>(null);
  useEffect(() => {
    const resize = new ResizeObserver(([entry]) => setSize({ w: entry.contentRect.width, h: entry.contentRect.height }));
    resize.observe(box.current!);
    return () => resize.disconnect();
  }, []);
  useEffect(() => { setView(FIT); }, [land]);
  const play = playOf(land), points = [...play.homes, ...play.nodes], xs = points.map((p) => p.x), ys = points.map((p) => p.y);
  const [l, b, r, t] = [Math.min(...xs) - 60, Math.min(...ys) - 60, Math.max(...xs) + 60, Math.max(...ys) + 60], { w, h } = size;
  const scale = Math.min(w / (r - l), h / (t - b)) * view.k, cx = (l + r) / 2 + view.x, cy = (b + t) / 2 + view.y;
  const X = (x: number) => w / 2 + (x - cx) * scale, Y = (y: number) => h / 2 + (cy - y) * scale;
  const ground = (e: React.PointerEvent): Spot => { const o = box.current!.getBoundingClientRect(); return clamp({ x: (e.clientX - o.left - w / 2) / scale + cx, y: cy - (e.clientY - o.top - h / 2) / scale }, land); };
  const move = (i: number, to: Spot) => change?.(homes.map((p, j) => (j === i ? clamp(to, land) : p)));
  const zoom = (f: number) => setView((v) => ({ ...v, k: Math.min(6, Math.max(0.65, v.k * f)) }));
  const step = [50, 100, 200, 500].find((d) => d * scale > 40) ?? 1000;

  return (
    <div className={`carto draw${satellite ? " satellite" : ""}${change ? " open" : ""}`}>
      <svg ref={box} className="map-drawing" width="100%" height="100%" role="group" aria-label="Map of the homes"
        onPointerDown={(e) => {
          if (e.button !== 0) return;
          const pin = (e.target as Element).closest<SVGGElement>("[data-home]"), home = pin && change ? Number(pin.dataset.home) : null;
          drag.current = { home, x: e.clientX, y: e.clientY, far: false };
          e.currentTarget.setPointerCapture(e.pointerId);
          if (pin) choose(Number(pin.dataset.home));
        }}
        onPointerMove={(e) => {
          const d = drag.current;
          if (!d) return;
          const dx = e.clientX - d.x, dy = e.clientY - d.y;
          if (!d.far && Math.abs(dx) + Math.abs(dy) < 5) return;
          d.far = true;
          if (d.home !== null) return move(d.home, ground(e));
          d.x = e.clientX; d.y = e.clientY;
          setView((v) => ({ ...v, x: Math.min(500, Math.max(-500, v.x - dx / scale)), y: Math.min(500, Math.max(-500, v.y + dy / scale)) }));
        }}
        onPointerUp={(e) => {
          const d = drag.current; drag.current = null;
          if (!d || d.far || (e.target as Element).closest("[data-home]") || d.home !== null) return;
          if (change && homes.length < MOST) { change([...homes, ground(e)]); choose(homes.length); }
        }}
        onPointerCancel={() => { drag.current = null; }}>
        <g transform={`${at(X(0), Y(0))} scale(${scale})`}><Basemap key={land} place={land} satellite={satellite} /></g>
        {landOf(land).places.map((p) => <text className="landmark" key={p.id} x={X(p.x * 0.15)} y={Y(p.y * 0.15)} textAnchor="middle">{NAMES[p.id] ?? p.id}</text>)}
        {play.nodes.map((n) => <g key={n.id} transform={at(X(n.x), Y(n.y))}><title>Heat sensor {n.id}</title><rect className="node" x="-5" y="-5" width="10" height="10" rx="2" transform="rotate(45)" /></g>)}
        {homes.map((p, i) => (
          <g key={i} data-home={i} className="house" transform={at(X(p.x), Y(p.y))} role="button" tabIndex={0} aria-pressed={chosen === i} aria-label={`House ${i + 1}`} onFocus={(e) => { if (e.currentTarget.matches(":focus-visible")) choose(i); }}
            onKeyDown={(e) => {
              const way = { ArrowLeft: [-10, 0], ArrowRight: [10, 0], ArrowUp: [0, 10], ArrowDown: [0, -10] }[e.key];
              if (way && change) { e.preventDefault(); move(i, { x: p.x + way[0], y: p.y + way[1] }); }
              if ((e.key === "Delete" || e.key === "Backspace") && change) { e.preventDefault(); change(homes.filter((_, j) => j !== i)); choose(null); }
              if (e.key === "Enter" || e.key === " ") { e.preventDefault(); choose(chosen === i ? null : i); }
            }}>
            <circle className="reach" r="22" /><circle className="pin" r="13" /><text textAnchor="middle" y="4">{i + 1}</text>
          </g>
        ))}
      </svg>
      <button type="button" className="layers" onClick={() => setSatellite((s) => !s)} aria-pressed={satellite}><Layers />{satellite ? "Street map" : "Satellite"}</button>
      <div className="map-tools">
        <button type="button" aria-label="Zoom in" onClick={() => zoom(1.4)} disabled={view.k >= 6}><Plus /></button>
        <button type="button" aria-label="Zoom out" onClick={() => zoom(1 / 1.4)} disabled={view.k <= 0.65}><Minus /></button>
        <button type="button" aria-label="Recenter map" onClick={() => setView(FIT)}><Crosshair /></button>
      </div>
      <span className="scale" style={{ width: step * scale }}>{step} m</span>
      <span className="sources">{sources(isMapped(land))}</span>
    </div>
  );
}
