"""The web server from the outside: Twilio, the Android app and the website."""
import json
import re
import time
from dataclasses import replace

import pytest
from starlette.testclient import TestClient
from starlette.websockets import WebSocketDisconnect
from twilio.request_validator import RequestValidator

from bridge.app import create_app
from bridge.config import load
from bridge.tests.helpers import FAST, OWNER

SIGN = RequestValidator(FAST.twilio_auth_token).compute_signature


@pytest.fixture
def site(request):
    with TestClient(create_app(replace(FAST, **getattr(request, "param", {})))) as client:
        client.watchers = []
        yield client
        for ws in client.watchers:
            ws.__exit__(None, None, None)


def ring(site, sid="CA1", caller="+15550001111", **extra):
    form = {"CallSid": sid, "From": caller, "To": "+15559990000", **extra}
    return site.post("/voice", data=form, headers={"X-Twilio-Signature": SIGN("https://halo.test/voice", form)})


def ticket(answer):
    return re.search(r'name="ticket" value="([^"]+)"', answer.text)[1]


class Line:
    """A call over the real WebSocket."""

    def __init__(self, site, sid="CA1", caller="+15550001111", leader=True, **extra):
        self.leader = leader
        self.site, self.sid, self.ticket = site, sid, ticket(ring(site, sid, caller, **extra))

    def __enter__(self):
        self.ws = self.site.websocket_connect("/relay", headers={"X-Twilio-Signature": SIGN("wss://halo.test/relay", {})})
        self.ws.__enter__()
        self.ws.send_json({"type": "setup", "sessionId": "VX1", "callSid": self.sid, "from": "+1000", "customParameters": {"ticket": self.ticket}})
        self.greeting = [self.ws.receive_json() for _ in range(4)]
        if self.call.talk and self.leader:
            self.call.talk.done = True
        return self

    def __exit__(self, *_):
        self.ws.__exit__(None, None, None)

    @property
    def call(self):
        return self.site.app.state.hub.calls[self.sid]

    def say(self, text):
        self.ws.send_json({"type": "prompt", "voicePrompt": text, "lang": "en-US", "last": True})

    def hear(self, part):
        for _ in range(50):
            m = self.ws.receive_json()
            if part in m.get("token", ""):
                return m
        raise AssertionError(part)


def wait(test, seconds=4):
    end = time.monotonic() + seconds
    while not test():
        assert time.monotonic() < end, "timed out"
        time.sleep(0.01)


def test_the_answer_to_a_call(site):
    xml = ring(site).text
    for part in ('url="wss://halo.test/relay"', 'dtmfDetection="true"', 'interruptible="any"', 'reportInputDuringAgentSpeech="any"', 'partialPrompts="true"',
                 'applicationReconnect="true"', 'echoPromptFiltering="false"', '<Language code="en-US"', '<Language code="id-ID"', 'action="https://halo.test/voice/ended"'):
        assert part in xml, part


def test_unsigned_requests_are_refused(site):
    form = {"CallSid": "CA1", "From": OWNER}
    assert site.post("/voice", data=form).status_code == 403
    assert site.post("/voice", data=form, headers={"X-Twilio-Signature": SIGN("https://evil.test/voice", form)}).status_code == 403
    assert site.post("/voice/ended", data=form).status_code == 403
    with pytest.raises(WebSocketDisconnect):
        with site.websocket_connect("/relay") as ws:
            ws.receive_json()


def test_a_ticket_opens_one_session(site):
    with Line(site) as line:
        assert "This is Halo" in line.greeting[0]["token"]
        for setup in ({"callSid": "CA1", "customParameters": {"ticket": line.ticket}}, {"callSid": "CA1", "customParameters": {"ticket": "x"}, "connectionType": "reconnect"}, {"callSid": "CA2"}):
            with site.websocket_connect("/relay", headers={"X-Twilio-Signature": SIGN("wss://halo.test/relay", {})}) as ws:
                ws.send_json({"type": "setup", **setup})
                with pytest.raises(WebSocketDisconnect):
                    ws.receive_json()


@pytest.mark.parametrize("site, wrong", [({}, True), ({"ticket_seconds": 0}, False)], indirect=["site"])
def test_a_wrong_or_old_ticket_opens_nothing(site, wrong):
    real = ticket(ring(site))
    with site.websocket_connect("/relay", headers={"X-Twilio-Signature": SIGN("wss://halo.test/relay", {})}) as ws:
        ws.send_json({"type": "setup", "callSid": "CA1", "customParameters": {"ticket": "guess" if wrong else real}})
        with pytest.raises(WebSocketDisconnect):
            ws.receive_json()
    assert not site.app.state.hub.calls


