import * as THREE from "three";
import { buildVillage, VIEWS } from "./scene/village";

/** Paints the pictures that the training drone "takes". Used by scripts/render-views.mjs, not part of the website. */
const renderer = new THREE.WebGLRenderer({ antialias: true, preserveDrawingBuffer: true });
renderer.setSize(VIEWS.width, VIEWS.height);
renderer.shadowMap.enabled = true;
document.body.append(renderer.domElement);
const scene = new THREE.Scene(), village = buildVillage();
scene.add(village.root);
village.tick(12);

declare global { interface Window { shot: (x: number, y: number, heading: number, eye?: number, fov?: number) => string } }

window.shot = (x, y, heading, eye = VIEWS.eye, fov = VIEWS.fov) => {
  const camera = new THREE.PerspectiveCamera(fov, VIEWS.width / VIEWS.height, 0.05, 400);
  camera.position.set(x / 100, eye / 100, -y / 100);
  camera.rotation.set(-0.06, (-heading * Math.PI) / 180, 0, "YXZ");
  renderer.render(scene, camera);
  return renderer.domElement.toDataURL("image/jpeg", 0.8);
};
