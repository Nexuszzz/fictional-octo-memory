"""English speech to a Plan. No model, no waiting: the same words always give the same plan."""
from __future__ import annotations

import re

from . import grammar
from .plan import Action, Kind, Plan, Question, Verb

LANGUAGE = "en-US"

# "do not ..." always means hold still: "don't move", "don't go", "do not land".
_STOP = re.compile(
    r"\b(stop|stopped|stopping|halt|freeze|whoa|woah|abort|cancel|pause|hover|wait|stay|not|never|emergency|careful"
    r"|hold (?:on|it|still|position|there)|watch out|no no)\b|^\W*(?:no|nope)\W*$"
)
_LAND = re.compile(
    r"\b(land|lands|landing|touch ?down|(?:set|put|bring) (?:it|the drone|yourself) down|come down now|(?:down )?to the ground)\b"
)
_NOT_LAND = re.compile(r"\b(?:not|no|never)\b[^,]*\bland(?:ing)?\b")
_TAIL = re.compile(r"^(?P<head>.+?)\W+(?:and then|then|and)\s+(?:(?:please|you|just|can|it)\s+)*(?P<word>land|stop)(?:\s+(?:there|here|please|again|it|safely))*\W*$")

_STATUS = re.compile(r"\b(battery|status|altitude|how (?:high|far) (?:are|is|have|did)|where (?:are you|is (?:it|the drone)|am i)|your (?:position|height|location))\b")
_HELP = re.compile(r"\b(help|what (?:can|do|should) (?:you|i) (?:do|say)|how (?:do|does) (?:i|this|it)|(?:which|what) commands|how (?:far|high) can)\b")
_CODE = re.compile(r"\b(?:(?:view|viewing|web|website|access) code|the code|my code)\b")
_BYE = re.compile(r"\b(goodbye|good bye|bye|hang up|that is all|i am done|end (?:the )?call)\b")
_CHAT = re.compile(r"^(?:\W*(?:okay|ok|yes|yeah|yep|sure|thanks|thank you|great|good|nice|cool|wow|perfect|alright|hello|hi|hey|very|much|so)\b)+\W*$")

_UNITS = {
    **dict.fromkeys(("meter", "meters", "metre", "metres", "m"), 100.0),
    **dict.fromkeys(("centimeter", "centimeters", "centimetre", "centimetres", "centi", "cm"), 1.0),
    **dict.fromkeys(("foot", "feet", "ft"), 30.48),
    **dict.fromkeys(("inch", "inches"), 2.54),
    **dict.fromkeys(("yard", "yards"), 91.44),
}
_DEGREES = ("degree", "degrees")
_SMALL = {w: n for n, w in enumerate(
    "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".split())}
_TENS = {w: 10 * n for n, w in enumerate("twenty thirty forty fifty sixty seventy eighty ninety".split(), 2)}

