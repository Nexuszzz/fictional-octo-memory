"""A visitor asks to be called. Because anybody could type anybody's number, most of this is about when Halo must not call."""
import json
import re
from dataclasses import replace
from urllib.parse import parse_qs

import httpx
import pytest
from starlette.testclient import TestClient

from bridge import callme
from bridge.app import create_app
from bridge.callme import plain
from bridge.config import load
from bridge.incident import Status
from bridge.tests.helpers import FAST
from bridge.tests.test_peat import signed, wait

ON = dict(account_sid="AC1", api_key_sid="SK1", api_key_secret="s", twilio_number="+15550123456", call_me=("+1", "+62"))
YOU, OTHER = "+12025550143", "+6281234500001"


class Twilio:
    def __init__(self):
        self.calls, self.answer = [], httpx.Response(201, json={"sid": "CA1"})

    def __call__(self, request):
        self.calls.append({k: v[0] for k, v in parse_qs(request.content.decode()).items()})
        return self.answer


@pytest.fixture
def site(request):
    with TestClient(create_app(replace(FAST, **{**ON, **getattr(request, "param", {})}))) as client:
        client.hub, client.twilio = client.app.state.hub, Twilio()
        client.hub.callme.http = httpx.AsyncClient(transport=httpx.MockTransport(client.twilio))
        yield client


def ask(site, number=YOU, **more):
    return site.post("/api/call-me", json={"number": number, "site": "kalampangan", "lang": "en", **more})


class PickedUp:
    def __init__(self, site, sid="CA1"):
        self.site, self.sid, self.call = site, sid, site.twilio.calls[-1]
        self.xml = signed(site, self.call["Url"], CallSid=sid, From=ON["twilio_number"], To=self.call["To"]).text

    def __enter__(self):
        from bridge.tests.test_peat import SIGN
        self.ws = self.site.websocket_connect("/relay", headers={"X-Twilio-Signature": SIGN("wss://halo.test/relay", {})})
        self.ws.__enter__()
        self.ws.send_json({"type": "setup", "callSid": self.sid, "customParameters": {"ticket": re.search(r'name="ticket" value="([^"]+)"', self.xml)[1]}})
        return self

    def __exit__(self, *_):
        self.ws.__exit__(None, None, None)

    def say(self, text):
        self.ws.send_json({"type": "prompt", "voicePrompt": text, "last": True})

    def hear(self, part):
        for _ in range(30):
            m = self.ws.receive_json()
            if part in m.get("token", "") or part in m.get("handoffData", ""):
                return m
        raise AssertionError(part)


# ---- how people write their number ---------------------------------------------------------------------------

@pytest.mark.parametrize("typed, want", [
    ("+1 (202) 555-0143", YOU), ("202-555-0143", YOU), ("1 202 555 0143", YOU), ("001 202 555 0143", YOU), ("0812-3450-0001", OTHER), ("+62 812 3450 0001", OTHER),
    ("911", ""), ("+1 911", ""), ("+1 123 456 7890", ""), ("hello", ""), ("", ""), ("+62", ""), ("+1202555014x", ""), ("+12025550143,,99", ""),
])
def test_numbers_as_people_type_them(typed, want):
    assert plain(typed, ("+1", "+62")) == want


def test_a_local_number_only_means_something_where_halo_may_call():
    assert plain("0812 3450 0001", ("+1",)) == "" and plain("202 555 0143", ("+62",)) == ""


# ---- the call ------------------------------------------------------------------------------------------------

def test_the_whole_way_from_the_website_to_the_training(site):
    seat = ask(site).json()["seat"]
    call = site.twilio.calls[0]
    assert call["To"] == YOU and call["From"] == ON["twilio_number"] and int(call["TimeLimit"]) <= 400
    with site.websocket_connect("/watch") as page:
        page.send_json({"seat": seat})
        assert page.receive_json() == {"type": "ringing"}
        with PickedUp(site) as phone:
            assert "You asked for this call on our website" in phone.ws.receive_json()["token"]
            home = site.hub.calls["CA1"].incident.homes[4]
            assert home.status == Status.WAITING  # nothing starts before they say yes
            phone.say("Hello?")
            phone.hear("You asked for this call")
            phone.say("who is this?")
            phone.hear("Somebody typed your number into our website")
            phone.hear("Are you ready?")
            phone.say("hold on")
            phone.hear("Take your time")
            phone.say("okay, go ahead")
            assert "Can you see smoke" in phone.hear("You live in house")["token"]
            phone.say("yes, in the south")
            phone.hear("close to your house")
            phone.say("no")
            assert "type" not in phone.hear("Now you lead the crew")["token"]  # they come from the website: no code to type
            live = page.receive_json()
            assert live["type"] == "live" and live["drone"]["you"] == 4


def test_in_indonesian(site):
    ask(site, OTHER, lang="id")
    with PickedUp(site) as phone:
        assert "Anda minta ditelepon" in phone.ws.receive_json()["token"]
        phone.say("siap")
        phone.hear("Apa Anda melihat asap")


@pytest.mark.parametrize("answer", ["no", "wrong number", "I didn't ask for this", "please don't call me"])
def test_after_a_no_the_number_is_left_alone(site, answer):
    ask(site)
    with PickedUp(site) as phone:
        phone.say(answer)
        phone.hear("invited_no")
    signed(site, site.twilio.calls[0]["StatusCallback"], CallSid="CA1", CallStatus="completed")
    r = ask(site)
    assert (r.status_code, r.json()) == (429, {"error": "again"}) and len(site.twilio.calls) == 1
    assert "seat" in ask(site, OTHER).json()  # everybody else can still ask


