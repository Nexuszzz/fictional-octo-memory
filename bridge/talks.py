"""Two short talks. A resident says what they see and which way; a helper says whether and when they can come.

Every answer is written down at once, so a call that drops in the middle still helps. ``hear``, ``key`` and
``understood`` return the lines to say as (key, values), and ``done`` is True when there is nothing more to ask.
"""
from __future__ import annotations

from dataclasses import replace

from .hearing import Heard
from .incident import Entry, Incident, Status, Way
from .line import LANGUAGES
from .peat_words import WORDS

MAX_CONFUSED = 2
KEYPAD = {"2": 0, "3": 45, "6": 90, "9": 135, "8": 180, "7": 225, "4": 270, "1": 315}  # a phone's keys as a compass
Lines = list[tuple[str, dict]]


class Talk:
    PREFIX = KIND = ""
    ANSWERS: dict[str, str] = {}  # where the answer differs from the usual one

    def __init__(self, incident: Incident, entry: Entry, stage: str):
        self.incident, self.entry, self.stage, self.done = incident, entry, stage, False
        self._confused = self._denied = 0
        self._claim: Heard | None = None  # what the model understood, waiting for the person's yes
        self._before = stage  # the question that was open when it was read back
        self._voice = None  # the lines of the language they speak; None after a key, which nobody can mishear

    # ---- the three ways to answer --------------------------------------------------------------------------

    def hear(self, text: str, lang: str) -> Lines:
        """Fixed words."""
        words = WORDS[lang]
        if words.machine(text):
            self.silent()
            self.done = True
            return []
        self._voice = LANGUAGES[lang][1]
        asked, rest = words.asks(text)
        if not asked:
            return getattr(self, "_" + self.stage)(words, text, "")
        if not self.knows(words, rest):
            return [("take_time", {})] if asked == "wait" else self._reply(asked) + self.question(self._voice)
        return self._reply(asked) + getattr(self, "_" + self.stage)(words, rest, "")

    def _reply(self, asked: str) -> Lines:
        """A fixed answer to what they asked, and nothing after "sorry?" or "hold on"."""
        if asked in ("wait", "again", "human", "language"):
            return []
        return [("here" if asked == "hello" else self.ANSWERS.get(asked, "a_" + asked), {})]

    def key(self, digit: str) -> Lines:
        self._voice = None
        return getattr(self, "_" + self.stage)(None, "", digit)

    def understood(self, h: Heard, lines) -> Lines:
        """What the model heard. A question of theirs is answered first, with a fixed line."""
        self._voice = lines
        answer = [(self.ANSWERS.get(h.asks, "a_" + h.asks), {})] if h.asks else []
        return answer + self._facts(h, lines)

    def knows(self, words, text: str) -> bool:
        """The fixed words understand this as an answer to the open question."""
        raise NotImplementedError

    def _facts(self, h: Heard, lines) -> Lines:
        raise NotImplementedError

    # ---- asking --------------------------------------------------------------------------------------------

    def question(self, lines) -> Lines:
        """The open question, short."""
        if self.stage == "right":
            return self._read_back(lines)
        return [(self.PREFIX + ("way_short" if self.stage == "way" else self.stage), {})]

    def _read_back(self, lines) -> Lines:
        return [("right", {"what": lines.cap(lines.claim(self._claim))})]

    def _claimed(self, h: Heard, lines) -> Lines:
        if self.stage != "right":
            self._before = self.stage
        self._claim, self.stage, self._confused = h, "right", 0
        return self._read_back(lines)

    def _unsaid(self, h: Heard, lines) -> Lines:
        """No fact in it. After an answer to their question, ask ours again; otherwise ask more plainly."""
        return self.question(lines) if h.asks else self._again()

    def _denial(self) -> Lines:
        """ "No, that is not right." Ask again, and after the second time show the keys, which nobody can mishear."""
        self._claim, self._denied = None, self._denied + 1
        asked = self._ask(self._before)
        return asked if self._denied < 2 else self.plainly()

    def _ask(self, stage: str) -> Lines:
        self.stage, self._confused = stage, 0
        return [(self.PREFIX + stage, {})]

    def _end(self, line: str, **values) -> Lines:
        self.done = True
        return [(line, values)]

    def _again(self) -> Lines:
        self._confused += 1
        if self._confused > MAX_CONFUSED:
            self.silent()
            return self._end("confused")
        if self._voice and self._confused == 1:  # as a person would: ask once more. The keys come after that
            return [("sorry", {})] + self.question(self._voice)
        return self.plainly()

    def plainly(self) -> Lines:
        """The open question with its keys."""
        return [("right_again" if self.stage == "right" else self.PREFIX + self.stage + "_again", {})]