# Longest phrase first. The value is the token it becomes; None drops the words.
_F, _B, _L, _R, _U, _D = (("dir", v) for v in (Verb.FORWARD, Verb.BACK, Verb.LEFT, Verb.RIGHT, Verb.UP, Verb.DOWN))
_PHRASES = {
    "take off": ("takeoff", 0), "takeoff": ("takeoff", 0), "lift off": ("takeoff", 0), "liftoff": ("takeoff", 0),
    "launch": ("takeoff", 0), "start flying": ("takeoff", 0), "get in the air": ("takeoff", 0),
    "forward": _F, "forwards": _F, "foreword": _F, "ahead": _F, "straight": _F, "in front": _F, "onward": _F,
    "down the road": _F, "down the street": _F, "down the path": _F, "up the road": _F, "up the street": _F, "along the road": _F,
    "back up": _B, "back": _B, "backward": _B, "backwards": _B, "reverse": _B, "behind": _B,
    "left": _L, "right": _R,
    "up": _U, "upward": _U, "upwards": _U, "higher": _U, "climb": _U, "rise": _U, "ascend": _U, "raise": _U,
    "down": _D, "downward": _D, "downwards": _D, "lower": _D, "descend": _D,
    "turn around": ("turn", 180), "turn back": ("turn", 180), "turn all the way around": ("turn", 180), "u turn": ("turn", 180),
    "face the other way": ("turn", 180), "spin around": ("turn", 180), "turn it around": ("turn", 180),
    "turn": ("turn", 0), "rotate": ("turn", 0), "spin": ("turn", 0), "pivot": ("turn", 0), "face": ("turn", 0), "yaw": ("turn", 0),
    "clockwise": ("cw", 0), "counterclockwise": ("ccw", 0), "counter clockwise": ("ccw", 0), "anticlockwise": ("ccw", 0), "anti clockwise": ("ccw", 0),
    "slide": ("slide", 0), "strafe": ("slide", 0), "shift": ("slide", 0),
    "a bit": ("bit", 0), "a little bit": ("bit", 0), "a little": ("bit", 0), "little bit": ("bit", 0), "slightly": ("bit", 0), "a touch": ("bit", 0), "a tiny bit": ("bit", 0),
    "look around": ("look", 0), "take a look": ("look", 0), "have a look": ("look", 0), "look": ("look", 0), "looking": ("look", 0),
    "check": ("look", 0), "check out": ("look", 0), "see": ("look", 0), "describe": ("look", 0), "inspect": ("look", 0), "show": ("look", 0),
    "what is": ("look", 0), "what do you see": ("look", 0), "what can you see": ("look", 0), "what you see": ("look", 0), "tell me what": ("look", 0),
    "take a picture": ("look", 0), "take a photo": ("look", 0), "picture": ("look", 0), "photo": ("look", 0),
    "and": ("sep", 0), "then": ("sep", 0), "and then": ("sep", 0), "after that": ("sep", 0), "next": ("sep", 0), "afterwards": ("sep", 0), ",": ("sep", 0),
    "if": ("if", 0), "unless": ("if", 0), "until": ("if", 0), "except": ("if", 0), "when": ("if", 0), "whether": ("if", 0), "before": ("if", 0),
    "up to": ("if", 0), "down to": ("if", 0), "as far as": ("if", 0), "is there": ("if", 0), "are there": ("if", 0), "could": None,
}
_FILLER = set(
    "please can could you would will i we want need to go move fly flying head travel come going keep continue the a an of it its drone "
    "halo just now let us make get for me my your at in on toward towards side direction way road path street route area more another "
    "again also some about around approximately exactly so um uh hey okay ok yes is what there here that this do with from by "
    "gently slowly carefully quickly tell give us out all right-hand left-hand".split()
)
_LONGEST = max(len(p.split()) for p in _PHRASES)


def normalize(text: str) -> str:
    t = text.lower().replace("\u2019", "'")
    t = re.sub(r"\b(ca|wo|do|does|did|is|are|was|were|have|has|could|would|should|must)n(?:'| )?t\b", lambda m: {"ca": "can", "wo": "will"}.get(m[1], m[1]) + " not", t).replace("cannot", "can not")
    for short, full in (("what's", "what is"), ("that's", "that is"), ("let's", "let us"), ("i'm", "i am"), ("it's", "it is"), ("there's", "is there"), ("where's", "where is"), ("you're", "you are")):
        t = t.replace(short, full)
    t = t.replace("\u00b0", " degrees ").replace("-", " ").replace("'", "")
    t = re.sub(r"(\d)\s*(cm|m|ft|meters?|metres?|feet|foot|degrees?)\b", r"\1 \2", t)
    t = re.sub(r"(?<!\d)[.,;:!?]+|[.,;:!?]+(?!\d)", " , ", t)
    return re.sub(r"\s+", " ", t).strip()


def urgent(text: str) -> str | None:
    """"stop", "land" or None. Looks at words only, so it also works on half-finished transcripts."""
    t = normalize(text)
    if _LAND.search(t) and not _NOT_LAND.search(t):
        return "land"
    return "stop" if _STOP.search(t) else None


def parse(text: str) -> Plan:
    t = normalize(text)
    if not re.search(r"\w", t):
        return Plan(Kind.CHAT)
    tail = _TAIL.match(t)
    if tail and not _STOP.search(tail["head"]) and not _LAND.search(tail["head"]):
        plan = grammar.build(tokens(tail["head"]))
        if plan.kind == Kind.STEPS:
            return Plan(Kind.STEPS, plan.actions + ((Action(Verb.LAND),) if tail["word"] == "land" else ()))
    word = urgent(t)
    if word:
        return Plan(Kind.LAND if word == "land" else Kind.STOP)
    if _CHAT.match(t):
        return Plan(Kind.CHAT)
    for pattern, kind in ((_CODE, Kind.CODE), (_STATUS, Kind.STATUS), (_HELP, Kind.HELP), (_BYE, Kind.BYE)):
        if pattern.search(t):
            return Plan(kind)
    return grammar.build(tokens(t))


