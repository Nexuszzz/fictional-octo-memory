"""Accounts: people sign up, draw their village and practise with it. None of that can make a phone ring."""
import json
import sqlite3
import time
from contextlib import suppress
from dataclasses import replace

import pytest
from starlette.testclient import TestClient

from bridge import accounts as module
from bridge.accounts import COOKIE, Accounts, main, village_of
from bridge.app import create_app
from bridge.config import load
from bridge.land import SITES
from bridge.tests.helpers import FAST
from bridge.training import METERS, answers, own

WORD = "smoke over the canal"
ME = {"name": "Wulan", "email": "wulan@example.com", "password": WORD}
VILLAGE = {"name": "Desa Sukamaju", "land": "kalampangan", "homes": [{"x": -400, "y": 60}, {"x": 20, "y": 290}, {"x": 240, "y": 130}, {"x": -150, "y": -110}, {"x": 300, "y": -140}],
           "crew": [{"name": "Wulan", "away": 5, "pump": True}, {"name": "Bagas", "away": 12, "pump": False}]}
LOCAL = replace(FAST, public_url="")  # no https in the test, so no secure cookie


@pytest.fixture
def site():
    with TestClient(create_app(LOCAL)) as s:
        yield s


def joined(s, **change):
    answer = s.post("/api/account/signup", json={**ME, **change})
    assert answer.status_code == 200, answer.text
    return answer


def test_sign_up_draw_a_village_leave_and_come_back(site):
    assert site.get("/api/account").json() == {"in": False}
    assert joined(site, email=" Wulan@Example.com ").json() == {"in": True, "name": "Wulan", "email": "wulan@example.com", "village": None}
    drawn = site.post("/api/account/village", json=VILLAGE).json()["village"]
    assert drawn["name"] == "Desa Sukamaju" and [h["n"] for h in drawn["homes"]] == [1, 2, 3, 4, 5]
    assert site.post("/api/account/logout").status_code == 204
    assert site.get("/api/account").json() == {"in": False}
    assert site.post("/api/account/login", json={"email": "WULAN@example.com", "password": WORD}).json()["village"] == drawn
    assert site.get("/api/account").json()["in"] is True


def test_the_cookie_is_closed_to_scripts_and_only_for_https():
    with TestClient(create_app(FAST), base_url="https://halo.test") as s:
        cookie = joined(s).headers["Set-Cookie"].lower()
        assert "httponly" in cookie and "samesite=strict" in cookie and "secure" in cookie


@pytest.mark.parametrize("change, why", [
    ({"name": "  "}, "name"), ({"name": 5}, "name"), ({"email": "wulan"}, "email"), ({"email": "a@b"}, "email"), ({"email": "a b@example.com"}, "email"), ({"email": "a" * 250 + "@example.com"}, "email"),
    ({"password": "short"}, "password"), ({"password": "aaaaaaaaaa"}, "password"), ({"password": "x1" * 200}, "password"), ({"password": None}, "password"), ({"password": "wulan@example.com"}, "password"),
])
def test_what_is_missing_is_named(site, change, why):
    answer = site.post("/api/account/signup", json={**ME, **change})
    assert answer.status_code == 400 and answer.json() == {"error": why}
    assert site.get("/api/account").json() == {"in": False}


def test_one_account_for_each_email(site):
    joined(site)
    again = site.post("/api/account/signup", json={**ME, "email": "WULAN@EXAMPLE.COM", "password": "another password"})
    assert again.status_code == 409 and again.json() == {"error": "taken"}


def test_a_wrong_password_and_an_unknown_email_look_the_same(site):
    joined(site)
    site.cookies.clear()
    answers_ = [site.post("/api/account/login", content=json.dumps(m)) for m in ({"email": ME["email"], "password": "wrong password"}, {"email": "nobody@example.com", "password": WORD}, {"email": ME["email"]}, {}, {"email": ME["email"], "password": "\ud800"})]
    assert {(a.status_code, a.text) for a in answers_} == {(403, '{"error":"wrong"}')}


def test_guessing_is_stopped_but_signing_in_is_not_counted(site):
    joined(site)
    for _ in range(15):
        assert site.post("/api/account/login", json={"email": ME["email"], "password": WORD}).status_code == 200
    for _ in range(10):
        assert site.post("/api/account/login", json={"email": ME["email"], "password": "wrong password"}).status_code == 403
    assert site.post("/api/account/login", json={"email": ME["email"], "password": WORD}).status_code == 429


