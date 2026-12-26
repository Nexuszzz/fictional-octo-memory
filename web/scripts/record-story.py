"""Records one training alarm at every place for the story on the front page. The people are made up, the server code is the real one:

    python web/scripts/record-story.py

House four, which the visitor plays in the training, answers here by itself.
"""
import asyncio
import json
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
from bridge.incident import Incident  # noqa: E402
from bridge.land import SITES  # noqa: E402
from bridge.training import neighbours, village  # noqa: E402

SPEED = 10


async def record(site: dict) -> None:
    i = Incident(village(site), neighbours(land=site), site["alarm"], speed=SPEED, minute=6 / SPEED)
    began, task, out = time.monotonic(), asyncio.create_task(i.run()), []
    while (t := (time.monotonic() - began) * SPEED) < 108:
        now = i.public()
        if not out or now != out[-1]["peat"]:
            out.append({"t": round(t, 1), "peat": now})
        await asyncio.sleep(0.02)
    i.close()
    task.cancel()
    # the helpers' minutes count down all the time: one picture per six seconds is enough for that
    kept = [s for k, s in enumerate(out) if k == 0 or s["t"] - out[k - 1]["t"] > 0 and (s["peat"]["homes"] != out[k - 1]["peat"]["homes"] or [c["status"] for c in s["peat"]["crew"]] != [c["status"] for c in out[k - 1]["peat"]["crew"]] or int(s["t"] / 6) != int(out[k - 1]["t"] / 6))]
    path = ROOT / f"web/src/story-{site['id']}.json"
    path.write_text(json.dumps(kept, separators=(",", ":")) + "\n")
    print(site["id"], len(kept), "moments,", path.stat().st_size // 1024, "KB;", [(s["t"], sum(h["toward"] is not None for h in s["peat"]["homes"]), sum(c["status"] == "coming" for c in s["peat"]["crew"]), s["peat"]["fix"]["hectares"]) for s in kept[::4]])


async def main() -> None:
    await asyncio.gather(*map(record, SITES.values()))


asyncio.run(main())
