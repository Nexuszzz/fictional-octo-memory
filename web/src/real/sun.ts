/** Late afternoon in the dry season: the sun stands low in the west-north-west. x is east, y is up, z is south. */
const HIGH = (15 * Math.PI) / 180, FROM = (281 * Math.PI) / 180;
export const SUN: [number, number, number] = [Math.sin(FROM) * Math.cos(HIGH), Math.sin(HIGH), -Math.cos(FROM) * Math.cos(HIGH)];
export const SUNLIGHT: [number, number, number] = [5.6, 3.75, 2.05];

/** The colour of the clear sky in any direction. Shared by the dome, the haze over the land and the baked clouds. Adapted from novrand (MIT). */
export const GRAD = /* glsl */ `vec3 grad(vec3 d, vec3 sun){ float u=max(d.y,0.0), s=max(dot(d,sun),0.0), hs=max(dot(normalize(d.xz+1e-5),normalize(sun.xz)),0.0);
  vec3 c=mix(vec3(0.50,0.62,0.80),vec3(0.06,0.165,0.43),pow(u,0.52)); c=mix(c,mix(vec3(0.70,0.70,0.74),vec3(1.16,0.78,0.44),hs*hs),pow(1.0-u,6.0)*0.88);
  return c+vec3(1.0,0.64,0.32)*(pow(s,6.0)*0.24+pow(s,70.0)*0.6); }`;
