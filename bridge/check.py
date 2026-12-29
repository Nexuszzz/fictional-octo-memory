"""Is everything ready for the judges? Run this with the same settings as the server, best from another computer:

    python -m bridge.check

It uses the public address, plays one short training call over the internet the way Twilio does, and looks at the
Twilio account. It dials nobody and changes nothing. Exit code 0 means ready.
"""
from __future__ import annotations

import asyncio
import json
import re
import sys
import time
import uuid

import httpx
import websockets
from twilio.request_validator import RequestValidator

from . import exam, land
from .brain import Brain, BrainError
from .config import Config, load

JUDGING_DAYS = 13  # 4 to 16 February 2027
PER_MINUTE = 0.0785  # US$: ConversationRelay 0.07 plus an incoming call to a US local number 0.0085, December 2026


class Report:
    def __init__(self):
        self.failed = 0

    def __call__(self, ok: bool | None, what: str, fix: str = "") -> bool:
        """``ok`` None: works without it, but worth knowing."""
        print(("  ok    " if ok else "  note  " if ok is None else "  FAIL  ") + what + (f"\n          -> {fix}" if fix and not ok else ""), flush=True)
        self.failed += ok is False
        return bool(ok)


async def server(cfg: Config, http: httpx.AsyncClient, say: Report) -> None:
    print("The server, seen from the internet")
    try:
        r = await http.get(cfg.public_url + "/healthz")
        if not say(r.status_code == 200 and r.json().get("ok") is True, f"{cfg.public_url} answers", "Start the server, and check the domain and its certificate."):
            return
    except (httpx.HTTPError, ValueError) as error:
        say(False, f"{cfg.public_url} answers", f"{type(error).__name__}. Start the server, and check the domain and its certificate.")
        return
    page = (await http.get(cfg.public_url + "/")).text
    say("Halo" in page, "The website is there", "Run npm --prefix web run build, or use the Docker image.")
    info = (await http.get(cfg.public_url + "/api/info")).json()
    say(bool(info.get("number")), "The website shows the phone number", "Set TWILIO_NUMBER.")
    say(True if info.get("browserCalls") else None, "Calls from the browser" + ("" if info.get("browserCalls") else " are off"), "Judges outside the US need them: set the API key and TWILIO_TWIML_APP_SID.")
    calls = ", ".join(info.get("callMe") or [])
    say(True if calls else None, f"\"Call me\" on the website rings phones in {calls}" if calls else "\"Call me\" on the website is off",
        "Judges can let Halo phone them: set CALL_ME, for example to +1, and the API key.")

    sign = RequestValidator(cfg.twilio_auth_token).compute_signature
    form = {"CallSid": "CA" + uuid.uuid4().hex, "From": "+15550000000", "To": cfg.twilio_number or "+15550000001"}
    r = await http.post(cfg.public_url + "/voice", data=form, headers={"X-Twilio-Signature": sign(cfg.public_url + "/voice", form)})
    ticket = re.search(r'name="ticket" value="([^"]+)"', r.text)
    if not say(r.status_code == 200 and ticket is not None, "It accepts a call", "TWILIO_AUTH_TOKEN and PUBLIC_URL must be the same here and on the server." if r.status_code == 403 else "All lines are busy, or the daily minutes are used up."):
        return
    relay = cfg.public_url.replace("https", "wss", 1) + "/relay"
    try:
        async with websockets.connect(relay, additional_headers={"X-Twilio-Signature": sign(relay, {})}, open_timeout=10) as ws:
            async def hear(part: str) -> None:
                async with asyncio.timeout(10):
                    while part not in json.loads(await ws.recv()).get("token", ""):
                        pass

            async def tell(text: str) -> None:
                await ws.send(json.dumps({"type": "prompt", "voicePrompt": text, "last": True}))

            await ws.send(json.dumps({"type": "setup", "callSid": form["CallSid"], "customParameters": {"ticket": ticket[1]}}))
            await hear("Can you see smoke")
            await tell("yes, behind the old tree")
            await hear("close to your house")
            await tell("no")
            await hear("Now you lead the crew")
            began = time.perf_counter()
            await tell("where is the fire?")
            await hear("house")
            took = (time.perf_counter() - began) * 1000
            await tell("goodbye")
        say(True, f"A whole training call works over the internet ({took:.0f} ms per answer, from here)")
    except (OSError, TimeoutError, websockets.WebSocketException, ValueError) as error:
        say(False, "A whole training call works over the internet", f"{type(error).__name__}. The host or its proxy must allow WebSockets on /relay.")


