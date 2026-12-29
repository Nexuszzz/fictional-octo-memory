"""Real phone calls to the people on the village list, and to nobody else."""
from __future__ import annotations

import asyncio
import json
import re
import secrets
from pathlib import Path
from urllib.parse import urlencode

import httpx

from .config import Config
from .incident import Helper, Home, Incident, Village

LONGEST = 2100  # seconds. Halo itself ends a talk after four minutes; the rest is for somebody who was handed over to a person
PHONE = re.compile(r"\+\d{8,15}")


def load_village(path: str) -> Village:
    """The list is private: it stays in one local file, and its content is never logged or shown."""
    try:
        d = json.loads(Path(path).read_text(encoding="utf-8"))
        homes = [Home(int(h["n"]), float(h["x"]), float(h["y"]), float(h.get("faces", 0)), tuple(h["phones"])) for h in d["homes"]]
        crew = [Helper(str(c["name"]), int(c.get("away", 0)), c.get("pump") is True, tuple(c["phones"])) for c in d["crew"]]
        places = {str(p["id"]): (float(p["x"]), float(p["y"])) for p in d["places"]}
        nodes = {int(n["id"]): (float(n["x"]), float(n["y"])) for n in d.get("nodes", [])}
        need, wind = d.get("need", {}), d.get("wind_from")
        village = Village(homes, crew, places, nodes, None if wind is None else float(wind) % 360, int(need.get("people", 4)), int(need.get("pumps", 1)))
    except (OSError, ValueError, KeyError, TypeError, AttributeError) as error:
        raise SystemExit(f"VILLAGE_FILE cannot be read: {type(error).__name__}") from None
    for who in (*homes, *crew):
        if not who.phones or not all(PHONE.fullmatch(p) for p in who.phones):
            raise SystemExit(f"VILLAGE_FILE: a phone number of {'home ' + str(who.n) if isinstance(who, Home) else 'a helper'} is not valid")
    if len(homes) < 2 or len({h.n for h in homes}) != len(homes) or len({c.name for c in crew}) != len(crew) or not places:
        raise SystemExit("VILLAGE_FILE needs at least two homes and one place, and no number or name twice")
    left, bottom, right, top = village.box
    if not 50 <= max(right - left, top - bottom) <= 20_000:
        raise SystemExit("VILLAGE_FILE: x and y must be meters, and the village between 50 meters and 20 kilometers wide")
    return village


class Dialer:
    """Rings one phone of one person and returns when that call is over."""

    def __init__(self, cfg: Config, client: httpx.AsyncClient | None = None):
        self.cfg = cfg
        self.http = client or httpx.AsyncClient(timeout=10)
        self.open: dict[str, tuple[str, str, asyncio.Event]] = {}  # one-time key -> (person, purpose, over)

    async def close(self) -> None:
        await self.http.aclose()

    async def __call__(self, incident: Incident, who: Home | Helper, purpose: str, attempt: int) -> None:
        person = str(who.n) if isinstance(who, Home) else who.name
        await self.ring(who.phones[attempt % len(who.phones)], person, purpose)

    async def ring(self, phone: str, person: str, purpose: str) -> None:
        key, over = secrets.token_urlsafe(18), asyncio.Event()
        self.open[key] = (person, purpose, over)
        cfg, query = self.cfg, "?" + urlencode({"key": key})
        try:
            r = await self.http.post(
                f"https://api.twilio.com/2010-04-01/Accounts/{cfg.account_sid}/Calls.json", auth=(cfg.api_key_sid, cfg.api_key_secret),
                data={"To": phone, "From": cfg.twilio_number, "Url": cfg.public_url + "/voice/person" + query,
                      "StatusCallback": cfg.public_url + "/voice/person/over" + query, "Timeout": cfg.ring_seconds, "TimeLimit": LONGEST})
            if r.status_code >= 300:
                print(f"a call was refused: HTTP {r.status_code}", flush=True)
                return
            await asyncio.wait_for(over.wait(), cfg.ring_seconds + LONGEST + 30)
        except (httpx.HTTPError, asyncio.TimeoutError) as error:
            print(f"a call failed: {type(error).__name__}", flush=True)
        finally:
            self.open.pop(key, None)

    def over(self, key: str) -> None:
        """Twilio says that this call has ended, answered or not."""
        if key in self.open:
            self.open[key][2].set()