class Witness(Talk):
    """smoke -> (smell) -> way -> close, or everything at once in the person's own words -> right?"""

    PREFIX, KIND = "w_", "resident"

    def __init__(self, incident: Incident, entry: Entry):
        super().__init__(incident, entry, "smoke")
        self.sees = False

    def _saw(self, status: Status, way: Way | None = None, close: bool | None = None, by: str = "resident") -> None:
        self.incident.saw(self.entry.who.n, status, way, close, by)

    def knows(self, words, text):
        way = words.way(text, self.incident.village.places)
        known = {"smoke": words.smoke(text), "smell": words.smoke(text), "way": way, "close": words.close(text), "right": words.agrees(text) if way is None else way}
        return known[self.stage] is not None

    def _facts(self, h, lines):
        """The model may report smoke at once. "No smoke" and every direction need the person's yes."""
        if h.smoke == "sees" and not self.sees:
            self.sees = True
            self._saw(Status.SEES, by="model")
        if self.sees and h.close:  # no more questions: whoever is close to it must go
            self._saw(Status.SEES, close=True)
            return self._end("w_leave")
        if self.sees:
            if self.stage in ("smoke", "smell"):
                self._ask("way")
                if not h.way:
                    return self.question(lines) if h.asks else [("w_way", {})]
            if h.way:
                return self._claimed(replace(h, smoke="sees"), lines)
            if self.stage == "right" and h.close is False:
                return self._claimed(replace(self._claim, close=False), lines)
            if self.stage == "close" and h.close is False:
                return self._claimed(Heard(close=False), lines)
        elif h.smoke == "smells":
            self._saw(Status.SMELLS, by="model")
            return self._end("w_smells")
        elif h.smoke == "no" and self.stage == "smoke":
            return self._claimed(Heard(smoke="no"), lines)
        return self._unsaid(h, lines)

    def _right(self, words, text, digit):
        agrees = words.agrees(text) if words else {"1": True, "2": False}.get(digit)
        other = words.way(text, self.incident.village.places) if words and not agrees else None
        if other and other != Way("house", 90):  # "no, behind the bridge"; "not right" is no direction
            self._saw(Status.SEES, other)
            return self._ask("close")
        if agrees is None:
            return self._again()
        if not agrees:
            return self._denial()
        h, self._claim = self._claim, None
        if h.smoke == "no":
            return self._ask("smell")
        self._saw(Status.SEES, h.way, h.close)
        return self._ask("close") if h.close is None else self._end("w_leave" if h.close else "w_thanks")

    def _smoke(self, words, text, digit):
        kind = words.smoke(text) if words else {"1": "yes", "2": "no"}.get(digit)
        if kind in ("yes", "sees"):
            way = words.way(text, self.incident.village.places) if words else None
            self.sees = True
            if way and words.far(text):
                return self._all_said(way)
            self._saw(Status.SEES, way)
            return self._ask("close" if way else "way")
        if kind == "smells":
            return self._smell(words, "", "1")
        return self._ask("smell") if kind == "no" else self._again()

    def _smell(self, words, text, digit):
        kind = words.smoke(text) if words and text else {"1": "yes", "2": "no"}.get(digit)
        if kind == "sees":
            return self._smoke(words, text, digit)
        if kind in ("yes", "smells"):
            self._saw(Status.SMELLS)
            return self._end("w_smells")
        if kind == "no":
            if words and words.unsure(text):  # not knowing is not the same as "no": they are called again
                self.silent()
            else:
                self._saw(Status.CLEAR)
            return self._end("w_clear")
        return self._again()

    def _way(self, words, text, digit):
        if digit == "5":
            self._saw(Status.SEES, close=True)
            return self._end("w_leave")
        way = words.way(text, self.incident.village.places) if words else Way("compass", KEYPAD[digit]) if digit in KEYPAD else None
        if not way and words and words.unsure(text):  # smoke without a direction still counts
            return self._ask("close")
        if not way:
            return self._again()
        if words and words.far(text):
            return self._all_said(way)
        self._saw(Status.SEES, way)
        return self._ask("close")

    def _all_said(self, way: Way) -> Lines:
        """ "In the south, quite far away." Nobody wants to be asked right afterwards whether it is close."""
        self._saw(Status.SEES)
        self.stage = "way"
        return self._claimed(Heard(smoke="sees", way=way, close=False), self._voice)

    def _close(self, words, text, digit):
        yes = words.close(text) if words else {"1": True, "2": False}.get(digit)
        if words and words.unsure(text):
            return self._end("w_thanks")
        if yes is None:
            return self._again()
        self._saw(Status.SEES, close=yes)
        return self._end("w_leave" if yes else "w_thanks")

    def trapped(self) -> None:
        """Somebody there is in danger. No more questions."""
        self.incident.needs_help(self.entry.who.n)
        self.done = True

    def silent(self) -> None:
        if not self.done:
            self.incident.saw(self.entry.who.n, Status.SILENT)


