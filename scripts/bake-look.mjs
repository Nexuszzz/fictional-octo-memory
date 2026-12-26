// Draws the textures of the real places once and keeps them in web/public/look, so that a phone only has to load them.
//   node scripts/bake-look.mjs [name ...]
import { createRequire } from "node:module";
import { mkdirSync, writeFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
const root = fileURLToPath(new URL("..", import.meta.url)), need = createRequire(root + "web/package.json"), { build } = await import(need.resolve("vite").replace(/index\.cjs$/, "dist/node/index.js")), { chromium } = need("playwright");
const made = await build({ root: root + "web", configFile: false, logLevel: "error", publicDir: false, resolve: { alias: [{ find: /^three\/addons\//, replacement: root + "web/node_modules/three/examples/jsm/" }, { find: /^three$/, replacement: root + "web/node_modules/three/build/three.module.js" }] }, build: { write: false, lib: { entry: root + "scripts/look/draw.js", formats: ["iife"], name: "x" } } });
const code = (Array.isArray(made) ? made[0] : made).output[0].code, browser = await chromium.launch({ args: ["--use-angle=swiftshader", "--enable-unsafe-swiftshader"] });
const one = async (name) => { const page = await browser.newPage(); page.on("pageerror", (e) => console.log(name, e.message)); await page.addScriptTag({ content: code }); const files = await page.evaluate((n) => window.draw(n), name); for (const [f, b] of Object.entries(files)) { writeFileSync(`${root}web/public/look/${f}.webp`, Buffer.from(b, "base64")); console.log(f, Math.round(b.length * 0.75 / 1024), "KB"); } await page.close(); };
mkdirSync(root + "web/public/look", { recursive: true });
let names = process.argv.slice(2);
if (!names.length) { const p = await browser.newPage(); await p.addScriptTag({ content: code }); names = await p.evaluate(() => window.names); await p.close(); }
for (let i = 0; i < names.length; i += 4) await Promise.all(names.slice(i, i + 4).map(one));
await browser.close();
