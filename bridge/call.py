"""One phone call: what is said, what is flown, and every way it can end with the drone on the ground.

The voice loop never waits for the drone or for a model. Stop and land are handled before anything else.
"""
from __future__ import annotations

import asyncio
import hmac
import re
import time

from . import brain as ai
from . import guard, lines_en, lines_id, parser, parser_en
from .config import Config
from .drone import Done, SimDrone
from .plan import MOVES, TURNS, Action, Kind, Plan, Verb, merge

LANGUAGES = {"en": (parser_en, lines_en), "id": (parser, lines_id)}
STAY_AWAKE = 30  # seconds between a silence landing and hanging up
_NUMBERS = re.compile(r"\+?\d[\d\s().-]{4,}\d")


class Call:
    def __init__(self, hub, sid: str, caller: str, brain=None, now=time.monotonic):
        self.hub, self.cfg, self.sid, self.now = hub, hub.cfg, sid, now
        self._caller = caller  # never leaves this object
        self.brain = brain
        self.lang = "en"
        self.drone = SimDrone(self.cfg.sim_speed)
        self.code: str | None = hub.new_code(self)
        self.started = self.last_input = now()
        self.events: list[dict] = []
        self.history: list[str] = []
        self.question = None
        self.ended = asyncio.Event()
        self.ticket = ""

        self._send = None
        self._dropped_at: float | None = now()
        self._flight: asyncio.Task | None = None
        self._queued: tuple[Action, ...] | None = None
        self._cancel = asyncio.Event()
        self._speech: asyncio.Task | None = None
        self._landing: asyncio.Task | None = None
        self._ending: asyncio.Task | None = None
        self._sentence = 0
        self._stepping = False  # the drone is executing one move, turn or takeoff right now
        self._last_words = False  # the plan is flown; only the description is still being spoken
        self._asked_again = False
        self._doing = ""  # the step in words, for the website
        self._thinking = False
        self._stopped_early = False
        self._warned: set[str] = set()
        self._pin: str | None = None
        self._was_armed = False

    # ---- state -------------------------------------------------------------------------------------------

    @property
    def parser(self):
        return LANGUAGES[self.lang][0]

    @property
    def lines(self):
        return LANGUAGES[self.lang][1]

    @property
    def real(self) -> bool:
        return self.drone.real

    @property
    def airborne(self) -> bool:
        return self.drone.live()[0].airborne

    @property
    def flying(self) -> bool:
        """A plan is running."""
        return self._flight is not None

    @property
    def landing(self) -> bool:
        return self._landing is not None

    def log(self, who: str, text: str) -> None:
        """What the website shows. Long numbers are removed: nobody's phone number belongs on a screen."""
        self.events.append({"id": len(self.events) + 1, "who": who, "text": _NUMBERS.sub("[number]", text)[:300]})

    def snapshot(self) -> dict:
        pose, moving = self.drone.live()
        return {
            "mode": "training", "doing": self._doing, "thinking": self._thinking, "airborne": pose.airborne, "moving": moving or self.landing, "landing": self.landing,
            "x": round(pose.x, 1), "y": round(pose.y, 1), "height": pose.height, "heading": pose.heading,
            "battery": pose.battery, "distance": round(pose.distance), "left": max(0, round(self._limit() - (self.now() - self.started))),
        }

    # ---- speaking ----------------------------------------------------------------------------------------

    async def _emit(self, message: dict) -> None:
        if self._send:
            try:
                await asyncio.wait_for(self._send(message), 2)
            except Exception:  # the socket closed under us; the drop timer is already running
                pass

    async def say(self, key: str, lang: str = "", hold: bool = False, **values) -> None:
        await self.speak(self.lines.TEXT[key].format(**values) if not lang else LANGUAGES[lang][1].TEXT[key].format(**values), lang, hold)

    async def speak(self, text: str, lang: str = "", hold: bool = False) -> None:
        """``hold`` keeps the next sentence from cutting this one off."""
        self.log("drone", text)
        message = {"type": "text", "token": text, "last": True, "preemptible": not hold}
        if lang and lang != self.lang:
            message["lang"] = LANGUAGES[lang][1].CODE
        await self._emit(message)

    def _hush(self) -> None:
        """Cancel the model and what it is saying. The drone is not touched."""
        if self._speech and self._speech is not asyncio.current_task():
            self._speech.cancel()
        self._speech = None

    # ---- the phone line ----------------------------------------------------------------------------------

    async def attach(self, send, again: bool = False) -> None:
        self._send, self._dropped_at = send, None
        self.last_input = self.now()
        if again:
            await self._emit(self._language_message())
            await self.say("again")
            return
        await self.say("greeting", hold=True)
        if self.code:
            await self.say("greeting_code", hold=True, code=self.lines.digits(self.code))
        await self.say("other_language", lang="id")

    def detach(self, send) -> None:
        """The WebSocket closed. Twilio may come back with a new one, so only the timer starts here."""
        if self._send == send:
            self._send, self._dropped_at = None, self.now()
            self._hush()

    async def receive(self, m: dict) -> None:
        """One message from Twilio."""
        kind = m.get("type")
        if kind == "prompt":
            await self.heard(str(m.get("voicePrompt", "")), bool(m.get("last", True)))
        elif kind == "dtmf":
            await self.key(str(m.get("digit", "")))
        elif kind == "interrupt":
            self._hush()  # background noise can cause this, so it never stops or moves the drone

    async def heard(self, text: str, last: bool = True) -> None:
        self.last_input = self.now()
        self._warned.discard("silence")
        if self._ending:
            return
        word = self.parser.urgent(text)
        if not last:  # still talking: only "stop" is worth acting on early
            if word == "stop" and self.flying and not self._stopped_early:
                self._stopped_early = True
                await self.stop()
            return
        early, self._stopped_early = self._stopped_early, False
        text = text.strip()[:400]
        if text:
            self.log("caller", text)
        if word == "land" and (self.flying or self.landing):
            return await self.land()
        if word == "stop" and (self.flying or early):
            return None if early else await self.stop()
        self._hush()
        question, self.question = self.question, None
        plan = self.parser.answer(question, text) if question else None
        plan = plan or self.parser.parse(text)
        await self.follow(plan, text, question)

    async def key(self, digit: str) -> None:
        self.last_input = self.now()
        self._warned.discard("silence")
        if self._ending:
            return
        if self._pin is not None:  # only possible on the ground, so 0 and 9 are safe as PIN digits
            return await self._pin_key(digit)
        if digit == "0":
            await self.stop()
        elif digit == "9":
            await self.land()
        elif digit == "5":
            await self.start((Action(Verb.LOOK),))
        elif digit in "12" and digit:
            await self._switch("id" if digit == "1" else "en")
        elif digit == "*":
            await self._pin_start()
        else:
            await self.say("key")

    def _language_message(self) -> dict:
        return {"type": "language", "ttsLanguage": self.lines.CODE, "transcriptionLanguage": self.lines.CODE, "hints": self.lines.HINTS}

    async def _switch(self, lang: str) -> None:
        self.lang, self.question = lang, None
        await self._emit(self._language_message())
        await self.say("language")

    # ---- understanding -----------------------------------------------------------------------------------

    async def follow(self, plan: Plan, text: str = "", asked=None) -> None:
        kind = plan.kind
        if kind == Kind.STEPS:
            await self.start(plan.actions)
        elif kind == Kind.STOP:
            await self.stop()
        elif kind == Kind.LAND:
            await self.land()
        elif kind == Kind.ASK:
            self.question, self._asked_again = plan.question, False
            await self._ask()
        elif kind == Kind.STATUS:
            await self._status()
        elif kind == Kind.CODE:
            await (self.say("code", code=self.lines.digits(self.code)) if self.code else self.say("no_code"))
        elif kind == Kind.BYE:
            await self.finish("bye")
        elif kind in (Kind.HELP, Kind.CHAT, Kind.CAMERA):
            await self.say(kind.value)
        elif asked and not self._asked_again:  # the answer did not fit the question: ask it once more
            self.question, self._asked_again = asked, True
            await self._ask()
        elif self.brain:
            self._speech = asyncio.create_task(self._think(text))
        else:
            await self.say("not_understood")

    async def _ask(self) -> None:
        d, about = self.question.draft, self.question.about
        t = self.lines
        text = t.TEXT["ask_" + about].format(
            number=t.number(d.number) if d.number is not None else "",
            way=t.WAYS.get(d.verb, ""),
            distance=t.distance(d.cm) if d.cm is not None else t.number(d.number) if d.number is not None else "",
        )
        await self.speak(text[0].upper() + text[1:])

    async def _status(self) -> None:
        pose = self.drone.live()[0]
        t = self.lines
        if not pose.airborne:
            return await self.say("status_ground", battery=t.number(pose.battery))
        await self.say("status_air", height=t.distance(pose.height), distance=t.distance(pose.distance), battery=t.number(pose.battery))

    async def _think(self, text: str) -> None:
        """Ask the model. It must start answering within the time limit; its actions go through start() like any other."""
        pose = self.drone.live()[0]
        situation = (f"height {pose.height} cm, {pose.distance:.0f} cm from the start, heading {pose.heading} degrees, battery {pose.battery}%"
                     if pose.airborne else f"on the ground, battery {pose.battery}%")
        stream = self.brain.decide(text, self.lines.NAME, situation, self.history[-6:])
        actions, said = None, ""
        self._thinking = True
        try:
            limit = self.cfg.llm_timeout
            while True:
                try:
                    kind, value = await asyncio.wait_for(anext(stream), limit)
                except StopAsyncIteration:
                    break
                limit = 6
                if kind == "actions":
                    actions = value
                    if actions:
                        break  # what will be flown is read back from the checked actions, not from the model's words
                elif value:
                    said += value
                    await self._emit({"type": "text", "token": value, "last": False, "preemptible": True})
        except (ai.BrainError, asyncio.TimeoutError):
            if said:
                await self._emit({"type": "text", "token": "", "last": True})
                self.log("drone", said)
            return await self.say("thinking_slow")
        finally:
            self._thinking = False
            await stream.aclose()
        if actions:
            checked = ai.to_actions(actions)
            if not checked:
                return await self.say("not_allowed")
            self._remember(text, self.lines.actions(checked))
            return await self.start(checked, proposed=True)
        if not said.strip():
            return await self.say("not_understood")
        await self._emit({"type": "text", "token": "", "last": True})
        self.log("drone", said)
        self._remember(text, said)

    def _remember(self, heard: str, answer: str) -> None:
        self.history += [f"Caller: {heard}", f"Drone: {answer}"]

    # ---- flying ------------------------------------------------------------------------------------------

    async def start(self, actions: tuple[Action, ...], proposed: bool = False, queued: bool = False) -> None:
        """Check a whole plan, say it, fly it. ``proposed``: it came from the model, so leave time to object."""
        if self.landing:
            return await self.say("landing_already")
        if self.flying and self._last_words:  # a new wish replaces the rest of a description
            flight = self._flight
            self._hush()
            await asyncio.wait({flight}, timeout=1)
        if self.flying:
            if self._queued:
                return await self.say("queue_full")
            self._queued = actions
            return await self.say("after_this", actions=_low(self.lines.actions(actions)))
        pose = self.drone.live()[0]
        lifts, moves = any(a.verb == Verb.TAKEOFF for a in actions), any(a.verb in MOVES + TURNS for a in actions)
        if not pose.airborne and moves and actions[0].verb != Verb.TAKEOFF:
            if self.real:
                return await self.say("real_takeoff_first")
            actions, lifts = (Action(Verb.TAKEOFF),) + actions, True  # training: take off for them, and say so
        if pose.airborne and actions[0].verb == Verb.TAKEOFF and len(actions) > 1:
            actions, lifts = actions[1:], False
        if lifts and self.real and not self.drone.armed:
            return await self.say("real_not_armed")
        why = "too_long" if sum(a.amount for a in actions if a.verb in MOVES) > guard.MAX_SENTENCE else guard.check_all([a.command for a in actions], pose)
        if why != "ok":
            return await self.speak(self.lines.REFUSED.get(why, self.lines.TEXT["not_allowed"]))
        self._sentence += 1
        self._cancel.clear()
        if queued:
            pass  # already read back when it was queued
        elif all(a.verb == Verb.LOOK for a in actions):
            await self.say("looking")
        else:
            await self.say("going", actions=self.lines.actions(actions))
        pause = self.cfg.readback_pause if proposed else 0
        self._flight = asyncio.create_task(self._fly(actions, self._sentence, pause))

    async def _fly(self, actions, sentence: int, pause: float) -> None:
        used, ok = 0, True
        try:
            if pause:
                try:
                    await asyncio.wait_for(self._cancel.wait(), pause)
                except asyncio.TimeoutError:
                    pass
            for n, a in enumerate(actions, 1):
                if self._cancel.is_set():
                    break
                if a.verb == Verb.LAND:
                    self._flight = None
                    return await self.land()
                if a.verb == Verb.LOOK:
                    self._last_words = n == len(actions) and not self._queued
                    ok = await self._look(sentence)
                else:
                    ok = await self._step(a, sentence, used)
                    used += a.amount if a.verb in MOVES else 0
                if not ok:
                    break
        finally:
            stopped, queued, self._queued, self._flight = self._cancel.is_set(), self._queued, None, None
            self._last_words = False
        if self.landing or self._ending:
            return
        if stopped:
            await self.say("stopped" if self.airborne else "on_ground")
        elif ok and queued:
            await self.start(queued, queued=True)
        elif ok and actions[-1].verb != Verb.LOOK:
            away = self.drone.live()[0].distance
            await (self.say("arrived_start") if away < 20 else self.say("arrived", distance=self.lines.distance(away)))

    async def _step(self, a: Action, sentence: int, used: int) -> bool:
        why = guard.check(a.command, self.drone.live()[0], used)
        if why != "ok":
            await self.speak(self.lines.REFUSED.get(why, self.lines.TEXT["not_allowed"]))
            return False
        self._stepping, self._doing = True, self.lines.actions([a])
        try:
            done = await self.drone.do(a.command, sentence)
        except Exception as error:  # whatever broke, the plan ends here and the caller hears about it
            print(f"step failed: {type(error).__name__}", flush=True)
            done = Done(False, "failed")
        finally:
            self._stepping, self._doing = False, ""
        if done.ok:
            self.log("flown", self.lines.actions([a]))
            return True
        if done.why != "landing" and not self.landing:
            await self.speak(self.lines.FAILED.get(done.why, self.lines.FAILED_OTHER))
        return False

    async def _look(self, sentence: int) -> bool:
        self._doing = self.lines.actions([Action(Verb.LOOK)])
        done = await self.drone.do("look", sentence)
        self._doing = ""
        if not done.ok:
            await self.speak(self.lines.FAILED.get(done.why, self.lines.FAILED_OTHER))
            return False
        self.log("flown", self.lines.actions([Action(Verb.LOOK)]))
        self._speech = task = asyncio.create_task(self._describe(done.jpeg))
        await asyncio.wait({task})  # hushing the description does not end the plan
        return True

    async def _describe(self, jpeg: bytes | None) -> None:
        """Speak what the picture shows. This text goes to the caller's ear and nowhere else."""
        if self.brain and jpeg:
            spoken, judged = [], False
            try:
                stream = ai.sentences(self.brain.see(jpeg, self.lines.NAME))
                limit = self.cfg.llm_timeout * 2
                while True:
                    try:
                        sentence = await asyncio.wait_for(anext(stream), limit)
                    except StopAsyncIteration:
                        break
                    if ai.JUDGING.search(sentence):
                        judged = True
                        continue
                    spoken.append(sentence)
                    await self._emit({"type": "text", "token": sentence + " ", "last": False, "preemptible": True})
            except (ai.BrainError, asyncio.TimeoutError):
                pass
            if spoken or judged:
                if judged:
                    spoken.append(self.lines.TEXT["cannot_judge"])
                    await self._emit({"type": "text", "token": spoken[-1], "last": False, "preemptible": True})
                await self._emit({"type": "text", "token": "", "last": True})
                self.log("drone", " ".join(spoken))
                self._remember("(picture)", " ".join(spoken))
                return
        if self.real:
            return await self.say("vision_down" if self.brain else "vision_none")
        t = self.lines.TEXT
        await self.speak(f"{t['training_description']} {self.lines.seen(self.drone.describe())} {t['unclear']}")

    async def stop(self) -> None:
        """Cancel everything after the current step. The step itself finishes: a Tello cannot be frozen mid-move."""
        self._hush()
        self.question = self._queued = None
        self._cancel.set()
        if self.landing:
            await self.say("landing_already")
        elif self._stepping:
            await self.say("stopping")
        elif self.flying:
            pass  # between steps: the plan ends at once and says "stopped"
        else:
            await self.say("holding" if self.airborne else "on_ground")

    async def land(self, because: str = "landing") -> None:
        self._hush()
        self.question = self._queued = None
        self._cancel.set()
        if self.landing:
            return await self.say("landing_already")
        if not self.airborne and not self.flying:
            return await self.say("on_ground")
        self._landing, self._doing = asyncio.create_task(self._land()), ""
        await self.say(because)

    async def _land(self) -> None:
        try:
            deadline = self.now() + 25
            while self.now() < deadline:
                await self.drone.do("land")
                for _ in range(20):
                    if not self.airborne:
                        break
                    await asyncio.sleep(0.05)
                if not self.airborne:
                    self.log("flown", self.lines.actions([Action(Verb.LAND)]))
                    if not self._ending:
                        await self.say("landed")
                    return
                if self.real and not self.drone.online:
                    await asyncio.sleep(0.25)  # the app lands by itself without us; keep watching for it to return
            await self.say("land_failed")
        finally:
            self._landing = None

    # ---- the real drone ----------------------------------------------------------------------------------

    async def _pin_start(self) -> None:
        if self.real:
            return await self.say("real_ready" if self.drone.armed else "real_wait")
        if self._caller not in self.cfg.callers or not self.cfg.pin or not self._caller.startswith("+"):
            return await self.say("training_only")
        if self.hub.pin_locked(self._caller):
            return await self.say("pin_locked")
        if self.airborne or self.flying:
            return await self.say("land_first")
        self._pin = ""
        await self.say("pin_ask")

    async def _pin_key(self, digit: str) -> None:
        if digit == "*":
            self._pin = ""
        elif digit.isdigit() and len(self._pin) < 12:
            self._pin += digit
        elif digit == "#":
            typed, self._pin = self._pin, None
            if not hmac.compare_digest(typed.encode(), self.cfg.pin.encode()):
                self.hub.pin_failed(self._caller)
                return await self.say("pin_locked" if self.hub.pin_locked(self._caller) else "pin_wrong")
            app = self.hub.app
            if not app.connected:
                return await self.say("real_off")
            if not self.hub.take_app(self):
                return await self.say("real_busy")
            if self.airborne or self.flying:
                self.hub.release_app(self)
                return await self.say("land_first")
            self.hub.drop_code(self)  # from here on nothing about this call is on the website
            self.drone = app
            self._was_armed = app.armed
            await self.say("real_ready" if app.armed else "real_wait")

    # ---- the clock ---------------------------------------------------------------------------------------

    def _limit(self) -> float:
        return self.cfg.real_call_seconds if self.real else self.cfg.call_seconds

    async def tick(self) -> None:
        """Called a few times per second by the hub."""
        if self.ended.is_set() or self._ending:
            return
        now, pose = self.now(), self.drone.live()[0]
        if pose.airborne and not self.landing and pose.battery <= guard.LAND_BATTERY:
            await self.land("landing_battery")
        if self._dropped_at is not None:
            gone = now - self._dropped_at
            if gone > self.cfg.drop_grace and (pose.airborne or self.flying) and not self.landing:
                await self.land()
            elif gone > self.cfg.keep_dropped and not pose.airborne:
                await self.finish("lost")
            return
        if self.real:
            await self._watch_real(pose)
        if now - self.started > self._limit():
            return await self.finish("bye_time", "landing_time")
        if now - self.started > self._limit() - 30:
            await self._once("time", "time_warning")
        quiet = now - self.last_input
        if quiet > self.cfg.silence:
            if pose.airborne or self.flying:
                if not self.landing:
                    self.last_input = now - self.cfg.silence + min(STAY_AWAKE, self.cfg.silence)
                    await self.land("landing_silence")
            elif not self.landing:
                await self.finish("bye_silence")
        elif quiet > self.cfg.silence_warning and pose.airborne and not self.landing:
            await self._once("silence", "still_there")

    async def _watch_real(self, pose) -> None:
        armed = self.drone.armed
        if armed and not self._was_armed and not pose.airborne:
            await self.say("real_ready")
        self._was_armed = armed
        if pose.airborne and not self.drone.online:
            await self._once("contact", "contact_lost")
        elif self.drone.online:
            self._warned.discard("contact")

    async def _once(self, name: str, key: str) -> None:
        if name not in self._warned:
            self._warned.add(name)
            await self.say(key)

    # ---- the end -----------------------------------------------------------------------------------------

    async def finish(self, goodbye: str = "bye", landing: str = "landing") -> None:
        """Land if needed, then hand the goodbye to Twilio, which speaks it and hangs up."""
        if self._ending or self.ended.is_set():
            return
        self._ending = asyncio.create_task(self._finish(goodbye, landing))

    async def _finish(self, goodbye: str, landing: str) -> None:
        if (self.airborne or self.flying) and not self.landing:
            await self.land(landing)
        while self.landing:
            await asyncio.sleep(0.05)
        self._hush()
        self.log("drone", self.lines.TEXT[goodbye])
        await self._emit({"type": "end", "handoffData": f'{{"say":"{goodbye}","lang":"{self.lang}"}}'})
        self.hub.forget(self)
        self.ended.set()

    async def hung_up(self) -> None:
        """Twilio says that the call is over: no need to wait for the grace period."""
        self._send = None
        await self.finish()


def _low(text: str) -> str:
    return text[0].lower() + text[1:]
