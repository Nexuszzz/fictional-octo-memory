"""Real phone calls to the homes on the list, and to nobody else."""
from __future__ import annotations

import asyncio
import json
import re
import secrets
from pathlib import Path
from urllib.parse import urlencode

import httpx

from .config import Config
from .incident import Home, Incident

PHONE = re.compile(r"\+\d{8,15}")
NEEDS, DOORS = ("", "cannot_walk", "cannot_hear"), ("", "outward")


def load_homes(path: str) -> list[Home]:
    """The list of homes is private: it stays in one local file and its content is never logged or shown."""
    try:
        rows = json.loads(Path(path).read_text(encoding="utf-8"))["homes"]
        homes = [Home(int(r["n"]), 100 * float(r.get("x", 0)), 100 * float(r.get("y", 0)), int(r["people"]), r.get("needs", ""), r.get("door", ""), tuple(r["phones"])) for r in rows]
    except (OSError, ValueError, KeyError, TypeError) as error:
        raise SystemExit(f"HOMES_FILE cannot be read: {type(error).__name__}") from None
    for h in homes:
        if not h.phones or not all(PHONE.fullmatch(p) for p in h.phones) or h.needs not in NEEDS or h.door not in DOORS or not 1 <= h.people <= 50:
            raise SystemExit(f"HOMES_FILE: home {h.n} is not valid")
    if not homes or len({h.n for h in homes}) != len(homes):
        raise SystemExit("HOMES_FILE needs homes with different numbers")
    return homes


class Dialer:
    """Rings one contact of one home and returns when that call is over."""

    def __init__(self, cfg: Config, client: httpx.AsyncClient | None = None):
        self.cfg = cfg
        self.http = client or httpx.AsyncClient(timeout=10)
        self.open: dict[str, tuple[int, str, asyncio.Event]] = {}  # one-time key -> (home, purpose, over)

    async def close(self) -> None:
        await self.http.aclose()

    async def __call__(self, incident: Incident, home: Home, attempt: int) -> None:
        contact = attempt % len(home.phones)
        await self.ring(home.phones[contact], home.n, "resident" if contact == 0 else "neighbor")

    async def ring(self, phone: str, n: int, purpose: str) -> None:
        key, over = secrets.token_urlsafe(18), asyncio.Event()
        self.open[key] = (n, purpose, over)
        cfg, query = self.cfg, "?" + urlencode({"key": key})
        try:
            r = await self.http.post(
                f"https://api.twilio.com/2010-04-01/Accounts/{cfg.account_sid}/Calls.json", auth=(cfg.api_key_sid, cfg.api_key_secret),
                data={"To": phone, "From": cfg.twilio_number, "Url": cfg.public_url + "/voice/home" + query,
                      "StatusCallback": cfg.public_url + "/voice/home/over" + query, "Timeout": cfg.ring_seconds, "TimeLimit": 240})
            if r.status_code >= 300:
                print(f"call to home {n} refused: HTTP {r.status_code}", flush=True)
                return
            await asyncio.wait_for(over.wait(), cfg.ring_seconds + 270)
        except (httpx.HTTPError, asyncio.TimeoutError) as error:
            print(f"call to home {n} failed: {type(error).__name__}", flush=True)
        finally:
            self.open.pop(key, None)

    def over(self, key: str) -> None:
        """Twilio says that this call has ended, answered or not."""
        if key in self.open:
            self.open[key][2].set()
