"""Accounts: a name, an email, a password and one village of one's own to practise with.

  GET  /api/account            {"in": false} or who is signed in, with their village
  POST /api/account/signup     {"name", "email", "password"} -> a session cookie, for two weeks
  POST /api/account/login      {"email", "password"}
  POST /api/account/logout
  POST /api/account/village    {"name", "land", "homes": [{"x", "y"}], "crew": [{"name", "away", "pump"}]}
                              "land" is a place in sites/, or any point as "@LAT,LON", see anywhere.py
  POST /api/account/password   {"old", "new"}
  POST /api/account/delete     {"password"}

An account can never make a phone ring. Its village has no phone numbers, and its alarms are played with made-up answers.
Real people are only called from the village in VILLAGE_FILE, behind ADMIN_PASSWORD; see admin.py.

Halo sends no email, so nobody can reset a password by themself. Whoever runs the server can:

  python -m bridge.accounts list
  python -m bridge.accounts reset someone@example.com     prints a new password
  python -m bridge.accounts remove someone@example.com
"""
from __future__ import annotations

import asyncio
import hashlib
import hmac
import json
import re
import secrets
import sqlite3
import sys
import time
from pathlib import Path

from fastapi import FastAPI, Request
from fastapi.responses import JSONResponse, Response

from .anywhere import STATUS, Lands, NoLand
from .land import SITES

COOKIE, STAY = "halo_account", 14 * 24 * 3600
MOST = 5000  # accounts on one server
SHORTEST, LONGEST = 8, 200  # characters of a password
HOMES, CREW, REACH = (3, 30), (1, 30), 900  # how many of each, and how far from the middle of the map, in meters
EMAIL = re.compile(r"[^@\s,;<>\"]+@[^@\s,;<>\"]+\.[^@\s,;<>\".]{2,}")
SCRYPT = {"n": 2 ** 14, "r": 8, "p": 1}


def scrambled(password: str, salt: bytes) -> bytes:
    return hashlib.scrypt(password.encode("utf-8", "surrogatepass"), salt=salt, **SCRYPT)


def _digest(key: str) -> str:
    return hashlib.sha256(key.encode()).hexdigest()


class Accounts:
    """Everything about accounts in one small database. Of a password and a session it only keeps the hash."""

    def __init__(self, file: str = "", now=time.time):
        self.now = now
        try:
            if file:
                Path(file).parent.mkdir(parents=True, exist_ok=True)
            self.db = sqlite3.connect(file or ":memory:", check_same_thread=False, isolation_level=None, timeout=5)
            self.db.executescript("""
                PRAGMA foreign_keys = ON;
                CREATE TABLE IF NOT EXISTS accounts (id INTEGER PRIMARY KEY, name TEXT NOT NULL, email TEXT NOT NULL UNIQUE, salt BLOB NOT NULL, hash BLOB NOT NULL, village TEXT, since REAL NOT NULL);
                CREATE TABLE IF NOT EXISTS sessions (hash TEXT PRIMARY KEY, account INTEGER NOT NULL REFERENCES accounts(id) ON DELETE CASCADE, until REAL NOT NULL);
            """)
        except (sqlite3.Error, OSError) as error:
            raise SystemExit(f"ACCOUNTS_FILE cannot be used: {error}") from error
        if file:
            try:
                Path(file).chmod(0o600)
            except OSError:
                pass

    def close(self) -> None:
        self.db.close()

    def find(self, email: str) -> tuple | None:
        """(id, salt, hash)"""
        return self.db.execute("SELECT id, salt, hash FROM accounts WHERE email = ?", (email,)).fetchone()

    def add(self, name: str, email: str, salt: bytes, hashed: bytes) -> int | None:
        """None if the email has an account already, or if the server is full."""
        if self.db.execute("SELECT COUNT(*) FROM accounts").fetchone()[0] >= MOST:
            return None
        try:
            return self.db.execute("INSERT INTO accounts (name, email, salt, hash, since) VALUES (?, ?, ?, ?, ?)", (name, email, salt, hashed, self.now())).lastrowid
        except sqlite3.IntegrityError:
            return None

    def enter(self, account: int) -> str:
        self.db.execute("DELETE FROM sessions WHERE until < ?", (self.now(),))
        key = secrets.token_urlsafe(32)
        self.db.execute("INSERT INTO sessions VALUES (?, ?, ?)", (_digest(key), account, self.now() + STAY))
        return key

    def leave(self, key: str | None) -> None:
        self.db.execute("DELETE FROM sessions WHERE hash = ?", (_digest(key or ""),))

    def who(self, key: str | None) -> dict | None:
        row = key and self.db.execute("SELECT a.id, a.name, a.email, a.village FROM sessions s JOIN accounts a ON a.id = s.account WHERE s.hash = ? AND s.until > ?", (_digest(key), self.now())).fetchone()
        return {"id": row[0], "name": row[1], "email": row[2], "village": json.loads(row[3]) if row[3] else None} if row else None

    def settle(self, account: int, village: dict) -> None:
        self.db.execute("UPDATE accounts SET village = ? WHERE id = ?", (json.dumps(village, ensure_ascii=False), account))

    def lock(self, account: int, salt: bytes, hashed: bytes, keep: str = "") -> None:
        """A new password. It ends every other session."""
        self.db.execute("UPDATE accounts SET salt = ?, hash = ? WHERE id = ?", (salt, hashed, account))
        self.db.execute("DELETE FROM sessions WHERE account = ? AND hash != ?", (account, _digest(keep)))

    def remove(self, account: int) -> None:
        self.db.execute("DELETE FROM accounts WHERE id = ?", (account,))


