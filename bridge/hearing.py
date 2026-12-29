"""How Halo understands people who talk the way people talk.

  "Well, I'm in the kitchen, and there's something grey coming up over the mosque, quite far off."

The model turns that into facts from fixed lists. The facts are checked here, and Halo reads them back: "You see smoke
toward the mosque, not close to your house, is that right?" Only the person's own yes puts a direction on the map or a
helper on the list. So the model does the listening, and the person stays the witness.

Short, plain answers ("yes", "behind the mosque", a key) never wait for the model.
"""
from __future__ import annotations

import asyncio
import json
import re
from contextlib import asynccontextmanager
from dataclasses import dataclass, replace

from .incident import Way
from .line import Line
from .peat_words import WORDS

class BrainError(Exception):
    """The model is down, slow or confused."""


LOOKING = 12  # seconds somebody gets to go to the window after "hold on"
LONG = 8  # words; a longer sentence may hold more than the fixed words can find
COMPASS = {"north": 0, "north_east": 45, "east": 90, "south_east": 135, "south": 180, "south_west": 225, "west": 270, "north_west": 315}
SIDES = {"front": 0, "right": 90, "behind": 180, "left": 270}
ASKS = ("who", "do", "danger", "where", "other")  # each has one fixed answer, a_who and so on


@dataclass(frozen=True)
class Heard:
    smoke: str = ""  # sees, smells, no
    way: Way | None = None
    close: bool | None = None
    come: bool | None = None
    minutes: int | None = None
    pump: bool | None = None
    asks: str = ""  # what they want to know from Halo


def _one_of(*values: str) -> dict:
    return {"type": "string", "enum": list(values)}


def _object(**properties) -> dict:
    return {"type": "object", "properties": properties, "required": list(properties), "additionalProperties": False}


START = """You are the ear of Halo, a phone line that finds peat fires while they are small. A sensor in the peat reports heat, so Halo phones {whom}.
You get the question and the answer in {language}, as speech recognition wrote it, so expect small mistakes, half sentences and side remarks.
Write down only what they said. Never guess: if something was not said, use "unknown" or -1.
"""
RESIDENT = START + """- smoke: "sees" if they see smoke, haze from a fire, flames or a glow now. "smells" if they only smell it. "no" if they say that there is none.
- place: where the smoke is, if they name something from this list, also in other words or when it is behind, above or next to it: {places}. Otherwise "unknown".
- side: only when no place fits. A compass direction, or front, behind, left or right as seen from their front door.
- close: "yes" if it is close to their house or coming at them, "no" if they say that it is far away.
- asks: what they want to know from Halo. "who": who is calling, or whether this is a machine. "do": what they should do. "danger": whether they are safe. "where": where the fire is. "other": anything else. "nothing" if they ask nothing."""
HELPER = START + """- come: "yes" if they are willing to come and help now, "no" if they cannot.
- minutes: in how many minutes they can be there, as a number. Half an hour is 30. If they give a range, take the longer time.
- pump: "yes" if they bring or have a water pump, "no" if they say that they have none.
- asks: what they want to know from Halo. "who": who is calling, or whether this is a machine. "do": what they should do or bring. "danger": whether it is safe. "where": where the fire is or where to meet. "other": anything else. "nothing" if they ask nothing."""


# Small open models learn the form from examples. None of these sentences is in exam.py. {a} and {b} are places of this village.
_R = ("smoke", "place", "side", "close", "asks")
_C = ("come", "minutes", "pump", "asks")
EXAMPLES = {
    ("resident", "English"): [
        ("Yeah there's black smoke over by the {a}, a good way from here I'd say.", ("sees", "a", "unknown", "no", "nothing")),
        ("Let me check. Yes! I can see flames near the {b}.", ("sees", "b", "unknown", "unknown", "nothing")),
        ("I don't see any smoke, but the air smells burnt.", ("smells", "unknown", "unknown", "unknown", "nothing")),
        ("No, everything looks normal here.", ("no", "unknown", "unknown", "unknown", "nothing")),
        ("Hello? Who am I talking to?", ("unknown", "unknown", "unknown", "unknown", "who")),
        ("It's getting smoky at the back of my house and it's really close, do we have to leave?", ("sees", "unknown", "behind", "yes", "danger")),
        ("Hmm, I am not sure, it could be fog.", ("unknown", "unknown", "unknown", "unknown", "nothing")),
        ("There's a glow in the north west.", ("sees", "unknown", "north_west", "unknown", "nothing")),
    ],
    ("resident", "Indonesian"): [
        ("Iya Pak, ada asap hitam di dekat {a}, lumayan jauh dari sini.", ("sees", "a", "unknown", "no", "nothing")),
        ("Sebentar saya lihat. Wah iya, ada api di arah {b}!", ("sees", "b", "unknown", "unknown", "nothing")),
        ("Asapnya nggak kelihatan, tapi baunya menyengat.", ("smells", "unknown", "unknown", "unknown", "nothing")),
        ("Nggak ada apa-apa kok, aman saja di sini.", ("no", "unknown", "unknown", "unknown", "nothing")),
        ("Halo, ini dari mana ya?", ("unknown", "unknown", "unknown", "unknown", "who")),
        ("Di belakang rumah asapnya tebal, sudah dekat sekali, kami harus mengungsi?", ("sees", "unknown", "behind", "yes", "danger")),
        ("Kurang tahu ya, mungkin cuma kabut.", ("unknown", "unknown", "unknown", "unknown", "nothing")),
        ("Kelihatan merah-merah di sebelah barat laut.", ("sees", "unknown", "north_west", "unknown", "nothing")),
    ],
    ("crew", "English"): [
        ("Sure, give me ten minutes, I'll bring the pump.", ("yes", 10, "yes", "nothing")), ("Can't, I'm at work until tonight.", ("no", -1, "unknown", "nothing")),
        ("Okay, I'm coming. What should I bring?", ("yes", -1, "unknown", "do")), ("I can be there in an hour, but I don't have a pump.", ("yes", 60, "no", "nothing")), ("Who is this?", ("unknown", -1, "unknown", "who")),
    ],
    ("crew", "Indonesian"): [
        ("Siap, sepuluh menit lagi saya sampai, pompa saya bawa.", ("yes", 10, "yes", "nothing")), ("Maaf, saya masih kerja sampai malam.", ("no", -1, "unknown", "nothing")),
        ("Oke saya berangkat. Kumpul di mana?", ("yes", -1, "unknown", "where")), ("Bisa, satu jam lagi, tapi nggak ada pompa.", ("yes", 60, "no", "nothing")), ("Ini siapa?", ("unknown", -1, "unknown", "who")),
    ],
}