def test_a_mailbox_gets_no_training(site):
    ask(site)
    with PickedUp(site) as phone:
        phone.say("Hi, please leave a message after the tone.")
        phone.hear("bye")
    assert "CA1" not in site.hub.calls


# ---- when Halo does not call -----------------------------------------------------------------------------------

@pytest.mark.parametrize("site", [{"call_me": ()}, {"api_key_secret": ""}, {"twilio_number": ""}], indirect=True)
def test_it_is_off_without_settings(site):
    assert ask(site).status_code == 404 and site.get("/api/info").json()["callMe"] == [] and site.twilio.calls == []


def test_the_website_knows_which_countries(site):
    assert site.get("/api/info").json()["callMe"] == ["+1", "+62"]


@pytest.mark.parametrize("number, why", [("+447700900123", "country"), ("+18765550143", "country"), ("+19005550143", "country"), ("+15550123456", "number"), ("+62809123456", "country"), ("12", "number")])
def test_other_countries_and_dear_numbers_are_refused(site, number, why):
    r = ask(site, number)
    assert (r.status_code, r.json()["error"]) == (400, why) and site.twilio.calls == []


def test_one_number_is_not_called_over_and_over(site, monkeypatch):
    clock = [1000.0]
    site.hub.callme.now = lambda: clock[0]
    monkeypatch.setattr("bridge.app.Limiter.full", lambda *_: False)  # many visitors with the same victim
    for n in range(callme.PER_NUMBER):
        assert ask(site).status_code == 200
        signed(site, site.twilio.calls[-1]["StatusCallback"], CallSid=f"CA{n}", CallStatus="no-answer")
        assert ask(site).json()["error"] in ("soon", "again")
        clock[0] += callme.GAP + 1
    assert ask(site).json() == {"error": "again"} and len(site.twilio.calls) == callme.PER_NUMBER
    clock[0] += callme.DAY
    assert ask(site).status_code == 200


@pytest.mark.parametrize("site", [{"max_calls": 10}], indirect=True)
def test_one_visitor_cannot_call_the_whole_town(site):
    codes = [ask(site, f"+1202555{n:04d}").status_code for n in range(6)]
    assert codes == [200] * 4 + [429] * 2 and len(site.twilio.calls) == 4


@pytest.mark.parametrize("site", [{"call_me_per_day": 1}], indirect=True)
def test_everybody_together_has_a_limit(site):
    assert ask(site).status_code == 200 and ask(site, OTHER).json() == {"error": "today"}


@pytest.mark.parametrize("site, why", [({"max_calls": 1}, "full"), ({"daily_minutes": 0}, "cap")], indirect=["site"])
def test_it_shares_the_lines_and_minutes_of_the_training(site, why):
    if why == "full":
        ask(site)  # a phone that rings takes a line as well
    r = ask(site, OTHER)
    assert (r.status_code, r.json()["error"]) == (503, why)


def test_another_website_cannot_use_it(site):
    assert site.post("/api/call-me", json={"number": YOU}, headers={"Origin": "https://evil.test"}).status_code == 404
    for body in ("[]", "nonsense", "{}", '{"number": null}'):
        assert site.post("/api/call-me", content=body).status_code == 400
    assert site.twilio.calls == []


@pytest.mark.parametrize("code, why", [(21211, "number"), (21215, "country"), (20003, "failed")])
def test_twilio_may_refuse_too(site, capsys, code, why):
    site.twilio.answer = httpx.Response(400, json={"code": code, "message": f"{YOU} is not allowed"})
    assert ask(site).json() == {"error": why} and site.hub.callme.ringing == 0
    out = capsys.readouterr()
    assert YOU not in out.out + out.err and str(code) in out.out


@pytest.mark.parametrize("status, why", [("busy", "busy"), ("no-answer", "no-answer"), ("failed", "failed"), ("canceled", "failed")])
def test_the_website_says_why_nobody_picked_up(site, status, why):
    seat = ask(site).json()["seat"]
    with site.websocket_connect("/watch") as page:
        page.send_json({"seat": seat})
        assert page.receive_json() == {"type": "ringing"}
        signed(site, site.twilio.calls[0]["StatusCallback"], CallSid="CA1", CallStatus=status)
        assert page.receive_json() == {"type": "missed", "why": why}
    wait(lambda: site.hub.room() == "")  # the line is free again


def test_only_twilio_can_answer_and_only_once(site):
    ask(site)
    url = site.twilio.calls[0]["Url"]
    assert site.post(url.removeprefix("https://halo.test"), data={"CallSid": "CA1"}).status_code == 403
    assert signed(site, "https://halo.test/voice/me?key=guess", CallSid="CA1").status_code == 403
    assert "ConversationRelay" in signed(site, url, CallSid="CA1").text
    assert signed(site, url, CallSid="CA2").status_code == 403


def test_nobody_can_pretend_to_be_invited(site):
    form = {"CallSid": "CA1", "From": "invited:guess"}
    assert signed(site, "https://halo.test/voice", **form).status_code == 403


def test_the_number_is_not_kept(site):
    ask(site)
    kept = site.hub.callme
    assert YOU not in repr(kept.asked) + repr(kept._calls) + json.dumps([c.events for c in site.hub.calls.values()])


def test_settings(monkeypatch):
    monkeypatch.setenv("CALL_ME", "+1, +62")
    assert load().call_me == ("+1", "+62")
    monkeypatch.setenv("CALL_ME", "everywhere")
    with pytest.raises(SystemExit):
        load()
