import { useEffect, useRef } from "react";
import { ChevronDown } from "lucide-react";
import { send, useMe } from "./session";

/** The right end of the top bar: the way in, or who is in. */
export function Menu() {
  const me = useMe(), box = useRef<HTMLDetailsElement>(null);
  useEffect(() => {
    const shut = (e: Event) => { if (box.current?.open && (e instanceof KeyboardEvent ? e.key === "Escape" : !box.current.contains(e.target as Node))) box.current.open = false; };
    document.addEventListener("pointerdown", shut); document.addEventListener("keydown", shut);
    return () => { document.removeEventListener("pointerdown", shut); document.removeEventListener("keydown", shut); };
  }, []);
  if (me === undefined) return <span className="asking" aria-hidden="true" />;
  if (!me) return <><a className="enter" href="/login/">Log in</a><a className="go" href="/signup/">Sign up</a></>;
  return (
    <details className="me" ref={box}>
      <summary><span>{me.name}</span><ChevronDown aria-hidden="true" /></summary>
      <div>
        <p>{me.email}</p>
        <a href="/setup/">{me.village ? "Edit your village" : "Set up your village"}</a>
        <a href="/account/">Account</a>
        <button onClick={async () => { await send("logout"); location.href = "/"; }}>Log out</button>
      </div>
    </details>
  );
}
