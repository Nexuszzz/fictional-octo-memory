import { useEffect, useRef, useState } from "react";
import { Crosshair, Expand, Flame, Layers, Minus, Plus, Shrink, X as Dismiss } from "lucide-react";
import { isMapped, isPlace } from "../places";
import type { HomeStatus, Peat } from "../live";
import { Basemap } from "./Basemap";
import { compass, type Village } from "./desk";
import "./carto.css";

export const HOME: Record<HomeStatus, string> = {
  sees: "Sees smoke", smells: "Smells smoke", clear: "No smoke", calling: "Being called", no_answer: "No answer", waiting: "Not called yet",
};
type CartoProps = { village: Village; peat: Peat | null; sensor: number | null; select?: (id: number) => void; you?: number; satellite?: boolean };
const FIT = { x: 0, y: 0, k: 1 };
/** Whose maps these are. */
export const sources = (byHand: boolean) => (byHand ? "© OpenStreetMap contributors, Overture, Copernicus Sentinel-2" : "OpenFreeMap © OpenMapTiles, data from OpenStreetMap. EOxCloudless 2016 by EOX");
const at = (x: number, y: number) => `translate(${x} ${y})`;

/** The incident on a map, north up: who sees smoke, in which direction, and where the lines cross. The dashboard and the guided demo share it. */
export function Carto({ village, peat, sensor, select, you, satellite = false }: CartoProps) {
  const viewport = useRef<HTMLDivElement>(null);
  const [size, setSize] = useState({ w: 700, h: 360 });
  const [sat, setSat] = useState(satellite);
  const [view, setView] = useState(FIT), [house, setHouse] = useState<number>();
  const drag = useRef<{ x: number; y: number; id: number } | null>(null);
  useEffect(() => {
    const resize = new ResizeObserver(([entry]) => setSize({ w: entry.contentRect.width, h: entry.contentRect.height }));
    resize.observe(viewport.current!);
    return () => resize.disconnect();
  }, []);
  const { w, h } = size;
  const markers = [...village.homes, ...village.nodes];
  const xs = markers.map((p) => p.x), ys = markers.map((p) => p.y);
  const [l, b, r, t] = markers.length ? [Math.min(...xs), Math.min(...ys), Math.max(...xs), Math.max(...ys)] : village.box;
  const small = w < 540;
  const base = Math.max(0.001, Math.min((w - (small ? 94 : 126)) / Math.max(100, r - l), (h - 78) / Math.max(100, t - b)));
  const scale = base * view.k, cx = (l + r) / 2 + view.x, cy = (t + b) / 2 + view.y;
  const X = (x: number) => w / 2 - (small ? 15 : 0) + (x - cx) * scale, Y = (y: number) => h / 2 + (cy - y) * scale;
  const zoom = (factor: number) => setView((v) => ({ ...v, k: Math.min(6, Math.max(0.65, v.k * factor)) }));
  const fix = peat?.fix, selected = peat?.homes.find((o) => o.n === house);
  const step = [10, 20, 50, 100, 200, 500, 1000, 2000].find((d) => d * scale > 40) ?? 5000;
  // Names are decoration. Leave them out where a pin or an edge would cover them.
  const labels = village.places.flatMap((p) => {
    const x = X(p.x), y = Y(p.y), half = p.name.length * (small ? 2.9 : 3.5);
    if (x - half < 4 || x + half > w - 4) return [];
    const baseline = [y + 17, y - 12, y + 32, y - 27].find((v) => v > 14 && v < h - 14 && !markers.some((m) => Math.abs(Y(m.y) - v + 5) < 21 && Math.abs(X(m.x) - x) < half + 13));
    return baseline ? [<text className="landmark" key={p.id} x={x} y={baseline} textAnchor="middle">{p.name}</text>] : [];
  });
  return (
    <div className={sat ? "carto satellite" : "carto"} ref={viewport}>
      <svg className="map-drawing" width="100%" height="100%" role="group" aria-label="Homes, their lines of sight and the estimated search area"
        onPointerDown={(e) => { if (e.button === 0) drag.current = { x: e.clientX, y: e.clientY, id: e.pointerId }; }}
        onPointerMove={(e) => {
          const d = drag.current;
          if (!d || d.id !== e.pointerId || !e.buttons) return;
          const dx = e.clientX - d.x, dy = e.clientY - d.y;
          if (Math.abs(dx) + Math.abs(dy) < 3) return;
          e.currentTarget.setPointerCapture(e.pointerId);
          d.x = e.clientX; d.y = e.clientY;
          setView((v) => ({ ...v, x: Math.min(r - cx + v.x, Math.max(l - cx + v.x, v.x - dx / scale)), y: Math.min(t - cy + v.y, Math.max(b - cy + v.y, v.y + dy / scale)) }));
        }}
        onPointerUp={() => { drag.current = null; }} onPointerCancel={() => { drag.current = null; }}>
        <g transform={`${at(X(0), Y(0))} scale(${scale})`}><Basemap key={village.site} place={village.site} satellite={sat} /></g>
        {fix?.sure && <g transform={`${at(X(0), Y(0))} scale(${scale})`}><circle className="zone" cx={fix.x} cy={-fix.y} r={fix.radius} vectorEffect="non-scaling-stroke" /></g>}
        {peat?.homes.map((o) => {
          const home = village.homes.find((p) => p.n === o.n);
          if (!home || o.status !== "sees" || o.toward === null) return null;
          const distance = (fix?.sure ? Math.hypot(fix.x - home.x, fix.y - home.y) + fix.radius * 0.6 : 550) * scale;
          const width = distance * Math.tan((Math.min(10, o.spread ?? 8) * Math.PI) / 180);
          return (
            <g key={o.n} className={o.n === you ? "sight mine" : "sight"} transform={`${at(X(home.x), Y(home.y))} rotate(${o.toward})`}>
              <path className="wedge" d={`M0 0L${width} ${-distance}H${-width}Z`} />
              <path className="casing" pathLength={1} d={`M0 0V${-distance}`} /><path className="ray" pathLength={1} d={`M0 0V${-distance}`} />
            </g>
          );
        })}
        {labels}
        {village.nodes.map((n) => {
          const hot = n.id === sensor;
          return (
            <g key={n.id} transform={at(X(n.x), Y(n.y))} onClick={() => select?.(n.id)} className={select ? "pickable" : ""}>
              <title>Sensor {n.id}{hot ? (peat ? ", reports heat" : ", selected") : ""}</title>
              {hot && peat ? <><circle className="heat" r="28" /><circle className="pin hot" r="16" /><Flame x={-9.5} y={-9.5} size={19} color="#fff" fill="#fff" /></> : <rect className={hot ? "node on" : "node"} x="-5" y="-5" width="10" height="10" rx="2" transform="rotate(45)" />}
            </g>
          );
        })}
        {village.homes.map((p) => {
          const home = peat?.homes.find((o) => p.n === o.n), status = home?.status ?? "waiting", label = `House ${p.n}${p.n === you ? ", yours" : ""}: ${home?.help ? "Needs help" : HOME[status]}`;
          const toggle = () => setHouse((current) => (current === p.n ? undefined : p.n)), size = small ? 11 : 13;
          return (
            <g className={`house ${home?.help ? "help" : status}${p.n === you ? " mine" : ""}`} key={p.n} transform={at(X(p.x), Y(p.y))} role="button" tabIndex={0} aria-label={label} aria-pressed={house === p.n} onClick={toggle}
              onKeyDown={(e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); toggle(); } }}>
              <title>{label}</title>
              {status === "calling" && <circle className="ringing" r={size} />}
              <circle className="pin" r={size} /><text textAnchor="middle" y="4">{p.n}</text>
              {(home?.help || p.n === you) && <text className="you" textAnchor="middle" y={-size - 7}>{home?.help ? "Needs help" : "You"}</text>}
            </g>
          );
        })}
      </svg>
      {isPlace(village.site) && <button className="layers" onClick={() => setSat((s) => !s)} aria-pressed={sat}><Layers />{sat ? "Street map" : "Satellite"}</button>}
      <div className="map-tools">
        <button aria-label="Zoom in" onClick={() => zoom(1.4)} disabled={view.k >= 6}><Plus /></button>
        <button aria-label="Zoom out" onClick={() => zoom(1 / 1.4)} disabled={view.k <= 0.65}><Minus /></button>
        <button aria-label="Recenter map" onClick={() => setView(FIT)}><Crosshair /></button>
      </div>
      <span className="scale" style={{ width: step * scale }}>{step} m</span>
      {isPlace(village.site) && <span className="sources">{sources(isMapped(village.site))}</span>}
      {house !== undefined && <div className="tip" role="status">House {house}: {selected?.help ? "needs help, " : ""}{HOME[selected?.status ?? "waiting"].toLowerCase()}{selected?.toward != null && ` to the ${compass(selected.toward)}`}
        <button aria-label="Close" onClick={() => setHouse(undefined)}><Dismiss /></button></div>}
    </div>
  );
}

