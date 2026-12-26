import { useEffect, useLayoutEffect, useRef, useState, type FormEvent } from "react";
import type { Drone, Said } from "./live";
import type { PlaceId } from "./places";

/** Things one could say next, chosen by what Halo has just asked. Nobody should have to guess. "@" stands for a way to point at the smoke, which every place has of its own. */
const POINT = {
  jambangan: { en: ["in the south, toward the river", "to the south"], id: ["di selatan, ke arah sungai", "ke selatan"] },
  kalampangan: { en: ["in the south", "to the south"], id: ["di selatan", "ke selatan"] },
};
const REPLIES: [RegExp, string[]][] = [
  [/is that right\?$|if that is right/, ["yes, that's right", "no"]], [/betul\?$|kalau betul/, ["ya, betul", "bukan"]],
  [/see smoke from your home|Press one if you see/, ["yes, @", "well, there is something smoky rising @, quite far from us", "no, but I smell it"]], [/Which way|keys like a compass/, ["@", "@2"]],
  [/close to your house/, ["no", "yes"]], [/smell smoke/, ["yes", "no"]], [/send everyone home/, ["no, keep looking", "yes"]],
  [/melihat asap dari rumah|Tekan satu kalau Anda melihat/, ["ya, @", "itu lho, ada asap mengepul @, agak jauh dari rumah", "tidak, tapi tercium bau"]], [/Ke arah mana|seperti kompas/, ["@", "@2"]],
  [/dekat (?:dengan )?rumah Anda/, ["tidak", "ya"]], [/bau asap/, ["ya", "tidak"]], [/suruh pulang/, ["tidak, cari terus", "ya"]],
];
const ASK = {
  en: ["where is the fire?", "who is coming?", "go forward two meters and look", "tell the crew to bring masks"],
  id: ["di mana apinya?", "siapa yang datang?", "maju dua meter lalu lihat", "bilang ke regu, bawa masker"],
};

type Props = { place: PlaceId; drone: Drone; said: Said[]; onSay: (text: string) => void; onKey: (digit: string) => void };

/** The call without a phone: tap an answer or type one. */
export function Desk({ place, drone, said, onSay, onKey }: Props) {
  const [text, setText] = useState(""), [lang, setLang] = useState<"en" | "id">("en"), [aloud, setAloud] = useState(true);
  const canSpeak = "speechSynthesis" in window, spoken = useRef(0), box = useRef<HTMLDivElement>(null);
  const last = said.findLast((s) => s.who === "halo");
  const found = REPLIES.find(([question]) => question.test(last?.text ?? ""))?.[1] ?? (drone.role === "leader" ? ASK[lang] : []), way = POINT[place][/rumah|arah|kompas/.test(last?.text ?? "") ? "id" : "en"];
  const replies = found.map((t) => t.replace("@2", way[1]).replace("@", way[0]));

  // The answers can wrap onto a second row. The subtitles stand on top of them, so the question is never covered.
  useLayoutEffect(() => {
    const desk = box.current, app = desk?.parentElement;
    if (!desk || !app) return;
    const watch = new ResizeObserver(() => app.style.setProperty("--desk", `${desk.offsetHeight}px`));
    watch.observe(desk);
    return () => watch.disconnect();
  }, []);

  // Halo's voice, from the browser. Sentences that arrive together are read one after the other.
  useEffect(() => {
    if (!canSpeak) return;
    const fresh = said.filter((s) => s.who === "halo" && s.id > spoken.current);
    if (!fresh.length) return;
    if (said.some((s) => s.who === "caller" && s.id > spoken.current)) speechSynthesis.cancel();
    spoken.current = fresh[fresh.length - 1].id;
    if (aloud) for (const s of fresh) {
      const u = new SpeechSynthesisUtterance(s.text);
      u.lang = lang === "id" || s.text.startsWith("Baik, Bahasa Indonesia") ? "id-ID" : "en-US";
      u.rate = 1.08;
      speechSynthesis.speak(u);
    }
  }, [said, aloud, lang, canSpeak]);
  useEffect(() => () => { if (canSpeak) speechSynthesis.cancel(); }, [canSpeak]);

  const send = (e: FormEvent) => { e.preventDefault(); if (text.trim()) { onSay(text.trim()); setText(""); } };
  return (
    <div ref={box} className="desk">
      {replies.length > 0 && <div className="try">{replies.map((t) => <button key={t} onClick={() => onSay(t)}>{t}</button>)}</div>}
      <form onSubmit={send}>
        <input id="say" value={text} onChange={(e) => setText(e.target.value)} maxLength={200} autoComplete="off" aria-label="What you say on the call" placeholder={lang === "en" ? "Say something" : "Bilang sesuatu"} />
        <button className="go" disabled={!text.trim()}>Say it</button>
        <button type="button" className="side" onClick={() => { setLang(lang === "en" ? "id" : "en"); onKey("8"); }}>{lang === "en" ? "Indonesia" : "English"}</button>
        {canSpeak && <button type="button" className="side" aria-pressed={aloud} onClick={() => { setAloud(!aloud); speechSynthesis.cancel(); }}>{aloud ? "Mute" : "Voice"}</button>}
      </form>
    </div>
  );
}
