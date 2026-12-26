"""A phone made of text: talks to a running server the way Twilio does, without Twilio and without a phone bill.

    python -m bridge.textphone                      type sentences; a single digit, * or # is a key press
    python -m bridge.textphone "yes" 1 "the old tree"        say these, with a pause in between
    python -m bridge.textphone --measure            how long the server takes from the final transcript to the first word

It needs the same PUBLIC_URL and TWILIO_AUTH_TOKEN as the server, because it signs its requests like Twilio.
"""
from __future__ import annotations

import asyncio
import json
import os
import re
import statistics
import sys
import time
import uuid

import httpx
import websockets
from twilio.request_validator import RequestValidator

SERVER = os.environ.get("SERVER", "http://localhost:8000")
BASIC = ["where is the fire", "who is coming", "who saw it", "which way is the wind", "where is it now"] * 4
FREE = ["what could I do about the water over there", "are you afraid of heights", "could you carry some rice for me", "do you know where my neighbour lives"] * 3


class TextPhone:
    def __init__(self, caller: str = "+15550001111"):
        self.public, token = os.environ["PUBLIC_URL"].rstrip("/"), os.environ["TWILIO_AUTH_TOKEN"]
        self.sign, self.caller, self.sid = RequestValidator(token).compute_signature, caller, "CA" + uuid.uuid4().hex
        self.first_word = asyncio.Event()
        self.spoken_at = 0.0
        self.show = True

    async def __aenter__(self):
        form = {"CallSid": self.sid, "From": self.caller, "To": "+15559990000"}
        async with httpx.AsyncClient() as http:
            answer = await http.post(SERVER + "/voice", data=form, headers={"X-Twilio-Signature": self.sign(self.public + "/voice", form)})
        ticket = re.search(r'name="ticket" value="([^"]+)"', answer.text)
        if not ticket:
            raise SystemExit(f"No call: HTTP {answer.status_code} {answer.text[:300]}")
        url = SERVER.replace("http", "ws", 1) + "/relay"
        self.ws = await websockets.connect(url, additional_headers={"X-Twilio-Signature": self.sign(self.public.replace("https", "wss", 1) + "/relay", {})})
        await self.ws.send(json.dumps({"type": "setup", "callSid": self.sid, "customParameters": {"ticket": ticket[1]}}))
        self.reader = asyncio.create_task(self._listen())
        return self

    async def __aexit__(self, *_):
        await self.ws.close()
        self.reader.cancel()

    async def _listen(self):
        line = ""
        async for raw in self.ws:
            m = json.loads(raw)
            if m["type"] == "text":
                if m["token"] and not self.first_word.is_set():
                    self.spoken_at = time.perf_counter()
                    self.first_word.set()
                line += m["token"]
                if m["last"]:
                    if self.show:
                        print("  halo:", line, flush=True)
                    line = ""
            elif m["type"] == "end":
                if self.show:
                    print("  (the server ended the call)", m.get("handoffData", ""), flush=True)
                return

    async def say(self, text: str) -> None:
        self.first_word.clear()
        if re.fullmatch(r"[\d*#]", text):
            await self.ws.send(json.dumps({"type": "dtmf", "digit": text}))
        else:
            await self.ws.send(json.dumps({"type": "prompt", "voicePrompt": text, "lang": "en-US", "last": True}))


async def measure() -> None:
    async with TextPhone() as phone:
        phone.show = False
        await asyncio.sleep(1)
        await phone.say("yes, behind the old tree")  # play the resident first, then the crew leader
        await asyncio.sleep(0.3)
        await phone.say("no")
        await asyncio.sleep(1)
        for name, texts in (("question about the fire", BASIC), ("needs the language model", FREE)):
            if texts is FREE and not os.environ.get("LLM_PROVIDER"):
                print("needs the language model: not measured, LLM_PROVIDER is not set")
                continue
            took = []
            for text in texts:
                sent = time.perf_counter()
                await phone.say(text)
                await asyncio.wait_for(phone.first_word.wait(), 10)
                took.append((phone.spoken_at - sent) * 1000)
                await asyncio.sleep(0.5 if texts is BASIC else 2.5)
            print(f"{name}: median {statistics.median(took):.0f} ms, slowest {max(took):.0f} ms, {len(took)} sentences")
        await phone.say("goodbye")
        await asyncio.sleep(4)


async def main() -> None:
    words = sys.argv[1:]
    if words == ["--measure"]:
        return await measure()
    async with TextPhone() as phone:
        await asyncio.sleep(0.5)
        if words:
            for text in words:
                print("caller:", text, flush=True)
                await phone.say(text)
                await asyncio.sleep(9 if not re.fullmatch(r"[\d*#]", text) else 3)
            return
        while not phone.reader.done():
            text = (await asyncio.to_thread(input)).strip()
            if text:
                await phone.say(text)


if __name__ == "__main__":
    try:
        asyncio.run(main())
    except (KeyboardInterrupt, EOFError):
        pass
