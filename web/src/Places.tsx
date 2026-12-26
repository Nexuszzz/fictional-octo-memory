import "./places.css";
import { choosePlace, PLACES, type PlaceId, usePlace } from "./places";

/** Which real place one looks at. */
export function PlacePicker() {
  const here = usePlace();
  return <div className="places" role="group" aria-label="Place">{(Object.keys(PLACES) as PlaceId[]).map((id) => <button key={id} aria-pressed={here === id} onClick={() => choosePlace(id)}>{PLACES[id].short}</button>)}</div>;
}
