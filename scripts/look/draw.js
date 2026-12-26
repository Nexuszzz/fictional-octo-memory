// Draws every texture of the real places with code: no photographs, no downloads.
// The noise, roof tiles, leaves, puffs of smoke and the ray-marched clouds are adapted from
// "Gedung Sate Under Attack" by novrand, https://github.com/novrand/gedung-sate-under-attack (MIT, see THIRD_PARTY_NOTICES.md).
import * as THREE from "three";
import { FullScreenQuad } from "three/addons/postprocessing/Pass.js";
import { GRAD, SUN } from "../../web/src/real/sun.ts";

const hash = (x, y, s) => { let h = Math.imul(x, 374761393) ^ Math.imul(y, 668265263) ^ Math.imul(s, 1274126177); h = Math.imul(h ^ (h >>> 13), 1103515245); return ((h ^ (h >>> 16)) >>> 0) / 4294967296; };
const noise = (u, v, p, s = 0) => { const x = u * p, y = v * p, xi = Math.floor(x), yi = Math.floor(y), fx = x - xi, fy = y - yi, a = fx * fx * (3 - 2 * fx), b = fy * fy * (3 - 2 * fy), m = (q) => ((q % p) + p) % p; const h00 = hash(m(xi), m(yi), s), h10 = hash(m(xi + 1), m(yi), s), h01 = hash(m(xi), m(yi + 1), s), h11 = hash(m(xi + 1), m(yi + 1), s); return h00 + (h10 - h00) * a + (h01 - h00) * b + (h00 - h10 - h01 + h11) * a * b; };
const fbm = (u, v, p, o = 4, s = 0) => { let r = 0, a = 0.5, n = 0; for (let i = 0; i < o; i++) { r += noise(u, v, p << i, s + i * 17) * a; n += a; a *= 0.5; } return r / n; };
const mix = (a, b, t) => a + (b - a) * t, clamp = (x, a = 0, b = 1) => Math.min(b, Math.max(a, x)), ss = (a, b, x) => { const t = clamp((x - a) / (b - a)); return t * t * (3 - 2 * t); };
const hex = (h) => [(h >> 16 & 255) / 255, (h >> 8 & 255) / 255, (h & 255) / 255], lerp = (a, b, t) => [mix(a[0], b[0], t), mix(a[1], b[1], t), mix(a[2], b[2], t)];
let seed = 11; const R = () => { seed = (seed * 16807) % 2147483647; return seed / 2147483647; };

