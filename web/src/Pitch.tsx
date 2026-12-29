import { useState } from "react";
import type React from "react";
import { LANDS, PLACES, type Mapped } from "./places";

/** Below the story: what the AI may decide, how close it gets, how it is built, what it never does. Every number is from the README. */

/** The drawings are illustrations and say so in the footer. A small copy goes to phones. */
function Art({ name, alt, sizes }: { name: string; alt: string; sizes: string }) {
  return <img src={`/art/${name}.webp`} srcSet={`/art/${name}-900.webp 900w, /art/${name}.webp 1536w`} sizes={sizes} alt={alt} loading="lazy" width="1536" height="1024" />;
}

/** Most people have never seen peat burn, and everything else on this page follows from it. */
export function Under() {
  return (
    <section className="under">
      <div className="intro">
        <h2>In peat, the ground itself is on fire</h2>
        <p>Peat is soil made of old roots and wood. Once it has dried out it burns slowly from the inside, and all that people see is a little smoke.</p>
      </div>
      <figure>
        <Art name="peat" sizes="(max-width: 1320px) 100vw, 1240px" alt="A cut through the ground: a house and trees on top, a thick dark layer of peat with a glowing seam deep inside it, wet peat below, and clay at the bottom." />
        <ul>
          <li><b>Thin smoke</b> is the only sign, and it does not always rise right above the fire.</li>
          <li><b>Dry peat</b> is full of roots and buried wood.</li>
          <li><b>The fire</b> creeps sideways without a flame.</li>
          <li><b>Wet peat</b> does not burn.</li>
        </ul>
      </figure>
    </section>
  );
}

export function Hearing() {
  return (
    <section className="hearing">
      <div className="beside">
        <div className="intro">
          <h2>The AI writes down what people say. Geometry finds the fire.</h2>
          <p>Nobody on the phone speaks in commands. This is what happens to one ordinary answer before it may become a line on the map.</p>
        </div>
        <Art name="call" sizes="(max-width: 860px) 100vw, 700px" alt="A woman stands at the window of her wooden house with a phone at her ear and looks at a thin column of smoke far across the fields." />
      </div>
      <ol className="record">
        <li>
          <h3>A resident answers</h3>
          <blockquote>&ldquo;Hold on&hellip; oh yes, it&rsquo;s <mark>all grey</mark> <mark>behind that old tree</mark>, <mark>quite far off</mark>.&rdquo;</blockquote>
        </li>
        <li>
          <h3>The model fills in a form</h3>
          <dl><div><dt>Smoke</dt><dd>yes</dd><dd className="from">all grey</dd></div><div><dt>Direction</dt><dd>the old tree</dd><dd className="from">behind that old tree</dd></div><div><dt>Close to the house</dt><dd>no</dd><dd className="from">quite far off</dd></div></dl>
          <p>It picks from fixed choices and cannot write a sentence of its own. In our test it understood 38 of 40 typed sentences completely, in English and Indonesian, with a median of 1.3 seconds on four processor cores.</p>
        </li>
        <li>
          <h3>Code checks every fact</h3>
          <p>A fact counts only if its words were really said. Small models like to add things: &ldquo;in thirty minutes&rdquo; was one that nobody had said, and it is thrown out here.</p>
        </li>
        <li>
          <h3>The person confirms</h3>
          <blockquote>&ldquo;You see smoke toward the old tree, not close to your house, is that right?&rdquo; <strong>&ldquo;Yes.&rdquo;</strong></blockquote>
          <p>Only now does the line go on the map. The place is then plain geometry: the same answers always give the same spot.</p>
        </li>
      </ol>
    </section>
  );
}

/** python -m bridge.benchmark: 200 simulated fires per place. Homes, median distance (m), search area (ha), fire inside it (%). */
const BENCH: Record<Mapped, { all: number; rows: [number, number, number, number][] }> = {
  kalampangan: { all: 69.1, rows: [[2, 118, 19.6, 90], [4, 72, 7.0, 90], [6, 57, 3.7, 90], [9, 43, 2.1, 88]] },
  jambangan: { all: 53.7, rows: [[2, 119, 20.1, 85], [4, 76, 7.7, 88], [6, 62, 4.1, 88], [9, 47, 2.4, 89]] },
};
const GROUND: Record<Mapped, { x0: number; y0: number; size: number }> = { jambangan: { x0: -775.2, y0: -506.2, size: 1600 }, kalampangan: { x0: -981.8, y0: -693.8, size: 1800 } };