class Volunteer(Talk):
    """come -> minutes -> pump, or everything at once in the person's own words -> right?"""

    PREFIX, KIND = "v_", "crew"
    ANSWERS = {"do": "a_meet", "where": "a_meet", "danger": "a_wait"}

    def __init__(self, incident: Incident, entry: Entry):
        super().__init__(incident, entry, "come")

    def knows(self, words, text):
        known = {"come": words.yes, "minutes": words.number, "pump": words.yes, "right": words.agrees}
        return known[self.stage](text) is not None

    def _facts(self, h, lines):
        """Nobody is put on the list, or taken off it, without their yes."""
        if h.come is False or h.minutes is not None or h.pump is not None:
            return self._claimed(replace(h, come=h.come is not False), lines)
        if h.come and self.stage == "come":
            return self._ask("minutes")  # their answer to that is the yes
        return self._unsaid(h, lines)

    def _right(self, words, text, digit):
        agrees = words.agrees(text) if words else {"1": True, "2": False}.get(digit)
        if agrees is None:
            return self._again()
        if not agrees:
            return self._denial()
        h, self._claim = self._claim, None
        if not h.come:
            self.incident.answered(self.entry.who.name, Status.CANNOT)
            return self._end("v_cannot")
        self.incident.answered(self.entry.who.name, Status.COMING, h.minutes, h.pump)
        return self._ask("minutes") if self.entry.minutes is None else self._ask("pump") if self.entry.pump is None else self._end("v_thanks")

    def _come(self, words, text, digit):
        yes = words.yes(text) if words else {"1": True, "2": False}.get(digit)
        if yes is None:
            return self._again()
        if not yes:
            self.incident.answered(self.entry.who.name, Status.CANNOT)
            return self._end("v_cannot")
        minutes = words.number(text) if words else None
        self.incident.answered(self.entry.who.name, Status.COMING, minutes)
        return self._ask("pump" if minutes is not None else "minutes")

    def _minutes(self, words, text, digit):
        minutes = words.number(text) if words else 10 * int(digit) if digit in "123456" and digit else None
        if minutes is None or not 0 <= minutes <= 240:
            return self._again()
        self.incident.answered(self.entry.who.name, Status.COMING, minutes)
        return self._ask("pump")

    def _pump(self, words, text, digit):
        yes = words.yes(text) if words else {"1": True, "2": False}.get(digit)
        if yes is None:
            return self._again()
        self.incident.answered(self.entry.who.name, Status.COMING, pump=yes)
        return self._end("v_thanks")

    def silent(self) -> None:
        if not self.done:
            self.incident.answered(self.entry.who.name, Status.SILENT)
