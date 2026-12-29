import { useEffect, useState, type FormEvent } from "react";
import { TopBar } from "../Nav";
import { about, useLand } from "../places";
import { Text } from "./Fields";
import { send, useMe, why } from "./session";

export function Settings() {
  const me = useMe();
  useEffect(() => { if (me === null) location.replace("/login/"); }, [me]);
  useLand(me?.village?.land ?? "kalampangan"); // for its name
  if (!me) return null;
  const v = me.village;
  return (
    <>
      <TopBar />
      <main className="sheet">
        <h1>Your account</h1>
        <dl>
          <div><dt>Name</dt><dd>{me.name}</dd></div>
          <div><dt>Email</dt><dd>{me.email}</dd></div>
          <div><dt>Village</dt><dd>{v ? `${v.name}, ${v.homes.length} homes and ${v.crew.length} ${v.crew.length === 1 ? "volunteer" : "volunteers"} in ${about(v.land).village}` : "Not set up yet"}</dd><a href="/setup/">{v ? "Edit" : "Set up"}</a></div>
        </dl>
        <Change />
        <Leave />
      </main>
    </>
  );
}

function Change() {
  const [old, setOld] = useState(""), [fresh, setFresh] = useState(""), [state, setState] = useState("");
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (fresh.length < 8) return setState("short");
    setState("busy");
    const word = await send("password", { old, new: fresh });
    if (!word) { setOld(""); setFresh(""); }
    setState(word || "done");
  };
  const type = (set: (v: string) => void) => (v: string) => { set(v); setState(""); };
  return (
    <section>
      <h2>Change your password</h2>
      <form onSubmit={submit} noValidate>
        <Text label="Password now" type="password" autoComplete="current-password" value={old} onText={type(setOld)} error={state === "wrong" ? "That is not your password." : undefined} />
        <Text label="New password" type="password" autoComplete="new-password" value={fresh} onText={type(setFresh)} hint="At least 8 characters. Every other device is logged out." error={state === "password" || state === "short" ? why(state) : undefined} />
        <p className={state === "done" ? "done" : "problem"} role="status">{state === "done" ? "Your password is changed." : ["", "busy", "wrong", "password", "short"].includes(state) ? "" : why(state)}</p>
        <button className="plain" disabled={!old || !fresh || state === "busy"}>Change password</button>
      </form>
    </section>
  );
}

function Leave() {
  const [sure, setSure] = useState(false), [password, setPassword] = useState(""), [state, setState] = useState("");
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    setState("busy");
    const word = await send("delete", { password });
    if (word) setState(word); else location.href = "/";
  };
  return (
    <section>
      <h2>Delete your account</h2>
      <p>This removes your name, your email and your village from the server. It cannot be undone.</p>
      {!sure ? <button className="plain" onClick={() => setSure(true)}>Delete account</button> : (
        <form onSubmit={submit} noValidate>
          <Text label="Type your password to delete everything" type="password" autoComplete="current-password" autoFocus value={password} onText={(v) => { setPassword(v); setState(""); }} error={state === "wrong" ? "That is not your password." : state && state !== "busy" ? why(state) : undefined} />
          <div className="row"><button type="button" className="plain" onClick={() => { setSure(false); setPassword(""); setState(""); }}>Keep it</button><button className="land" disabled={!password || state === "busy"}>Delete for good</button></div>
        </form>
      )}
    </section>
  );
}
