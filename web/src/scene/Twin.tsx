import { Canvas, useFrame, useThree } from "@react-three/fiber";
import { useEffect, useMemo, useRef } from "react";
import * as THREE from "three";
import { OrbitControls } from "three/addons/controls/OrbitControls.js";
import type { Live, Pose } from "../live";
import { buildDrone } from "./drone";
import { buildCrew } from "./crew";
import { buildField, HOMES, RADIUS, VIEWS } from "./field";
import { buildSights } from "./sights";

export type View = "orbit" | "chase" | "eye";
/** What Halo knows, and the drone itself, are on their own layer: the drone's camera sees only the field. */
const TWIN = 1;
const CYAN = 0x55d9ed, AMBER = 0xffc56f;

/** High in the south, looking north over the field, so that up on the screen is north. A phone needs to stand further back. */
const START: [number, number, number] = [0.6, 15.6, 18.9], LOOK = new THREE.Vector3(0, 0, -6.2), BACK = new THREE.Vector3(0, 50, 17);

type Props = { live: Live; view: View; watching: boolean; calm: boolean; pip: React.RefObject<HTMLDivElement | null>; tag: React.RefObject<HTMLDivElement | null>; chips: React.RefObject<HTMLDivElement | null>; area: React.RefObject<HTMLDivElement | null> };

export default function Twin(props: Props) {
  return (
    <Canvas flat shadows dpr={[1, 1.75]} camera={{ fov: 46, near: 0.05, far: 420, position: window.innerWidth > 760 ? START : BACK }} gl={{ antialias: true, powerPreference: "high-performance" }}
      onCreated={({ gl }) => { gl.shadowMap.type = THREE.PCFShadowMap; }}>
      <World {...props} />
    </Canvas>
  );
}

const roomy = (gl: THREE.WebGLRenderer) => gl.domElement.clientWidth > 760;
const toLayer = <T extends THREE.Object3D>(o: T): T => { o.traverse((c) => c.layers.set(TWIN)); return o; };

