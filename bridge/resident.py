"""The short talk with somebody whose neighbour's house is burning: who is out, who is not, where are they.

Every answer is written down at once, the worst first, so a call that drops in the middle still helps.
Closing a home always takes two answers. One "yes" can be a reflex, or a voicemail greeting.
"""
from __future__ import annotations

from .fire_words import WORDS, Heard
from .incident import Home, Incident, Status

MAX_CONFUSED = 2


class Resident:
    """``answer`` returns the lines to say: (key, values). ``done`` is True when there is nothing more to ask."""

    def __init__(self, incident: Incident, home: Home, by: str = "resident"):
        self.incident, self.home, self.by = incident, home, by
        self.stage, self.done, self.trapped = "first", False, False
        self._confused = 0
        self._sure = False  # said "everyone is out" once already

    def hear(self, text: str, lang: str) -> list[tuple[str, dict]]:
        if self.stage == "room":
            return self._room(text)
        return self.answer(WORDS[lang].resident(text))

    def key(self, digit: str) -> list[tuple[str, dict]]:
        """1 = yes, everyone is out. 2 = no, someone is inside. While a number is asked, the key is the number."""
        if self.stage in ("count", "inside_count") and digit in "0123456789":
            return self.answer(Heard("number", int(digit)))
        return self.answer(Heard({"1": "yes", "2": "no"}.get(digit, "unknown")))

    def model_heard(self, inside: bool) -> list[tuple[str, dict]]:
        """The language model understood a free sentence. It may raise the alarm; for "out" the person must say so."""
        if inside:
            self._report(Status.INSIDE, by="model")
            return self._ask("inside_count")
        return self._confusing()

    def silent(self) -> None:
        """The line ended, or nobody spoke."""
        if not self.done:
            self.incident.report(self.home.n, Status.SILENT, by=self.by)

    def answer(self, a: Heard) -> list[tuple[str, dict]]:
        if a.kind == "machine":
            self.silent()
            self.done = True
            return []
        if a.kind == "trapped":
            self.trapped = True
            self._report(Status.HELP, a.number or 1)
            self.stage = "room"
            return [("r_trapped", {})]
        if a.kind == "cannot_walk":
            self._report(Status.HELP, a.number)
            return self._ask("room")
        return getattr(self, "_" + self.stage)(a)

    # ---- one question each -------------------------------------------------------------------------------

    def _first(self, a: Heard):
        if a.kind in ("out", "yes"):
            self._sure = a.kind == "out"
            return self._ask("count")
        if a.kind in ("inside", "no"):
            self._report(Status.INSIDE, a.number)
            return self._ask("walk") if a.number else self._ask("inside_count")
        if a.kind == "away":
            return self._ask("away_sure")
        return self._confusing()

    def _count(self, a: Heard):
        if a.kind == "inside" or a.kind == "no" and a.number is None:
            self._report(Status.INSIDE, a.number)
            return self._ask("walk") if a.number else self._ask("inside_count")
        if a.number is not None:
            missing = self.home.people - a.number
            if missing <= 0:
                return self._close(Status.OUT, "r_out")
            self._report(Status.INSIDE, missing)
            self.stage = "walk"
            return [("r_short", {"people": self.home.people, "missing": missing})]
        if a.kind == "out" and self._sure:  # "yes, all of us are out", said twice
            return self._close(Status.OUT, "r_out")
        self._sure = self._sure or a.kind == "out"
        return self._confusing("r_count")

    def _inside_count(self, a: Heard):
        if a.number == 0 or a.kind == "out":
            return self._ask("count")  # they correct themselves: ask properly again
        self._report(Status.INSIDE, a.number)
        return self._ask("walk")

    def _walk(self, a: Heard):
        if a.kind == "out":
            return self._ask("count")
        self._report(Status.INSIDE if a.kind == "yes" else Status.HELP)  # in doubt, send help
        return self._ask("room")

    def _room(self, text: str):
        self.incident.report(self.home.n, self.incident.entries[self.home.n].status, room=" ".join(text.split())[:60], by=self.by)
        self.done = True
        return [("r_told_trapped" if self.trapped else "r_told", {})]

    def _away_sure(self, a: Heard):
        if a.kind in ("yes", "away", "out"):
            return self._close(Status.AWAY, "r_away")
        if a.kind in ("no", "inside"):
            self._report(Status.INSIDE, a.number)
            return self._ask("inside_count")
        return self._confusing("r_away_sure")

    # ---- helpers -----------------------------------------------------------------------------------------

    def _ask(self, stage: str):
        self.stage, self._confused = stage, 0
        return [("r_" + stage, {})]

    def _report(self, status: Status, inside: int | None = None, by: str = "") -> None:
        self.incident.report(self.home.n, status, inside, by=by or self.by)

    def _close(self, status: Status, line: str):
        self._report(status)
        self.done = True
        return [(line, {})]

    def _confusing(self, again: str = "r_again"):
        self._confused += 1
        if self._confused > MAX_CONFUSED:
            self.silent()
            self.done = True
            return [("r_confused", {})]
        return [(again, {})]
