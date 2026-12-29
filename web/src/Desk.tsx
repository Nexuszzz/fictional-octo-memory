import { useEffect, useRef, useState, type FormEvent } from "react";
import { Languages, Send, Volume2, VolumeX } from "lucide-react";
import type { Said } from "./live";
import { isMapped, landOf, type PlaceId } from "./places";

export type Lang = "en" | "id";

/** Things one could say next, chosen by what Halo has just asked. Nobody should have to guess. "@" stands for a way to point at the smoke, which every place has of its own. */
const POINT = {
  jambangan: { en: ["in the south, toward the river", "to the south"], id: ["di selatan, ke arah sungai", "ke selatan"] },
  kalampangan: { en: ["in the south", "to the south"], id: ["di selatan", "ke selatan"] },
};
const REPLIES: [RegExp, string[]][] = [
  [/is that right\?$|if that is right/, ["yes, that's right", "no"]], [/betul\?$|kalau betul/, ["ya, betul", "bukan"]],
  [/see smoke from your home|Press one if you see/, ["yes, @", "I see smoke @, far from here", "no, but I smell it"]], [/Which way|keys like a compass/, ["@", "@2"]],
  [/close to your house/, ["no", "yes"]], [/smell smoke/, ["yes", "no"]], [/send everyone home/, ["no, keep looking", "yes"]],
  [/melihat asap dari rumah|Tekan satu kalau Anda melihat/, ["ya, @", "ada asap @, agak jauh dari sini", "tidak, tapi tercium bau"]], [/arah mana|seperti kompas/, ["@", "@2"]],
  [/dekat (?:dengan )?rumah Anda/, ["tidak", "ya"]], [/bau asap/, ["ya", "tidak"]], [/suruh pulang/, ["tidak, cari terus", "ya"]],
];
const WAYS = { en: ["north", "north east", "east", "south east", "south", "south west", "west", "north west"], id: ["utara", "timur laut", "timur", "tenggara", "selatan", "barat daya", "barat", "barat laut"] };
/** At a place that was not mapped by hand, the right answer follows from where the house and the fire are. */
export function pointing(place: PlaceId, lang: Lang): string[] {
  if (isMapped(place)) return POINT[place][lang];
  const l = landOf(place), you = l.homes.find((h) => h.n === l.you)!, way = WAYS[lang][(Math.round((Math.atan2(l.fire[0] - you.x, l.fire[1] - you.y) * 4) / Math.PI) + 8) % 8];
  return lang === "id" ? [`di ${way}`, `ke ${way}`] : [`in the ${way}`, `to the ${way}`];
}
export function replies(place: PlaceId, said: Said[]): string[] {
  const last = said.findLast((s) => s.who === "halo" && !/^(Take your time|Silakan, saya tunggu|I'm here|Ya, saya di sini)/.test(s.text))?.text ?? "", way = pointing(place, /rumah|arah|kompas/.test(last) ? "id" : "en");
  return (REPLIES.find(([question]) => question.test(last))?.[1] ?? []).map((t) => t.replace("@2", way[1]).replace("@", way[0]));
}

/** Halo's voice, from the browser. Sentences that arrive together are read one after the other. Returns whether it is speaking. */
export function useVoice(said: Said[], on: boolean, lang: Lang): boolean {
  const spoken = useRef(0), [speaking, setSpeaking] = useState(false), can = "speechSynthesis" in window;
  useEffect(() => {
    if (!can) return;
    const fresh = said.filter((s) => s.who === "halo" && s.id > spoken.current);
    if (!fresh.length) return;
    if (said.some((s) => s.who === "caller" && s.id > spoken.current)) speechSynthesis.cancel();
    spoken.current = fresh[fresh.length - 1].id;
    if (on) for (const s of fresh) {
      const u = new SpeechSynthesisUtterance(s.text);
      u.lang = lang === "id" || s.text.startsWith("Baik, Bahasa Indonesia") ? "id-ID" : "en-US";
      u.rate = 1.08;
      u.onstart = () => setSpeaking(true);
      u.onend = u.onerror = () => setSpeaking(speechSynthesis.speaking && speechSynthesis.pending);
      speechSynthesis.speak(u);
    }
  }, [said, on, lang, can]);
  useEffect(() => { if (can && !on) { speechSynthesis.cancel(); setSpeaking(false); } }, [on, can]);
  useEffect(() => { if (said.length === 0) { spoken.current = 0; if (can) speechSynthesis.cancel(); } }, [said.length, can]);
  useEffect(() => () => { if (can) speechSynthesis.cancel(); }, [can]);
  return speaking;
}

type Props = { options: string[]; lang: Lang; aloud: boolean; onSay: (text: string) => void; onLang: () => void; onAloud: () => void };

/** The call without a phone: tap an answer or type one. */
export function Desk({ options, lang, aloud, onSay, onLang, onAloud }: Props) {
  const [text, setText] = useState("");
  const send = (e: FormEvent) => { e.preventDefault(); if (text.trim()) { onSay(text.trim()); setText(""); } };
  return (
    <div className="desk">
      {options.length > 0 && <div className="try" role="group" aria-label="Suggested answers">{options.map((t) => <button key={t} onClick={() => onSay(t)}>{t}</button>)}</div>}
      <form onSubmit={send}>
        <input id="say" value={text} onChange={(e) => setText(e.target.value)} maxLength={200} autoComplete="off" aria-label="What you say on the call" placeholder={lang === "en" ? "Or say it in your own words" : "Atau pakai kata-kata sendiri"} />
        <button className="go" disabled={!text.trim()} aria-label="Send"><Send /></button>
      </form>
      <div className="tune">
        <button type="button" onClick={onLang}><Languages size={16} /> {lang === "en" ? "Bahasa Indonesia" : "English"}</button>
        {"speechSynthesis" in window && <button type="button" aria-pressed={aloud} onClick={onAloud}>{aloud ? <Volume2 size={16} /> : <VolumeX size={16} />} {aloud ? "Voice on" : "Voice off"}</button>}
      </div>
    </div>
  );
}
