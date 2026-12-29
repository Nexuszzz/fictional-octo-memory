import { useEffect, useRef } from "react";
import type { Peat, Said } from "../live";
import type { Village } from "./desk";
import { Overview } from "./Overview";

type Props = { village: Village; peat: Peat; said: Said[]; site: { alarm: number; wind_from: number }; close: () => void };
const WHO: Record<Said["who"], string> = { caller: "You", halo: "Halo", viewer: "Viewer", understood: "Noted", flown: "Drone" };

/** The same alarm as in the guided demo, seen from the fire post. It follows the current call and opens no second one. */
export default function CallDashboard({ village, peat, said, site, close }: Props) {
  const modal = useRef<HTMLDialogElement>(null);
  useEffect(() => { const el = modal.current!; el.showModal(); return () => el.close(); }, []);
  return (
    <dialog ref={modal} className="ops board" aria-label="Your alarm on the dashboard" onCancel={close}>
      <Overview village={village} peat={peat} sensor={site.alarm} wind={site.wind_from}
        note={<><strong>Your alarm</strong> This is the call you have just made, the way the duty officer sees it at the fire post.</>}
        tools={<button className="go" onClick={close}>Back to the call</button>}
        log={<>
          <div className="pane-head"><h2>Your call</h2></div>
          <div className="entries" tabIndex={0} aria-label="Newest first"><ol>{[...said].reverse().map((s) => <li key={s.id} className={s.who === "caller" ? "sight" : ""}><b>{WHO[s.who]}</b><p>{s.text}</p></li>)}</ol></div>
        </>}
        actions={<><h2>This page also runs by itself</h2><p>The full dashboard plays a practice alarm from the first second. There you can also move the wind, choose the sensor and speak to the crew.</p><a className="plain" href="/admin/">Open the full dashboard</a></>} />
    </dialog>
  );
}