const save = (canvas, q) => new Promise((ok) => canvas.toBlob((b) => { const r = new FileReader(); r.onload = () => ok(r.result.split(",")[1]); r.readAsDataURL(b); }, "image/webp", q));
const blank = (w, h) => { const c = document.createElement("canvas"); c.width = w; c.height = h; return c; };
/** A tile from a function of the place: colour, and the slopes of its height. */
async function tile(name, fn, { size = 512, normal = 1, q = 0.82, flat = false } = {}) {
  const c = new Uint8ClampedArray(size * size * 4), H = new Float32Array(size * size), n = new Uint8ClampedArray(size * size * 4), o = { c: [0, 0, 0], h: 0 };
  for (let y = 0; y < size; y++) for (let x = 0; x < size; x++) { const i = y * size + x; o.h = 0; fn((x + 0.5) / size, (y + 0.5) / size, o); for (let k = 0; k < 3; k++) c[i * 4 + k] = o.c[k] * 255; c[i * 4 + 3] = 255; H[i] = o.h; }
  for (let y = 0; y < size; y++) for (let x = 0; x < size; x++) { const i = y * size + x, at = (a, b) => H[((b + size) % size) * size + ((a + size) % size)], nx = (at(x - 1, y) - at(x + 1, y)) * normal * size / 64, ny = (at(x, y + 1) - at(x, y - 1)) * normal * size / 64, L = 1 / Math.hypot(nx, ny, 1); n[i * 4] = (nx * L * 0.5 + 0.5) * 255; n[i * 4 + 1] = (ny * L * 0.5 + 0.5) * 255; n[i * 4 + 2] = (L * 0.5 + 0.5) * 255; n[i * 4 + 3] = 255; }
  const put = (d) => { const a = blank(size, size); a.getContext("2d").putImageData(new ImageData(d, size, size), 0, 0); return a; };
  const out = { [name]: await save(put(c), q) };
  if (!flat) out[name + "-n"] = await save(put(n), 0.9);
  return out;
}
/** Plants are drawn on nothing. Their colour is spread behind the edges, so that no dark rim shows from afar. */
async function plant(name, w, h, draw, rgb) {
  const c = blank(w, h), g = c.getContext("2d"); draw(g, w, h);
  const d = g.getImageData(0, 0, w, h), a = new Uint8ClampedArray(d.data), back = blank(w, h * 2), b = back.getContext("2d");
  b.fillStyle = `rgb(${rgb})`; b.fillRect(0, 0, w, h);
  for (let i = 0; i < 5; i++) { b.filter = `blur(${10 - i * 2}px)`; b.drawImage(c, 0, 0); } b.filter = "none"; b.drawImage(c, 0, 0);
  for (let i = 0; i < w * h; i++) { a[i * 4] = a[i * 4 + 1] = a[i * 4 + 2] = a[i * 4 + 3]; a[i * 4 + 3] = 255; }
  b.putImageData(new ImageData(a, w, h), 0, h); // the upper half is colour, the lower half is what is there
  return { [name]: await save(back, 0.86) };
}
const blade = (g, x, y, a, len, wide, bend, fill, vein) => { // one arching leaf
  const n = 14, L = [], Q = []; let px = x, py = y, t = a;
  for (let i = 0; i <= n; i++) { const k = i / n, w = wide * Math.sin(Math.min(1, k * 3 + 0.25) * 1.57) * (1 - k ** 2.2); L.push([px + Math.cos(t + 1.57) * w, py + Math.sin(t + 1.57) * w]); Q.push([px - Math.cos(t + 1.57) * w, py - Math.sin(t + 1.57) * w]); px += Math.cos(t) * len / n; py += Math.sin(t) * len / n; t += bend / n; }
  g.fillStyle = fill; g.beginPath(); L.concat(Q.reverse()).forEach((p, i) => (i ? g.lineTo(...p) : g.moveTo(...p))); g.fill();
  if (vein) { g.strokeStyle = vein; g.lineWidth = Math.max(0.7, wide * 0.24); g.beginPath(); L.forEach((p, i) => { const r = Q[Q.length - 1 - i], m = [(p[0] + r[0]) / 2, (p[1] + r[1]) / 2]; i ? g.lineTo(...m) : g.moveTo(...m); }); g.stroke(); }
};

