import * as THREE from "three";
import { image, file } from "./kit";
import { GRAD, SUN, SUNLIGHT } from "./sun";

const sun = `vec3(${SUN.map((v) => v.toFixed(5)).join(",")})`;
let hazy = false;
/** The air between here and there takes the colour of the sky behind it: golden toward the sun, blue away from it. Replaces three.js' one-coloured fog. */
export function haze(): void {
  if (hazy) return; hazy = true;
  const c = THREE.ShaderChunk;
  c.fog_pars_vertex = "#ifdef USE_FOG\n varying vec3 vFogWay;\n#endif";
  c.fog_vertex = "#ifdef USE_FOG\n vFogWay = (vec4(mvPosition.xyz, 0.0) * viewMatrix).xyz;\n#endif";
  c.fog_pars_fragment = `#ifdef USE_FOG\n uniform vec3 fogColor; varying vec3 vFogWay; uniform float fogDensity;\n ${GRAD}\n#endif`;
  c.fog_fragment = `#ifdef USE_FOG\n { float fd = length(vFogWay); vec3 fw = vFogWay / max(fd, 1e-3); float low = clamp(1.0 - fw.y * 3.0, 0.25, 1.4), ff = 1.0 - exp(-pow(fd * fogDensity * low, 1.4)); gl_FragColor.rgb = mix(gl_FragColor.rgb, grad(normalize(vec3(fw.x, 0.028, fw.z)), ${sun}) * 0.94, ff); }\n#endif`;
}

export async function buildSky(renderer: THREE.WebGLRenderer): Promise<{ dome: THREE.Mesh; light: THREE.Texture }> {
  void file;
  const t = new THREE.Texture(await image("look/clouds.webp")); // colour above, cover below
  t.wrapS = THREE.RepeatWrapping; t.generateMipmaps = false; t.minFilter = THREE.LinearFilter; t.needsUpdate = true;
  const dome = () => {
    const m = new THREE.Mesh(new THREE.SphereGeometry(4000, 48, 24), new THREE.ShaderMaterial({
      side: THREE.BackSide, depthWrite: false, fog: false, uniforms: { tC: { value: t } },
      vertexShader: "varying vec3 vD; void main(){ vD = position; vec4 p = projectionMatrix * mat4(mat3(modelViewMatrix)) * vec4(position, 1.0); gl_Position = p.xyww; }",
      fragmentShader: `varying vec3 vD; uniform sampler2D tC; ${GRAD}
        void main(){ vec3 d = normalize(vD), c = grad(d, ${sun}); float s = max(dot(d, ${sun}), 0.0); c += vec3(1.0, 0.74, 0.42) * smoothstep(0.99930, 0.99972, s) * 24.0;
          vec2 w = vec2(atan(d.z, d.x) / 6.2831853 + 0.5, sqrt(max(d.y, 0.0)) * 0.998 + 0.001); vec3 q = textureLod(tC, vec2(w.x, 0.5 + w.y * 0.5), 0.0).rgb; float a = textureLod(tC, vec2(w.x, w.y * 0.5), 0.0).r;
          c = c * (1.0 - a) + q * q * 3.0; if (d.y < 0.0) c = grad(normalize(vec3(d.x, 0.028, d.z)), ${sun}) * mix(0.94, 0.30, smoothstep(0.0, -0.25, d.y));
          gl_FragColor = vec4(c, 1.0);
          #include <tonemapping_fragment>
          #include <colorspace_fragment>
        }`,
    }));
    m.frustumCulled = false; m.renderOrder = -10;
    return m;
  };
  const pm = new THREE.PMREMGenerator(renderer), world = new THREE.Scene(); world.add(dome());
  const land = new THREE.Mesh(new THREE.CircleGeometry(3000, 32).rotateX(-Math.PI / 2), new THREE.MeshBasicMaterial({ color: 0x4a4630, fog: false })); land.position.y = -30; world.add(land);
  const tm = renderer.toneMapping; renderer.toneMapping = THREE.NoToneMapping;
  const light = pm.fromScene(world, 0.01, 0.1, 5000).texture;
  renderer.toneMapping = tm; pm.dispose();
  return { dome: dome(), light };
}
export const sunlight = new THREE.Color(...SUNLIGHT);
