import { useEffect, useRef, useState, type FormEvent, type ReactNode } from "react";
import { type PlaceId, PLACES } from "./places";
import { Story } from "./story";

const STEPS = ["Start", "Sign", "Calls", "Lines", "Crew", "Drone", "Try it"];

type Props = { place: PlaceId; story: Story; actions: ReactNode; roles: ReactNode };

/** The front page: one alarm in five steps. The page scrolls, and the place behind it plays along. */
export function Landing({ place, story, actions, roles }: Props) {
  const here = PLACES[place], [wide, small] = Story.shrinks(place);
  const box = useRef<HTMLElement>(null), [at, setAt] = useState(0);
  useEffect(() => {
    const el = box.current!;
    const read = () => { story.scroll = el.scrollTop / Math.max(1, el.clientHeight); setAt(Math.round(story.scroll)); };
    read();
    el.addEventListener("scroll", read, { passive: true });
    window.addEventListener("resize", read);
    return () => { el.removeEventListener("scroll", read); window.removeEventListener("resize", read); };
  }, [story]);
  const go = (i: number) => box.current?.children[i]?.scrollIntoView({ behavior: window.matchMedia("(prefers-reduced-motion: reduce)").matches ? "auto" : "smooth" });
  return (
    <>
      <main ref={box} className="story" tabIndex={-1}>
        <section className="title">
          <h2>Where is<br />the <em>fire?</em></h2>
          <p>Every phone call draws a line.<br />Where the lines cross, there is the fire.</p>
          {actions}
          <button className="next" onClick={() => go(1)}>See one alarm in five steps</button>
          <p className="where">This is {here.region}, built from open maps and a satellite picture. The people and the fire are made up. Map &copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap contributors</a>, Overture Maps. Contains Copernicus Sentinel data 2026.</p>
        </section>
        <section>
          <h3>The ground reports heat</h3>
          <p>{here.why}</p>
        </section>
        <section>
          <h3>Halo phones the homes around it</h3>
          <p>&ldquo;Can you see smoke from your home?&rdquo; People answer in their own words. An open AI model on the village&rsquo;s own server picks out what they saw.</p>
        </section>
        <section>
          <h3>Every answer draws a line</h3>
          <p>&ldquo;{place === "jambangan" ? "Behind the railway." : "Toward the canal."}&rdquo; &ldquo;In the south.&rdquo; Where the lines cross, it burns. In this alarm the search shrinks from {Math.round(wide)} hectares to {Math.max(1, Math.round(small))}.</p>
        </section>
        <section>
          <h3>The crew is already coming</h3>
          <p>Halo calls the volunteers, the nearest first, until there are enough hands and a pump. Nobody else is woken up.</p>
        </section>
        <section>
          <h3>A drone goes first</h3>
          <p>It looks over the last meters, and everyone with the code can watch its camera, however far away. Nobody has to step on burning ground to find out.</p>
        </section>
        <section className="try-it">
          <h3>Now you</h3>
          {roles}
        </section>
      </main>
      <nav className="steps" aria-label="The five steps">
        {STEPS.map((name, i) => <button key={name} aria-current={at === i ? "step" : undefined} onClick={() => go(i)}><span>{name}</span></button>)}
      </nav>
    </>
  );
}

/** Whoever is on the phone already watches their own village with the code they heard. */
export function CodeForm({ busy, onCode }: { busy: boolean; onCode: (code: string) => void }) {
  const [code, setCode] = useState("");
  const send = (e: FormEvent) => { e.preventDefault(); if (code.length === 4) onCode(code); };
  return (
    <form className="code" onSubmit={send}>
      <label htmlFor="code">On the phone already? Type your view code</label>
      <div>
        <input id="code" value={code} onChange={(e) => setCode(e.target.value.replace(/\D/g, "").slice(0, 4))} inputMode="numeric" autoComplete="off" placeholder="0000" />
        <button className="plain" disabled={code.length !== 4 || busy}>{busy ? "Looking\u2026" : "Watch my call"}</button>
      </div>
    </form>
  );
}
