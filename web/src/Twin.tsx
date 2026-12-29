import { useEffect, useRef, useState } from "react";
import * as THREE from "three";
import { OrbitControls } from "three/addons/controls/OrbitControls.js";
import { type Fixed, isFixed, stand } from "./cameras";
import type { Live } from "./live";
import { mapped, type PlaceId, playOf } from "./places";
import { U } from "./real/kit";
import { loadSite, type Look, METERS, World } from "./real/world";
import type { Story } from "./story";

export type View = "orbit" | "chase" | "eye" | Fixed;
type Ref = React.RefObject<HTMLDivElement | null>;
type Props = { onFlat:()=>void; place: PlaceId; live: Live; view: View; watching: boolean; calm: boolean; paused?: boolean; pip: Ref; tag: Ref; chips: Ref; area: Ref; story?: Story };
const FAR = { wide: { eye: [-60, 420, 440], look: [30, 0, -90], fov: 46 }, tall: { eye: [40, 1150, 520], look: [40, 0, -70], fov: 56 } } as const;

/** What this device can draw: 0 light, 1 medium, 2 full. It steps down by itself when frames take too long. */
export function level(): number {
  const asked = new URLSearchParams(location.search).get("look"); if (asked && /^[012]$/.test(asked)) return +asked;
  let card = "";
  try {
    const kept = sessionStorage.getItem("halo-look"); if (kept) return +kept;
    const gl = document.createElement("canvas").getContext("webgl2"), info = gl?.getExtension("WEBGL_debug_renderer_info"), name = info && gl ? String(gl.getParameter(info.UNMASKED_RENDERER_WEBGL)) : ""; card = name;
    gl?.getExtension("WEBGL_lose_context")?.loseContext();
    if (/swiftshader|llvmpipe|software/i.test(name)) return 0;
  } catch { /* no storage, no details */ }
  const weak = /intel(?!.*(arc|iris))|mali-[gt]?[4-6]\d|adreno.{0,6}[3-5]\d\d/i.test(card);
  return window.matchMedia("(pointer: coarse)").matches || weak ? (((navigator as { deviceMemory?: number }).deviceMemory ?? 8) < 4 ? 0 : 1) : 2;
}

