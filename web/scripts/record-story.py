"""Records one training alarm for the story on the front page. The people are made up, the server code is the real one:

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
from bridge.land import LAND  # noqa: E402
from bridge.training import neighbours, village  # noqa: E402

SPEED = 10


async def main() -> None:
    script = {**LAND["script"], "homes": {**LAND["script"]["homes"], "4": [{"after": 6, "is": "sees", "toward": "tree"}]}}
    i = Incident(village(), neighbours(None, script), LAND["alarm"], speed=SPEED, minute=6 / SPEED)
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
    path = ROOT / "web/src/story.json"
    path.write_text(json.dumps(kept, separators=(",", ":")) + "\n")
    print(len(kept), "moments,", path.stat().st_size // 1024, "KB;", [(s["t"], sum(h["toward"] is not None for h in s["peat"]["homes"]), sum(c["status"] == "coming" for c in s["peat"]["crew"]), s["peat"]["fix"]["hectares"]) for s in kept[::4]])


asyncio.run(main())
