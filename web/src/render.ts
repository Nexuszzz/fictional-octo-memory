import * as THREE from "three";
import { LANDS, type PlaceId, playOf } from "./places";
import { loadSite, METERS, World } from "./real/world";

/** Paints the pictures that the training drone "takes". Used by scripts/render-views.mjs, not part of the website. */
declare global { interface Window { ready: (place: PlaceId) => Promise<void>; shot: (x: number, y: number, heading: number) => Promise<string> } }
let world: World, views = LANDS.kalampangan.views;
window.ready = async (place) => { views = LANDS[place].views; world = await World.open(document.querySelector("canvas")!, await loadSite(place), playOf(place), 1); };
window.shot = async (x, y, heading) => {
  const eye = new THREE.Vector3(x * METERS, views.eye * METERS, -y * METERS), a = (heading * Math.PI) / 180, look = eye.clone().add(new THREE.Vector3(Math.sin(a) * 12, -1.4, -Math.cos(a) * 12));
  for (let i = 0; i < 2; i++) world.draw(0.05, { eye, look, fov: views.fov }, { peat: null, pose: { x, y, height: views.eye, heading }, up: true, calm: true, faint: true, marks: false, fire: 1, pip: null });
  const blob = (await world.photo())!; return new Promise((ok) => { const r = new FileReader(); r.onload = () => ok(r.result as string); r.readAsDataURL(blob); });
};