function World({ live, view, watching, calm, pip, tag, chips, area }: Props) {
  const { camera, gl, scene, setDpr } = useThree();
  const field = useMemo(buildField, []);
  const crew = useMemo(() => { const c = buildCrew(7); toLayer(c.root); return c; }, []);
  const sights = useMemo(() => { const x = buildSights(); toLayer(x.root); return x; }, []);
  const drone = useMemo(() => { const d = buildDrone(); toLayer(d.root); return d; }, []);
  const lines = useMemo(() => toLayer(measuringLines()), []);
  const edge = useMemo(() => toLayer(boundary()), []);
  const path = useMemo(() => toLayer(new THREE.InstancedMesh(new THREE.BoxGeometry(0.03, 0.014, 0.075), new THREE.MeshBasicMaterial({ color: CYAN }), 900)), []);
  const eye = useMemo(() => new THREE.PerspectiveCamera(VIEWS.fov, VIEWS.width / VIEWS.height, 0.05, 400), []);
  const controls = useRef<OrbitControls | null>(null);
  const s = useRef({ last: null as null | THREE.Vector3, power: 0, tilt: new THREE.Vector2(), from: new THREE.Vector3(), track: live.track, time: 0, aside: 1, frames: 0, slow: 0, up: false, back: false });

  useEffect(() => {
    camera.layers.enable(TWIN);
    const c = new OrbitControls(camera, gl.domElement);
    Object.assign(c, { enableDamping: true, dampingFactor: 0.06, minDistance: 3, maxDistance: 62, maxPolarAngle: 1.4, minPolarAngle: 0.05, enablePan: false });
    c.target.copy(LOOK);
    controls.current = c;
    return () => c.dispose();
  }, [camera, gl]);
  useEffect(() => { path.count = 0; s.current.last = null; }, [watching, path]);

  // Priority 1: we draw ourselves, once for the viewer and once for the drone's camera in the corner.
  useFrame((_, step) => {
    const dt = Math.min(step, 0.05), m = s.current, now = performance.now();
    if (!calm) m.time += dt;
    // a slow phone or laptop gets fewer pixels instead of fewer frames
    if (m.frames < 90 && ++m.frames > 20 && step > 0.03 && ++m.slow === 35) setDpr(1);
    const pose: Pose = live.track.at(now), up = live.view.drone?.airborne ?? false;
    const at = new THREE.Vector3(pose.x / 100, 0.17 + pose.height / 100, -pose.y / 100), yaw = (-pose.heading * Math.PI) / 180;

    m.power += ((up ? 1 : 0) - m.power) * Math.min(1, dt * 3.5);
    drone.spin(calm ? 0 : dt * 46 * m.power, m.power);
    const before = drone.root.position.clone();
    drone.root.position.copy(at);
    if (up && !calm) drone.root.position.y += Math.sin(m.time * 2.1) * 0.012;
    // lean into the movement, like a real quadcopter
    const speed = at.clone().sub(before).divideScalar(Math.max(dt, 0.001)).applyAxisAngle(new THREE.Vector3(0, 1, 0), -yaw);
    m.tilt.lerp(new THREE.Vector2(THREE.MathUtils.clamp(speed.z * 0.42, -0.34, 0.34), THREE.MathUtils.clamp(-speed.x * 0.42, -0.34, 0.34)), Math.min(1, dt * 5));
    drone.root.rotation.set(m.tilt.x, yaw, m.tilt.y, "YXZ");
    field.tick(m.time, { x: at.x, z: at.z, low: Math.max(0, Math.min(1, m.power * (1.5 - pose.height / 170))) });
    const peat = watching ? live.view.drone?.peat ?? null : null;
    crew.update(peat, dt, m.time, calm);
    sights.update(peat, dt, m.time, calm, up);

    // flight path: one dash every twelve centimeters
    if (m.track !== live.track) { m.track = live.track; m.last = null; path.count = 0; }
    if (up && (!m.last || m.last.distanceTo(at) > 0.12) && path.count < 900) {
      const dash = new THREE.Object3D();
      dash.position.copy(at);
      if (m.last) { dash.lookAt(at.clone().multiplyScalar(2).sub(m.last)); path.setMatrixAt(path.count, (dash.updateMatrix(), dash.matrix)); path.count++; path.instanceMatrix.needsUpdate = true; }
      m.last = at.clone();
    }
    lines.visible = watching && pose.height > 4;
    lines.position.set(at.x, 0, at.z);
    lines.userData.height(at.y);
    edge.visible = watching && up;
    const near = Math.hypot(at.x, at.z) > RADIUS - 0.9;
    ((edge.children[0] as THREE.Mesh).material as THREE.MeshBasicMaterial).color.setHex(near ? AMBER : CYAN);

    // cameras
    eye.position.copy(at).add(new THREE.Vector3(0, 0.04, 0)); // just above the takeoff mat when it stands on it
    eye.rotation.set(-0.06, yaw, 0, "YXZ");
    const c = controls.current, cam = camera as THREE.PerspectiveCamera;
    if (c) c.enabled = view === "orbit";
    const fov = view === "eye" ? 62 : roomy(gl) ? 44 : 56;
    if (Math.abs(cam.fov - fov) > 0.05) { cam.fov += (fov - cam.fov) * Math.min(1, dt * 6); cam.updateProjectionMatrix(); }
    if (view === "eye") {
      cam.position.copy(eye.position); cam.quaternion.copy(eye.quaternion);
    } else if (view === "chase") {
      const behind = new THREE.Vector3(0, roomy(gl) ? 0.5 : 0.7, roomy(gl) ? 1.9 : 2.7).applyAxisAngle(new THREE.Vector3(0, 1, 0), yaw).add(at);
      cam.position.lerp(behind, calm ? 1 : Math.min(1, dt * 3.2));
      const ahead = new THREE.Vector3(0, 0.08, -1.2).applyAxisAngle(new THREE.Vector3(0, 1, 0), yaw).add(at);
      cam.lookAt(ahead);
      c?.target.copy(at);
    } else if (c) {
      // once the drone is up, come closer; before that, show the whole field
      const home = roomy(gl) ? new THREE.Vector3(...START) : BACK;
      const goal = up ? at.clone().multiplyScalar(0.8).add(new THREE.Vector3(0, 0.4, -1.2)) : LOOK.clone(), near = up ? (roomy(gl) ? 9.5 : 17) : LOOK.distanceTo(home);
      const move = goal.sub(c.target).multiplyScalar(Math.min(1, dt * 1.6));
      c.target.add(move); cam.position.add(move);
      if (up !== m.up || m.back) { // changing over; afterwards the viewer may zoom freely
        m.up = up; m.back = true;
        const arm = cam.position.clone().sub(c.target), length = arm.length() + (near - arm.length()) * Math.min(1, dt * 1.8);
        cam.position.copy(c.target).add(arm.setLength(length));
        if (Math.abs(length - near) < 0.15) m.back = false;
      }
      if (cam.position.y < 1.2) cam.position.y = 1.2;
      if (cam.position.distanceTo(c.target) < c.minDistance) cam.position.copy(c.target).add(home.clone().sub(LOOK).setLength(near));
      c.update();
    }

    // before a call the panel covers a part of the screen: keep the drone beside it (or above it on a phone)
    const w = gl.domElement.clientWidth, tall = gl.domElement.clientHeight;
    const wide = w > 760;
    m.aside += ((watching ? (view === "chase" ? 0.3 : wide ? 0.62 : 0.42) : 1) - m.aside) * Math.min(1, dt * 3);
    if (m.aside > 0.002 && view !== "eye") cam.setViewOffset(w, tall, wide ? -w * 0.17 * m.aside : 0, wide ? (watching ? tall * 0.05 : 0) : tall * 0.3 * m.aside, w, tall);
    else if (cam.view) cam.clearViewOffset();

    gl.setScissorTest(false);
    cam.layers.set(0);
    if (view !== "eye") cam.layers.enable(TWIN);
    gl.setViewport(0, 0, w, tall);
    gl.render(scene, cam);

    const box = pip.current?.getBoundingClientRect();
    if (box && box.width > 0) {
      const page = gl.domElement.getBoundingClientRect(), left = box.left - page.left, bottom = page.bottom - box.bottom;
      gl.setScissorTest(true);
      gl.setScissor(left, bottom, box.width, box.height);
      gl.setViewport(left, bottom, box.width, box.height);
      const auto = gl.shadowMap.autoUpdate;
      gl.shadowMap.autoUpdate = false; // the first pass has just drawn the same shadows
      gl.render(scene, eye);
      gl.shadowMap.autoUpdate = auto;
      gl.setScissorTest(false);
    }

    // a number above every home with an arrow toward the smoke, and the size of the search area beside it
    const pin = (el: HTMLElement | null | undefined, x: number, y: number, z: number, more = "translate(-50%, -50%)") => {
      if (!el) return;
      const p = new THREE.Vector3(x, y, z).project(cam), seen = watching && view !== "eye" && p.z < 1 && Math.abs(p.x) < 1.06 && p.y > -1 && p.y < (wide ? 0.8 : 0.78);
      el.style.visibility = seen ? "visible" : "hidden";
      el.style.transform = `translate(${THREE.MathUtils.clamp(((p.x + 1) / 2) * w, 26, w - 26)}px, ${((1 - p.y) / 2) * tall}px) ${more}`;
    };
    HOMES.forEach((h, i) => pin(chips.current?.children[i] as HTMLElement | undefined, h.x, 3.5, h.z));
    pin(area.current, sights.area.x, 0.42, sights.area.z, "translate(-50%, 34px)");

    // the note that travels with the drone
    if (tag.current) {
      const half = tag.current.offsetWidth / 2 + 8;
      const p = at.clone().add(new THREE.Vector3(0, 0.3, 0)).project(cam), seen = watching && up && view !== "eye" && p.z < 1 && Math.abs(p.x) < 0.95 && Math.abs(p.y) < 0.95;
      tag.current.style.opacity = seen ? "1" : "0";
      tag.current.style.transform = `translate(${THREE.MathUtils.clamp(((p.x + 1) / 2) * w, half, w - half)}px, ${((1 - p.y) / 2) * tall}px) translate(-50%, -100%)`;
    }
  }, 1);

  return (
    <>
      <primitive object={field.root} />
      <primitive object={crew.root} />
      <primitive object={sights.root} />
      <primitive object={drone.root} />
      <primitive object={lines} />
      <primitive object={edge} />
      <primitive object={path} frustumCulled={false} />
    </>
  );
}