def examples(kind: str, language: str, places: dict[str, str]) -> str:
    (a, a_said), (b, b_said) = (list(places.items()) * 2)[:2] if places else (("unknown", "field"), ("unknown", "field"))
    out = []
    for text, answer in EXAMPLES[kind, language]:
        filled = {k: {"a": a, "b": b}.get(v, v) if k == "place" else v for k, v in zip(_R if kind == "resident" else _C, answer, strict=True)}
        out.append(f"They say: {json.dumps(text.format(a=a_said, b=b_said), ensure_ascii=False)}\n{json.dumps(filled)}")
    return "\n\nExamples:\n" + "\n".join(out)


def task(kind: str, language: str, places: dict[str, str]) -> tuple[str, dict]:
    """The instruction, always the same for one village so that it can be cached, and the only form in which the model can answer. ``places``: id -> how it is called."""
    asks = _one_of("nothing", *ASKS)
    if kind == "crew":
        return (HELPER.format(whom="somebody who volunteered to help", language=language) + examples(kind, language, places),
                _object(come=_one_of("yes", "no", "unknown"), minutes={"type": "integer"}, pump=_one_of("yes", "no", "unknown"), asks=asks))
    names = "; ".join(f"{k} ({v})" for k, v in places.items())
    return (RESIDENT.format(whom="the homes around it and asks what they see", language=language, places=names) + examples(kind, language, places),
            _object(smoke=_one_of("sees", "smells", "no", "unknown"), place=_one_of("unknown", *places), side=_one_of("unknown", *COMPASS, *SIDES), close=_one_of("yes", "no", "unknown"), asks=asks))


def read(raw, places) -> Heard | None:
    """The model's answer -> facts. Whatever is not on the lists counts as not said; None if it is no answer at all."""
    if not isinstance(raw, dict):
        return None
    yes = {"yes": True, "no": False}
    place, side, minutes = raw.get("place"), raw.get("side"), raw.get("minutes")
    way = (Way("place", place) if isinstance(place, str) and place in places else Way("compass", COMPASS[side]) if isinstance(side, str) and side in COMPASS
           else Way("house", SIDES[side]) if isinstance(side, str) and side in SIDES else None)
    pick = lambda key, table: table.get(raw.get(key)) if isinstance(raw.get(key), str) else None
    return Heard(
        smoke=raw["smoke"] if raw.get("smoke") in ("sees", "smells", "no") else "", way=way, close=pick("close", yes), come=pick("come", yes),
        minutes=minutes if isinstance(minutes, int) and not isinstance(minutes, bool) and 0 <= minutes <= 240 else None, pump=pick("pump", yes),
        asks=raw["asks"] if raw.get("asks") in ASKS else "",
    )


SMELL = re.compile(r"\b(?:smell\w*|stink\w*|stench|reek\w*|odou?r|nose|bau\w*|\w*cium|menyengat|hidung)\b", re.I)
PUMP = re.compile(r"\b(?:pump\w*|pompa\w*)\b", re.I)


