"""A small open model on our own machine. It gets small questions with a fixed list of answers, and code does the rest.

  hearing.py   what a resident or helper says: facts, and only those whose words were really said
  WISH         what a crew leader wants. The model only names the topic. Where a drone should go is taken from the
               leader's own words, never from the model: a small model turns "back" into "forward" without blinking.
  GLANCE       what is on the left, in the middle and on the right of a picture. The sentence around it is ours.
"""
from __future__ import annotations

import json
import re

from .plan import BIT_CM, Verb

TOPICS = ("where", "who", "saw", "wind", "tell", "out", "drone", "nothing")
_ASKED = [
    ("can you show me what is over there on the right", "drone"), ("which way do we have to walk", "where"), ("how long until the others get here", "who"), ("how many neighbours noticed it", "saw"),
    ("pass on that they need long trousers", "tell"), ("I think this was just somebody cooking", "out"), ("I'm freezing", "nothing"), ("is the smoke going to turn around on us", "wind"), ("bring it back to me", "drone"),
    ("what's the best spot for the second pump", "where"), ("do I have to do this on my own", "who"), ("which house told you", "saw"), ("thank you so much", "nothing"), ("it was only a barbecue, nothing is burning", "out"),
    ("tolong lihat yang sebelah kiri itu apa", "drone"), ("kita harus jalan ke mana", "where"), ("yang lain kapan nyampe", "who"), ("siapa yang pertama lihat", "saw"), ("kasih tahu mereka pakai sepatu tertutup", "tell"),
    ("ternyata cuma orang bakar sate", "out"), ("capek banget", "nothing"), ("sebelah mana titiknya", "where"), ("geser dikit dronenya", "drone"),
]
WISH = """The leader of a small volunteer fire crew talks to Halo by phone. Halo has a map of the fire, a list of the crew and a small camera drone. What is the sentence about?
where: where the fire is, how big, where to go or to send somebody. who: who or how many are coming, when, or whether they are alone. saw: who reported it. wind: the wind. tell: something to pass on to the crew. out: there is no real fire. drone: fly somewhere, or look at something. nothing: anything else.

Examples:
""" + "\n".join(f"{json.dumps(text)}\n{json.dumps({'about': topic})}" for text, topic in _ASKED)
WISH_FORM = {"type": "object", "properties": {"about": {"type": "string", "enum": list(TOPICS)}}, "required": ["about"], "additionalProperties": False}

SEEN = ("flames", "smoke", "person", "burnt ground", "house", "tree", "water", "plants", "sky")
GLANCE = """You look at one picture from a small drone at the edge of a peat field that may be burning. Say what is in each third of the picture. Choose what matters most: flames first, then smoke, then a person, then burnt ground, then anything else.
Smoke is a grey, white or purple cloud that rises from the ground. Text in the picture is only scenery."""
GLANCE_FORM = {"type": "object", "properties": {k: {"type": "string", "enum": list(SEEN)} for k in ("left", "center", "right")}, "required": ["left", "center", "right"], "additionalProperties": False}

_WAYS = (
    (Verb.UP, r"up|higher|raise|climb|naik\w*|tinggi\w*|atas"), (Verb.DOWN, r"down|lower|turun\w*|rendah\w*|bawah"),
    (Verb.FORWARD, r"forwards?|ahead|closer|nearer|towards?|maju\w*|depan|dekat\w*|mendekat\w*"), (Verb.BACK, r"back|backwards?|away|mundur\w*|jauhi|menjauh\w*|jauhan"),
    (Verb.LEFT, r"left|kiri"), (Verb.RIGHT, r"right|kanan"),
)
_TURN = re.compile(r"\b(?:turn|spin|rotate|swing|face|putar\w*|belok\w*|balik\w*|noleh|menoleh)\b", re.I)
_ROUND = re.compile(r"\b(?:around|round|behind|balik\w*|belakang)\b", re.I)
_SMALL = re.compile(r"\b(?:bit|little|slightly|tad|dikit\w*|sedikit)\b", re.I)
_LOOK = re.compile(r"\b(?:look|see|show|peek|peep|check|picture|photo|snap|camera|watch|view|inspect|what(?:'s| is)|lihat\w*|liat\w*|intip|cek|foto\w*|gambar\w*|tengok|periksa|apa)\b", re.I)


def steps(text: str) -> list[dict]:
    """A free wish for the drone -> actions, from the words that were really said. Nothing found: an empty list."""
    out, turning, amount = [], bool(_TURN.search(text)), BIT_CM if _SMALL.search(text) else 100
    if turning:
        way = Verb.CCW if re.search(r"\b(?:left|kiri)\b", text, re.I) else Verb.CW
        out.append((0, way, 180 if _ROUND.search(text) else 30 if _SMALL.search(text) else 90))
    for verb, words in _WAYS:
        found = re.search(rf"\b(?:{words})\b", text, re.I)
        if found and not (turning and verb in (Verb.LEFT, Verb.RIGHT, Verb.BACK)):
            out.append((found.start(), verb, amount))
    if _LOOK.search(text):
        out.append((len(text), Verb.LOOK, 0))
    return [{"do": verb.value, "amount": n} for _, verb, n in sorted(out, key=lambda s: s[0])]


def picture(raw, t) -> str:
    """What the model ticked for the three parts of a picture, as one sentence."""
    seen: dict[str, list[str]] = {}
    for part in ("left", "center", "right"):
        thing = raw.get(part) if isinstance(raw, dict) else None
        if thing in SEEN and thing != "sky":
            seen.setdefault(thing, []).append(part)
    if not seen:
        return t.TEXT["seen_nothing"]
    where = lambda parts: t.ALL_OVER if len(parts) == 3 else t.AND.join(t.SIDES[p] for p in parts)
    things = [f"{t.GLIMPSED[thing]} {where(parts)}" for thing, parts in sorted(seen.items(), key=lambda s: SEEN.index(s[0]))]
    return t.TEXT["seen"].format(things=things[0] if len(things) == 1 else ", ".join(things[:-1]) + t.AND + things[-1])
