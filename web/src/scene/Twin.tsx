import { Canvas, useFrame, useThree } from "@react-three/fiber";
import { useEffect, useMemo, useRef } from "react";
import * as THREE from "three";
import { OrbitControls } from "three/addons/controls/OrbitControls.js";
import type { Live, Pose } from "../live";
import { buildDrone } from "./drone";
import { buildVillage, RADIUS, VIEWS } from "./village";

export type View = "orbit" | "chase" | "eye";
/** The drone and the measuring lines are on their own layer: the drone's camera sees the village, not itself. */
const TWIN = 1;
const CYAN = 0x55d9ed, AMBER = 0xffc56f;

type Props = { live: Live; view: View; watching: boolean; calm: boolean; pip: React.RefObject<HTMLDivElement | null>; tag: React.RefObject<HTMLDivElement | null> };

export default function Twin(props: Props) {
  return (
    <Canvas flat shadows dpr={[1, 1.75]} camera={{ fov: 46, near: 0.05, far: 420, position: [3.3, 1.9, 4.2] }} gl={{ antialias: true, powerPreference: "high-performance" }}
      onCreated={({ gl }) => { gl.shadowMap.type = THREE.PCFShadowMap; }}>
      <World {...props} />
    </Canvas>
  );
}

const toLayer = <T extends THREE.Object3D>(o: T): T => { o.traverse((c) => c.layers.set(TWIN)); return o; };

function World({ live, view, watching, calm, pip, tag }: Props) {
  const { camera, gl, scene, setDpr } = useThree();
  const village = useMemo(buildVillage, []);
  const drone = useMemo(() => { const d = buildDrone(); toLayer(d.root); return d; }, []);
  const lines = useMemo(() => toLayer(measuringLines()), []);
  const edge = useMemo(() => toLayer(boundary()), []);
  const path = useMemo(() => toLayer(new THREE.InstancedMesh(new THREE.BoxGeometry(0.03, 0.014, 0.075), new THREE.MeshBasicMaterial({ color: CYAN }), 900)), []);
  const eye = useMemo(() => new THREE.PerspectiveCamera(VIEWS.fov, VIEWS.width / VIEWS.height, 0.05, 400), []);
  const controls = useRef<OrbitControls | null>(null);
  const s = useRef({ last: null as null | THREE.Vector3, power: 0, tilt: new THREE.Vector2(), from: new THREE.Vector3(), target: new THREE.Vector3(0, 0.7, 0), track: live.track, time: 0, aside: 1, frames: 0, slow: 0 });

  useEffect(() => {
    camera.layers.enable(TWIN);
    const c = new OrbitControls(camera, gl.domElement);
    Object.assign(c, { enableDamping: true, dampingFactor: 0.06, minDistance: 1.6, maxDistance: 15, maxPolarAngle: 1.5, minPolarAngle: 0.35, enablePan: false });
    c.target.copy(s.current.target);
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
    village.tick(m.time, { x: at.x, z: at.z, low: Math.max(0, Math.min(1, m.power * (1.5 - pose.height / 170))) });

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
    edge.visible = watching;
    const near = Math.hypot(at.x, at.z) > RADIUS - 0.9;
    ((edge.children[0] as THREE.Mesh).material as THREE.MeshBasicMaterial).color.setHex(near ? AMBER : CYAN);

    // cameras
    eye.position.copy(at).add(new THREE.Vector3(0, 0.04, 0)); // just above the takeoff mat when it stands on it
    eye.rotation.set(-0.06, yaw, 0, "YXZ");
    const c = controls.current, cam = camera as THREE.PerspectiveCamera;
    if (c) c.enabled = view === "orbit";
    const fov = view === "eye" ? 62 : 46;
    if (Math.abs(cam.fov - fov) > 0.05) { cam.fov += (fov - cam.fov) * Math.min(1, dt * 6); cam.updateProjectionMatrix(); }
    if (view === "eye") {
      cam.position.copy(eye.position); cam.quaternion.copy(eye.quaternion);
    } else if (view === "chase") {
      const behind = new THREE.Vector3(0, gl.domElement.clientWidth > 760 ? 0.55 : 0.8, gl.domElement.clientWidth > 760 ? 2 : 3).applyAxisAngle(new THREE.Vector3(0, 1, 0), yaw).add(at);
      cam.position.lerp(behind, calm ? 1 : Math.min(1, dt * 3.2));
      const ahead = new THREE.Vector3(0, 0.08, -1.2).applyAxisAngle(new THREE.Vector3(0, 1, 0), yaw).add(at);
      cam.lookAt(ahead);
      c?.target.copy(at);
    } else if (c) {
      const goal = watching ? at.clone().multiplyScalar(0.75).setY(at.y * 0.6 + 0.35) : new THREE.Vector3(0, 0.95, -0.9);
      const move = goal.sub(c.target).multiplyScalar(Math.min(1, dt * 2.2));
      c.target.add(move); cam.position.add(move);
      if (cam.position.distanceTo(c.target) < c.minDistance) cam.position.sub(c.target).setLength(4.4).add(c.target);
      c.autoRotate = !watching && !calm; c.autoRotateSpeed = 0.35;
      c.update();
    }

    // before a call the panel covers a part of the screen: keep the drone beside it (or above it on a phone)
    const w = gl.domElement.clientWidth, h = gl.domElement.clientHeight;
    const wide = w > 760;
    m.aside += ((watching ? (wide ? 0 : 0.4) : 1) - m.aside) * Math.min(1, dt * 3);
    if (m.aside > 0.002 && view !== "eye") cam.setViewOffset(w, h, wide ? -w * 0.16 * m.aside : 0, wide ? 0 : h * 0.27 * m.aside, w, h);
    else if (cam.view) cam.clearViewOffset();

    gl.setScissorTest(false);
    cam.layers.set(0);
    if (view !== "eye") cam.layers.enable(TWIN);
    gl.setViewport(0, 0, w, h);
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

    // the note that travels with the drone
    if (tag.current) {
      const half = tag.current.offsetWidth / 2 + 8;
      const p = at.clone().add(new THREE.Vector3(0, 0.3, 0)).project(cam), seen = watching && view !== "eye" && p.z < 1 && Math.abs(p.x) < 0.95 && Math.abs(p.y) < 0.95;
      tag.current.style.opacity = seen ? "1" : "0";
      tag.current.style.transform = `translate(${THREE.MathUtils.clamp(((p.x + 1) / 2) * w, half, w - half)}px, ${((1 - p.y) / 2) * h}px) translate(-50%, -100%)`;
    }
  }, 1);

  return (
    <>
      <primitive object={village.root} />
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