@pytest.mark.parametrize("site", [{"drop_grace": 5}], indirect=True)
def test_twilio_may_reconnect(site):
    with Line(site) as line:
        line.say("take off")
        line.hear("Done.")
        call = line.call
    with site.websocket_connect("/relay", headers={"X-Twilio-Signature": SIGN("wss://halo.test/relay", {})}) as ws:
        ws.send_json({"type": "setup", "callSid": "CA1", "connectionType": "reconnect", "reconnectAttempt": 1, "customParameters": {"ticket": line.ticket}})
        assert ws.receive_json()["type"] == "language" and "back" in ws.receive_json()["token"]
        assert line.call is call and call.airborne


def test_a_lost_line_ends_on_the_ground(site):
    with Line(site) as line:
        line.say("take off")
        line.hear("Done.")
        call = line.call
        assert call.airborne
    wait(lambda: not call.airborne)


def test_twilio_reports_the_end(site):
    with Line(site) as line:
        line.say("take off")
        line.hear("Done.")
        call = line.call
        form = {"CallSid": "CA1", "CallStatus": "completed", "SessionStatus": "completed"}
        r = site.post("/voice/ended", data=form, headers={"X-Twilio-Signature": SIGN("https://halo.test/voice/ended", form)})
        assert "<Hangup" in r.text
        wait(lambda: call.ended.is_set())
        assert not call.airborne


def test_goodbye_is_spoken_by_twilio_in_the_right_language(site):
    form = {"CallSid": "CA9", "SessionStatus": "ended", "HandoffData": '{"say":"bye_time","lang":"id"}'}
    r = site.post("/voice/ended", data=form, headers={"X-Twilio-Signature": SIGN("https://halo.test/voice/ended", form)})
    assert 'language="id-ID"' in r.text and "Lima menit" in r.text


@pytest.mark.parametrize("site", [{"max_calls": 1}], indirect=True)
def test_only_so_many_calls_at_once(site):
    with Line(site):
        r = ring(site, "CA2")
        assert "ConversationRelay" not in r.text and "lines are busy" in r.text and "<Hangup" in r.text


@pytest.mark.parametrize("site", [{"daily_minutes": 1}], indirect=True)
def test_the_daily_cap(site):
    with Line(site):
        assert "training time for today" in ring(site, "CA2").text


def test_the_cap_survives_a_restart(tmp_path):
    cfg = replace(FAST, daily_minutes=1, usage_file=str(tmp_path / "usage.json"))
    with TestClient(create_app(cfg)) as site:
        with Line(site) as line:
            call = line.call
            line.say("goodbye")
            wait(lambda: call.ended.is_set())
    with TestClient(create_app(cfg)) as site:
        assert "training time for today" in ring(site).text


# ---- the website ------------------------------------------------------------------------------------------

def watch(site, **ask):
    ws = site.websocket_connect("/watch")
    ws.__enter__()
    site.watchers.append(ws)
    ws.send_json(ask)
    return ws


def test_a_code_shows_its_own_call_and_no_phone_number(site):
    with Line(site, "CA1", "+15550001111") as one, Line(site, "CA2", "+15552223333") as two:
        one.say("take off, my number is +1 555 000 1111")
        two.say("go up a bit")
        two.hear("Done.")
        ws = watch(site, code=two.call.code)
        everything = ""
        for _ in range(4):
            m = ws.receive_json()
            assert m["type"] == "live" and m["drone"]["mode"] == "training"
            everything += json.dumps(m)
        assert "go up a bit" in everything and "my number" not in everything
        assert "2223333" not in everything and "0001111" not in everything and "CA2" not in everything
        ws = watch(site, code=one.call.code)
        assert "[number]" in json.dumps(ws.receive_json()) and "0001111" not in json.dumps(ws.receive_json())


def test_codes_are_guess_proof(site):
    with Line(site) as line:
        wrong = f"{(int(line.call.code) + 1) % 10000:04d}"
        for _ in range(12):
            assert watch(site, code=wrong).receive_json() == {"type": "unknown"}
        assert watch(site, code=line.call.code).receive_json() == {"type": "wait"}


def test_a_code_dies_with_its_call(site):
    with Line(site) as line:
        code, call = line.call.code, line.call
        ws = watch(site, code=code)
        assert ws.receive_json()["type"] == "live"
        line.say("goodbye")
        wait(lambda: call.ended.is_set())
        while (m := ws.receive_json())["type"] == "live":
            pass
        assert m["type"] == "ended"
        assert watch(site, code=code).receive_json() == {"type": "unknown"}