export function Key() {
  return (
    <div className="key">
      <span><i className="seen" />Sees smoke, with its line</span><span><i className="smell" />Only smells it</span><span><i />Other homes</span><span><i className="zone" />Search area</span><span><Flame size={14} fill="currentColor" className="hot" />Sensor with heat</span>
    </div>
  );
}

type Props = CartoProps & { wind: number | null };
export function Field({ wind, ...map }: Props) {
  const pane = useRef<HTMLElement>(null), [full, setFull] = useState(false);
  useEffect(() => {
    const changed = () => setFull(document.fullscreenElement === pane.current);
    document.addEventListener("fullscreenchange", changed);
    return () => document.removeEventListener("fullscreenchange", changed);
  }, []);
  return (
    <section className="geo" ref={pane} aria-label="Map">
      <div className="pane-head">
        <h2>Where the lines cross</h2>
        {wind !== null && <span>Wind from the {compass(wind)}</span>}
        {document.fullscreenEnabled && <button className="full" aria-label={full ? "Leave full screen" : "Full screen map"} onClick={() => (full ? document.exitFullscreen() : pane.current?.requestFullscreen())}>{full ? <Shrink /> : <Expand />}</button>}
      </div>
      <Carto satellite={isPlace(map.village.site)} {...map} />
      <Key />
    </section>
  );
}
