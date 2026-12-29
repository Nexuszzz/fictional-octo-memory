import { useEffect, useId, useRef, useState, type FormEvent } from "react";
import { createPortal } from "react-dom";
import { LocateFixed, Minus, Plus, Search, X } from "lucide-react";
import { fetchLand, landProblem, named, type PlaceId, pointOf } from "./places";
import { around, labelTile, mercator, satelliteTile, TOP, unmercator } from "./real/paint";
import "./place.css";

type Found = { name: string; region: string; at: [number, number] };
/** The middle of the map in the world square from 0 to 1, and how far one has zoomed in. */
type View = { x: number; y: number; z: number };
const ACROSS = 1600, LEAST = 1.6; // meters that a training covers; the whole world is as far out as one gets
/** Villages beside peat that has really burnt. */
const PEAT: Found[] = [
  { name: "Indralaya", region: "Ogan Ilir, South Sumatra, Indonesia", at: [-3.2428, 104.6987] },
  { name: "Stavern", region: "Emsland, Germany", at: [52.7973, 7.4346] },
  { name: "Carrbrook", region: "beside Saddleworth Moor, England", at: [53.5055, -2.0207] },
  { name: "Shatura", region: "Moscow Oblast, Russia", at: [55.5784, 39.5438] },
];

type Props = { start: PlaceId; use?: string; onPick: (id: PlaceId) => void; onClose: () => void };
/** Search or drag the map until a village lies inside the square. Then the server reads the houses, roads and water there. */
export function FindPlace({ start, use = "Use this place", onPick, onClose }: Props) {
  const modal = useRef<HTMLDialogElement>(null), box = useRef<HTMLDivElement>(null), title = useId(), here = useRef(true);
  const [size, setSize] = useState({ w: 600, h: 480 }), [view, setView] = useState<View>(() => { const at = pointOf(start), [x, y] = mercator(...(at ?? [8, 62])); return { x, y, z: at ? 13.6 : LEAST }; });
  const [words, setWords] = useState(""), [found, setFound] = useState<Found[] | null>(null), [busy, setBusy] = useState<"" | "search" | "locate" | "land">(""), [problem, setProblem] = useState("");
  useEffect(() => {
    here.current = true; const el = modal.current!; el.showModal();
    const fit = new ResizeObserver(([e]) => setSize({ w: e.contentRect.width, h: e.contentRect.height })); fit.observe(box.current!);
    return () => { here.current = false; fit.disconnect(); el.close(); };
  }, []);

  const world = (z: number) => 256 * 2 ** z, [lat, lon] = unmercator(view.x, view.y), room = Math.min(size.w, size.h);
  const fits = (at: number, part: number) => Math.log2((part * room * around(at)) / (ACROSS * 256)), side = (ACROSS / around(lat)) * world(view.z), near = side > 16;
  const hold = (v: View): View => { const y = Math.min(0.92, Math.max(0.08, v.y)); return { x: ((v.x % 1) + 1) % 1, y, z: Math.min(fits(unmercator(0, y)[0], 0.8), Math.max(LEAST, v.z)) }; };
  /** Zooms so that the point under the finger stays where it is. */
  const zoom = (by: number, px = 0, py = 0) => { setProblem(""); setView((v) => { const n = hold({ ...v, z: v.z + by }), k = 1 / world(v.z) - 1 / world(n.z); return hold({ x: v.x + px * k, y: v.y + py * k, z: n.z }); }); };
  const pan = (dx: number, dy: number) => { setProblem(""); setView((v) => hold({ ...v, x: v.x - dx / world(v.z), y: v.y - dy / world(v.z) })); };
  const go = ([a, b]: [number, number]) => { const [x, y] = mercator(a, b); setProblem(""); setView({ x, y, z: fits(a, 0.42) }); };

  // dragging with one finger, pinching with two; a click moves the square there
  const fingers = useRef(new Map<number, { x: number; y: number }>()), moved = useRef(0);
  const spot = (e: { clientX: number; clientY: number }) => { const b = box.current!.getBoundingClientRect(); return { x: e.clientX - b.left - b.width / 2, y: e.clientY - b.top - b.height / 2 }; };
  const move = (e: React.PointerEvent) => {
    const f = fingers.current, was = f.get(e.pointerId); if (!was) return;
    const now = spot(e), other = [...f].find(([id]) => id !== e.pointerId)?.[1];
    moved.current += Math.abs(now.x - was.x) + Math.abs(now.y - was.y);
    if (other) zoom(Math.log2(Math.hypot(now.x - other.x, now.y - other.y) / Math.max(1, Math.hypot(was.x - other.x, was.y - other.y))), other.x, other.y);
    else if (moved.current > 4) pan(now.x - was.x, now.y - was.y);
    f.set(e.pointerId, now);
  };
  const lift = (e: React.PointerEvent) => { const p = fingers.current.get(e.pointerId); if (!p) return; fingers.current.delete(e.pointerId); if (moved.current <= 4 && e.type === "pointerup" && fingers.current.size === 0) pan(-p.x, -p.y); };
  const wheel = useRef(zoom); wheel.current = zoom;
  useEffect(() => { // React listens to the wheel passively, and then the page would scroll along
    const el = box.current!, on = (e: WheelEvent) => { e.preventDefault(); const p = spot(e); wheel.current(Math.max(-1, Math.min(1, -e.deltaY * (e.deltaMode ? 0.05 : 0.0025))), p.x, p.y); };
    el.addEventListener("wheel", on, { passive: false });
    return () => el.removeEventListener("wheel", on);
  }, []);

  const search = async (e: FormEvent) => {
    e.preventDefault();
    if (words.trim().length < 2) return;
    setBusy("search"); setProblem("");
    const r = await fetch(`/api/find?${new URLSearchParams({ q: words.trim() })}`).catch(() => null), list = r?.ok ? ((await r.json().catch(() => null)) as Found[] | null) : null;
    if (!here.current) return;
    setBusy("");
    if (!list) return setProblem(r?.status === 429 ? "Too many searches just now. Wait a few minutes, or drag the map." : "The search does not answer right now. You can still drag the map.");
    setFound(list); if (list.length) go(list[0].at);
  };
  const locate = () => {
    setBusy("locate"); setProblem("");
    navigator.geolocation.getCurrentPosition(
      ({ coords }) => { if (here.current) { setBusy(""); go([Number(coords.latitude.toFixed(3)), Number(coords.longitude.toFixed(3))]); } }, // about a hundred meters is enough
      () => { if (here.current) { setBusy(""); setProblem("Your browser did not give a location. Search for your village instead."); } }, { timeout: 12000, maximumAge: 600000 });
  };
  const take = async () => {
    const id = named(lat, lon);
    setBusy("land"); setProblem("");
    try { await fetchLand(id); if (here.current) onPick(id); } catch (e) { if (here.current) { setBusy(""); setProblem(landProblem(e)); } }
  };

  const tiles = (level: number, url: typeof satelliteTile) => {
    const n = 2 ** level, W = world(view.z), px = W / n, out = [];
    for (let i = Math.floor((view.x - size.w / 2 / W) * n); i <= (view.x + size.w / 2 / W) * n; i++) for (let j = Math.max(0, Math.floor((view.y - size.h / 2 / W) * n)); j <= Math.min(n - 1, (view.y + size.h / 2 / W) * n); j++) {
      const src = url(level, ((i % n) + n) % n, j);
      out.push(<img key={`${src} ${i}`} src={src} alt="" draggable={false} style={{ left: size.w / 2 + i * px - view.x * W, top: size.h / 2 + j * px - view.y * W, width: px + 0.6, height: px + 0.6 }} />);
    }
    return out;
  };
  const level = Math.min(TOP, Math.max(0, Math.round(view.z))), rows = found ?? PEAT;

  return createPortal(
    <dialog ref={modal} className="finder" aria-labelledby={title} onCancel={(e) => { e.preventDefault(); onClose(); }} onPointerDown={(e) => { e.stopPropagation(); if (e.target === modal.current) onClose(); }}
      onSubmit={(e) => e.stopPropagation()} onClick={(e) => e.stopPropagation()} onKeyDown={(e) => e.stopPropagation()} /* React hands events of this window on to the page that opened it, and that may be a form */>
      <div className="ask">
        <h2 id={title}>Where should it happen?</h2>
        <p>Move the map until the square lies on a village. Halo reads the real houses, roads and water there and lights a simulated fire beside them.</p>
        <form onSubmit={search} role="search">
          <input value={words} onChange={(e) => setWords(e.target.value)} type="search" aria-label="Name of a village or town" placeholder="Village or town" maxLength={100} enterKeyHint="search" />
          <button className="plain" aria-label="Search" disabled={busy === "search"}><Search /></button>
        </form>
        {"geolocation" in navigator && <button type="button" className="locate" disabled={busy === "locate"} onClick={locate}><LocateFixed size={17} />{busy === "locate" ? "Looking for you\u2026" : "Use my location"}</button>}
        <div className="found" aria-live="polite">
          <h3>{!found ? "Or look at places where peat has burnt" : found.length ? "Places with this name" : "No place with this name"}</h3>
          {found?.length === 0 && <p>Check the spelling, or try the next bigger town.</p>}
          <ul>{rows.map((f) => <li key={`${f.name} ${f.at}`}><button type="button" onClick={() => go(f.at)}><b>{f.name}</b>{f.region}</button></li>)}</ul>
        </div>
      </div>
      <div className="globe" ref={box} role="group" tabIndex={0} aria-label="Map. The arrow keys move it, plus and minus zoom."
        onPointerDown={(e) => { if (e.button !== 0) return; e.currentTarget.setPointerCapture(e.pointerId); fingers.current.set(e.pointerId, spot(e)); moved.current = fingers.current.size > 1 ? 99 : 0; }} onPointerMove={move} onPointerUp={lift} onPointerCancel={lift}
        onKeyDown={(e) => {
          const way = { ArrowLeft: [70, 0], ArrowRight: [-70, 0], ArrowUp: [0, 70], ArrowDown: [0, -70] }[e.key];
          if (way) { e.preventDefault(); pan(way[0], way[1]); } else if (e.key === "+" || e.key === "=") zoom(0.7); else if (e.key === "-") zoom(-0.7);
        }}>
        {level > 3 && <div aria-hidden="true">{tiles(level - 3, satelliteTile)}</div>}
        <div aria-hidden="true">{tiles(level, satelliteTile)}</div>
        <div aria-hidden="true">{tiles(level, labelTile)}</div>
        {near ? <i className="square" style={{ width: side, height: side }} /> : <i className="cross-hair" />}
        {near && side > 90 && <span className="across" style={{ top: `calc(50% + ${side / 2 + 6}px)` }}>1.6 km</span>}
      </div>
      <div className="map-tools">
        <button type="button" aria-label="Zoom in" onClick={() => zoom(1)}><Plus /></button>
        <button type="button" aria-label="Zoom out" onClick={() => zoom(-1)} disabled={view.z <= LEAST}><Minus /></button>
      </div>
      <p className="whose"><a href="https://cloudless.eox.at">EOxCloudless</a> 2016 by EOX (contains modified Copernicus Sentinel data). Names &copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors, EOX</p>
      <div className="take">
        <p role="status" className={problem ? "problem" : ""}>{problem || (busy === "land" ? "Reading the houses, roads and water. This takes a few seconds." : near ? `${Math.abs(lat).toFixed(3)}\u00b0 ${lat < 0 ? "south" : "north"}, ${Math.abs(lon).toFixed(3)}\u00b0 ${lon < 0 ? "west" : "east"}` : "Search, or zoom in until you see the square.")}</p>
        <button type="button" className="go" disabled={!near || busy === "land"} onClick={take}>{busy === "land" ? "Reading the map\u2026" : use}</button>
      </div>
      <button type="button" className="shut" aria-label="Close" onClick={onClose}><X /></button>
    </dialog>, document.body);
}