const TILES = {
  roof: () => tile("roof", (u, v, o) => { const ny = 10, nx = 14, row = Math.floor(v * ny), x = u * nx, col = Math.floor(x), fx = x - col, fy = v * ny - row, id = hash(((col % nx) + nx) % nx, row, 2), g = fbm(u, v, 18, 4, 3), m = ss(0.5, 0.78, fbm(u, v, 5, 4, 19)), w = Math.sin(fx * Math.PI), k = (0.78 + 0.42 * g) * mix(0.5, 1.05, w) * mix(0.55, 1, ss(0, 0.24, fy)); o.c = lerp(lerp([0.93, 0.93, 0.93], [0.7, 0.68, 0.66], id * 0.7 + g * 0.35), [0.42, 0.42, 0.4], m * 0.6).map((c) => c * k); o.h = w * 0.5 + fy * 0.45 + g * 0.08; }, { normal: 1.4 }),
  sheet: () => tile("sheet", (u, v, o) => { const w = Math.sin(u * 24 * 6.2832) * 0.5 + 0.5, g = fbm(u, v, 7, 5, 8), r = ss(0.55, 0.8, fbm(u * 1, v * 0.5, 9, 4, 29)), s = ss(0.985, 1, v * 3 % 1); const k = (0.62 + 0.4 * g) * mix(0.72, 1.05, w) * (1 - s * 0.4); o.c = lerp([0.92, 0.92, 0.9], [0.56, 0.45, 0.36], r * 0.55).map((c) => c * k); o.h = w * 0.7 + g * 0.1 - s * 0.5; }, { normal: 0.9 }),
  plaster: () => tile("plaster", (u, v, o) => { const n = fbm(u, v, 6, 4), f = fbm(u, v, 64, 2, 9), st = fbm(u, v * 0.25, 24, 3, 4), k = 0.88 + n * 0.1 + f * 0.04 - ss(0.58, 0.9, st) * 0.12; o.c = [k, k * 0.985, k * 0.95]; }, { flat: true }),
  soil: () => tile("soil", (u, v, o) => { const n = fbm(u, v, 9, 5), f = fbm(u, v, 80, 3, 5), c = ss(0.02, 0, Math.abs(fbm(u, v, 6, 4, 31) - 0.5)) * 0.1, k = 0.62 + n * 0.5 + f * 0.24 - c; o.c = [k, k * 0.96, k * 0.9]; o.h = n * 0.9 + f * 0.7 - c; }, { normal: 1.3 }),
  grass: () => tile("grass", (u, v, o) => { const n = fbm(u, v, 5, 4), f = fbm(u, v, 96, 2, 3), b = noise(u, v, 200, 9), k = 0.5 + f * 0.55 + b * 0.4; o.c = lerp([0.86, 1, 0.62], [1, 0.95, 0.7], n * 1.2).map((c) => c * k); o.h = f * 0.8 + b * 0.5; }, { normal: 1.2, flat: true }),
  asphalt: () => tile("asphalt", (u, v, o) => { const f = hash(Math.floor(u * 256), Math.floor(v * 256), 4), n = fbm(u, v, 6, 5), g = fbm(u, v, 70, 2), cr = ss(0.012, 0, Math.abs(fbm(u, v, 5, 4, 31) - 0.5)) * 0.35, k = 0.72 + n * 0.3 + f * 0.14 + g * 0.14 - cr; o.c = [k, k, k]; }, { flat: true }),
  canopy: async () => { // cane seen from above: thousands of arching leaves in rows
    const s = 1024, c = blank(s, s), g = c.getContext("2d"), hgt = blank(s, s), h = hgt.getContext("2d"); g.fillStyle = "#1d2410"; g.fillRect(0, 0, s, s); h.fillStyle = "#000"; h.fillRect(0, 0, s, s);
    for (let i = 0; i < 5200; i++) { const k = i / 5200, row = Math.floor(R() * 12), x = (row + 0.5 + (R() - 0.5) * 0.62) * s / 12, y = R() * s, a = R() * 6.283, len = 34 + R() * 52, l = 15 + k * 30 + R() * 8, dry = R() < 0.24, tip = R() < 0.045; const f = tip ? `hsl(38,28%,${58 + R() * 12}%)` : dry ? `hsl(${42 + R() * 10},${38 + R() * 14}%,${l + 11}%)` : `hsl(${70 + R() * 24},${34 + R() * 20}%,${l}%)`; for (const dx of [-s, 0, s]) for (const dy of [-s, 0, s]) { if (x + dx < -99 || x + dx > s + 99 || y + dy < -99 || y + dy > s + 99) continue; blade(g, x + dx, y + dy, a, len, tip ? 7 : 3.4, (i % 2 ? 1 : -1) * 0.6, f, dry ? "rgba(235,215,150,.35)" : "rgba(205,215,130,.4)"); blade(h, x + dx, y + dy, a, len, tip ? 7 : 3.4, (i % 2 ? 1 : -1) * 0.6, `rgb(${60 + k * 180},0,0)`); } }
    h.filter = "blur(1.2px)"; h.drawImage(hgt, 0, 0); const H = h.getImageData(0, 0, s, s).data, C = g.getImageData(0, 0, s, s).data;
    return tile("canopy", (u, v, o) => { const i = (Math.floor(v * s) * s + Math.floor(u * s)) * 4; o.c = [C[i] / 255, C[i + 1] / 255, C[i + 2] / 255]; o.h = H[i] / 255; }, { size: s, normal: 0.42, q: 0.8 });
  },
  bark: () => tile("bark", (u, v, o) => { const n = fbm(u * 3, v * 0.7, 12, 5), r = Math.abs(n - 0.5) * 2; o.c = lerp(hex(0x54463a), hex(0x94836e), r); o.h = r * 1.4; }, { size: 256, flat: true }),
  ripple: () => tile("ripple", (u, v, o) => { o.c = [0, 0, 0]; o.h = fbm(u, v, 7, 4) * 1.4; }, { size: 256, normal: 0.6 }),
  noise: async () => { const n = 256, c = blank(n, n), x = c.getContext("2d"), d = x.createImageData(n, n), st = (v) => clamp((v - 0.5) * 1.7 + 0.5); for (let j = 0; j < n; j++) for (let i = 0; i < n; i++) { const u = i / n, v = j / n, o = (j * n + i) * 4; d.data[o] = st(fbm(u, v, 16, 4, 3)) * 255; d.data[o + 1] = st(fbm(u, v, 5, 5, 44)) * 255; d.data[o + 2] = st(fbm(u, v, 32, 3, 71)) * 255; d.data[o + 3] = 255; } x.putImageData(d, 0, 0); return { noise: await save(c, 0.92) }; },
};
const PLANTS = {
  cane: () => plant("cane", 512, 768, (g, w, h) => { g.lineCap = "round";
    for (let i = 0; i < 15; i++) { const x = 70 + R() * (w - 140), top = 170 + R() * 130, lean = (R() - 0.5) * 60; const c = R() < 0.4 ? "#8b8348" : R() < 0.5 ? "#6f7a3c" : "#7d5a45"; g.strokeStyle = c; g.lineWidth = 9 + R() * 4; g.beginPath(); g.moveTo(x, h); g.quadraticCurveTo(x + lean * 0.3, h * 0.6, x + lean, top); g.stroke(); g.strokeStyle = "rgba(230,220,170,.5)"; g.lineWidth = 2; for (let y = h - 14; y > top + 60; y -= 30 + R() * 9) { const k = (h - y) / (h - top), q = x + lean * k * k; g.beginPath(); g.moveTo(q - 6, y); g.lineTo(q + 6, y); g.stroke(); } }
    for (let i = 0; i < 150; i++) { const k = i / 150, low = R() < 0.36, x = 60 + R() * (w - 120), y = low ? h * (0.55 + R() * 0.35) : 170 + R() * 190, up = -1.57 + (R() - 0.5) * 1.7, dry = low || R() < 0.17, l = 18 + k * 26 + R() * 9; blade(g, x, y, up, 130 + R() * 150, 5 + R() * 3.4, (Math.cos(up) >= 0 ? 1 : -1) * (1.5 + R() * 1.3), dry ? `hsl(${38 + R() * 12},${36 + R() * 14}%,${l + 14}%)` : `hsl(${72 + R() * 24},${36 + R() * 20}%,${l}%)`, dry ? "rgba(240,220,165,.4)" : "rgba(214,222,146,.5)"); }
  }, "82,88,44"),
  tuft: () => plant("tuft", 256, 192, (g, w, h) => { for (let i = 0; i < 90; i++) { const dry = R() < 0.36; blade(g, 24 + R() * (w - 48), h + 4, -1.57 + (R() - 0.5) * 0.9, 60 + R() * 120, 2 + R() * 1.7, (R() - 0.5) * 1.6, dry ? `hsl(${44 + R() * 10},${36 + R() * 14}%,${42 + R() * 18}%)` : `hsl(${74 + R() * 24},${36 + R() * 18}%,${24 + R() * 22}%)`); } }, "96,104,52"),
  fern: () => plant("fern", 512, 384, (g, w, h) => { for (let i = 0; i < 17; i++) { const a = -1.57 + (i / 16 - 0.5) * 2.5 + (R() - 0.5) * 0.2, len = 190 + R() * 130, dry = R() < 0.26, bend = (Math.cos(a) >= 0 ? 1 : -1) * (0.7 + R() * 0.7), hue = dry ? 32 + R() * 12 : 82 + R() * 22, l = 20 + R() * 20 + (dry ? 12 : 0); let x = w / 2 + (R() - 0.5) * 60, y = h, t = a; const n = 24; for (let j = 0; j < n; j++) { const k = j / n, q = 62 * Math.sin(Math.min(1, k * 3 + 0.12) * 1.57) * (1 - k ** 1.5); for (const s of [-1, 1]) blade(g, x, y, t + s * 1.15, q, 4.6, -s * 0.5, `hsl(${hue + R() * 8},${dry ? 40 : 38}%,${l + R() * 9}%)`); const px = x, py = y; x += Math.cos(t) * len / n; y += Math.sin(t) * len / n; t += bend / n; g.strokeStyle = `hsl(${hue - 14},30%,${l + 6}%)`; g.lineWidth = 3 * (1 - k) + 0.8; g.beginPath(); g.moveTo(px, py); g.lineTo(x, y); g.stroke(); } } }, "80,96,48"),
  leaves: () => plant("leaves", 512, 512, (g) => { for (let i = 0; i < 260; i++) { const a = R() * 6.28, r = Math.sqrt(R()) * 205, l = 17 + i / 260 * 20 + R() * 9; g.save(); g.translate(256 + Math.cos(a) * r, 256 + Math.sin(a) * r); g.rotate(R() * 6.28); blade(g, -22, 0, 0, 34 + R() * 20, 8 + R() * 4, 0.2, `hsl(${82 + R() * 26},${36 + R() * 20}%,${l}%)`, `hsla(80,40%,${l + 16}%,.55)`); g.restore(); } }, "58,78,34"),
  needles: () => plant("needles", 512, 512, (g) => { for (let i = 0; i < 420; i++) { const a = R() * 6.28, r = Math.sqrt(R()) * 200, l = 22 + i / 420 * 20 + R() * 9; blade(g, 256 + Math.cos(a) * r, 256 + Math.sin(a) * r, 1.2 + (R() - 0.5) * 1.6, 34 + R() * 36, 2.6 + R() * 1.6, (R() - 0.5) * 0.8, `hsl(${76 + R() * 30},${24 + R() * 18}%,${l}%)`); } }, "84,98,62"),
  frond: () => plant("frond", 256, 1024, (g, w, h) => { g.lineCap = "round"; for (let i = 0; i < 130; i++) { const t = i / 130, y = h - 30 - t * (h - 70), L = 118 * Math.sin(Math.min(1, t * 1.6 + 0.12) * 1.57) * (1 - Math.max(0, t - 0.6) * 1.7); for (const s of [-1, 1]) blade(g, w / 2, y, s > 0 ? -0.45 : Math.PI + 0.45, L, 3.4, s * 0.5, `hsl(${76 + R() * 20},${32 + R() * 18}%,${24 + R() * 22}%)`); } g.strokeStyle = "#7f7a3f"; g.lineWidth = 8; g.beginPath(); g.moveTo(w / 2, h); g.lineTo(w / 2, 30); g.stroke(); }, "72,88,38"),
  banana: () => plant("banana", 256, 768, (g, w, h) => { const E = [], F = []; for (let i = 0; i <= 40; i++) { const t = i / 40, y = h - 40 - t * (h - 70), q = 104 * Math.sin(Math.min(1, t * 2.4 + 0.1) * 1.57) * (1 - t ** 5) * (R() < 0.18 ? 0.55 : 0.92 + R() * 0.1); E.push([w / 2 + q, y]); F.push([w / 2 - q, y + 8]); } const f = g.createLinearGradient(0, 0, w, 0); f.addColorStop(0, "#4f7a2a"); f.addColorStop(0.48, "#8cae48"); f.addColorStop(0.52, "#6d9436"); f.addColorStop(1, "#3f6a24"); g.fillStyle = f; g.beginPath(); E.concat(F.reverse()).forEach((p, i) => (i ? g.lineTo(...p) : g.moveTo(...p))); g.fill(); g.globalCompositeOperation = "source-atop"; g.strokeStyle = "rgba(30,50,15,.25)"; g.lineWidth = 1.5; for (let y = 40; y < h - 40; y += 9) for (const s of [-1, 1]) { g.beginPath(); g.moveTo(w / 2, y + 10); g.lineTo(w / 2 + s * 110, y - 10); g.stroke(); } g.globalCompositeOperation = "source-over"; g.strokeStyle = "#c2c878"; g.lineWidth = 7; g.beginPath(); g.moveTo(w / 2, h); g.lineTo(w / 2, 34); g.stroke(); }, "88,122,48"),
};
/** Four puffs of smoke: which way the surface faces, its fine structure, and how dense it is. */
async function puffs() {
  const n = 512, m = n / 2, d = new Uint8ClampedArray(n * n * 4), e = new Uint8ClampedArray(n * n * 4), H = new Float32Array(m * m);
  for (let T = 0; T < 4; T++) {
    const bl = []; for (let i = 0; i < 40; i++) { const a = hash(i, T, 61) * 6.283, r = Math.pow(hash(i, T, 62), 0.6) * 0.56, q = 0.13 + hash(i, T, 63) * 0.2 * (1.15 - r); bl.push([Math.cos(a) * r, Math.sin(a) * r, q * q, (0.6 - r) * 0.5 + hash(i, T, 64) * 0.14]); }
    for (let y = 0; y < m; y++) for (let x = 0; x < m; x++) { const u = x / m, v = y / m, w1 = fbm(u, v, 7, 3, 70 + T), w2 = fbm(u, v, 7, 3, 80 + T), f = fbm(u, v, 14, 4, 90 + T), X = u * 2 - 1 + (w1 - 0.5) * 0.34, Y = v * 2 - 1 + (w2 - 0.5) * 0.34; let h = 0, th = 0; for (const b of bl) { const z0 = b[2] - (X - b[0]) ** 2 - (Y - b[1]) ** 2; if (z0 > 0) { const q = Math.sqrt(z0), z = b[3] + q, k = Math.max(0.07 - Math.abs(h - z), 0) / 0.07; h = Math.max(h, z) + k * k * 0.0175; th += q; } } const rr = Math.hypot(u * 2 - 1, v * 2 - 1), a = ss(0, 0.5, th) * (1 - ss(0.72, 0.97, rr)), o = ((y + (T >> 1) * m) * n + x + (T & 1) * m) * 4; H[y * m + x] = h * ss(0, 0.3, th) + f * 0.16; d[o + 2] = clamp((f - 0.5) * 2 + 0.5) * 255; d[o + 3] = 255; e[o] = e[o + 1] = e[o + 2] = a * 255; e[o + 3] = 255; }
    for (let y = 0; y < m; y++) for (let x = 0; x < m; x++) { const q = (a, b) => H[clamp(b, 0, m - 1) * m + clamp(a, 0, m - 1)], gx = (q(x - 2, y) - q(x + 2, y)) * m / 9, gy = (q(x, y - 2) - q(x, y + 2)) * m / 9, L = 1 / Math.hypot(gx, gy, 1), o = ((y + (T >> 1) * m) * n + x + (T & 1) * m) * 4; d[o] = (gx * L * 0.5 + 0.5) * 255; d[o + 1] = (gy * L * 0.5 + 0.5) * 255; }
  }
  const c = blank(n, n * 2), g = c.getContext("2d"); g.putImageData(new ImageData(d, n, n), 0, 0); g.putImageData(new ImageData(e, n, n), 0, n); return { puffs: await save(c, 0.94) };
}
/** Cumulus clouds of a late afternoon, marched through once and kept as one wide picture. */
async function clouds(w = 4096, steps = 56) {
  const h = w / 4, N = 32, D = new Uint8Array(N ** 3); let a = 7; for (let i = 0; i < D.length; i++) { a = (a * 16807) % 2147483647; D[i] = a >> 8 & 255; }
  const n3 = new THREE.Data3DTexture(D, N, N, N); n3.format = THREE.RedFormat; n3.minFilter = n3.magFilter = THREE.LinearFilter; n3.wrapS = n3.wrapT = n3.wrapR = THREE.RepeatWrapping; n3.unpackAlignment = 1; n3.needsUpdate = true;
  const r = new THREE.WebGLRenderer(), tw = w / 16, th = h / 8, rt = new THREE.WebGLRenderTarget(tw, th, { depthBuffer: false }), at = { value: new THREE.Vector4() };
  const q = new FullScreenQuad(new THREE.ShaderMaterial({ depthTest: false, depthWrite: false, blending: THREE.NoBlending, uniforms: { tN: { value: n3 }, uSun: { value: new THREE.Vector3(...SUN) }, uAt: at }, vertexShader: "varying vec2 v; uniform vec4 uAt; void main(){ v=uAt.xy+uv*uAt.zw; gl_Position=vec4(position.xy,0.0,1.0); }", fragmentShader: `
    precision highp sampler3D; varying vec2 v; uniform sampler3D tN; uniform vec3 uSun; const float R=130000.0, B=1300.0, T=3900.0; ${GRAD}
    float n(vec3 p){ vec3 i=floor(p),f=fract(p); f=f*f*(3.0-2.0*f); return texture(tN,(i+f+0.5)/32.0).r; }
    float cover(vec2 p){ float sn=max(dot(normalize(p+1.0),normalize(uSun.xz)),0.0); p*=0.00033; return -0.12*sn*sn+ n(vec3(p,3.7))*0.62+n(vec3(p*2.3,9.1))*0.26+n(vec3(p*5.1,14.0))*0.12; }
    float dens(vec3 p, float hn, bool fine){ float c=smoothstep(0.47,0.76,cover(p.xz)); if(c<=0.0||hn<0.0||hn>1.0) return 0.0;
      float top=0.22+0.78*c, pr=smoothstep(0.0,0.05,hn)*(1.0-smoothstep(top*0.45,top,hn)); vec3 q=p*0.0021; float b=n(q)*0.55+n(q*2.1+3.0)*0.28+n(q*4.3+7.0)*0.17;
      float d=pr*(0.42+c*0.75)-(1.0-b)*0.66; if(fine&&d>-0.1){ vec3 e=p*0.0135; d-=(n(e)*0.6+n(e*2.3)*0.4)*0.20*(1.0-0.5*c); } return clamp(d*3.4,0.0,1.0); }
    float hit(float y, float h){ return -R*y+sqrt(R*R*y*y+2.0*R*h+h*h); }
    float hg(float c, float g){ return (1.0-g*g)/pow(1.0+g*g-2.0*g*c,1.5)*0.0796; }
    void main(){ float az=(v.x-0.5)*6.2831853, y=v.y*v.y; vec3 d=vec3(cos(az)*sqrt(1.0-y*y),y,sin(az)*sqrt(1.0-y*y)); float t0=hit(y,B), t1=min(hit(y,T),t0+16000.0), dt=(t1-t0)/${steps}.0;
      float ph=fract(52.9829189*fract(dot(v*vec2(${w}.0,${h}.0),vec2(0.06711056,0.00583715)))), Tr=1.0, W=0.0, Z=0.0; vec3 L=vec3(0.0); float cs=dot(d,uSun), P=mix(hg(cs,0.72),hg(cs,-0.15),0.55)*5.2+0.32;
      for(int i=0;i<${steps};i++){ float t=t0+(float(i)+ph)*dt; vec3 p=d*t; float h=length(p+vec3(0.0,R,0.0))-R, hn=(h-B)/(T-B), q=dens(p,hn,true); if(q<=0.002) continue;
        float o=0.0, s=70.0; vec3 l=p; for(int j=0;j<6;j++){ l+=uSun*s; o+=dens(l,(length(l+vec3(0.0,R,0.0))-R-B)/(T-B),j<2)*s; s*=1.6; }
        float be=max(exp(-o*0.0062),exp(-o*0.0016)*0.32), pw=1.0-0.55*exp(-q*3.5); vec3 c=vec3(4.3,2.75,1.5)*be*P*pw+mix(vec3(0.26,0.29,0.42),vec3(0.46,0.53,0.76),hn)*(0.55+0.45*hn);
        float a=1.0-exp(-q*dt*0.0085); L+=Tr*a*c; W+=Tr*a; Z+=Tr*a*t; Tr*=1.0-a; if(Tr<0.01) break; }
      float A=1.0-Tr; if(A>0.001){ float z=Z/max(W,1e-4), f=exp(-z/26000.0); L=mix(grad(normalize(vec3(d.x,0.06,d.z)),uSun)*A,L,f); }
      float k=smoothstep(0.0,0.10,v.y); gl_FragColor=vec4(sqrt(clamp(L*k/3.0,0.0,1.0))+(ph-0.5)/255.0,A*k); }` }));
  r.toneMapping = THREE.NoToneMapping; const out = blank(w, h * 2), g = out.getContext("2d"), px = new Uint8Array(tw * th * 4);
  for (let j = 0; j < 8; j++) for (let i = 0; i < 16; i++) { at.value.set(i / 16, j / 8, 1 / 16, 1 / 8); r.setRenderTarget(rt); q.render(r); r.readRenderTargetPixels(rt, 0, 0, tw, th, px); const C = new ImageData(tw, th), A = new ImageData(tw, th); for (let y = 0; y < th; y++) for (let x = 0; x < tw; x++) { const s = (y * tw + x) * 4, o = ((th - 1 - y) * tw + x) * 4; for (let k = 0; k < 3; k++) { C.data[o + k] = px[s + k]; A.data[o + k] = px[s + 3]; } C.data[o + 3] = A.data[o + 3] = 255; } g.putImageData(C, i * tw, (7 - j) * th); g.putImageData(A, i * tw, h + (7 - j) * th); }
  return { clouds: await save(out, 0.86) };
}
window.draw = (name) => (TILES[name] ?? PLANTS[name] ?? { puffs, clouds: () => clouds(window.WIDE ?? 4096) }[name])();
window.names = [...Object.keys(TILES), ...Object.keys(PLANTS), "puffs", "clouds"];
