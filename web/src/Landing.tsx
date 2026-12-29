import { useEffect, useRef, useState, useSyncExternalStore } from "react";
import { Phone } from "lucide-react";
import type { Peat } from "./live";
import { Built, Close, Doors, Foot, Hearing, Rules, Under } from "./Pitch";
import { FindButton, PlacePicker } from "./PlacePicker";
import { mapped, PLACES, usePlace } from "./places";
import { CHAPTERS, Story } from "./story";

const STEPS = ["Heat in the field", "Homes are called", "Lines cross", "Crew sets off", "Drone looks ahead"];
const calm = () => window.matchMedia("(prefers-reduced-motion: reduce)").matches;

/** The front page: what Halo is in one screen, one alarm in five steps over the real field, and then the evidence. */
export function Landing({ story, calls, onCover, onChapter }: { story: Story; calls: boolean; onCover: (covered: boolean) => void; onChapter: (chapter: number) => void }) {
  const id = mapped(usePlace()), place = PLACES[id], [wide, narrow] = Story.shrinks(id);
  const box = useRef<HTMLDivElement>(null), [at, setAt] = useState(0);
  useEffect(() => {
    let covered = false, chapter = -1;
    const read = () => {
      const el = box.current; if (!el) return;
      const page = el.getBoundingClientRect(), one = (el.firstElementChild as HTMLElement).offsetHeight;
      story.scroll = Math.max(0, -page.top / one);
      const now = Math.min(CHAPTERS - 1, Math.round(story.scroll)), over = page.bottom < 40;
      if (now !== chapter) { chapter = now; setAt(now); onChapter(now); }
      if (over !== covered) { covered = over; onCover(over); }
    };
    read();
    window.addEventListener("scroll", read, { passive: true }); window.addEventListener("resize", read);
    return () => { window.removeEventListener("scroll", read); window.removeEventListener("resize", read); onCover(false); };
  }, [story, onCover, onChapter]);
  const go = (chapter: number) => box.current?.children[chapter]?.scrollIntoView({ behavior: calm() ? "auto" : "smooth" });

  return (
    <main className="landing">
      <div className="tale" ref={box}>
        <section className="hero">
          <div className="words">
            <h1>Halo phones the village to find the fire.</h1>
            <p>Peat fires smoulder where satellites struggle to see them, but the people next door can see the smoke. Halo&rsquo;s voice agent calls them, asks which way it is, and marks the spot where their answers cross.</p>
            <div className="act"><a className="go" href="#demo"><Phone /> Take the call</a><button className="plain" onClick={() => go(1)}>See how it works</button></div>
            <small>{calls ? <>A two-minute demo, in this page or on <a href="#demo">your own phone</a>. No sign-in, and the fire is only simulated.</> : "A two-minute demo in this page. No phone, no sign-in, and nobody real is called."}</small>
          </div>
        </section>

        <section>
          <div className="words">
            <h2>{place.sign}</h2>
            <p>{place.why}</p>
            <p>Researchers mapped <a href="https://mediaindonesia.com/humaniora/968581/karhutla-2026-meluas-hingga-369-juta-hektare-tata-kelola-hutan-dan-gambut-perlu-dibenahi">3.69 million burnt hectares</a> in Indonesia between July and October 2026. Halo starts with a heat sensor in the field, or with one worried neighbour who calls.</p>
          </div>
        </section>

        <section>
          <div className="words">
            <h2>Halo calls the homes around the field</h2>
            <p>&ldquo;Can you see smoke from your home?&rdquo; People answer in their own words, in Indonesian or English, on the phone they already have. There is no app to install.</p>
            <Answers story={story} />
          </div>
        </section>

        <section>
          <div className="words">
            <h2>Every answer draws a line</h2>
            <p>&ldquo;{place.quote}&rdquo; &ldquo;In the south.&rdquo; Each direction becomes a line on the map. Where the lines cross, there is the fire.</p>
            <Shrink story={story} wide={wide} narrow={narrow} />
          </div>
        </section>

        <section>
          <div className="words">
            <h2>The volunteers are already on the way</h2>
            <p>As soon as one person sees smoke, Halo calls the nearest volunteers, until four people and a pump are coming. Nobody else is woken up.</p>
            <Crew story={story} />
          </div>
        </section>

        <section>
          <div className="words">
            <h2>A drone looks before anyone steps in</h2>
            <p>The crew leader calls the same number and says &ldquo;go forward two meters and look&rdquo;. A small drone checks the last stretch, so that nobody has to walk onto burning ground to find out.</p>
          </div>
        </section>

        <section>
          <div className="words">
            <h2>Now take the call yourself</h2>
            <p>You live in house 4 in {place.village}, and your phone is ringing. First you answer as a neighbour, then you switch sides and lead the crew.</p>
            <div className="act"><a className="go" href="#demo"><Phone /> Take the call</a><FindButton>Take it where I live</FindButton></div>
            <small>The same alarm works anywhere on the map. The duty officer sees it on the <a href="/admin/">dashboard</a>.</small>
          </div>
        </section>

        <div className="steps">
          <nav aria-label="One alarm in five steps">
            {STEPS.map((name, i) => <button key={name} aria-current={at === i + 1 ? "step" : undefined} className={at > i + 1 ? "past" : ""} onClick={() => go(i + 1)}><b>{i + 1}</b><span>{name}</span></button>)}
          </nav>
          <p>{place.region}. The land is real, the people and the fire are simulated. <PlacePicker film /></p>
        </div>
      </div>

      <div className="facts">
        <Under />
        <Hearing />
        <Close place={id} />
        <Built />
        <Rules />
        <Doors />
        <Foot />
      </div>
    </main>
  );
}

const useFilm = (story: Story): Peat => useSyncExternalStore(story.subscribe, story.read);

function Answers({ story }: { story: Story }) {
  const { homes } = useFilm(story), heard = homes.filter((h) => ["sees", "smells", "clear"].includes(h.status)).length, ringing = homes.filter((h) => h.status === "calling").length;
  return (
    <div className="readout">
      <ul className="dots" aria-hidden="true">{homes.map((h) => <li key={h.n} className={h.status}>{h.n}</li>)}</ul>
      <p><b>{heard}</b> of {homes.length} homes have answered{ringing > 0 && `, ${ringing} ringing`}</p>
    </div>
  );
}

function Shrink({ story, wide, narrow }: { story: Story; wide: number; narrow: number }) {
  const { fix, homes } = useFilm(story), lines = homes.filter((h) => h.status === "sees" && h.toward !== null).length;
  return (
    <div className="readout">
      <p className="big"><b>{(fix.sure ? fix.hectares : wide).toFixed(1)}</b> hectares left to search</p>
      <div className="bar" aria-hidden="true"><i style={{ width: `${Math.max(1.5, (Math.min(wide, fix.sure ? fix.hectares : wide) / wide) * 100)}%` }} /></div>
      <p>{lines} {lines === 1 ? "line" : "lines"} so far. This alarm goes from {wide.toFixed(0)} hectares down to {narrow.toFixed(1)}.</p>
    </div>
  );
}

function Crew({ story }: { story: Story }) {
  const { crew, needed } = useFilm(story), coming = crew.filter((c) => c.status === "coming");
  return (
    <div className="readout">
      <p><b>{coming.length}</b> of {needed} needed are on the way</p>
      <ul className="riders">{coming.map((c) => <li key={c.name}>{c.name}<span>{c.minutes === 0 ? "at the post" : `${c.minutes} min`}</span>{c.pump && <em>brings the pump</em>}</li>)}</ul>
    </div>
  );
}
