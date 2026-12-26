"""How Halo understands people who talk the way people talk.

  "Well, I'm in the kitchen, and there's something grey coming up over the mosque, quite far off."

The model turns that into facts from fixed lists. The facts are checked here, and Halo reads them back: "You see smoke
toward the mosque, not close to your house, is that right?" Only the person's own yes puts a direction on the map or a
helper on the list. So the model does the listening, and the person stays the witness.

Short, plain answers ("yes", "behind the mosque", a key) never wait for the model.
"""
from __future__ import annotations

import asyncio
from dataclasses import dataclass

from .incident import Way
from .line import Line
from .peat_words import WORDS

class BrainError(Exception):
    """The model is down, slow or confused."""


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
Halo has just asked: "{question}"
You get the answer in {language}, as speech recognition wrote it, so expect small mistakes, half sentences and side remarks.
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


def task(kind: str, question: str, language: str, places: dict[str, str]) -> tuple[str, dict]:
    """The instruction and the only form in which the model can answer. ``places``: id -> how it is called."""
    asks = _one_of("nothing", *ASKS)
    if kind == "crew":
        return (HELPER.format(whom="somebody who volunteered to help", question=question, language=language),
                _object(come=_one_of("yes", "no", "unknown"), minutes={"type": "integer"}, pump=_one_of("yes", "no", "unknown"), asks=asks))
    names = "; ".join(f"{k} ({v})" for k, v in places.items())
    return (RESIDENT.format(whom="the homes around it and asks what they see", question=question, language=language, places=names),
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


class Interview(Line):
    """A call in which Halo asks and a person answers. The questions themselves are in talks.py."""

    talk = None
    brain = None
    _thinking = False
    _unheard = ""  # said while the model was still thinking about it: people pause in the middle of a sentence

    async def _hear(self, text: str) -> None:
        if self._unheard:
            text = f"{self._unheard} {text}"
        self._hush()
        words = WORDS[self.lang]
        if self.brain and not words.machine(text) and (len(text.split()) > LONG or not self.talk.knows(words, text)):
            self._unheard = text
            self._speech = asyncio.create_task(self._understand(text))
        else:
            self._unheard = ""
            await self._say_all(self.talk.hear(text, self.lang))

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
        raise NotImplementedError
