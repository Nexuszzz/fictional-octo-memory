"""An exam for the model: does it understand people who talk the way people talk? Needs LLM_PROVIDER and its key.

    python -m bridge.exam

Every sentence goes through the same code as on a call. A wrong fact counts as wrong even if the rest is right, because
the person would have to correct it. It prints how many were right and how long the answers took.
"""
from __future__ import annotations

import asyncio
import statistics
import sys
import time

from . import lines_en, lines_id
from .brain import Brain, BrainError
from .config import load
from .hearing import Heard
from .incident import Way
from .training import village

EN, ID = lines_en, lines_id


def at(place: str) -> Way:
    return Way("place", place)


RESIDENT = [
    (EN, "Well, I'm in the kitchen, and there's something grey coming up over the mosque, quite far off.", Heard("sees", at("mosque"), False)),
    (EN, "Hold on, let me look. Oh my, yes, it's all orange behind the big palms.", Heard("sees", at("palms"))),
    (EN, "I can't see a thing out there, but it smells like somebody is burning trash.", Heard("smells")),
    (EN, "No, nothing at all, the sky is completely blue from where I'm standing right now.", Heard("no")),
    (EN, "Sorry, who is this? Is this one of those robot calls again?", Heard(asks="who")),
    (EN, "There's thick smoke right behind my fence, it's coming towards us, what should I do?", Heard("sees", None, True, asks="do")),
    (EN, "It's a bit hazy but it's always hazy these days, I really couldn't tell you.", Heard()),
    (EN, "My daughter just came in and says there's a column of smoke next to the water tower.", Heard("sees", at("tower"))),
    (ID, "Anu, ini dari dapur kelihatan ada yang mengepul di atas masjid, tapi jauh sih.", Heard("sees", at("mosque"), False)),
    (ID, "Nggak kelihatan apa-apa, cuma dari tadi baunya kayak orang bakar sampah.", Heard("smells")),
    (ID, "Ini siapa ya? Kok tiba-tiba telepon malam-malam begini?", Heard(asks="who")),
    (ID, "Waduh iya, itu di sebelah timur merah semua langitnya, dekat sekali sama rumah saya.", Heard("sees", Way("compass", 90), True)),
]
CREW = [
    (EN, "I'm just finishing at the market, give me twenty minutes or so, and my cousin has a pump I can bring.", Heard(come=True, minutes=20, pump=True)),
    (EN, "Sorry, I'm in the city until Friday, you'll have to ask somebody else this time.", Heard(come=False)),
    (EN, "Yeah of course, I'm on my way, where do we meet?", Heard(come=True, asks="where")),
    (EN, "I could be there in half an hour but the pump broke last week.", Heard(come=True, minutes=30, pump=False)),
    (ID, "Bisa, tapi saya antar anak dulu, paling lambat seperempat jam lagi sampai.", Heard(come=True, minutes=15)),
    (ID, "Aduh, saya lagi di luar kota, nggak bisa malam ini.", Heard(come=False)),
]


def right(want: Heard, got: Heard) -> bool:
    """A danger that is heard as well as a direction, or a question answered on top, is no mistake."""
    if want.close and got.close:
        return got.smoke == want.smoke
    return (got.smoke, got.way, got.come, got.minutes, got.pump) == (want.smoke, want.way, want.come, want.minutes, want.pump) and (want.close is None or got.close == want.close) and (not want.asks or got.asks == want.asks)


async def run(brain: Brain, few: bool = False, tell=lambda *_: None) -> tuple[int, int, float]:
    """(right, all, median seconds)"""
    places = village().places
    cases = [("resident", "w_smoke", *c) for c in RESIDENT] + [("crew", "v_come", *c) for c in CREW]
    cases, good, took = cases[::4] if few else cases, 0, []
    for kind, question, t, text, want in cases:
        began = time.perf_counter()
        got = await brain.listen(kind, text, t.TEXT[question], t.NAME, {p: t.place(p) for p in places})
        took.append(time.perf_counter() - began)
        good += right(want, got)
        tell(right(want, got), took[-1], text, " · ".join(t.facts(got)) or "nothing")
    return good, len(cases), statistics.median(took)


async def main() -> int:
    cfg = load()
    if not cfg.ai:
        print("Set LLM_PROVIDER and its key first.")
        return 1
    brain = Brain(cfg)
    try:
        good, count, median = await run(brain, tell=lambda ok, took, text, got: print(f"{'ok   ' if ok else 'WRONG'} {took:4.1f} s  {text}\n              understood: {got}"))
    except BrainError as error:
        print(f"The model does not answer: {error}")
        return 1
    finally:
        await brain.close()
    print(f"\n{brain.model}: {good} of {count} understood, {median:.1f} s in the middle.")
    return 0


if __name__ == "__main__":
    sys.exit(asyncio.run(main()))
