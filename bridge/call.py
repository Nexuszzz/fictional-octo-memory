"""A training call, or a firefighter's call. It is played in two parts: first the caller is a resident whose
neighbour's house burns, then the firefighter who asks who is still inside and can send a drone to look.

The voice loop never waits for the drone or for a model. Stop and land are handled before anything else.
"""
from __future__ import annotations

import asyncio
import hmac
import time

from . import alley, guard
from . import brain as ai
from .drone import Done, SimDrone
from .incident import Incident, Status, neighbours, training_homes
from .line import Line
from .plan import MOVES, TURNS, Action, Kind, Plan, Verb
from .resident import Resident

STAY_AWAKE = 30  # seconds between a silence landing and hanging up


class Call(Line):
    def __init__(self, hub, sid: str, caller: str, brain=None, now=time.monotonic, live: Incident | None = None, typed: bool = False):
        super().__init__(hub, sid, now)
        self.typed = typed  # on the website, without a phone
        self.watchers = 0
        self._nudges, self._nudged = 0, now()
        self._caller = caller  # never leaves this object
        self.brain = brain
        self.live = live is not None  # a real fire: no sandbox, no view code, nothing on the website
        self.incident = live or Incident(training_homes(), alley.ALLEY["fire"], neighbours(you=alley.ALLEY["you"]), now, self.cfg.sim_speed)
        self.talk = None if live else Resident(self.incident, self.incident.entries[alley.ALLEY["you"]].home)
        self.drone = SimDrone(self.cfg.sim_speed)
        self.code: str | None = None if live or typed else hub.new_code(self)
        self.history: list[str] = []
        self.question = None

        self._calling: asyncio.Task | None = None
        self._told: list[int] = []  # homes already read out, for "next"
        self._closing: int | None = None  # the home that is about to be closed, waiting for a yes
        self._flight: asyncio.Task | None = None
        self._queued: tuple[Action, ...] | None = None
        self._cancel = asyncio.Event()
        self._landing: asyncio.Task | None = None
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
    def role(self) -> str:
        return "resident" if self.talk and not self.talk.done else "firefighter"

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

    def snapshot(self) -> dict:
        pose, moving = self.drone.live()
        return {
            "mode": "training", "role": self.role, "fire": self.incident.fire, "you": alley.ALLEY["you"], "homes": self.incident.public(),
            "open": len(self.incident.open()), "doing": self._doing, "thinking": self._thinking, "airborne": pose.airborne, "moving": moving or self.landing, "landing": self.landing,
            "x": round(pose.x, 1), "y": round(pose.y, 1), "height": pose.height, "heading": pose.heading,
            "battery": pose.battery, "distance": round(pose.distance), "left": max(0, round(self._limit() - (self.now() - self.started))),
        }

    # ---- the start ---------------------------------------------------------------------------------------

    async def greet(self) -> None:
        if self.live:
            return await self.say("b_ready", fire=self.incident.fire)
        await self.say("greeting", hold=True)
        if self.code:
            await self.say("greeting_code", hold=True, code=self.lines.digits(self.code))
        if not self.typed:
            await self.say("other_language", lang="id", hold=True)
        self._calling = asyncio.create_task(self.incident.run())
        await self._first()

    async def _first(self) -> None:
        await self.say("first", fire=self.incident.fire, you=self.talk.home.n)

    async def heard(self, text: str, last: bool = True) -> None:
        self.last_input = self.now()
        self._warned.discard("silence")
        if self._ending:
            return
        if self.role == "resident":
            if last and text.strip():
                self._nudges = 0
                self.log("caller", text.strip()[:400])
                if self.code and self.talk.stage != "room" and self.parser.parse(text).kind == Kind.CODE:
                    await self.say("code", hold=True, code=self.lines.digits(self.code))
                    return await self._first()
                await self._as_resident(text.strip()[:400])
            return
        self._nudges = 0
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
        if await self._about_homes(text):
            return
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
        if self.role == "resident":
            if digit == "8" and self.talk.stage not in ("count", "inside_count"):
                await self._switch()
                return await self._first()
            return await self._resident_says(self.talk.key(digit))
        if digit == "0":
            await self.stop()
        elif digit == "9":
            await self.land()
        elif digit == "5":
            await self.start((Action(Verb.LOOK),))
        elif digit == "1":
            await self._list()
        elif digit == "8":
            self.question = None
            await self._switch()
        elif digit == "*":
            await self._pin_start()
        else:
            await self.say("key")

    # ---- as a resident -----------------------------------------------------------------------------------

    async def _as_resident(self, text: str) -> None:
        self._hush()
        if self.talk.stage != "room" and self.words.resident(text).kind == "unknown" and self.brain:
            self._speech = asyncio.create_task(self._understand(text))
        else:
            await self._resident_says(self.talk.hear(text, self.lang))

    async def _understand(self, text: str) -> None:
        inside = await ai.somebody_inside(self.brain, text, self.lines.NAME, self.cfg.llm_timeout)
        await self._resident_says(self.talk.model_heard(inside))

    async def _resident_says(self, lines) -> None:
        for key, values in lines:
            await self.say(key, hold=self.talk.done, **values)
        if self.talk.done:
            await self._change_roles()

    async def _change_roles(self) -> None:
        if self.code and not self.watchers:  # nobody has opened the live view yet: say the code once more
            await self.say("code_again", hold=True, code=self.lines.digits(self.code))
        await self.say("role_change")

    async def _nudge(self) -> None:
        """A caller who does not know what to say must not be left in silence."""
        self._nudged, self._nudges = self.now(), self._nudges + 1
        if self.role == "firefighter":
            if self._nudges <= 2 and not self.flying and not self.airborne:
                await self.say("b_hint")
        elif self._nudges <= 2:
            await self.say("r_silence")
        else:  # go on with the second part instead of ending the demonstration
            self.talk.silent()
            self.talk.done, self._nudges = True, 0
            await self._change_roles()

    # ---- as a firefighter --------------------------------------------------------------------------------

    async def _about_homes(self, text: str) -> bool:
        """Questions about homes are answered from the list, word for word. The model never answers them."""
        if self._closing is not None:
            n, self._closing = self._closing, None
            answer = self.words.resident(text).kind
            if answer in ("yes", "out"):
                self.incident.report(n, Status.OUT, by="firefighter")
                self.log("closed", self.lines.home_report(self.incident.entries[n]))
                await self.speak(f"{self.text('b_cleared', n=n)} {self._count()}")
                return True
            if answer in ("no", "inside"):
                await self.say("b_kept", n=n)
                return True
        asked = self.words.firefighter(text)
        if not asked:
            return False
        if asked.kind in ("home", "clear") and asked.home not in self.incident.entries:
            await self.say("b_no_home", n=asked.home)
        elif asked.kind == "clear":
            self._closing = asked.home
            await self.say("b_clear_ask", n=asked.home)
        elif asked.kind == "home":
            await self.speak(self.lines.home_report(self.incident.entries[asked.home]))
        else:
            await self._list(again=asked.kind == "next")
        return True

    def _count(self) -> str:
        left = len(self.incident.open())
        return self.text("b_open", homes=left) if left else self.text("b_none")

    async def _list(self, again: bool = False) -> None:
        """One home at a time, the most urgent first, so it can be written on a glove."""
        if not again:
            self._told = []
        left = [e for e in self.incident.open() if e.home.n not in self._told]
        if not left:
            return await self.say("b_last" if self._told else "b_none")
        self._told.append(left[0].home.n)
        report = self.lines.home_report(left[0])
        await self.speak(report if again else f"{self._count()} {report}" + (f" {self.text('b_next')}" if len(left) > 1 else ""))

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
        actions, spoken = None, []
        self._thinking = True

        async def words():
            async for kind, value in stream:
                if kind == "say":
                    yield value

        try:
            kind, value = await asyncio.wait_for(anext(stream), self.cfg.llm_timeout)
            actions = value if kind == "actions" else None
            if not actions:  # what will be flown is read back from the checked actions, not from the model's words
                answer = ai.sentences(words())
                while True:
                    try:
                        sentence = await asyncio.wait_for(anext(answer), 6)
                    except StopAsyncIteration:
                        break
                    spoken.append(self._count() if ai.ABOUT_PEOPLE.search(sentence) or ai.JUDGING.search(sentence) else sentence)
                    await self._emit({"type": "text", "token": spoken[-1] + " ", "last": False, "preemptible": True})
        except (ai.BrainError, asyncio.TimeoutError, StopAsyncIteration):
            if not spoken:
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
        if not spoken:
            return await self.say("not_understood")
        await self._emit({"type": "text", "token": "", "last": True})
        self.log("halo", " ".join(spoken))
        self._remember(text, " ".join(spoken))

    def _remember(self, heard: str, answer: str) -> None:
        self.history += [f"Firefighter: {heard}", f"Halo: {answer}"]

    # ---- flying ------------------------------------------------------------------------------------------

    async def start(self, actions: tuple[Action, ...], proposed: bool = False, queued: bool = False) -> None:
        """Check a whole plan, say it, fly it. ``proposed``: it came from the model, so leave time to object."""
        if self.landing:
            return await self.say("landing_already")
        if self.live and not self.real:
            return await self.say("drone_locked")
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
                self.log("halo", " ".join(spoken))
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
        if not self.real and not self.live and min(self.quiet(), now - self._nudged) > self.cfg.nudge:
            await self._nudge()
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
        if self._calling:  # the training fire ends with the call; a real one goes on
            self.incident.close()
            self._calling.cancel()
        await self.hang_up(goodbye)

    async def hung_up(self) -> None:
        """Twilio says that the call is over: no need to wait for the grace period."""
        self._send = None
        await self.finish()


def _low(text: str) -> str:
    return text[0].lower() + text[1:]
