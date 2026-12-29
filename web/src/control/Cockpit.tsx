import { useEffect, useMemo, useRef, useState, useSyncExternalStore } from "react";
import { FieldMap, Height, Tape } from "./instruments";
import type { Ask, Link } from "./link";
import { FieldView } from "./scene";
import { isPlace, type PlaceId, placeNow, useLand } from "../places";
import { Sticks } from "./Sticks";

const ASKS: [string, string, string][] = [["turn_left", "\u21b6", "turn left"], ["forward", "\u2191", "go forward"], ["turn_right", "\u21b7", "turn right"], ["left", "\u2190", "go left"], ["hold", "\u25a0", "hold still"], ["right", "\u2192", "go right"], ["up", "\u2912", "go up"], ["back", "\u2193", "go back"], ["down", "\u2913", "go down"]];
const SAY: Record<string, string> = { ...Object.fromEntries(ASKS.map(([id, , words]) => [id, words])), land: "land", photo: "take a photo", point: "look here" };
const LIMIT: Record<string, string> = { edge: "Edge of the five-meter circle", top: "Highest: 1.5 meters", bottom: "Lowest: 30 centimeters" };
const PHASE: Record<string, string> = { rising: "Taking off", landing: "Landing", home: "Flying home" };

const save = (blob: Blob | null, name: string) => { if (!blob) return; const a = document.createElement("a"); a.href = URL.createObjectURL(blob); a.download = name; a.click(); setTimeout(() => URL.revokeObjectURL(a.href), 5000); };
const stamp = () => new Date().toISOString().slice(0, 19).replace(/[T:]/g, "-");

/** Whoever watches with a code may see a place that this browser has never drawn. */
export function Cockpit({ link }: { link: Link }) {
  const v = useSyncExternalStore(link.subscribe, link.read), [mine] = useState(placeNow), place = isPlace(v.state.site) ? v.state.site : mine, ground = useLand(v.kind === "real" ? "kalampangan" : place);
  if (ground.land) return <Flight link={link} place={place} />;
  return <div className="cockpit"><div className="picture"><p className="stale" role="status">{ground.problem || "Reading the map of this place\u2026"} {ground.problem && <button className="plain" onClick={ground.again}>Try again</button>} <button className="plain" onClick={() => link.leave()}>Leave</button></p></div></div>;
}