/** Five meters around the takeoff point: the drone never crosses this line. */
function boundary(): THREE.Group {
  const group = new THREE.Group(), n = 90, dash = new THREE.InstancedMesh(new THREE.BoxGeometry(0.2, 0.02, 0.035), new THREE.MeshBasicMaterial({ color: CYAN }), n);
  const o = new THREE.Object3D();
  for (let i = 0; i < n; i++) {
    const a = (i / n) * Math.PI * 2;
    o.position.set(Math.sin(a) * RADIUS, 0.17, Math.cos(a) * RADIUS);
    o.rotation.y = a;
    o.scale.set(i % 15 === 0 ? 0.18 : 1, i % 15 === 0 ? 16 : 1, 1);
    o.updateMatrix();
    dash.setMatrixAt(i, o.matrix);
  }
  dash.frustumCulled = false;
  group.add(dash);
  return group;
}

/** A plumb line with a mark every fifty centimeters, and a ring where it meets the ground. */
function measuringLines(): THREE.Group {
  const group = new THREE.Group(), material = new THREE.MeshBasicMaterial({ color: CYAN });
  const line = new THREE.Mesh(new THREE.CylinderGeometry(0.006, 0.006, 1, 5).translate(0, 0.5, 0), material);
  const ring = new THREE.Mesh(new THREE.TorusGeometry(0.2, 0.011, 5, 30).rotateX(Math.PI / 2), material);
  ring.position.y = 0.13;
  const marks = [0.5, 1, 1.5].map((y) => { const m = new THREE.Mesh(new THREE.BoxGeometry(0.13, 0.013, 0.013), material); m.position.y = y + 0.13; return m; });
  group.add(line, ring, ...marks);
  group.userData.height = (top: number) => {
    line.position.y = 0.13;
    line.scale.y = Math.max(0.01, top - 0.2);
    for (const m of marks) m.visible = m.position.y < top;
  };
  return group;
}