/** The real place behind every page of the user mode: the story while one scrolls, the training during a call. */
export default function Twin(props: Props) {
  const canvas = useRef<HTMLCanvasElement>(null), now = useRef(props), [quality, setQuality] = useState(level), [done, setDone] = useState(0), [broken, setBroken] = useState(false);
  now.current = props;
  if (broken) throw new Error("no 3D");
  useEffect(() => {
    if (!new URLSearchParams(location.search).has("look")) {
      const gl = document.createElement("canvas").getContext("webgl2");
      const ext = gl?.getExtension("WEBGL_debug_renderer_info");
      const renderer = gl && ext ? gl.getParameter(ext.UNMASKED_RENDERER_WEBGL) : "";
      gl?.getExtension("WEBGL_lose_context")?.loseContext();
      if (!gl || /swiftshader|llvmpipe|software/i.test(renderer)) {
        props.onFlat();
        return;
      }
    }
    let world: World | null = null, frame = 0, gone = false, before = 0;
    const c = canvas.current!, place = props.place;
    setDone(0);
    const orbit = new THREE.PerspectiveCamera(46, 1, 1, 6000), hand = new OrbitControls(orbit, c), s = { up: false, back: true, story: true, chase: new THREE.Vector3(0, 6, 20), aside: 0, born: 0, seen: false, eye: new THREE.Vector3(), look: new THREE.Vector3(), fov: 50 };
    Object.assign(hand, { enableDamping: true, dampingFactor: 0.06, minDistance: 14, maxDistance: 1500, maxPolarAngle: 1.5, minPolarAngle: 0.05, enablePan: false });
    const draw = (time: number) => {
      frame = requestAnimationFrame(draw);
      const w = world; if (!w) return;
      if (now.current.paused) { before = 0; return; } // nobody sees the field: leave the graphics card alone
      const dt = before ? (time - before) / 1000 : 0.016; before = time;
      const { live, view, watching, calm, pip, tag, chips, area, story } = now.current, wide = c.clientWidth > 760, tall = c.clientHeight, width = c.clientWidth;
      if (!s.born) s.born = time;
      // the wave that builds the place out of its map
      const age = (time - s.born) / 1000; U.uReveal.value = calm ? 1e5 : age > 7 ? 1e5 : -60 + 1750 * Math.pow(Math.min(1, age / 6.4), 2.3) + 60 * Math.min(1, age);
      const tale = watching || !story ? null : story.at(mapped(place), time, dt, wide, calm), pose = tale?.pose ?? live.track.at(time), up = tale ? tale.up : live.view.drone?.airborne ?? false, peat = watching ? live.view.drone?.peat ?? null : tale?.peat ?? null;
      const at = new THREE.Vector3(pose.x * METERS, 0.3 + pose.height * METERS, -pose.y * METERS), yaw = (-pose.heading * Math.PI) / 180, turned = (x: number, y: number, z: number) => new THREE.Vector3(x, y, z).applyAxisAngle(new THREE.Vector3(0, 1, 0), yaw).add(at);
      let look: Look; hand.enabled = view === "orbit" && !tale;
      const home = FAR[wide ? "wide" : "tall"];
      if (isFixed(view) && !tale) {
        // fly from wherever the camera was to where this part of the demo is told
        const goal = stand(place, view, width / Math.max(1, tall)), k = calm || !s.seen ? 1 : 1 - Math.exp(-dt * 1.35);
        s.eye.lerp(new THREE.Vector3(...goal.eye), k); s.look.lerp(new THREE.Vector3(...goal.look), Math.min(1, k * 1.25)); s.fov += (goal.fov - s.fov) * k;
        look = { eye: s.eye.clone(), look: s.look.clone(), fov: s.fov }; orbit.position.copy(s.eye); hand.target.copy(s.look); s.story = true;
      }
      else if (tale) { look = { eye: tale.eye, look: tale.look, fov: tale.fov }; s.story = true; orbit.position.copy(tale.eye); hand.target.copy(tale.look); }
      else if (view === "eye") look = { eye: at.clone(), look: turned(0, -1.4, -12), fov: 62 };
      else if (view === "chase") { s.chase.lerp(turned(0, wide ? 5.2 : 7, wide ? 15 : 21), calm ? 1 : Math.min(1, dt * 3.2)); look = { eye: s.chase.clone(), look: turned(0, 0.4, -16), fov: wide ? 50 : 60 }; }
      else {
        // once the drone is up, come closer; before that, show the whole place
        const goal = up ? at.clone().multiplyScalar(0.7).add(new THREE.Vector3(8, 3, -18)) : new THREE.Vector3(...home.look), near = up ? (wide ? 105 : 170) : new THREE.Vector3(...home.eye).distanceTo(goal);
        if (s.story) { orbit.position.lerp(new THREE.Vector3(...home.eye), calm ? 1 : Math.min(1, dt * 2.2)); if (orbit.position.distanceTo(new THREE.Vector3(...home.eye)) < 6) s.story = false; }
        const move = goal.sub(hand.target).multiplyScalar(calm ? 1 : Math.min(1, dt * 1.6)); hand.target.add(move); if (!s.story) orbit.position.add(move);
        if (up !== s.up) { s.up = up; s.back = true; }
        if (s.back && !s.story) { const arm = orbit.position.clone().sub(hand.target), length = arm.length() + (near - arm.length()) * (calm ? 1 : Math.min(1, dt * 1.7)); if (up) arm.y += (length * 0.36 - arm.y) * Math.min(1, dt * 1.4); orbit.position.copy(hand.target).add(arm.setLength(length)); if (Math.abs(length - near) < 2) s.back = false; }
        hand.update(); orbit.position.y = Math.max(5, orbit.position.y); look = { eye: orbit.position.clone(), look: hand.target.clone(), fov: home.fov };
      }
      s.seen = true; s.eye.copy(look.eye); s.look.copy(look.look); s.fov = look.fov;
      // on the front page the words cover the left side: keep what matters beside them, or above them on a phone
      s.aside += ((tale ? 0.9 : 0) - s.aside) * Math.min(1, dt * 3 + (calm ? 1 : 0));
      look.shift = wide ? { x: -0.2 * s.aside, y: 0 } : { x: 0, y: 0.36 * s.aside };
      const box = pip.current?.getBoundingClientRect(), page = c.getBoundingClientRect();
      w.draw(dt, look, { peat, pose, up, calm, faint: up, marks: tale ? tale.marks : view !== "eye" && view !== "home", fire: 1, pip: box && box.width > 0 ? { x: box.left - page.left, y: box.top - page.top, w: box.width, h: box.height } : null });

      // a number above every home with an arrow toward the smoke, and the size of the search area beside it
      const pin = (el: HTMLElement | null | undefined, on: boolean, p: THREE.Vector3, more = "translate(-50%, -100%)") => { if (!el) return; const q = w.onScreen(p), read = tale && wide && q && q.x < width * 0.5 && q.y > tall * 0.18, seen = on && q && !read && q.x > -30 && q.x < width + 30 && q.y > tall * (watching ? 0.08 : 0.12) && q.y < tall; el.style.visibility = seen ? "visible" : "hidden"; el.classList.toggle("edge", !!q && (q.x < 96 || q.x > width - 96)); if (q) el.style.transform = `translate(${THREE.MathUtils.clamp(q.x, 26, width - 26)}px, ${q.y}px) ${more}`; };
      const show = tale ? tale.chips : view !== "eye" && view !== "home", settled = age > 5 || calm;
      w.homes.forEach((h, i) => pin(chips.current?.children[i] as HTMLElement | undefined, show && settled, new THREE.Vector3(h.x, 13, -h.y)));
      pin(area.current, (tale ? tale.area : view !== "eye" && view !== "home") && settled, w.area, "translate(-50%, 26px)");
      if (tag.current) { const q = w.onScreen(at.clone().setY(at.y + 2)), half = tag.current.offsetWidth / 2 + 8, seen = watching && up && view !== "eye" && q; tag.current.style.opacity = seen ? "1" : "0"; if (q) tag.current.style.transform = `translate(${THREE.MathUtils.clamp(q.x, half, width - half)}px, ${Math.max(60, q.y)}px) translate(-50%, -100%)`; }
    };
    const fit = new ResizeObserver(() => world?.resize()); fit.observe(c);
    (async () => {
      try {
        const w = await World.open(c, await loadSite(place), playOf(place), quality, (d) => !gone && setDone(d));
        if (gone) return w.close();
        w.onSlow = () => { if (quality > 0) { try { sessionStorage.setItem("halo-look", String(quality - 1)); } catch { /* private window */ } setQuality(quality - 1); } };
        world = w; setDone(1); frame = requestAnimationFrame(draw);
      } catch (e) { console.error(e); if (!gone) { props.onFlat(); setBroken(true); } }
    })();
    return () => { gone = true; cancelAnimationFrame(frame); fit.disconnect(); hand.dispose(); world?.close(); };
  }, [props.place, quality]);
  return <><canvas key={`${props.place}-${quality}`} ref={canvas} aria-hidden="true" />{done < 1 && <div className="building" role="status"><i style={{ width: `${Math.round(done * 100)}%` }} /><span>Building the place from its map</span></div>}</>;
}