/** One screen for both: the pilot of a training drone, and whoever watches a drone from far away. */
function Flight({ link, place }: { link: Link; place: PlaceId }) {
  const v = useSyncExternalStore(link.subscribe, link.read), pilot = v.role === "pilot", real = v.kind === "real", s = v.state, up = s.airborne ?? false;
  const canvas = useRef<HTMLCanvasElement>(null), small = useRef<HTMLDivElement>(null), view = useRef<FieldView | null>(null), recorder = useRef<MediaRecorder | null>(null);
  const [outside, setOutside] = useState(false), [grid, setGrid] = useState(false), [recording, setRecording] = useState(false), [broken, setBroken] = useState(false), [copied, setCopied] = useState(false), [ratio, setRatio] = useState(4 / 3);
  const calm = useMemo(() => window.matchMedia("(prefers-reduced-motion: reduce)").matches, []);

  // a training drone: draw the field from where the drone is. A real one: draw the pictures as they come.
  useEffect(() => {
    const c = canvas.current;
    if (!c) return;
    if (real) {
      const pen = c.getContext("2d");
      let busy = false;
      link.onPicture = async (jpeg) => {
        if (busy) return; // a picture is still being unpacked: the next one is newer anyway
        busy = true;
        try { const image = await createImageBitmap(jpeg); if (c.width !== image.width || c.height !== image.height) { c.width = image.width; c.height = image.height; setRatio(image.width / image.height); } pen?.drawImage(image, 0, 0); image.close(); } catch { /* a broken picture is skipped */ }
        busy = false;
      };
      return () => { link.onPicture = null; };
    }
    let frame = 0;
    const open = new FieldView(c, () => small.current, calm, place); view.current = open;
    open.ready.catch(() => setBroken(true));
    const draw = () => {
      const now = performance.now(), state = link.view.state;
      if (state.phase === "ground" && link.trail.length > 1) { link.trail = []; view.current?.clear(); }
      view.current?.draw(link.track.at(now), state.airborne ?? false, state.limit === "edge", now);
      frame = requestAnimationFrame(draw);
    };
    frame = requestAnimationFrame(draw);
    return () => { cancelAnimationFrame(frame); view.current?.dispose(); view.current = null; };
  }, [link, real, calm, place]);
  useEffect(() => { if (view.current) view.current.outside = outside; }, [outside]);

  const photo = async () => {
    const blob = real ? await new Promise<Blob | null>((ok) => canvas.current!.toBlob(ok, "image/jpeg", 0.95)) : await view.current?.take() ?? null;
    save(blob, `halo-${stamp()}.jpg`);
    link.note(blob ? "Photo saved on this device." : "No picture yet.");
  };
  const record = () => {
    if (recorder.current) { recorder.current.stop(); return; }
    const type = ["video/mp4", "video/webm;codecs=vp9", "video/webm"].find((t) => window.MediaRecorder?.isTypeSupported(t));
    if (!type || !canvas.current) return link.note("This browser cannot record.");
    const parts: Blob[] = [], r = new MediaRecorder(canvas.current.captureStream(24), { mimeType: type, videoBitsPerSecond: 6_000_000 });
    r.ondataavailable = (e) => { if (e.data.size) parts.push(e.data); };
    r.onstop = () => { recorder.current = null; setRecording(false); save(new Blob(parts, { type }), `halo-${stamp()}.${type.startsWith("video/mp4") ? "mp4" : "webm"}`); link.note("Video saved on this device."); };
    r.start(1000);
    recorder.current = r;
    setRecording(true);
  };
  useEffect(() => () => { recorder.current?.stop(); }, []);

  useEffect(() => {
    if (!pilot) return;
    const key = (e: KeyboardEvent) => {
      if (e.repeat || e.ctrlKey || e.metaKey || e.target instanceof HTMLInputElement) return;
      const what = { KeyT: "takeoff", KeyL: "land", Space: "stop", KeyH: "home" }[e.code];
      if (what) { link.do(what); e.preventDefault(); } else if (e.code === "KeyC") setOutside((o) => !o); else if (e.code === "KeyP") void photo();
    };
    window.addEventListener("keydown", key);
    return () => window.removeEventListener("keydown", key);
  });

  // a point is stored in the drone's own 4:3 picture, so it lands on the same spot on every screen
  const wide = () => { const c = canvas.current!; return real ? 1 : c.clientWidth / c.clientHeight / (4 / 3); };
  const point = (e: React.MouseEvent) => {
    if (pilot || outside) return;
    const b = canvas.current!.getBoundingClientRect(), x = 0.5 + ((e.clientX - b.left) / b.width - 0.5) * wide(), y = (e.clientY - b.top) / b.height;
    if (x >= 0 && x <= 1 && y >= 0 && y <= 1) { link.ask("point", x, y); mark({ id: Date.now(), what: "point", x, y }); }
  };
  const [mine, setMine] = useState<Ask[]>([]);
  const mark = (a: Ask) => { setMine((m) => [...m.slice(-2), a]); setTimeout(() => setMine((m) => m.filter((q) => q !== a)), 3200); };
  const spot = (a: Ask) => ({ left: `${(0.5 + (a.x! - 0.5) / (canvas.current ? wide() : 1)) * 100}%`, top: `${a.y! * 100}%` });
  const newest = v.asks[v.asks.length - 1];

  const old = real && (v.picture === null || v.picture > 2 || !v.online), code = `${v.code.slice(0, 3)} ${v.code.slice(3)}`;
  const copy = async () => { try { await navigator.clipboard.writeText(`${location.origin}/control/#${v.code}`); setCopied(true); setTimeout(() => setCopied(false), 2000); } catch { link.note(`Open ${location.host}/control and type ${code}.`); } };

  return (
    <div className={`cockpit ${pilot ? "pilot" : "viewer"} ${real ? "real" : ""}`}>
      <div className="picture">
        <div className="frame" style={real ? { "--ratio": ratio } as React.CSSProperties : undefined}>
          <canvas ref={canvas} key={real ? "pictures" : "field"} className="eye" onClick={point} aria-label={pilot ? "The drone's camera" : "The drone's camera. Tap to show the pilot a spot."} />
          {grid && <div className="grid3" aria-hidden="true" />}
          {!outside && <div className="cross" aria-hidden="true" />}
          {(pilot ? (newest?.what === "point" ? [newest] : []) : mine).map((a) => <i key={a.id} className="spot" style={spot(a)} />)}
        </div>
        {old && <p className="stale" role="status">{!v.online ? "The operator lost the network. Waiting for them." : v.picture === null ? "Waiting for the first picture\u2026" : `The last picture is ${Math.round(v.picture)} seconds old.`}</p>}
        {broken && <p className="stale">This browser cannot draw the 3D field.</p>}
      </div>
      {pilot && newest && <p key={newest.id} className="asked" role="status">A viewer asks: {SAY[newest.what]}</p>}

      <header>
        <h1><img src="/icon.svg" alt="" width="32" height="32" />Halo</h1>
        <p className={`mode ${real ? "live" : ""}`}>{real ? "Live camera" : "Practice"}</p>
        {real && <p className="role">{v.name}{s.mode ? `, ${s.mode}` : ""}</p>}
        {!real && <Tape heading={s.heading ?? 0} />}
        <div className="share">
          <p><span>{pilot ? "Watch code" : "Watching"}</span><b>{code}</b></p>
          <p><span>Viewers</span><b>{v.viewers}</b></p>
          <button className="plain" onClick={copy}>{copied ? "Copied" : "Copy link"}</button>
          <button className="plain" onClick={() => { if (location.hash) history.replaceState(null, "", location.pathname); link.leave(); }}>Leave</button>
        </div>
      </header>

      {!real && <FieldMap place={place} state={s} trail={link.trail} />}
      <Height height={s.height ?? 0} limit={s.limit} />
      {!real && <div ref={small} className="small" role="button" tabIndex={0} aria-label="Swap the two pictures" onClick={() => setOutside(!outside)} onKeyDown={(e) => e.key === "Enter" && setOutside(!outside)}><span>{outside ? "Drone's eye" : "From behind"}</span></div>}
      <p className="note" role="status">{(s.limit && LIMIT[s.limit]) || (s.phase && PHASE[s.phase]) || v.note || (pilot && !up ? "Take off, then fly toward the smoke." : "")}</p>

      {pilot && <Sticks link={link} on={s.phase === "flying" || s.phase === "home"} />}
      <div className="deck">
        <dl>
          {s.speed !== undefined && <div><dt>Speed</dt><dd>{(s.speed / 100).toFixed(1)}<i>m/s</i></dd></div>}
          <div><dt>Height</dt><dd>{Math.round(s.height ?? 0)}<i>cm</i></dd></div>
          {s.distance !== undefined && <div><dt>From start</dt><dd>{(s.distance / 100).toFixed(1)}<i>m</i></dd></div>}
          {s.delay !== undefined && <div className={s.delay > 2 ? "low" : ""}><dt>Delay</dt><dd>{s.delay.toFixed(1)}<i>s</i></dd></div>}
          <div className={(s.battery ?? 100) <= 30 ? "low" : ""}><dt>Battery</dt><dd>{s.battery ?? "\u2013"}<i>%</i></dd></div>
        </dl>
        {pilot ? (
          <div className="main">
            <button className="plain" disabled={s.phase !== "flying" && s.phase !== "home"} onClick={() => link.do("stop")}>Stop</button>
            {up ? <button className="land" disabled={s.phase === "landing"} onClick={() => link.do("land")}>{s.phase === "landing" ? "Landing" : "Land"}</button> : <button className="go" onClick={() => link.do("takeoff")}>Take off</button>}
            <button className="plain" disabled={s.phase !== "flying"} onClick={() => link.do("home")}>Home</button>
          </div>
        ) : (
          <div className="asks" role="group" aria-label="Ask the pilot to">{ASKS.map(([id, sign, words]) => <button key={id} className="plain" title={`Ask: ${words}`} aria-label={`Ask the pilot to ${words}`} onClick={() => { link.ask(id); link.note(`Asked the pilot: ${words}.`); }}>{sign}</button>)}</div>
        )}
        <div className="tools">
          {pilot && <button className="plain" aria-pressed={s.mode === "slow"} onClick={() => link.do(s.mode === "slow" ? "normal" : "slow")}>Slow</button>}
          <button className="plain file" onClick={photo}>Photo</button>
          <button className="plain file" aria-pressed={recording} onClick={record}>{recording ? "Stop video" : "Video"}</button>
          <button className="plain" aria-pressed={grid} onClick={() => setGrid(!grid)}>Grid</button>
          {pilot && <button className="plain" disabled={!up} onClick={() => link.look()}>Describe</button>}
          {!pilot && <button className="plain" onClick={() => { link.ask("land"); link.note("Asked the pilot: land."); }}>Ask to land</button>}
        </div>
        {!pilot && <p className="fine">You watch and ask. Only the pilot flies{real ? ", on site" : ""}. Tap the picture to show a spot.</p>}
      </div>
    </div>
  );
}

