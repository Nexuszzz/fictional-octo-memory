"""A training call, or a crew leader's call. Training is played in two parts: first the caller is a resident who sees
smoke, then the crew leader who asks where the fire is and can send a drone to look.

The voice loop never waits for the drone or for a model. Stop and land are handled before anything else.
"""
from __future__ import annotations

import asyncio
import hmac
import time

from . import guard
from . import brain as ai
from .drone import Done, SimDrone
from .hearing import LOOKING, Interview
from .incident import Incident
from .locate import bearing, compass
from .peat_words import WORDS, Asked
from .plan import MOVES, TURNS, Action, Kind, Plan, Verb
from .talks import Witness
from .training import neighbours, village

STAY_AWAKE = 30  # seconds between a silence landing and hanging up


class Call(Interview):
    def __init__(self, hub, sid: str, caller: str, brain=None, now=time.monotonic, live: Incident | None = None, typed: bool = False, site: dict | None = None, invited: str = ""):
        super().__init__(hub, sid, now)
        self.typed = typed  # on the website, without a phone
        self.invited = invited  # they asked on the website to be called; see callme.py
        self._waiting = bool(invited)  # until they say that they are ready
        self.watchers = 0
        self._nudges, self._nudged = 0, now()
        self._caller = caller  # never leaves this object
        self.brain = brain
        self.live = live is not None  # a real fire: no sandbox, no view code, nothing on the website
        self.site = site or hub.site  # where the training takes place
        self.incident = live or Incident(village(self.site), neighbours(self.site["you"], land=self.site), self.site["alarm"], now=now, speed=self.cfg.sim_speed, minute=self.cfg.training_minute)
        self.incident.listeners.append(self._news)
        self.talk = None if live else Witness(self.incident, self.incident.homes[self.site["you"]])
        self.drone = SimDrone(self.cfg.sim_speed, site=self.site)
        self.code: str | None = None if live or typed else hub.new_code(self)
        self.history: list[str] = []
        self.question = None

        self._calling: asyncio.Task | None = None
        self._fresh: list[str] = []  # news to say as soon as nobody is talking
        self._ending_alarm = False  # "no fire at all?" was asked, waiting for a yes
        self._sending: asyncio.Task | None = None  # a message on its way to the crew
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
        return "resident" if self.talk and not self.talk.done else "leader"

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
            "mode": "training", "role": self.role, "you": self.site["you"], "site": self.site.get("id", ""), "peat": self.incident.public(), "doing": self._doing, "thinking": self._thinking, "airborne": pose.airborne, "moving": moving or self.landing, "landing": self.landing,
            "x": round(pose.x, 1), "y": round(pose.y, 1), "height": pose.height, "heading": pose.heading,
            "battery": pose.battery, "distance": round(pose.distance), "left": max(0, round(self._limit() - (self.now() - self.started))),
        }

    # ---- the start ---------------------------------------------------------------------------------------

    async def greet(self) -> None:
        if self.live:
            if self.incident.drill:
                await self.say("drill", hold=True)
            return await self.say("b_ready")
        if self.invited:
            return await self.say("invited")
        await self.say("greeting", hold=True)
        if self.code:
            await self.say("greeting_code", hold=True, code=self.lines.digits(self.code))
        if not self.typed:
            await self.say("other_language", lang="id", hold=True)
        await self._begin()

    async def _begin(self) -> None:
        self._calling = asyncio.create_task(self.incident.run())
        await self._first()

    async def _first(self) -> None:
        you = next(h for h in self.site["homes"] if h["n"] == self.site["you"])
        await self.say(self.site.get("first", "first"), you=you["n"], way=self.lines.COMPASS[compass(bearing(you["x"], you["y"], *self.site["fire"]))])

    def text(self, key: str, **values) -> str:
        """Halo names the Indonesian number of the fire service. At a place that somebody chose on the map it may be another one."""
        if key == "a_who" and not self.live:
            key = "a_who_training"
        return super().text(key + "_field" if self.site.get("made") and key + "_field" in self.lines.TEXT else key, **values)

    async def heard(self, text: str, last: bool = True) -> None:
        self.last_input = self.now()
        self._warned.discard("silence")
        if self._ending:
            return
        if self.role == "resident":
            if last and text.strip():
                self._nudges = 0
                self.log("caller", text.strip()[:400])
                if self._waiting:
                    return await self._ready(text.strip()[:400])
                if len(text.split()) <= 3 and self.parser.parse(text).kind == Kind.BYE:
                    return await self.finish("bye")
                if self.code and self.parser.parse(text).kind == Kind.CODE:
                    await self.say("code", hold=True, code=self.lines.digits(self.code))
                    return await self._first()
                await self._hear(text.strip()[:400])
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
        if (word is None or word == "stop" and not self.airborne) and await self._aside(text):  # "hold on" is only for the drone if it flies
            return
        if await self._about_fire(text):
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
        if self._waiting:
            if digit == "8":
                await self._switch()
                return await self.say("invited_ask")
            return await self._ready("", {"1": True, "2": False}.get(digit))
        if self.role == "resident":
            if digit == "8" and self.talk.stage != "way":  # there, eight means south
                await self._switch()
                return await self._first()
            return await self._hear_key(digit)
        if digit == "0":
            await self.stop()
        elif digit == "9":
            await self.land()
        elif digit == "5":
            await self.start((Action(Verb.LOOK),))
        elif digit == "1":
            await self.speak(self.lines.where(self.incident))
        elif digit == "2":
            await self.speak(self.lines.coming(self.incident))
        elif digit == "8":
            self.question = None
            await self._switch()
        elif digit == "*":
            await self._pin_start()
        else:
            await self.say("key")

    # ---- as a resident -----------------------------------------------------------------------------------

    async def _ready(self, text: str, yes: bool | None = None) -> None:
        """Somebody asked on the website for this call. It only goes on after the yes of whoever picked up."""
        words = WORDS[self.lang]
        asked, rest = words.asks(text) if text else ("", "")
        if words.machine(text):
            self.log("halo", "(mailbox)")
            return await self.finish("bye")
        if asked == "hello" or self._just_picked_up(text):
            return await self._greet()
        if asked == "language":
            await self._switch()
            return await self.say("invited_ask")
        if asked == "wait":
            self._nudged = self.now() + LOOKING
            await self.say("take_time", hold=True)
            return await self.say("invited_when")
        yes = words.ready(rest) if yes is None else yes
        if yes:
            self._waiting = False
            return await self._begin()
        if yes is False:
            self.hub.callme.declined(self.invited)
            return await self.finish("invited_no")
        await self.say("invited_who" if asked in ("who", "human", "do") else "sorry", hold=True)
        await self.say("invited_ask")

    async def _start_over(self) -> None:
        await self.say("greeting", hold=True)
        await self._first()

    async def _say_all(self, lines) -> None:
        if [key for key, _ in lines] == ["a_who", "w_smoke"] and not self.typed:  # on a phone nobody sees where they live, so say it again
            await self.say("a_who", hold=True)
            return await self._first()
        await super()._say_all(lines)

    async def _talked(self) -> None:
        await self._change_roles()

    async def _rescue(self) -> None:
        """In a real alarm they would now be connected to their crew leader, see person_call.py. Here the caller is the leader next."""
        self.talk.trapped()
        await self.say("rescue_training", hold=True)
        await self._change_roles()

    async def _want_person(self) -> None:
        await self.say("connecting_training", hold=True)
        if self.role == "resident":
            await self._say_all(self.talk.question(self.lines))

    async def _change_roles(self) -> None:
        if self.code and not self.watchers and not self.invited:  # nobody has opened the live view yet: say the code once more
            await self.say("code_again", hold=True, code=self.lines.digits(self.code))
        await self.say("role_change")

    async def _nudge(self) -> None:
        """A caller who does not know what to say must not be left in silence."""
        self._nudged, self._nudges = self.now(), self._nudges + 1
        if self._waiting:
            if self._nudges > 2:  # a mailbox, or a phone in a pocket
                return await self.finish("bye_silence")
            await self.say("silence", hold=True)
            return await self.say("invited_ask")
        if self.role == "leader":
            if self._nudges <= 2 and not self.flying and not self.airborne:
                await self.say("b_hint")
        elif self._nudges <= 2:
            await self.say("silence", hold=True)
            await (self._first() if self.talk.stage == "smoke" else self._say_all(self.talk.plainly()))
        else:  # go on with the second part instead of ending the demonstration
            self.talk.silent()
            self.talk.done, self._nudges = True, 0
            await self._change_roles()

    # ---- as the crew leader ------------------------------------------------------------------------------

    def _news(self, what: str, values: dict) -> None:
        """Something changed while the leader is on the phone. It is said when nobody is talking, and only once."""
        item = f"{what}:{values.get('n', '')}"
        if self.role == "leader" and item not in self._fresh:
            self._fresh.insert(0 if what == "help" else len(self._fresh), item)

    def _news_text(self, item: str) -> str:
        what, n = item.split(":")
        if what in ("close", "help"):
            return self.text("b_" + what, n=int(n))
        return self.lines.where(self.incident) if what == "fix" else self.lines.coming(self.incident)

    async def _aside(self, text: str) -> bool:
        """What people say on any phone call: "sorry?", "hold on", "who is this?"."""
        asked, rest = WORDS[self.lang].asks(text)
        if rest or asked not in ("again", "wait", "hello", "who", "human", "language"):
            return False
        if asked == "again":
            await self.speak(self._last_said)
        elif asked == "language":
            await self._switch()
        elif asked == "human":
            await (self.say("connecting_none") if self.live else self._want_person())
        elif asked == "who":
            await self.say("a_who", hold=True)
            await self.say("b_hint")
        else:
            await self.say("take_time" if asked == "wait" else "here")
        return True

    async def _about_fire(self, text: str) -> bool:
        """Questions about the fire and the crew."""
        words, i = WORDS[self.lang], self.incident
        if self._ending_alarm:
            self._ending_alarm = False
            if words.yes(text) and words.smoke(text) not in ("sees", "smells"):
                i.call_off()
                await self.say("b_out")
                self._sending = asyncio.create_task(self._send_home())
            else:
                await self.say("b_kept")
            return True
        asked = words.leader(text)
        if asked:
            await self._answer(asked)
        return bool(asked)

    async def _answer(self, asked: Asked) -> None:
        """The answer comes from the list and from geometry, also when the model understood the question."""
        i, t = self.incident, self.lines
        if asked.kind == "where":
            await self.speak(t.where(i))
        elif asked.kind == "who":
            await self.speak(t.coming(i))
        elif asked.kind == "saw":
            await self.speak(t.saw(i))
        elif asked.kind == "wind":
            wind = i.village.wind_from
            await (self.say("b_wind_none") if wind is None else self.say("b_wind", way=t.COMPASS[compass(wind)]))
        elif asked.kind == "tell":
            if not i.coming():
                await self.say("b_told_none")
            else:
                await self.say("b_telling")
                self._sending = asyncio.create_task(self._tell_crew(asked.say))
        elif asked.kind == "fire":
            i.fire = True
            await self.say("b_fire")
        elif asked.kind == "more":
            left = any(e.status.value == "waiting" for e in i.crew.values())
            if left:
                i.more()
            await self.say("b_more" if left else "b_more_none")
        else:
            self._ending_alarm = True
            await self.say("b_out_ask")

    async def _tell_crew(self, said: str) -> None:
        """Every helper on the way gets a call with the leader's own words."""
        heard = await self.incident.message(said[0].upper() + said[1:])
        if not self._ending:
            await self.say("b_told", people=heard)

    async def _send_home(self) -> None:
        await self.incident.message(self.lines.TEXT["b_out_message"])
        if self.live:
            self.hub.end_live()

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
            async with self._patiently():
                kind, value = await asyncio.wait_for(anext(stream), self.cfg.llm_timeout)
            if kind == "about":  # the model understood a question about the fire; it does not answer it
                about, words_to_tell = value
                if about == "tell" and not ai.quoted(words_to_tell, text):
                    return await self.say("b_tell_how")
                self._remember(text, f"(answered: {about})")
                return await self._answer(Asked(about, words_to_tell))
            actions = value if kind == "actions" else None
            if not actions:  # what will be flown is read back from the checked actions, not from the model's words
                answer = ai.sentences(words())
                while True:
                    try:
                        sentence = await asyncio.wait_for(anext(answer), 6)
                    except StopAsyncIteration:
                        break
                    spoken.append(self.lines.where(self.incident) if ai.ABOUT_FIRE.search(sentence) or ai.JUDGING.search(sentence) else sentence)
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
        self._last_said = " ".join(spoken)
        self._remember(text, self._last_said)

    def _remember(self, heard: str, answer: str) -> None:
        self.history += [f"Crew leader: {heard}", f"Halo: {answer}"]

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
        if self.brain and jpeg and getattr(self.brain, "eyes", True):
            spoken, judged = [], False
            try:
                stream = ai.sentences(self.brain.see(jpeg, self.lines.NAME))
                limit = self.cfg.llm_timeout * (5 if self.cfg.llm_provider == "local" else 2)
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
            return await self.say("vision_down" if self.brain and getattr(self.brain, "eyes", True) else "vision_none")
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
        if self._fresh and self.role == "leader" and not self.flying and not self.landing and self.quiet() > 0.4:
            await self.speak(self._news_text(self._fresh.pop(0)))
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
        if self._news in self.incident.listeners:
            self.incident.listeners.remove(self._news)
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
