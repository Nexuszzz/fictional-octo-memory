"""The readiness check must not say READY when a judge's call would fail."""
from dataclasses import replace

import httpx
import pytest

from bridge import check as readiness
from bridge.tests.helpers import FAST

CFG = replace(FAST, account_sid="AC1", twilio_number="+15550123456", twiml_app_sid="AP1", daily_minutes=60)
GOOD = {
    "/Accounts/AC1.json": {"status": "active", "type": "Full"},
    "/IncomingPhoneNumbers.json": {"incoming_phone_numbers": [{"voice_url": "https://halo.test/voice", "voice_method": "POST"}]},
    "/Applications/AP1.json": {"voice_url": "https://halo.test/voice"},
    "/Balance.json": {"balance": "80.00", "currency": "USD"},
}


async def look(capsys, **changes):
    answers = {**GOOD, **changes}

    def handler(request):
        assert request.method == "GET"  # it only looks
        path = next((p for p in answers if request.url.path.endswith(p)), None)
        return httpx.Response(200, json=answers[path]) if path and answers[path] is not None else httpx.Response(401)
    say = readiness.Report()
    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as http:
        await readiness.account(CFG, http, say)
    return say.failed, capsys.readouterr().out


async def test_a_good_account_passes(capsys):
    failed, out = await look(capsys)
    assert failed == 0 and "FAIL" not in out and "Addendum" in out


@pytest.mark.parametrize("path, answer, hint", [
    ("/Accounts/AC1.json", {"status": "active", "type": "Trial"}, "trial account"),
    ("/Accounts/AC1.json", {"status": "suspended", "type": "Full"}, "suspended"),
    ("/Accounts/AC1.json", None, "TWILIO_AUTH_TOKEN"),
    ("/IncomingPhoneNumbers.json", {"incoming_phone_numbers": []}, "TWILIO_NUMBER"),
    ("/IncomingPhoneNumbers.json", {"incoming_phone_numbers": [{"voice_url": "https://demo.twilio.com/welcome", "voice_method": "POST"}]}, "A call comes in"),
    ("/IncomingPhoneNumbers.json", {"incoming_phone_numbers": [{"voice_url": "https://halo.test/voice", "voice_method": "GET"}]}, "HTTP POST"),
    ("/Applications/AP1.json", {"voice_url": ""}, "TwiML App"),
    ("/Balance.json", {"balance": "1.20", "currency": "USD"}, "Promo credit ends"),
])
async def test_every_missing_piece_is_named(capsys, path, answer, hint):
    failed, out = await look(capsys, **{path: answer})
    assert failed == 1 and hint in out


async def test_a_small_balance_is_only_a_note(capsys):
    failed, out = await look(capsys, **{"/Balance.json": {"balance": "20.00", "currency": "USD"}})
    assert failed == 0 and "note  The balance is 20.00 USD" in out and "about 61" in out


async def test_no_secret_is_printed(capsys):
    _, out = await look(capsys, **{"/Accounts/AC1.json": None})
    assert CFG.twilio_auth_token not in out