async def account(cfg: Config, http: httpx.AsyncClient, say: Report) -> None:
    print("The Twilio account")
    if not say(bool(cfg.account_sid and cfg.twilio_number), "Account and number are set", "Set TWILIO_ACCOUNT_SID and TWILIO_NUMBER."):
        return
    base, auth = f"https://api.twilio.com/2010-04-01/Accounts/{cfg.account_sid}", (cfg.account_sid, cfg.twilio_auth_token)

    async def get(path: str, **query) -> dict:
        r = await http.get(base + path, auth=auth, params=query)
        r.raise_for_status()
        return r.json()

    try:
        a = await get(".json")
    except httpx.HTTPError:
        say(False, "The account can be read", "Check TWILIO_ACCOUNT_SID and TWILIO_AUTH_TOKEN.")
        return
    say(a.get("status") == "active", "The account is active", "Look into the Twilio Console: it may be suspended.")
    say(a.get("type") == "Full", "The account is upgraded", "ConversationRelay does not work on a trial account. Add a payment method.")
    numbers = (await get("/IncomingPhoneNumbers.json", PhoneNumber=cfg.twilio_number)).get("incoming_phone_numbers", [])
    if say(bool(numbers), "The number belongs to this account", "Check TWILIO_NUMBER, in the form +15550123456."):
        n = numbers[0]
        say(n.get("voice_url") == cfg.public_url + "/voice" and n.get("voice_method") == "POST", "Calls to the number reach this server", f"Set 'A call comes in' of the number to: Webhook, {cfg.public_url}/voice, HTTP POST.")
    if cfg.twiml_app_sid:
        try:
            app = await get(f"/Applications/{cfg.twiml_app_sid}.json")
            say(app.get("voice_url") == cfg.public_url + "/voice", "Calls from the browser reach this server", f"Set the Voice URL of the TwiML App to {cfg.public_url}/voice.")
        except httpx.HTTPError:
            say(False, "The TwiML App exists", "Check TWILIO_TWIML_APP_SID.")
    if cfg.call_me:
        say(None, "Whether Twilio lets you call " + " and ".join(cfg.call_me) + " cannot be read", "In the Console, open Voice > Settings > Geo permissions and allow these countries and no others.")
    if cfg.village_file:
        say(True if cfg.leaders else None, "A resident in danger is connected to a crew leader" if cfg.leaders else "Nobody is on call for a resident in danger", "Set LEADERS. Without them Halo only says what to do and marks the house.")
    try:
        money = await get("/Balance.json")
        balance, need = float(money["balance"]), cfg.daily_minutes * PER_MINUTE * JUDGING_DAYS
        say(balance >= 5 and (True if balance >= need else None), f"The balance is {balance:.2f} {money.get('currency', '')}",
            f"All judging days at the full limit of {cfg.daily_minutes:.0f} minutes a day would cost about {need:.0f}. Promo credit ends with the deadline, so add your own, or lower DAILY_MINUTES.")
    except (httpx.HTTPError, KeyError, ValueError):
        say(None, "The balance cannot be read", "Look it up in the Console. Judges call until 16 February.")
    say(None, "Voice settings cannot be read from outside", "In the Console, switch on the Predictive and Generative AI/ML Features Addendum. Without it every call fails.")


async def helper(cfg: Config, say: Report) -> None:
    print("The AI model")
    if not cfg.ai:
        say(None, "No model is set", "The hackathon asks for an AI model behind the voice, and without it Halo only knows plain answers. Set LLM_PROVIDER=local; compose.yaml brings the model.")
        return
    brain = Brain(cfg)
    try:
        try:
            async with asyncio.timeout(40):
                good, count, median = await exam.run(brain, few=True)
            say(good >= count - 1 and median <= cfg.llm_timeout, f"It understands how people talk ({good} of {count} sentences, {median:.1f} s each)", "Run python -m bridge.exam to see them all, then try another LLM_MODEL.")
        except (BrainError, TimeoutError) as error:
            say(False, "It understands how people talk", f"{error or type(error).__name__}. Check the key, its quota and LLM_MODEL ({brain.model}).")
        if not brain.eyes:
            say(None, "This model cannot see", "People watch the drone's camera in the control room instead. A second model with eyes is optional: see VISION_URL.")
        for name, ask in (("It turns a wish into a flight", _decide), *((("It describes a picture", _see),) if brain.eyes else ())):
            began = time.perf_counter()
            try:
                async with asyncio.timeout(20):
                    await ask(brain)
                took = time.perf_counter() - began
                say(True if took <= cfg.llm_timeout * (4 if ask is _see else 1) else None, f"{name} ({took:.1f} s until the first words)", f"Slower than {cfg.llm_timeout:.0f} s: callers hear that the helper is slow. Try a faster LLM_MODEL.")
            except (BrainError, TimeoutError) as error:
                say(False, name, f"{error or type(error).__name__}. Check the key, its quota and LLM_MODEL ({brain.model}).")
    finally:
        await brain.close()


async def _decide(brain: Brain) -> None:
    async for _ in brain.decide("see if the ground is smoking on the right side", "English", "height 80 cm, at the start", []):
        return


async def _see(brain: Brain) -> None:
    async for _ in brain.see(land.picture(0, 200, 0), "English"):
        return


async def check(cfg: Config, http: httpx.AsyncClient) -> int:
    say = Report()
    if not say(bool(cfg.public_url and cfg.twilio_auth_token), "The settings are loaded", "Set PUBLIC_URL and TWILIO_AUTH_TOKEN, for example with: set -a; . ./.env; set +a"):
        return 1
    await server(cfg, http, say)
    await account(cfg, http, say)
    await helper(cfg, say)
    print("\nREADY. Now call the number yourself once: only that proves the voice." if not say.failed else f"\nNOT READY: {say.failed} to fix.")
    return int(bool(say.failed))


async def main() -> int:
    async with httpx.AsyncClient(timeout=15) as http:
        return await check(load(), http)


if __name__ == "__main__":
    sys.exit(asyncio.run(main()))
