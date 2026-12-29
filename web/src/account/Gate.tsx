import { useEffect, useRef, useState, type FormEvent } from "react";
import { Text } from "./Fields";
import { home, send, useMe, why } from "./session";

const MAIL = /^[^@\s,;<>"]+@[^@\s,;<>"]+\.[^@\s,;<>".]{2,}$/;

/** Sign up and log in: the same page with a different picture, so that nobody gets lost between the two. */
export function Gate({ fresh }: { fresh: boolean }) {
  const me = useMe(), form = useRef<HTMLFormElement>(null);
  const [name, setName] = useState(""), [email, setEmail] = useState(""), [password, setPassword] = useState("");
  const [wrong, setWrong] = useState(""), [busy, setBusy] = useState(false);
  useEffect(() => { if (me) location.replace(home(me)); }, [me]);
  useEffect(() => { if (wrong) form.current?.querySelector<HTMLInputElement>("[aria-invalid=true]")?.focus(); }, [wrong]);
  const change = (set: (v: string) => void) => (v: string) => { set(v); setWrong(""); };

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (busy) return;
    const first = fresh && !name.trim() ? "name" : !MAIL.test(email.trim()) ? "email" : password.length < (fresh ? 8 : 1) ? (fresh ? "short" : "empty") : "";
    setWrong(first);
    if (first) return;
    setBusy(true);
    setWrong(await send(fresh ? "signup" : "login", fresh ? { name, email, password } : { email, password }));
    setBusy(false);
  };
  const about = (...words: string[]) => (words.includes(wrong) ? why(wrong) : undefined);
  const general = wrong && !["name", "email", "password", "short", "taken", "empty"].includes(wrong) ? why(wrong) : "";

  return (
    <div className="gate">
      <header className="top">
        <a className="brand" href="/" aria-label="Halo, how it works"><img src="/icon.svg" alt="" width="32" height="32" /><span>Halo</span></a>
        <p className="end">{fresh ? <><span>Already have an account?</span><a className="plain" href="/login/">Log in</a></> : <><span>New to Halo?</span><a className="plain" href="/signup/">Sign up</a></>}</p>
      </header>
      <figure>
        <img src={fresh ? "/art/crew.webp" : "/shots/kalampangan-hero.jpg"} alt="" className={fresh ? "crew" : ""} />
        <figcaption>{fresh ? "Illustration: volunteers get ready at the fire post while one of them is still on the phone." : "A simulated alarm in Kalampangan, Central Kalimantan, on a field drawn from real maps."}</figcaption>
      </figure>
      <main>
        <h1>{fresh ? "Practise with your own village" : "Log in to your village"}</h1>
        {fresh && <p>Make an account, put your homes and volunteers on the map, and run a practice alarm with them.</p>}
        <form ref={form} onSubmit={submit} noValidate>
          {fresh && <Text label="Your name" value={name} onText={change(setName)} autoComplete="name" maxLength={60} autoFocus error={about("name")} />}
          <Text label="Email" type="email" value={email} onText={change(setEmail)} autoComplete={fresh ? "email" : "username"} inputMode="email" maxLength={254} autoFocus={!fresh} error={wrong === "taken" ? <>{why("taken")} <a href="/login/">Log in instead</a></> : about("email")} />
          <Text label="Password" type="password" value={password} onText={change(setPassword)} autoComplete={fresh ? "new-password" : "current-password"} maxLength={200} hint={fresh ? "At least 8 characters" : undefined} error={wrong === "empty" ? "Please type your password." : about("password", "short")} />
          <p className="problem" role="alert">{general}</p>
          <button className="go" disabled={busy}>{busy ? (fresh ? "Making your account\u2026" : "Logging in\u2026") : fresh ? "Create account" : "Log in"}</button>
        </form>
        {fresh
          ? <p className="fine">Your account and your village stay on this server. Halo sends no emails, and you can delete everything at any time.</p>
          : <details><summary>Forgot your password?</summary><p>Halo sends no emails, so it cannot send you a link. Whoever runs this server can give you a new password.</p></details>}
        <p className="aside">Only looking around? The <a href="/#demo">live demo</a> and the <a href="/admin/">practice dashboard</a> are open to everybody.</p>
      </main>
    </div>
  );
}
