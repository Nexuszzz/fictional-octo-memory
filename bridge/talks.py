"""Two short talks. A resident says what they see and which way; a helper says whether and when they can come.

Every answer is written down at once, so a call that drops in the middle still helps. ``answer`` methods return the
lines to say as (key, values), and ``done`` is True when there is nothing more to ask.
"""
from __future__ import annotations

from .incident import Entry, Incident, Status, Way
from .peat_words import WORDS

MAX_CONFUSED = 2
KEYPAD = {"2": 0, "3": 45, "6": 90, "9": 135, "8": 180, "7": 225, "4": 270, "1": 315}  # a phone's keys as a compass


class Talk:
    def __init__(self, incident: Incident, entry: Entry, stage: str):
        self.incident, self.entry, self.stage, self.done = incident, entry, stage, False
        self._confused = 0

    def hear(self, text: str, lang: str) -> list[tuple[str, dict]]:
        words = WORDS[lang]
        if words.machine(text):
            self.silent()
            self.done = True
            return []
        return getattr(self, "_" + self.stage)(words, text, "")

    def key(self, digit: str) -> list[tuple[str, dict]]:
        return getattr(self, "_" + self.stage)(None, "", digit)

    def _ask(self, stage: str):
        self.stage, self._confused = stage, 0
        return [(self.PREFIX + stage, {})]

    def _end(self, line: str, **values):
        self.done = True
        return [(line, values)]

    def _again(self):
        self._confused += 1
        if self._confused > MAX_CONFUSED:
            self.silent()
            return self._end("confused")
        return [(self.PREFIX + self.stage + "_again", {})]


class Witness(Talk):
    """smoke -> (smell) -> way -> close"""

    PREFIX = "w_"

    def __init__(self, incident: Incident, entry: Entry):
        super().__init__(incident, entry, "smoke")
        self.sees = False

    def _saw(self, status: Status, way: Way | None = None, close: bool | None = None, by: str = "resident") -> None:
        self.incident.saw(self.entry.who.n, status, way, close, by)

    def model_heard(self, sees: bool) -> list[tuple[str, dict]]:
        """The model understood a free sentence. It may report smoke; "no smoke" the person must say plainly."""
        if sees:
            self._saw(Status.SEES, by="model")
            self.sees = True
            return self._ask("way")
        return self._again()

    def _smoke(self, words, text, digit):
        kind = words.smoke(text) if words else {"1": "yes", "2": "no"}.get(digit)
        if kind in ("yes", "sees"):
            way = words.way(text, self.incident.village.places) if words else None
            self._saw(Status.SEES, way)
            self.sees = True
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
            self._saw(Status.CLEAR)
            return self._end("w_clear")
        return self._again()

    def _way(self, words, text, digit):
        if digit == "5":
            self._saw(Status.SEES, close=True)
            return self._end("w_leave")
        way = words.way(text, self.incident.village.places) if words else Way("compass", KEYPAD[digit]) if digit in KEYPAD else None
        if not way:
            return self._again()
        self._saw(Status.SEES, way)
        return self._ask("close")

    def _close(self, words, text, digit):
        yes = words.yes(text) if words else {"1": True, "2": False}.get(digit)
        if yes is None:
            return self._again()
        self._saw(Status.SEES, close=yes)
        return self._end("w_leave" if yes else "w_thanks")

    def silent(self) -> None:
        if not self.done:
            self.incident.saw(self.entry.who.n, Status.SILENT)


class Volunteer(Talk):
    """come -> minutes -> pump"""

    PREFIX = "v_"

    def __init__(self, incident: Incident, entry: Entry):
        super().__init__(incident, entry, "come")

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
