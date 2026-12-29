"""\"Call me\": a visitor of the website types their own number, and Halo phones it for one training call.

  POST /api/call-me    {"number", "site", "lang"} -> {"seat"}, which shows this call on the website (see /watch)
  POST /voice/me       Twilio: somebody picked up (signed)
  POST /voice/me/over  Twilio: that call is over, or nobody picked up (signed)

It is off unless CALL_ME names the countries that may be called. Because anybody could type anybody's number:

  * whoever picks up is asked first, and hears no training before their own yes; after a "no" the number is not called again
  * one number is called at most three times a day, one visitor gets four calls an hour, everybody together CALL_ME_PER_DAY
  * these calls share the daily minutes and the lines of the training
  * a number is never written down: what counts the calls is a keyed hash in memory, and it is gone after a restart
"""
from __future__ import annotations

import hashlib
import hmac
import re
import secrets
import time
from dataclasses import dataclass
from urllib.parse import urlencode

import httpx

from .config import Config

RING = 25  # seconds
PER_NUMBER, GAP = 3, 45  # calls a day to one number, and seconds between two of them
DAY = 24 * 3600
# These begin like a normal number in an allowed country, but cost far more: other countries that share +1, and paid lines
DEAR = tuple("+1" + a for a in "242 246 264 268 284 345 441 473 649 658 664 721 758 767 784 809 829 849 868 869 876 900".split()) + ("+449", "+4470", "+62809")
WHY = {"21211": "number", "21214": "number", "21217": "number", "21215": "country", "21216": "country", "21408": "country", "13227": "country"}  # Twilio's codes


@dataclass
class Asked:
    seat: str
    site: str
    lang: str
    who: bytes  # hash of the number
    at: float
    state: str = "ringing"  # answered, over, busy, no-answer, failed


def plain(number: str, countries: tuple[str, ...]) -> str:
    """The number as Twilio wants it, or "". People also type it the way they would dial it at home."""
    n = re.sub(r"[\s().\-/]", "", number)
    if n.startswith("00"):
        n = "+" + n[2:]
    elif re.fullmatch(r"08\d{7,11}", n) and "+62" in countries:
        n = "+62" + n[1:]
    elif re.fullmatch(r"1?[2-9]\d{9}", n) and "+1" in countries:
        n = "+1" + n[-10:]
    if n.startswith("+1") and not re.fullmatch(r"\+1[2-9]\d\d[2-9]\d{6}", n):
        return ""
    return n if re.fullmatch(r"\+[1-9]\d{7,14}", n) else ""


class CallMe:
    def __init__(self, cfg: Config, now=time.monotonic, client: httpx.AsyncClient | None = None):
        self.cfg, self.now = cfg, now
        self.http = client or httpx.AsyncClient(timeout=10)
        self.asked: dict[str, Asked] = {}  # one-time key -> what was asked for
        self._salt = secrets.token_bytes(32)
        self._calls: list[tuple[float, bytes]] = []  # of the last day
        self._no: set[bytes] = set()  # did not want to be called

    async def close(self) -> None:
        await self.http.aclose()

    @property
    def ringing(self) -> int:
        """Lines that are taken, although nobody has picked up yet."""
        return sum(a.state == "ringing" and self.now() - a.at < RING + 20 for a in self.asked.values())

    def _refused(self, who: bytes) -> str:
        now = self.now()
        self._calls = [c for c in self._calls if now - c[0] < DAY]
        mine = [at for at, w in self._calls if w == who]
        if who in self._no or len(mine) >= PER_NUMBER:
            return "again"
        if mine and now - mine[-1] < GAP:
            return "soon"
        return "today" if len(self._calls) >= self.cfg.call_me_per_day else ""

    async def ring(self, number: str, site: str, lang: str) -> tuple[str, str]:
        """(seat, "") or ("", why not). Whether a line is free was checked before."""
        cfg, to = self.cfg, plain(number, self.cfg.call_me)
        if not to or to == cfg.twilio_number:
            return "", "number"
        if not to.startswith(cfg.call_me) or to.startswith(DEAR):
            return "", "country"
        who = hmac.new(self._salt, to.encode(), hashlib.sha256).digest()
        if why := self._refused(who):
            return "", why
        self.asked = {k: a for k, a in self.asked.items() if self.now() - a.at < 3600}
        key, a = secrets.token_urlsafe(18), Asked(secrets.token_urlsafe(24), site, lang, who, self.now())
        self.asked[key] = a
        self._calls.append((a.at, who))
        query = "?" + urlencode({"key": key})
        try:
            r = await self.http.post(
                f"https://api.twilio.com/2010-04-01/Accounts/{cfg.account_sid}/Calls.json", auth=(cfg.api_key_sid, cfg.api_key_secret),
                data={"To": to, "From": cfg.twilio_number, "Url": cfg.public_url + "/voice/me" + query, "StatusCallback": cfg.public_url + "/voice/me/over" + query,
                      "Timeout": RING, "TimeLimit": int(cfg.call_seconds) + 60})
            if r.status_code < 300:
                return a.seat, ""
            code = str(r.json().get("code", ""))
            print(f"a call back was refused: HTTP {r.status_code}, Twilio error {code}", flush=True)
            why = WHY.get(code, "failed")
        except (httpx.HTTPError, ValueError, AttributeError) as error:
            print(f"a call back failed: {type(error).__name__}", flush=True)
            why = "failed"
        a.state = "failed"
        return "", why

    def over(self, key: str, status: str) -> None:
        a = self.asked[key]
        a.state = status if a.state == "ringing" and status in ("busy", "no-answer") else "failed" if a.state == "ringing" else "over"

    def declined(self, key: str) -> None:
        """Whoever picked up did not want this call."""
        if key in self.asked:
            self._no.add(self.asked[key].who)

    def seated(self, seat: str) -> Asked | None:
        return next((a for a in self.asked.values() if hmac.compare_digest(a.seat, seat)), None) if seat else None