def test_other_websites_cannot_use_the_account(site):
    joined(site)
    evil = {"Origin": "https://evil.example"}
    assert site.post("/api/account/signup", json={**ME, "email": "b@example.com"}, headers=evil).status_code == 404
    assert site.post("/api/account/login", json=ME, headers=evil).status_code == 404
    assert site.post("/api/account/village", json=VILLAGE, headers=evil).status_code == 401
    assert site.post("/api/account/delete", json={"password": WORD}, headers=evil).status_code == 401
    assert site.post("/api/account/logout", headers=evil).status_code == 404
    assert site.get("/api/account").json()["in"] is True


@pytest.mark.parametrize("body", [b"", b"[]", b"no json", b"\xff\xfe", b'{"name": "' + b"a" * 30_000 + b'"}'])
def test_nonsense_is_refused(site, body):
    assert site.post("/api/account/signup", content=body).status_code == 400
    assert site.post("/api/account/login", content=body).status_code == 403


@pytest.mark.parametrize("change", [
    {"name": ""}, {"land": "atlantis"}, {"land": None}, {"homes": []}, {"homes": [{"x": 0, "y": 0}] * 2}, {"homes": [{"x": 0, "y": 0}] * 31}, {"homes": [{"x": 0, "y": 5000}] * 3}, {"homes": [{"x": "0", "y": 0}] * 3},
    {"homes": [{"x": float("nan"), "y": 0}] * 3}, {"homes": "all"}, {"crew": []}, {"crew": [{"name": "", "away": 5}]}, {"crew": [{"name": "Joko", "away": 0}]}, {"crew": [{"name": "Joko", "away": 5}, {"name": "joko", "away": 6}]},
    {"crew": [{"name": "Joko", "away": True}]}, {"crew": [5]},
])
def test_a_village_must_make_sense(change):
    assert village_of(VILLAGE) and village_of({**VILLAGE, **change}) is None


def test_a_village_keeps_nothing_it_was_not_asked_for():
    drawn = village_of({**VILLAGE, "phones": ["+6281"], "homes": [{**h, "phones": ["+6281234567890"]} for h in VILLAGE["homes"]], "crew": [{**c, "phones": ["+6281234567890"]} for c in VILLAGE["crew"]]})
    assert "phones" not in json.dumps(drawn) and "+62" not in json.dumps(drawn)


def test_a_new_password_ends_the_other_sessions(site):
    joined(site)
    laptop = site.cookies[COOKIE]
    site.cookies.clear()
    site.post("/api/account/login", json=ME)
    assert site.post("/api/account/password", json={"old": "wrong password", "new": "quite another one"}).status_code == 403
    assert site.post("/api/account/password", json={"old": WORD, "new": "short"}).status_code == 400
    assert site.post("/api/account/password", json={"old": WORD, "new": "quite another one"}).status_code == 204
    assert site.get("/api/account").json()["in"] is True
    site.cookies.clear()
    site.cookies.set(COOKIE, laptop)
    assert site.get("/api/account").json() == {"in": False}
    assert site.post("/api/account/login", json=ME).status_code == 403
    assert site.post("/api/account/login", json={**ME, "password": "quite another one"}).status_code == 200


def test_deleting_an_account_leaves_nothing(tmp_path):
    file = tmp_path / "accounts.db"
    with TestClient(create_app(replace(LOCAL, accounts_file=str(file)))) as s:
        joined(s)
        s.post("/api/account/village", json=VILLAGE)
        assert s.post("/api/account/delete", json={"password": "wrong password"}).status_code == 403
        assert s.post("/api/account/delete", json={"password": WORD}).status_code == 204
        assert s.get("/api/account").json() == {"in": False}
    db = sqlite3.connect(file)
    assert db.execute("SELECT (SELECT COUNT(*) FROM accounts) + (SELECT COUNT(*) FROM sessions)").fetchone() == (0,)
    db.close()


def test_a_restart_keeps_accounts_and_sessions_but_no_password(tmp_path):
    cfg = replace(LOCAL, accounts_file=str(tmp_path / "new folder" / "accounts.db"))
    with TestClient(create_app(cfg)) as s:
        joined(s)
        key = s.cookies[COOKIE]
    raw = (tmp_path / "new folder" / "accounts.db").read_bytes()
    assert WORD.encode() not in raw and key.encode() not in raw
    with TestClient(create_app(cfg)) as s:
        s.cookies.set(COOKIE, key)
        assert s.get("/api/account").json()["name"] == "Wulan"


def test_a_session_ends_by_itself():
    clock = [1000.0]
    a = Accounts(now=lambda: clock[0])
    key = a.enter(a.add("Wulan", "w@example.com", b"s", b"h"))
    assert a.who(key)["name"] == "Wulan" and a.who("") is None and a.who(None) is None and a.who("guess") is None
    clock[0] += module.STAY + 1
    assert a.who(key) is None
    a.close()


