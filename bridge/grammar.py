"""Turns language-neutral tokens into a Plan. The two parsers only differ in how they make tokens.

Token types: dist (cm), num, deg, bit, unit (cm per unit), dir (Verb), turn (0, or 180 for "turn around"),
cw/ccw, slide, look, takeoff, sep, if, word.
"""
from __future__ import annotations

from dataclasses import replace

from .plan import BIT_CM, Action, Draft, Kind, Plan, Question, Verb, split_move, split_turn

SIDES = {Verb.LEFT: Verb.CCW, Verb.RIGHT: Verb.CW}
SIZES = ("dist", "num", "deg", "bit")
UNKNOWN = Plan(Kind.UNKNOWN)


def build(tokens) -> Plan:
    if any(kind == "if" for kind, _ in tokens):
        return UNKNOWN  # conditions need understanding, not pattern matching
    items: list = []
    for part in _parts(tokens):
        if sum(kind == "word" for kind, _ in part) > 1:
            return UNKNOWN
        found = _read(part, after_turn=bool(items) and _is_turn(items[-1]))
        if found is None:
            return UNKNOWN
        if isinstance(found, Plan):
            return found
        items += found
    return finish(items) if items else UNKNOWN


def _is_turn(item) -> bool:
    return isinstance(item, Draft) and item.turn


def _parts(tokens):
    """Split at "then", "and", commas; glue a lonely size to the movement it belongs to."""
    parts, now = [], []
    for token in tokens:
        if token[0] == "sep":
            parts.append(now)
            now = []
        else:
            now.append(token)
    parts.append(now)
    out: list = []
    for part in parts:
        if not part:
            continue
        lonely = any(k in SIZES for k, _ in part) and all(k in SIZES + ("word",) for k, _ in part)
        if lonely and out and _wants_size(out[-1]):
            out[-1] = out[-1] + part
        else:
            out.append(part)
    return out


def _wants_size(part) -> bool:
    kinds = [k for k, _ in part]
    return any(k in ("dir", "turn") for k in kinds) and not any(k in SIZES for k in kinds)


def _read(part, after_turn: bool):
    """One part of a sentence -> list of Action/Draft, a Plan to return as is, or None when unclear."""
    drafts: list[Draft] = []
    loose: list = []
    look = takeoff = slide = False
    for kind, value in part:
        if kind == "look":
            look = True
        elif kind == "takeoff":
            takeoff = True
        elif kind == "slide":
            slide = True
        elif kind == "turn":
            if drafts and drafts[-1].turn and value == 180:
                drafts[-1].degrees = 180
            else:
                drafts.append(Draft(turn=True, degrees=value or None, verb=Verb.CW if value == 180 else None))
        elif kind in ("cw", "ccw"):
            verb = Verb(kind)
            if drafts and drafts[-1].turn:
                drafts[-1].verb = verb
            else:
                drafts.append(Draft(turn=True, verb=verb))
        elif kind == "dir":
            last = drafts[-1] if drafts else None
            if last and last.turn and value in SIDES and (last.verb is None or last.degrees == 180):
                last.verb = SIDES[value]
            elif last and not last.turn and last.verb == value:
                pass  # "straight ahead"
            elif last and not last.turn and last.verb is None:
                last.verb = value
            else:
                drafts.append(Draft(verb=value))
            if loose and _empty(drafts[-1]):
                _size(drafts[-1], loose.pop(0))
        elif kind in SIZES:
            if drafts and _empty(drafts[-1]) and not loose:
                _size(drafts[-1], (kind, value))
            else:
                loose.append((kind, value))
        elif kind == "unit":
            return None
    if loose:
        if drafts or len(loose) > 1:
            return None  # two sizes for one movement: do not choose
        draft = Draft()
        _size(draft, loose[0])
        if draft.degrees is not None:
            draft.turn = True
        elif after_turn:
            draft.verb = Verb.FORWARD  # "turn left and go two meters"
        drafts.append(draft)
    if slide and not drafts:
        return None

    out: list = [Action(Verb.TAKEOFF)] if takeoff else []
    if look:
        for d in list(drafts):
            if d.turn or not _empty(d):
                continue
            drafts.remove(d)
            if d.verb in (Verb.UP, Verb.DOWN):
                return Plan(Kind.CAMERA)
            if d.verb in SIDES:
                out.append(Action(SIDES[d.verb], 90))
            elif d.verb == Verb.BACK:
                out.append(Action(Verb.CW, 180))
    if takeoff and drafts and drafts[0].verb == Verb.UP and _empty(drafts[0]):
        drafts.pop(0)  # "take off, up"
    out += drafts
    if look:
        out.append(Action(Verb.LOOK))
    return out or None


def _empty(d: Draft) -> bool:
    return d.cm is None and d.degrees is None and d.number is None


def _size(d: Draft, token) -> None:
    kind, value = token
    if kind == "dist":
        d.cm = value
    elif kind == "bit":
        if d.turn:
            d.degrees = 30
        else:
            d.cm = BIT_CM
    elif kind == "deg" or d.turn:
        d.degrees = value
    else:
        d.number = value


def finish(items) -> Plan:
    """All drafts complete -> steps. Otherwise ask about the first gap; never fill it with a guess."""
    actions: list[Action] = []
    for n, item in enumerate(items):
        if isinstance(item, Action):
            actions.append(item)
            continue
        about = None
        if item.turn:
            if item.cm is not None:
                about = "turn_or_slide"
            elif item.verb is None:
                about = "side"
            elif item.degrees is not None and not 1 <= item.degrees <= 360:
                return UNKNOWN
        elif item.degrees is not None:
            return UNKNOWN
        elif item.verb is None:
            about = "direction"
        elif item.number is not None:
            about = "unit"
        elif item.cm is None:
            about = "distance"
        if about:
            return Plan(Kind.ASK, question=Question(about, tuple(items), n))
        if item.turn:
            actions += split_turn(item.verb, 90 if item.degrees is None else item.degrees)
        else:
            actions += split_move(item.verb, item.cm)
    return Plan(Kind.STEPS, tuple(actions))


def answer(question: Question, tokens) -> Plan | None:
    """Use a short reply such as "meters" to complete the plan. None: this was not an answer."""
    d, items = question.draft, list(question.items)
    values: dict = {}
    for kind, value in tokens:
        if kind in values and values[kind] != value:
            return None
        values[kind] = value
    new = None
    if question.about == "unit":
        if "dist" in values:
            new = replace(d, cm=values["dist"], number=None)
        elif "unit" in values:
            new = replace(d, cm=d.number * values["unit"], number=None)
    elif question.about == "distance":
        if "dist" in values:
            new = replace(d, cm=values["dist"])
        elif "bit" in values:
            new = replace(d, cm=BIT_CM)
        elif "num" in values:
            new = replace(d, number=values["num"])
    elif question.about == "direction" and "dir" in values:
        new = replace(d, verb=values["dir"])
    elif question.about == "side" and values.get("dir") in SIDES:
        new = replace(d, verb=SIDES[values["dir"]])
    elif question.about == "turn_or_slide" and d.verb in (Verb.CW, Verb.CCW):
        side = Verb.LEFT if d.verb == Verb.CCW else Verb.RIGHT
        if "slide" in values or "dist" in values:
            new = Draft(verb=side, cm=d.cm)
        elif "turn" in values:
            new = Draft(turn=True, verb=d.verb, degrees=90)
    if new is None:
        return None
    items[question.index] = new
    return finish(items)
