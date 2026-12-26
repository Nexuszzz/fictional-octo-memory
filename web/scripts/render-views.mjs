// Paints every picture that the training drone can take into bridge/views/PLACE. Run: npm run views [-- jambangan]
// Needs Playwright with Chromium.
import { mkdir, readFile, rm, writeFile } from "node:fs/promises";
import { createRequire } from "node:module";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { createServer } from "vite";

const { chromium } = createRequire(import.meta.url)("playwright"), web = join(dirname(fileURLToPath(import.meta.url)), "..");
const places = process.argv[2] ? [process.argv[2]] : ["kalampangan", "jambangan"], port = 5300 + Math.floor(Math.random() * 400);
const server = await createServer({ root: web, server: { port, hmr: false }, logLevel: "error" });
await server.listen();
const browser = await chromium.launch({ args: ["--use-angle=swiftshader", "--enable-unsafe-swiftshader"] });
await Promise.all(places.map(async (place) => {
  const { views } = JSON.parse(await readFile(join(web, `../bridge/sites/${place}.json`), "utf8")), out = join(web, "../bridge/views", place);
  const page = await browser.newPage({ viewport: { width: views.width, height: views.height } });
  page.on("pageerror", (e) => console.error(e.message));
  await page.goto(`http://localhost:${port}/render.html`);
  await page.waitForFunction(() => window.ready, null, { timeout: 60000 });
  await page.evaluate((p) => window.ready(p), place);
  await rm(out, { recursive: true, force: true });
  await mkdir(out, { recursive: true });
  let bytes = 0, n = 0;
  for (const [x, y] of views.points) for (let i = 0; i < views.headings; i++, n++) {
    const heading = (i * 360) / views.headings, data = Buffer.from((await page.evaluate((a) => window.shot(...a), [x, y, heading])).split(",")[1], "base64");
    bytes += data.length;
    await writeFile(join(out, `${x}_${y}_${heading}.jpg`), data);
  }
  console.log(place, n, "pictures,", Math.round(bytes / 1024), "KB");
}));
await browser.close();
await server.close();