export function Close({ place }: { place: Mapped }) {
  const [on, setOn] = useState(3), { all, rows } = BENCH[place], g = GROUND[place], land = LANDS[place], M = land.scale / 100;
  const fx = land.fire[0] * M, fy = land.fire[1] * M, half = 500, radius = (ha: number) => Math.sqrt((ha * 10000) / Math.PI), [homes, meters, area, inside] = rows[on];
  return (
    <section className="close">
      <svg viewBox={`${fx - half} ${-fy - half} ${half * 2} ${half * 2}`} role="img" aria-label={`To scale: with ${homes} homes the search area is ${area} hectares, out of ${all} hectares at the start.`}>
        <image href={`/sites/${place}/ground.jpg`} x={g.x0} y={-g.y0 - g.size} width={g.size} height={g.size} preserveAspectRatio="none" />
        <rect x={fx - half} y={-fy - half} width={half * 2} height={half * 2} className="dim" />
        <circle cx={fx} cy={-fy} r={radius(all)} className="all" />
        {rows.map(([n, , ha], i) => <circle key={n} cx={fx} cy={-fy} r={radius(ha)} className={i === on ? "ring on" : "ring"} onClick={() => setOn(i)}><title>{n} homes: {ha} hectares</title></circle>)}
        <circle cx={fx} cy={-fy} r="9" className="fire" />
        <text x={fx} y={-fy - radius(all) + 34} textAnchor="middle">Before the first call: {all} ha</text>
        <text x={fx} y={-fy + radius(area) + 34} textAnchor="middle" className="now">{homes} homes: {area} ha</text>
        <g className="ruler" transform={`translate(${fx - half + 36} ${-fy + half - 36})`}><path d="M0-12V0H200V-12" /><text x="100" y="-14" textAnchor="middle">200 m</text></g>
      </svg>
      <div className="intro">
        <h2>With nine homes, the estimate is about {rows[3][1]} meters off</h2>
        <p>We lit 200 simulated fires in the real fields around {PLACES[place].village}. Every witness points the right way, but 15 degrees off on average. Pick a row to see its search area.</p>
        <table>
          <thead><tr><th>Homes that see smoke</th><th>Median distance to the fire</th><th>Area to search</th><th>Fire inside it</th></tr></thead>
          <tbody>{rows.map(([n, m, ha, p], i) => <tr key={n} aria-selected={i === on} onClick={() => setOn(i)}><td><button aria-pressed={i === on} aria-label={`Show ${n} homes on the map`}>{n}</button></td><td>{m} m</td><td>{ha.toFixed(1)} ha</td><td>{p}%</td></tr>)}</tbody>
        </table>
        <p className="honest">The map is drawn to scale, with the simulated fire as the orange dot. How well real people point at smoke on the phone has not been measured yet: a drill with a real village comes next.</p>
        <span className="sr" aria-live="polite">{homes} homes: {meters} meters, {area} hectares, {inside} percent.</span>
      </div>
    </section>
  );
}

const LANES = [["Phones", "any kind"], ["Twilio", "Voice, ConversationRelay"], ["Halo server", "one machine in the village"], ["Fire post", "dashboard and drone"]];
/** One alarm, message by message: from lane, to lane, who or what, and the words if it is said out loud. */
const TURNS: [number, number, string, string?][] = [
  [3, 3, "A heat sensor in the field reports over LoRa"],
  [3, 1, "Halo asks a resident", "Can you see smoke from your home?"],
  [1, 2, "The answer, out loud"],
  [2, 3, "The answer, as text"],
  [3, 3, "Qwen3.5 0.8B fills in the form, code checks it"],
  [3, 1, "Halo asks back", "Smoke to the south, not close to your house, is that right?"],
  [1, 3, "The resident", "Yes."],
  [3, 4, "The line goes on the map"],
  [3, 1, "Halo asks the nearest volunteer", "Can you come?"],
  [1, 3, "The crew leader calls in", "Where is the fire?"],
];

