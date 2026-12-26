"""Admin mode: the desk helps the duty officer, keeps strangers out and never becomes a way to dial or to fly."""
import json
import time
from contextlib import suppress
from dataclasses import replace

import httpx
import pytest
from starlette.testclient import TestClient
from starlette.websockets import WebSocketDisconnect

from bridge.app import create_app
from bridge.config import load
from bridge.hearing import Heard
from bridge.incident import Status, Way
from bridge.tests.helpers import FAST, FakeBrain
from bridge.tests.test_peat import ALARM, LIST, Answered, Twilio, call_to, wait

PASSWORD = "a long admin password"


OPEN = []


def hang_up():
    """The test server waits for open desks, so close them all."""
    for ws in OPEN:
        ws.close()
    time.sleep(0.4)
    while OPEN:
        with suppress(BaseException):
            OPEN.pop().__exit__(None, None, None)


def desk(site, mode="training"):
    ws = site.websocket_connect("/desk").__enter__()
    OPEN.append(ws)
    ws.send_json({"mode": mode})
    return ws


def until(ws, test, tries=400):
    for _ in range(tries):
        m = ws.receive_json()
        if test(m):
            return m
    raise AssertionError("never came")


def alarm(**want):
    return lambda m: m["type"] == "desk" and m["alarm"] and all(m["alarm"][k] == v for k, v in want.items())


@pytest.fixture
def site():
    with TestClient(create_app(FAST, FakeBrain(heard=Heard("sees", Way("place", "mosque"))))) as s:
        yield s
        hang_up()


@pytest.fixture
def post(tmp_path):
    """A real village with an admin password, and a pretend Twilio."""
    (tmp_path / "village.json").write_text(json.dumps(LIST))
    cfg = replace(FAST, account_sid="AC1", api_key_sid="SK1", api_key_secret="s", twilio_number="+15550123456", alarm_token="a" * 32, village_file=str(tmp_path / "village.json"),
                  admin_password=PASSWORD, calls_per_second=50, language="en")
    with TestClient(create_app(cfg)) as s:
        s.twilio, s.hub = Twilio(), s.app.state.hub
        s.hub.dialer.http = httpx.AsyncClient(transport=httpx.MockTransport(s.twilio))
        yield s
        hang_up()


def sign_in(s, password=PASSWORD):
    """The cookie is only for https, which the test client is not, so it is carried over by hand."""
    answer = s.post("/api/admin/login", json={"password": password})
    if answer.status_code == 200:
        s.headers["Cookie"] = answer.headers["Set-Cookie"].split(";")[0]
    return answer


# ---- training: open to everyone --------------------------------------------------------------------------------

def test_a_whole_training_alarm_from_the_desk(site):
    ws = desk(site)
    village = ws.receive_json()
    assert village["real"] is False and len(village["homes"]) == 9 and not any(p for h in village["homes"] for p in h["phones"])
    assert ws.receive_json()["alarm"] is None
    ws.send_json({"do": "alarm", "node": 2})
    journal = []
    until(ws, lambda m: m["alarm"] and (journal.extend(m["alarm"]["journal"]) or m["alarm"]["enough"] and m["alarm"]["fix"]["sure"]))
    kinds = [j["what"] for j in journal]
    assert kinds[0] == "alarm" and {"call", "saw", "crew", "fix", "enough"} <= set(kinds)
    ws.send_json({"do": "tell", "text": "bring masks"})
    until(ws, lambda m: m["alarm"]["messages"] == ["bring masks"] and any(c["told"] for c in m["alarm"]["crew"]))
    ws.send_json({"do": "over"})  # without being sure, nothing ends
    ws.send_json({"do": "over", "sure": True})
    assert until(ws, alarm(over=True))["alarm"]["fire"] is None


def test_every_desk_has_its_own_village(site):
    one, two = desk(site), desk(site)
    one.send_json({"do": "alarm"})
    until(one, alarm(over=False))
    one.send_json({"do": "wind", "from": 90})
    until(one, lambda m: m.get("wind") == 90)
    two.receive_json()
    m = two.receive_json()
    assert m["alarm"] is None and m["wind"] == 225


@pytest.mark.parametrize("m", [{"do": "takeoff"}, {"do": "call", "phone": "+15550009999"}, {"do": "alarm", "node": "2; drop"}, {"do": "wind", "from": "north"}, {"do": "wind", "from": True}, {"do": ["over"]}, [], {}])
def test_unknown_wishes_change_nothing_or_start_a_plain_alarm(site, m):
    ws = desk(site)
    ws.send_json(m)
    ws.receive_json()
    states = [ws.receive_json() for _ in range(2)]
    assert states[-1]["wind"] == 225 and (states[-1]["alarm"] is None or states[-1]["alarm"]["node"] is None)


def test_the_ear_can_be_tried(site):
    ws = desk(site)
    ws.send_json({"do": "hear", "text": "something grey over the mosque"})
    m = until(ws, lambda m: m["type"] == "ear")
    assert m["facts"] == ["smoke", "toward the mosque"] and m["seconds"] >= 0