def answer(question: Question, text: str) -> Plan | None:
    return grammar.answer(question, tokens(normalize(text)))


def tokens(t: str) -> list:
    words = re.findall(r"\d+(?:\.\d+)?|[a-z]+|,", t)
    out, i = [], 0
    while i < len(words):
        token, used = _amount(words, i)
        if token:
            out.append(token)
            i += used
            continue
        for size in range(min(_LONGEST, len(words) - i), 0, -1):
            phrase = " ".join(words[i:i + size])
            if phrase in _PHRASES:
                if _PHRASES[phrase]:
                    out.append(_PHRASES[phrase])
                i += size
                break
        else:
            if words[i] in _UNITS:
                out.append(("unit", _UNITS[words[i]]))
            elif words[i] in _DEGREES:
                pass
            elif words[i] not in _FILLER:
                out.append(("word", words[i]))
            i += 1
    return out


def _amount(words, i):
    """A number with its unit at position i -> (token, words used)."""
    value, n = _number(words, i)
    if value is None:
        # Speech recognition writes "go two meters" as "go to meters".
        if words[i] in ("to", "too", "for") and i + 1 < len(words) and words[i + 1] in ("meters", "metres", "feet", "centimeters"):
            value, n = (4 if words[i] == "for" else 2), 1
        elif words[i] in ("a", "an") and i + 1 < len(words) and words[i + 1] in _UNITS:
            value, n = 1, 1
        else:
            return None, 0
    j = i + n
    if j < len(words) and words[j] in ("a", "of") and j + 1 < len(words) and words[j + 1] in _UNITS:
        j += 1  # "half a meter", "a couple of meters"
    if j < len(words) and words[j] in _UNITS:
        unit = _UNITS[words[j]]
        j += 1
        if words[j:j + 3] == ["and", "a", "half"]:
            value, j = value + 0.5, j + 3  # "a meter and a half"
        return ("dist", value * unit), j - i
    if j < len(words) and words[j] in _DEGREES:
        return ("deg", value), j + 1 - i
    if words[i] == "one" and j - i == 1 and j < len(words) and words[j] not in (",", "and", "then"):
        return None, 0  # "that one there" is not a distance
    return ("num", value), j - i


def _number(words, i):
    w = words[i]
    if w[0].isdigit():
        value, n = float(w), 1
    elif w == "half":
        return 0.5, 1
    elif words[i:i + 2] == ["a", "half"]:
        return 0.5, 2
    elif words[i:i + 2] == ["a", "couple"]:
        return 2.0, 2
    elif words[i:i + 2] == ["a", "hundred"]:
        value, n = _below_hundred_after(words, i + 2, 100.0, 2)
    elif w in _SMALL or w in _TENS:
        value, n = _below_hundred(words, i)
        nxt = words[i + n] if i + n < len(words) else ""
        if nxt == "hundred":
            value, n = _below_hundred_after(words, i + n + 1, value * 100, n + 1)
        elif value == 1 and nxt in _TENS:  # "one fifty" = 150
            more, m = _below_hundred(words, i + n)
            value, n = 100 + more, n + m
    else:
        return None, 0
    if words[i + n:i + n + 1] == ["point"] and i + n + 1 < len(words) and words[i + n + 1] in _SMALL:
        value, n = value + _SMALL[words[i + n + 1]] / 10, n + 2
    if words[i + n:i + n + 3] == ["and", "a", "half"]:
        value, n = value + 0.5, n + 3
    return float(value), n


def _below_hundred(words, i):
    if words[i] in _TENS:
        if i + 1 < len(words) and 0 < _SMALL.get(words[i + 1], 0) < 10:
            return _TENS[words[i]] + _SMALL[words[i + 1]], 2
        return _TENS[words[i]], 1
    return _SMALL[words[i]], 1


def _below_hundred_after(words, j, value, n):
    k = j + 1 if words[j:j + 1] == ["and"] else j
    if k < len(words) and (words[k] in _SMALL or words[k] in _TENS):
        more, m = _below_hundred(words, k)
        return value + more, n + (k - j) + m
    return value, n
