import { useEffect, useRef } from "react";
import type { Link } from "./link";

type Axis = { x: number; y: number };
const gentle = (v: number) => (Math.abs(v) < 0.08 ? 0 : Math.sign(v) * (0.35 * Math.abs(v) + 0.65 * v * v)); // fine around the middle
const KEYS: Record<string, [0 | 1, "x" | "y", number]> = {
  KeyW: [0, "y", 1], KeyS: [0, "y", -1], KeyA: [0, "x", -1], KeyD: [0, "x", 1], ArrowUp: [1, "y", 1], ArrowDown: [1, "y", -1], ArrowLeft: [1, "x", -1], ArrowRight: [1, "x", 1],
};

/** Two sticks, as on every drone remote: left for height and turning, right for moving. Fingers, keys and gamepads all work.
 * A stick that is held during takeoff counts as soon as the drone is ready. */
export function Sticks({ link, on }: { link: Link; on: boolean }) {
  const pads = [useRef<HTMLDivElement>(null), useRef<HTMLDivElement>(null)], touch = useRef<(Axis | null)[]>([null, null]), keys = useRef(new Set<string>());

  useEffect(() => {
    if (!on) return;
    const down = (e: KeyboardEvent) => { if (KEYS[e.code] && !(e.target instanceof HTMLInputElement)) { keys.current.add(e.code); e.preventDefault(); } };
    const up = (e: KeyboardEvent) => keys.current.delete(e.code), none = () => keys.current.clear();
    window.addEventListener("keydown", down); window.addEventListener("keyup", up); window.addEventListener("blur", none);
    const smooth: Axis[] = [{ x: 0, y: 0 }, { x: 0, y: 0 }];
    let resting = true;
    const timer = setInterval(() => {
      const pad = navigator.getGamepads?.().find((g) => g && g.axes.length >= 4), now = [0, 1].map((i): Axis => {
        const held = touch.current[i];
        if (held) return held;
        const k = { x: 0, y: 0 };
        for (const code of keys.current) { const [stick, axis, value] = KEYS[code]; if (stick === i) k[axis] += value; }
        if (k.x || k.y) return k;
        return pad ? { x: pad.axes[i * 2], y: -pad.axes[i * 2 + 1] } : k;
      });
      now.forEach((a, i) => { // keys are on or off, so ease them in; a finger is already smooth
        const ease = touch.current[i] ? 1 : 0.35;
        smooth[i].x += (a.x - smooth[i].x) * ease; smooth[i].y += (a.y - smooth[i].y) * ease;
        const knob = pads[i].current?.firstElementChild as HTMLElement | null;
        if (knob) knob.style.transform = `translate(${smooth[i].x * 46}px, ${-smooth[i].y * 46}px)`;
      });
      const [l, r] = smooth.map((a) => ({ x: gentle(a.x), y: gentle(a.y) })), still = !l.x && !l.y && !r.x && !r.y;
      if (!still || !resting) link.sticks(r.x, r.y, l.x, l.y);
      resting = still;
    }, 50);
    return () => { clearInterval(timer); link.sticks(0, 0, 0, 0); window.removeEventListener("keydown", down); window.removeEventListener("keyup", up); window.removeEventListener("blur", none); };
  }, [link, on]);

  const move = (i: number) => (e: React.PointerEvent<HTMLDivElement>) => {
    if (e.type === "pointerdown") e.currentTarget.setPointerCapture(e.pointerId);
    else if (!touch.current[i]) return;
    const box = e.currentTarget.getBoundingClientRect(), x = (e.clientX - box.left - box.width / 2) / (box.width * 0.34), y = -(e.clientY - box.top - box.height / 2) / (box.height * 0.34), far = Math.max(1, Math.hypot(x, y));
    touch.current[i] = { x: x / far, y: y / far };
  };
  const drop = (i: number) => () => { touch.current[i] = null; };
  return (
    <>
      {[["Height and turning", ["Up", "Turn right", "Down", "Turn left"], ["W", "D", "S", "A"]], ["Moving", ["Forward", "Right", "Back", "Left"], ["\u2191", "\u2192", "\u2193", "\u2190"]]].map(([name, words, letters], i) => (
        <div key={i} ref={pads[i]} className={`stick s${i} ${on ? "" : "off"}`} role="group" aria-label={`${name as string}. Keys: ${(words as string[]).map((w, k) => `${(letters as string[])[k]} ${w}`).join(", ")}`}
          onPointerDown={move(i)} onPointerMove={move(i)} onPointerUp={drop(i)} onPointerCancel={drop(i)}>
          <b />
          {(letters as string[]).map((l, k) => <kbd key={l} className={`k${k}`} title={(words as string[])[k]}>{l}</kbd>)}
        </div>
      ))}
    </>
  );
}