# ---- what somebody may fill in -----------------------------------------------------------------------------------

def _line(v, most: int) -> str:
    """One line of plain text, without control characters."""
    return " ".join("".join(c if c.isprintable() else " " for c in v).split())[:most] if isinstance(v, str) else ""


def _number(v, low: float, high: float) -> float | None:
    return v if isinstance(v, (int, float)) and not isinstance(v, bool) and low <= v <= high else None


def village_of(m: dict, ground: dict | None = None) -> dict | None:
    """A village as somebody drew it, or None if anything in it is not right. Whatever else was sent is dropped.
    ``ground``: the land, if it is not one of ours."""
    name, land, homes, crew = _line(m.get("name"), 60), m.get("land"), m.get("homes"), m.get("crew")
    if not name or not isinstance(land, str) or not (land in SITES or ground and ground["id"] == land) or not isinstance(homes, list) or not isinstance(crew, list):
        return None
    if not HOMES[0] <= len(homes) <= HOMES[1] or not CREW[0] <= len(crew) <= CREW[1]:
        return None
    if not all(isinstance(h, dict) and _number(h.get("x"), -REACH, REACH) is not None and _number(h.get("y"), -REACH, REACH) is not None for h in homes):
        return None
    if not all(isinstance(c, dict) and _line(c.get("name"), 40) and _number(c.get("away"), 1, 240) is not None for c in crew):
        return None
    helpers = [{"name": _line(c["name"], 40), "away": round(c["away"]), "pump": c.get("pump") is True} for c in crew]
    if len({c["name"].casefold() for c in helpers}) != len(helpers):  # an alarm tells volunteers apart by their names
        return None
    return {"name": name, "land": land, "homes": [{"n": i, "x": round(h["x"]), "y": round(h["y"])} for i, h in enumerate(homes, 1)], "crew": helpers,
            **({"ground": {k: v for k, v in ground.items() if k not in ("homes", "crew", "script")}} if ground else {})}