def settle(h: Heard, text: str, words, places: dict[str, str]) -> Heard:
    """The model finds the meaning, but a fact only counts if its words were really said. Small models like to add things."""
    way, minutes, smoke = h.way, h.minutes, h.smoke
    if way and way.kind == "place" and not words.says(text, way.value, places.get(way.value, way.value)):
        way = None
    said = words.way(text, places)
    if said and (not way or way.kind == "house" and said.kind != "house"):
        way = said
    if minutes is not None and minutes not in (numbers := words.numbers(text)):
        minutes = max(numbers) if numbers else None
    if smoke == "smells" and not SMELL.search(text):  # "something grey is coming up there" is seen, not smelled
        smoke = "sees" if way else ""
    if h.come is not None:  # a helper
        way, smoke = None, ""
        minutes = minutes if minutes is not None or h.come is False else next(iter(words.numbers(text)), None)
    if h.close is False and words.far(text) is False:  # "it is not far from here" is no reason to stay
        h = replace(h, close=None)
    return replace(h, smoke=smoke, way=way if smoke == "sees" or h.smoke in ("", "sees") else None, minutes=minutes, pump=h.pump if PUMP.search(text) else None)


class Interview(Line):
    """A call in which Halo asks and a person answers. The questions themselves are in talks.py."""

    talk = None
    brain = None
    _thinking = False
    _unheard = ""  # said while the model was still thinking about it: people pause in the middle of a sentence

    async def _hear(self, text: str) -> None:
        """Danger first, then what people say on any phone call, then the answer: by fixed words if they are enough, otherwise by the model."""
        if self._unheard:
            text = f"{self._unheard} {text}"
        self._hush()
        words = WORDS[self.lang]
        machine = words.machine(text)
        if not machine and self.talk.KIND == "resident" and words.trapped(text):
            self._unheard = ""
            return await self._rescue()
        if self._just_picked_up(text):
            return await self._start_over()
        asked, rest = words.asks(text)
        plain = self.talk.knows(words, rest)
        if asked and not plain and not machine and (not self.brain or len(rest.split()) <= 3):
            self._unheard = ""
            return await self._small_talk(asked, text)
        if self.brain and not machine and (len(rest.split()) > LONG or not plain):
            self._unheard = text
            self._speech = asyncio.create_task(self._understand(text))
        else:
            self._unheard = ""
            await self._say_all(self.talk.hear(text, self.lang))

    def _just_picked_up(self, text: str) -> bool:
        """"Yes?" before the question was asked is how people pick up a phone, not an answer."""
        return not self.typed and self.now() < self._asked_by and WORDS[self.lang].bare_yes(text)

    async def _small_talk(self, asked: str, text: str) -> None:
        """They asked something, or said "hello?", "sorry?" or "hold on". No model is needed for that."""
        if asked == "hello" and self.talk.stage in ("smoke", "come"):
            return await self._start_over()
        if asked == "human":
            return await self._want_person()
        if asked == "language":
            await self._switch()
            return await self._say_all(self.talk.question(self.lines))
        if asked == "wait":
            self._nudged = self.now() + LOOKING
        await self._say_all(self.talk.hear(text, self.lang))

    async def _start_over(self) -> None:
        """They talked into the greeting, so they have not heard who is calling."""
        raise NotImplementedError

    async def _rescue(self) -> None:
        """Somebody in this home is in danger."""
        raise NotImplementedError

    async def _want_person(self) -> None:
        """They would rather talk to a person."""
        raise NotImplementedError

    @asynccontextmanager
    async def _patiently(self):
        """Nobody should hear silence while the model thinks."""
        async def later():
            await asyncio.sleep(self.cfg.filler)
            await self.say("moment", hold=True)
        task = None if self.typed else asyncio.create_task(later())  # the website shows that Halo is thinking
        try:
            yield
        finally:
            if task:
                task.cancel()

    async def _hear_key(self, digit: str) -> None:
        """A key is certain, so it replaces whatever is still being understood."""
        self._hush()
        self._unheard = ""
        await self._say_all(self.talk.key(digit))

    def _interrupted(self) -> None:
        if not self._unheard:  # a noise must not make Halo forget what was just said
            self._hush()

    async def _understand(self, text: str) -> None:
        self._thinking = True
        t, places = self.lines, self.talk.incident.village.places
        question = " ".join(self.text(key, **values) for key, values in self.talk.question(t))
        try:
            async with self._patiently():
                heard = await asyncio.wait_for(self.brain.listen(self.talk.KIND, text, question, t.NAME, {p: t.place(p) for p in places}), self.cfg.llm_timeout)
        except (BrainError, asyncio.TimeoutError):  # slow, down or confused: the fixed words do what they can
            heard = None
        finally:
            self._thinking = False
        self._unheard = ""
        if heard:
            facts = t.facts(heard)
            if facts:
                self.log("understood", " · ".join(facts))
            await self._say_all(self.talk.understood(heard, t))
        else:
            await self._say_all(self.talk.hear(text, self.lang))

    async def _say_all(self, lines) -> None:
        """Several lines are one answer: without ``hold`` Twilio would drop each of them as soon as the next one arrives."""
        for i, (key, values) in enumerate(lines, 1):
            await self.say(key, hold=i < len(lines) or self.talk.done, **values)
        if self.talk.done:
            await self._talked()

    async def _talked(self) -> None:
        """Nothing more to ask."""
        raise NotImplementedError