def test_a_full_server_says_so(site, monkeypatch):
    monkeypatch.setattr(module, "MOST", 1)
    joined(site)
    assert site.post("/api/account/signup", json={**ME, "email": "b@example.com"}).json() == {"error": "full"}


def test_whoever_runs_the_server_can_help(tmp_path, monkeypatch, capsys):
    file = tmp_path / "accounts.db"
    monkeypatch.setenv("ACCOUNTS_FILE", str(file))
    with TestClient(create_app(replace(LOCAL, accounts_file=str(file)))) as s:
        joined(s)
        assert main(["list"]) == 0 and "wulan@example.com" in capsys.readouterr().out
        assert main(["reset", "Wulan@example.com"]) == 0
        fresh = capsys.readouterr().out.split(": ")[1].strip()
        assert s.get("/api/account").json() == {"in": False}
        assert s.post("/api/account/login", json={**ME, "password": fresh}).status_code == 200
        assert main(["remove", "wulan@example.com"]) == 0 and main(["remove", "wulan@example.com"]) == 1 and main([]) == 2
        assert s.get("/api/account").json() == {"in": False}


def test_the_file_has_a_place_of_its_own_unless_told_otherwise():
    assert load({}).accounts_file.endswith("accounts.db") and load({"ACCOUNTS_FILE": "/data/a.db"}).accounts_file == "/data/a.db"


# ---- practising with it ------------------------------------------------------------------------------------------

def until(ws, test, tries=600):
    for _ in range(tries):
        m = ws.receive_json()
        if test(m):
            return m
    raise AssertionError("never came")


def test_the_desk_opens_ones_own_village_and_finds_the_fire(site):
    joined(site)
    with site.websocket_connect("/desk") as ws:
        ws.send_json({"mode": "own"})
        assert ws.receive_json() == {"type": "locked"}  # nothing drawn yet
    site.post("/api/account/village", json=VILLAGE)
    ws = site.websocket_connect("/desk").__enter__()
    try:
        ws.send_json({"mode": "own", "site": "jambangan"})
        village = ws.receive_json()
        assert (village["name"], village["real"], village["own"], village["site"]) == ("Desa Sukamaju", False, True, "kalampangan")
        assert [(h["x"], h["y"]) for h in village["homes"]] == [(pytest.approx(h["x"]), pytest.approx(h["y"])) for h in VILLAGE["homes"]]
        assert [c["name"] for c in village["crew"]] == ["Wulan", "Bagas"] and all(not who["phones"] for who in village["homes"] + village["crew"])
        assert until(ws, lambda m: m["type"] == "desk")["alarm"] is None  # it waits for its owner
        ws.send_json({"do": "alarm", "node": 3})
        a = until(ws, lambda m: m["type"] == "desk" and m["alarm"] and m["alarm"]["fix"]["sure"] and m["alarm"]["enough"])["alarm"]
        node = next(n for n in village["nodes"] if n["id"] == 3)
        assert ((a["fix"]["x"] - node["x"]) ** 2 + (a["fix"]["y"] - node["y"]) ** 2) ** 0.5 < a["fix"]["radius"] + 40
        assert a["needed"] == 2 and not site.app.state.hub.live
        site.post("/api/account/logout")
        until(ws, lambda m: m["type"] == "locked")
    finally:
        ws.close()
        time.sleep(0.4)
        with suppress(BaseException):
            ws.__exit__(None, None, None)


def test_a_stranger_gets_no_village(site):
    with site.websocket_connect("/desk") as ws:
        ws.send_json({"mode": "own"})
        assert ws.receive_json() == {"type": "locked"}


@pytest.mark.parametrize("land", list(SITES))
@pytest.mark.parametrize("homes", [3, 4, 9])
@pytest.mark.parametrize("crew", [1, 4, 5, 9])
def test_enough_homes_point_and_enough_helpers_come(land, homes, crew):
    site = SITES[land]
    drawn = village_of({"name": "V", "land": land, "homes": [{"x": h["x"] * METERS, "y": h["y"] * METERS} for h in site["homes"][:homes]], "crew": [{"name": f"H{i}", "away": 5 + i, "pump": i == 2} for i in range(crew)]})
    place = own(drawn)
    for node in [None, *(n["id"] for n in site["nodes"])]:
        script = answers(place, node)
        assert sum(s[-1]["is"] == "sees" for s in script["homes"].values()) >= 3
        coming = [n for n, s in script["crew"].items() if s["is"] == "coming"]
        assert len(coming) >= min(4, crew) == place["need"]["people"] and (crew < 3 or "H2" in coming)