def add_accounts(app: FastAPI, cfg, visitor, same_site, limiter, lands: Lands) -> Accounts:
    accounts = Accounts(cfg.accounts_file)
    wrong, wrong_email, wrong_all = limiter(10, 600), limiter(10, 600), limiter(300, 600)
    joined, joined_all = limiter(20, 3600), limiter(300, 3600)
    nobody, busy = secrets.token_bytes(16), asyncio.Semaphore(2)  # hashing takes memory and time, and phone calls run next to it

    async def scramble(password: str, salt: bytes) -> bytes:
        async with busy:
            return await asyncio.to_thread(scrambled, password, salt)

    async def body(request: Request) -> dict:
        raw = b""
        async for part in request.stream():
            raw += part
            if len(raw) > 20_000:
                return {}
        try:
            m = json.loads(raw)
        except ValueError:
            return {}
        return m if isinstance(m, dict) else {}

    def no(why: str, status: int) -> JSONResponse:
        return JSONResponse({"error": why}, status, {"Cache-Control": "no-store"})

    def shown(me: dict | None) -> dict:
        village = me and me["village"] and {k: v for k, v in me["village"].items() if k != "ground"}
        return {"in": True, "name": me["name"], "email": me["email"], "village": village} if me else {"in": False}

    def welcome(request: Request, account: int) -> JSONResponse:
        key = accounts.enter(account)
        answer = JSONResponse(shown(accounts.who(key)), headers={"Cache-Control": "no-store"})
        answer.set_cookie(COOKIE, key, max_age=STAY, httponly=True, samesite="strict", secure=cfg.public_url.startswith("https://") and request.url.hostname not in ("localhost", "127.0.0.1"))
        return answer

    async def right(request: Request, email: str, password) -> int | None | JSONResponse:
        """The account that this email and password open. It takes as long for an email that nobody uses."""
        who = visitor(request)
        if wrong.full(who) or wrong_email.full(email) or wrong_all.full("all"):
            return no("later", 429)
        tries = ((wrong, who), (wrong_email, email), (wrong_all, "all"))
        for limit, key in tries:  # counted before the slow part, so that many tries at once do not slip through
            limit.add(key)
        found, given = accounts.find(email), password if isinstance(password, str) and len(password) <= LONGEST else ""
        hashed = await scramble(given, found[1] if found else nobody)
        if not found or not hmac.compare_digest(hashed, found[2]):
            return None
        for limit, key in tries:
            limit.forgive(key)
        return found[0]

    def weak(password) -> bool:
        return not isinstance(password, str) or not SHORTEST <= len(password) <= LONGEST or len(set(password)) < 4

    @app.get("/api/account")
    async def account(request: Request):
        return JSONResponse(shown(accounts.who(request.cookies.get(COOKIE))), headers={"Cache-Control": "no-store"})

    @app.post("/api/account/signup")
    async def signup(request: Request):
        if not same_site(request):
            return no("off", 404)
        m = await body(request)
        name, email, password = _line(m.get("name"), 60), _line(m.get("email"), 255).lower(), m.get("password")
        for field, bad in (("name", not name), ("email", len(email) > 254 or not EMAIL.fullmatch(email)), ("password", weak(password) or password.lower() == email)):
            if bad:
                return no(field, 400)
        if joined.full(visitor(request)) or joined_all.full("all"):
            return no("later", 429)
        joined.add(visitor(request))
        joined_all.add("all")
        if accounts.find(email):
            return no("taken", 409)
        salt = secrets.token_bytes(16)
        made = accounts.add(name, email, salt, await scramble(password, salt))
        if made is None:
            return no("taken", 409) if accounts.find(email) else no("full", 503)
        return welcome(request, made)

    @app.post("/api/account/login")
    async def login(request: Request):
        if not same_site(request):
            return no("off", 404)
        m = await body(request)
        found = await right(request, _line(m.get("email"), 255).lower(), m.get("password"))
        if isinstance(found, JSONResponse):
            return found
        return welcome(request, found) if found else no("wrong", 403)

    @app.post("/api/account/logout")
    async def logout(request: Request):
        if not same_site(request):
            return no("off", 404)
        accounts.leave(request.cookies.get(COOKIE))
        answer = Response(status_code=204)
        answer.delete_cookie(COOKIE)
        return answer

    @app.post("/api/account/village")
    async def settle(request: Request):
        me = accounts.who(request.cookies.get(COOKIE)) if same_site(request) else None
        if not me:
            return no("out", 401)
        m, ground = await body(request), None
        if isinstance(m.get("land"), str) and m["land"].startswith("@"):
            old = me["village"] or {}
            ground = old.get("ground") if old.get("land") == m["land"] else None
            if not ground:
                try:
                    ground = (await lands.ask(m["land"], visitor(request))).land
                except NoLand as why:
                    return no("land", STATUS[str(why)])
        village = village_of(m, ground)
        if not village:
            return no("village", 400)
        accounts.settle(me["id"], village)
        return JSONResponse(shown({**me, "village": village}), headers={"Cache-Control": "no-store"})

    @app.post("/api/account/password")
    async def password(request: Request):
        key = request.cookies.get(COOKIE)
        me = accounts.who(key) if same_site(request) else None
        if not me:
            return no("out", 401)
        m = await body(request)
        if weak(m.get("new")):
            return no("password", 400)
        found = await right(request, me["email"], m.get("old"))
        if isinstance(found, JSONResponse):
            return found
        if not found:
            return no("wrong", 403)
        salt = secrets.token_bytes(16)
        accounts.lock(found, salt, await scramble(m["new"], salt), keep=key)
        return Response(status_code=204)

    @app.post("/api/account/delete")
    async def delete(request: Request):
        me = accounts.who(request.cookies.get(COOKIE)) if same_site(request) else None
        if not me:
            return no("out", 401)
        found = await right(request, me["email"], (await body(request)).get("password"))
        if isinstance(found, JSONResponse):
            return found
        if not found:
            return no("wrong", 403)
        accounts.remove(found)
        answer = Response(status_code=204)
        answer.delete_cookie(COOKIE)
        return answer

    return accounts


def main(words: list[str]) -> int:
    """For whoever runs the server. The running server sees the change at once."""
    from .config import load
    what, email = words[0] if words else "", words[1].strip().lower() if len(words) > 1 else ""
    if what not in ("list", "reset", "remove") or (what != "list" and not email):
        print((__doc__ or "").split("Whoever runs the server can:")[-1].rstrip())
        return 2
    accounts = Accounts(load().accounts_file)
    try:
        if what == "list":
            for name, mail, village in accounts.db.execute("SELECT name, email, village FROM accounts ORDER BY since"):
                print(f"{mail}  {name}  {json.loads(village)['name'] if village else 'no village yet'}")
            return 0
        found = accounts.find(email)
        if not found:
            print("No account has this email.")
            return 1
        if what == "remove":
            accounts.remove(found[0])
            print("Removed.")
            return 0
        fresh, salt = secrets.token_urlsafe(12), secrets.token_bytes(16)
        accounts.lock(found[0], salt, scrambled(fresh, salt))
        print(f"New password: {fresh}")
        return 0
    finally:
        accounts.close()


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