def test_without_a_model_the_ear_says_so():
    with TestClient(create_app(FAST)) as s:
        ws = desk(s)
        ws.send_json({"do": "hear", "text": "smoke"})
        assert until(ws, lambda m: m["type"] == "ear")["why"] == "no model"
        hang_up()


# ---- the real village: only with the password --------------------------------------------------------------------

def test_the_real_desk_is_locked_without_the_password(post):
    assert desk(post, "real").receive_json() == {"type": "locked"}
    for wrong in ("", "admin", PASSWORD + "x"):
        assert sign_in(post, wrong).status_code == 403
    post.headers["Cookie"] = "halo_admin=guessed"
    assert desk(post, "real").receive_json() == {"type": "locked"} and post.get("/api/admin/me").json() == {"set": True, "in": False}


def test_passwords_cannot_be_guessed_quickly(post):
    codes = [sign_in(post, f"guess {n}").status_code for n in range(8)]
    assert codes == [403] * 5 + [429] * 3 and sign_in(post).status_code == 429


def test_without_a_password_there_is_no_real_desk(site):
    assert site.get("/api/admin/me").json() == {"set": False, "in": False}
    assert sign_in(site, "").status_code == 404 and desk(site, "real").receive_json() == {"type": "locked"}


def test_the_cookie_is_well_kept(post):
    cookie = sign_in(post).headers["Set-Cookie"].lower()
    assert "httponly" in cookie and "secure" in cookie and "samesite=strict" in cookie and PASSWORD not in cookie


def test_a_real_drill_calls_the_list_and_everybody_hears_that_it_is_a_drill(post):
    assert sign_in(post).status_code == 200
    ws = desk(post, "real")
    village = ws.receive_json()
    text = json.dumps(village)
    assert village["real"] and "+1555" not in text and "\\u2022\\u2022\\u2022 030" in text  # only the last three digits
    ws.send_json({"do": "alarm", "drill": True, "confirmed": True})
    until(ws, alarm(drill=True, confirmed=True))
    with Answered(post, call_to(post, "+15550000030"), "CA3") as joko:
        assert joko.hear() == "This is only a drill." and "Can you come" in joko.hear()
        m = until(ws, lambda m: m["alarm"] and m["alarm"].get("calls"))
        assert m["alarm"]["calls"][0]["who"] == "Joko" and "0000030" not in json.dumps(m)
        joko.say("yes, in five minutes")
        until(ws, lambda m: any(c["name"] == "Joko" and c["status"] == "coming" for c in m["alarm"]["crew"]))
    ws.send_json({"do": "over", "sure": True})
    until(ws, lambda m: m["alarm"] is None)
    assert post.hub.live is None


def test_a_real_sign_ends_a_drill_and_a_drill_never_replaces_an_alarm(post):
    sign_in(post)
    ws = desk(post, "real")
    ws.send_json({"do": "alarm", "drill": True})
    until(ws, alarm(drill=True))
    post.post("/alarm", json={"node": None}, headers=ALARM)
    until(ws, alarm(drill=False))
    ws.send_json({"do": "alarm", "drill": True})
    assert until(ws, alarm(over=False))["alarm"]["drill"] is False


def test_signing_out_closes_the_open_desk(post):
    sign_in(post)
    ws = desk(post, "real")
    until(ws, lambda m: m["type"] == "desk")
    assert post.post("/api/admin/logout").status_code == 204
    until(ws, lambda m: m["type"] == "locked")


def test_the_desk_only_dials_the_list_and_never_flies(post):
    sign_in(post)
    ws = desk(post, "real")
    for m in ({"do": "alarm", "phone": "+15559999999", "confirmed": True}, {"do": "more"}, {"do": "takeoff"}, {"do": "fly", "cmd": "forward 100"}):
        ws.send_json(m)
    wait(lambda: len(post.twilio.calls) >= 3)
    listed = {p for x in (*LIST["homes"], *LIST["crew"]) for p in x["phones"]}
    assert set(post.twilio.rung) <= listed and post.hub.app.pose.battery == 0


def test_other_websites_cannot_open_the_desk(post):
    sign_in(post)
    with pytest.raises(WebSocketDisconnect), post.websocket_connect("/desk", headers={"Origin": "https://evil.example"}) as ws:
        ws.send_json({"mode": "real"})
        ws.receive_json()
    assert post.post("/api/admin/login", json={"password": PASSWORD}, headers={"Origin": "https://evil.example"}).status_code == 404


def test_a_short_password_is_refused():
    with pytest.raises(SystemExit):
        load({"ADMIN_PASSWORD": "short"})
    assert load({"ADMIN_PASSWORD": PASSWORD}).admin_password == PASSWORD and PASSWORD not in repr(load({"ADMIN_PASSWORD": PASSWORD}))


def test_the_journal_tells_the_story_in_order(site):
    ws = desk(site)
    ws.send_json({"do": "alarm"})
    journal = []
    until(ws, lambda m: m["type"] == "desk" and m["alarm"] and (journal.extend(m["alarm"]["journal"]) or len(journal) > 12))
    assert [j["at"] for j in journal] == sorted(j["at"] for j in journal)
    saw = next(j for j in journal if j["what"] == "saw" and j["status"] == Status.SEES.value)
    assert saw["who"].startswith("House") and 0 <= saw["toward"] < 360
