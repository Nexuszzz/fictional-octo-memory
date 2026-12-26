// Paints every picture of the training alley into bridge/views. Run: npm run views
// Needs Playwright with Chromium. With arguments "x,y,heading[,eye[,fov[,tilt]]]" it writes single test shots to $OUT instead.
import { mkdir, rm, writeFile } from "node:fs/promises";
import { createRequire } from "node:module";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { createServer } from "vite";

const { chromium } = createRequire(import.meta.url)("playwright");
const web = join(dirname(fileURLToPath(import.meta.url)), "..");
const { views } = JSON.parse(await (await import("node:fs/promises")).readFile(join(web, "../bridge/alley.json"), "utf8"));
const singles = process.argv.slice(2).map((s) => s.split(",").map(Number));
const out = singles.length ? process.env.OUT : join(web, "../bridge/views");
const shots = singles.length ? singles : views.points.flatMap(([x, y]) => Array.from({ length: views.headings }, (_, i) => [x, y, (i * 360) / views.headings]));

const server = await createServer({ root: web, server: { port: 5199 }, logLevel: "error" });
await server.listen();
const browser = await chromium.launch({ args: ["--use-gl=angle", "--use-angle=swiftshader", "--enable-unsafe-swiftshader"] });
const page = await browser.newPage({ viewport: { width: views.width, height: views.height } });
page.on("console", (m) => m.type() === "error" && console.error(m.text()));
page.on("pageerror", (e) => console.error(e.message));
await page.goto("http://localhost:5199/render.html");
await page.waitForFunction(() => window.shot, null, { timeout: 60000 });
if (!singles.length) await rm(out, { recursive: true, force: true });
await mkdir(out, { recursive: true });
let bytes = 0;
for (const [x, y, heading, eye, fov, tilt] of shots) {
  const data = Buffer.from((await page.evaluate((a) => window.shot(...a), [x, y, heading, eye, fov, tilt])).split(",")[1], "base64");
  bytes += data.length;
  await writeFile(join(out, `${x}_${y}_${heading}.jpg`), data);
}
console.log(`${shots.length} pictures, ${Math.round(bytes / 1024)} KB`);
await browser.close();
await server.close();
