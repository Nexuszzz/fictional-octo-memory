import { useState, type ReactNode } from "react";
import { FindPlace } from "./FindPlace";
import { about, choosePlace, isMapped, mapped, MAPPED, type PlaceId, useLand, usePlace } from "./places";

/** Which place one looks at: one of the two that were mapped by hand, or any other. ``film``: on the front page, whose film only exists for those two. */
export function PlacePicker({ film = false }: { film?: boolean }) {
  const here = usePlace(), [open, setOpen] = useState(false), shown = film ? mapped(here) : here;
  useLand(shown); // for its name
  return (
    <>
      <span className="pick" role="group" aria-label="Place">
        {MAPPED.map((id) => <button key={id} type="button" aria-pressed={shown === id} onClick={() => choosePlace(id)}>{about(id).short}</button>)}
        <button type="button" className="other" aria-pressed={!isMapped(shown)} title={isMapped(shown) ? "Pick any place on the map" : `${about(shown).region}. Click to pick a different place.`} onClick={() => setOpen(true)}>{isMapped(shown) ? "Anywhere\u2026" : about(shown).short}</button>
      </span>
      {open && <Finder film={film} onClose={() => setOpen(false)} />}
    </>
  );
}

/** Straight from the front page to a call at a place of one's own. */
export function FindButton({ children, main = false }: { children: ReactNode; main?: boolean }) {
  const [open, setOpen] = useState(false);
  return <><button type="button" className={main ? "go" : "plain"} onClick={() => setOpen(true)}>{children}</button>{open && <Finder film onClose={() => setOpen(false)} />}</>;
}

function Finder({ film, onClose }: { film: boolean; onClose: () => void }) {
  const pick = (id: PlaceId) => { onClose(); choosePlace(id); if (film) location.hash = "#demo"; };
  return <FindPlace start={usePlace()} use={film ? "Take the call here" : "Use this place"} onPick={pick} onClose={onClose} />;
}
