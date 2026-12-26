import { useEffect, useLayoutEffect, useRef, useState, type FormEvent } from "react";
import type { Drone, Said } from "./live";

/** Things one could say next, chosen by what Halo has just asked. Nobody should have to guess. */
const REPLIES: [RegExp, string[]][] = [
  [/How many people are with you/, ["three", "four of us"]], [/How many are still inside/, ["one", "two"]], [/alone\?$/, ["no", "yes, they can walk"]],
  [/^Which room|Which room are you/, ["the back bedroom", "upstairs"]], [/Is that right\?/, ["yes", "no"]],
  [/Is everyone in your home out|Press one if|everyone is out, two/, ["yes, everybody is out", "my mother is still upstairs", "I can't get out"]],
  [/berapa orang bersama/, ["tiga", "empat"]], [/Berapa orang yang masih/, ["satu", "dua"]], [/keluar sendiri\?$/, ["tidak", "bisa"]],
  [/lantai mana|ruangan mana/, ["kamar belakang", "lantai atas"]], [/Betul\?$/, ["ya", "tidak"]],
  [/Apa semua orang|Tekan satu kalau/, ["sudah keluar semua", "ibu saya masih di dalam", "saya terjebak"]],
];
const ASK = {
  en: ["who is still inside?", "next", "house nine is clear", "check the alley ahead, two meters"],
  id: ["siapa yang masih di dalam?", "berikutnya", "rumah sembilan sudah keluar", "cek gang di depan, dua meter"],
};

type Props = { drone: Drone; said: Said[]; onSay: (text: string) => void; onKey: (digit: string) => void };

/** The call without a phone: tap an answer or type one. */
export function Desk({ drone, said, onSay, onKey }: Props) {
  const [text, setText] = useState(""), [lang, setLang] = useState<"en" | "id">("en"), [aloud, setAloud] = useState(true);
  const canSpeak = "speechSynthesis" in window, spoken = useRef(0), box = useRef<HTMLDivElement>(null);
  const last = said.findLast((s) => s.who === "halo");
  const replies = REPLIES.find(([question]) => question.test(last?.text ?? ""))?.[1] ?? (drone.role === "firefighter" ? ASK[lang] : []);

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