def test_the_viewer_can_land_only_their_own_training_drone(site):
    with Line(site, "CA1") as one, Line(site, "CA2") as two:
        for line in (one, two):
            line.say("take off")
            line.hear("Done.")
        ws = watch(site, code=one.call.code)
        ws.send_json({"type": "takeoff"})
        ws.send_json({"type": "real", "pin": "4826"})
        ws.send_json({"type": "land"})
        wait(lambda: not one.call.airborne)
        assert two.call.airborne and not one.call.real


def test_a_browser_caller_sees_their_flight_without_typing_a_code(site):
    with Line(site, "CA1", "client:guest-1", seat="s" * 32):
        assert watch(site, seat="s" * 32).receive_json()["type"] == "live"
        site.app.state.hub.calls["CA1"].code = None  # what switching to the real drone does
        assert site.app.state.hub.watched(seat="s" * 32) is None


def test_other_sites_cannot_watch(site):
    with pytest.raises(WebSocketDisconnect):
        with site.websocket_connect("/watch", headers={"Origin": "https://evil.test"}) as ws:
            ws.receive_json()


BROWSER = {"account_sid": "AC" + "0" * 32, "api_key_sid": "SK" + "0" * 32, "api_key_secret": "s" * 32, "twiml_app_sid": "AP" + "0" * 32}


def test_browser_calls_are_off_without_settings(site):
    assert site.get("/api/info").json() == {"number": "", "browserCalls": False, "callMe": []}
    assert site.post("/api/browser-call").status_code == 404


@pytest.mark.parametrize("site", [BROWSER], indirect=True)
def test_browser_tokens_reach_our_app_and_nothing_else(site):
    import base64
    r = site.post("/api/browser-call").json()
    body = r["token"].split(".")[1]
    grants = json.loads(base64.urlsafe_b64decode(body + "=" * (-len(body) % 4)))["grants"]
    assert grants["voice"] == {"outgoing": {"application_sid": BROWSER["twiml_app_sid"]}} or grants["voice"].get("incoming", {}).get("allow") in (None, False)
    assert len(r["seat"]) >= 32
    assert [site.post("/api/browser-call").status_code for _ in range(6)][-1] == 429


# ---- the Android app --------------------------------------------------------------------------------------

def test_the_app_needs_its_token(site):
    for headers in ({}, {"Authorization": "Bearer " + "x" * 32}, {"Authorization": "Bearer "}):
        with pytest.raises(WebSocketDisconnect):
            with site.websocket_connect("/drone", headers=headers) as ws:
                ws.receive_json()


def test_the_app_hears_a_beat_every_second(site):
    with site.websocket_connect("/drone", headers={"Authorization": "Bearer " + "d" * 32}) as ws:
        assert ws.receive_json() == ws.receive_json() == {"type": "beat"}


def test_a_real_flight_over_both_sockets(site):
    with site.websocket_connect("/drone", headers={"Authorization": "Bearer " + "d" * 32}) as app, Line(site, "CA1", OWNER) as line:
        def state(**changes):
            app.send_json({"type": "state", "sim": False, "connected": True, "armed": True, "airborne": False, "height": 0, "battery": 80, "status": "", **changes})

        def command():
            while (m := app.receive_json())["type"] == "beat":
                state()
            return m
        state()
        wait(lambda: site.app.state.hub.app.connected)
        for key in "*4826#":
            line.ws.send_json({"type": "dtmf", "digit": key})
        line.hear("operator allows this flight")
        line.say("take off")
        m = command()
        assert m["type"] == "do" and m["cmd"] == "takeoff"
        state(airborne=True, height=80)
        app.send_json({"type": "done", "id": m["id"], "ok": True, "why": ""})
        line.hear("Done.")
        line.say("look")
        m = command()
        app.send_json({"type": "done", "id": m["id"], "ok": True, "why": "", "age": 40})
        app.send_bytes(b"\xff\xd8\xff" + b"0" * 100)
        line.hear("no vision service")
        line.say("land")
        m = command()
        assert m["cmd"] == "land"
        state(armed=False)
        app.send_json({"type": "done", "id": m["id"], "ok": True, "why": ""})
        line.hear("on the ground")


def test_settings_are_checked():
    for bad in ({"PUBLIC_URL": "http://x"}, {"REAL_PIN": "12"}, {"LLM_PROVIDER": "other"}):
        with pytest.raises(SystemExit):
            load(bad)
    cfg = load({"REAL_CALLERS": "+62 812-3456-7890, ", "REAL_PIN": "482600", "LLM_PROVIDER": "gemini", "GEMINI_API_KEY": "secret-key", "DRONE_TOKEN": "secret-token"})
    assert cfg.callers == {OWNER} and cfg.ai
    assert not any(s in repr(cfg) for s in ("secret", "482600", "0812", "8123"))