export function Built() {
  return (
    <section className="built">
      <div className="intro">
        <h2>What happens on the line</h2>
        <p>Halo was built for the Twilio Voice AI Hackathon, track 1. Every conversation with Halo, in and out, runs over ConversationRelay, so people can interrupt, hesitate or use the keys. The language model is open and runs on the village&rsquo;s own server, so there is no AI key and no bill per question.</p>
      </div>
      <div className="sequence">
        <div className="lanes" aria-hidden="true">{LANES.map(([name, what]) => <p key={name}><strong>{name}</strong><span>{what}</span></p>)}</div>
        <ol>{TURNS.map(([from, to, what, words]) => {
          const span = Math.abs(to - from), left = Math.min(from, to) - 0.5;
          return (
            <li key={what} className={`${from === to ? "self" : to > from ? "right" : "left"}${words || span === 1 && from === 1 ? " voice" : ""}`} style={{ "--at": from === to ? from - 1 : left, "--span": span || 1 } as React.CSSProperties}>
              <span className="sr">{LANES[from - 1][0]}{from !== to && ` to ${LANES[to - 1][0]}`}: </span>
              <p>{what}{words && <q>{words}</q>}</p>
            </li>
          );
        })}</ol>
      </div>
    </section>
  );
}

const NEVER = [
  ["Send anyone to look", "People die when they walk onto burning peat. Halo asks what you can see from where you are, and tells whoever is close to the fire to leave."],
  ["Leave a trapped person with a machine", "Whoever says that they cannot get out is connected to the crew leader on the same call. No AI model decides that."],
  ["Take silence for \u201cno fire\u201d", "Whoever does not answer is called again, and \u201cno smoke\u201d needs two answers."],
  ["Pretend to be certain", "The place is always called an estimate. One line alone is only a direction, and Halo says so."],
  ["End an alarm by itself", "Only the crew leader can do that, with a second yes. Neither the AI nor a quiet phone line can."],
];
export function Rules() {
  return (
    <section className="rules">
      <div className="ground">
        <Art name="ground" sizes="100vw" alt="Smoke seeps out of cracks in dark, dry ground. A footpath ends just before it." />
        <div className="intro"><h2>What Halo will not do</h2><p>Burning peat can look like ground one can walk on. That is why some things are not left to an AI.</p></div>
      </div>
      <dl>{NEVER.map(([what, why]) => <div key={what}><dt>{what}</dt><dd>{why}</dd></div>)}</dl>
    </section>
  );
}

/** The two other screens, as they really look. */
export function Doors() {
  return (
    <section className="doors">
      <a href="/admin/">
        <img src="/shots/dashboard.jpg" alt="The dashboard: a satellite map with the lines of nine homes, the search area, and the list of calls." loading="lazy" width="1440" height="900" />
        <p><strong>The dashboard at the fire post</strong> The duty officer sees who reported smoke, where to search and who is coming. It plays a practice alarm by itself, and with an account you practise with your own village.</p>
      </a>
      <a href="/control/">
        <img src="/shots/kalampangan-drone.jpg" alt="The simulated drone flies over the field toward the smoke." loading="lazy" width="980" height="836" />
        <p><strong>The drone</strong> Fly the simulated one with a keyboard or by touch, or watch a real pilot with a code.</p>
      </a>
    </section>
  );
}

export function Foot() {
  return (
    <footer className="foot">
      <p>Halo does not replace the fire service, satellites or patrols, and it never says that the ground is safe. Nobody has used it at a real fire yet.</p>
      <p>Map data &copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap contributors</a> and Overture Maps. Contains Copernicus Sentinel data 2026. Places you pick yourself: OpenFreeMap &copy; OpenMapTiles, and <a href="https://cloudless.eox.at">EOxCloudless</a> 2016 by EOX (CC BY 4.0). Halo is open source under the MIT license. The drawings are illustrations made with an AI image generator.</p>
    </footer>
  );
}
