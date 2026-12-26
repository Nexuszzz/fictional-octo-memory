"""An exam for the model: does it understand people who talk the way people talk? 40 sentences, in English and Indonesian.

    python -m bridge.exam

Every sentence goes through the same code as on a call. A wrong fact counts as wrong even if the rest is right, because
the person would have to correct it. It prints how many were right and how long the answers took.
"""
from __future__ import annotations

import asyncio
import statistics
import sys
import time
from dataclasses import replace

from . import lines_en, lines_id
from .brain import Brain, BrainError
from .config import load
from .hearing import Heard
from .incident import Way
from .training import village

EN, ID = lines_en, lines_id


def at(place: str) -> Way:
    return Way("place", place)


# The first twelve and six were used while Halo learned to listen. NEW_* were written afterwards and never used for that,
# so their result is the honest one.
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

NEW_RESIDENT = [
    (EN, 'Uh huh, I see it, big cloud of smoke just past the water tower, maybe a kilometre away.', Heard("sees", at("tower"), False, asks="")),
    (EN, "We've been smelling something burnt since this morning, can't see where it's from though.", Heard("smells", None, None, asks="")),
    (EN, "Nope, I'm outside right now and it's all clear as far as I can see.", Heard("no", None, None, asks="")),
    (EN, "My son climbed on the roof, he says it's burning over at the bridge.", Heard("sees", at("bridge"), None, asks="")),
    (EN, "Yes there's smoke, looks like it's south of us, not too near thank God.", Heard("sees", Way("compass", 180), False, asks="")),
    (EN, 'Is this a real person or a computer?', Heard("", None, None, asks="who")),
    (EN, 'There are flames behind the pump house, I can hear it crackling.', Heard("sees", at("pump_house"), None, asks="")),
    (EN, "I just got home, it's dark, I can't tell if that's smoke or clouds.", Heard("", None, None, asks="")),
    (EN, "Smoke's all over our yard, my kids are coughing, are we safe here?", Heard("sees", None, True, asks="danger")),
    (EN, "Yeah I think so, something's smoking to the right of our place, a long way off.", Heard("sees", Way("house", 90), False, asks="")),
    (EN, "It stinks of smoke in here but outside I don't see anything.", Heard("smells", None, None, asks="")),
    (EN, "Oh I thought that was fog, but no, it's smoke, by the old tree.", Heard("sees", at("tree"), None, asks="")),
    (ID, 'Iya bener, dari sini kelihatan asap tebal di dekat menara air, jauh banget tapi.', Heard("sees", at("tower"), False, asks="")),
    (ID, 'Nggak ada asap Mas, langitnya cerah.', Heard("no", None, None, asks="")),
    (ID, 'Baunya sih ada dari tadi sore, tapi asapnya nggak kelihatan.', Heard("smells", None, None, asks="")),
    (ID, 'Kata anak saya ada api di jembatan.', Heard("sees", at("bridge"), None, asks="")),
    (ID, 'Ini penipuan ya? Siapa ini?', Heard("", None, None, asks="who")),
    (ID, 'Asapnya sudah masuk rumah, anak-anak batuk, saya harus gimana?', Heard("sees", None, True, asks="do")),
    (ID, 'Kayaknya di sebelah utara ada yang terbakar, kecil sih.', Heard("sees", Way("compass", 0), None, asks="")),
    (ID, 'Saya lagi di pasar, nggak tahu di rumah gimana.', Heard("", None, None, asks="")),
    (ID, 'Ada, Pak, di belakang kebun sawit, asapnya hitam.', Heard("sees", at("palms"), None, asks="")),
    (ID, 'Waduh, di kiri rumah saya ada asap, tapi masih jauh.', Heard("sees", Way("house", 270), False, asks="")),
]
NEW_CREW = [
    (EN, "Count me in, I'm five minutes out.", Heard(come=True, minutes=5, pump=None, asks="")),
    (EN, "I hurt my back yesterday so I can't, sorry.", Heard(come=False, minutes=None, pump=None, asks="")),
    (EN, "Yes, about a quarter of an hour, and I've got a pump in the truck.", Heard(come=True, minutes=15, pump=True, asks="")),
    (EN, "I'd love to but my car won't start, so no.", Heard(come=False, minutes=None, pump=None, asks="")),
    (EN, 'On my way! Where exactly?', Heard(come=True, minutes=None, pump=None, asks="where")),
    (EN, 'Maybe forty minutes, no pump though.', Heard(come=True, minutes=40, pump=False, asks="")),
    (EN, 'Is it dangerous out there?', Heard(come=None, minutes=None, pump=None, asks="danger")),
    (EN, 'Yep, leaving now, I should be there in ten, twelve minutes.', Heard(come=True, minutes=12, pump=None, asks="")),
    (ID, 'Siap, lima belas menit lagi, sekalian bawa pompa punya RT.', Heard(come=True, minutes=15, pump=True, asks="")),
    (ID, 'Maaf Mas, istri saya mau melahirkan, nggak bisa.', Heard(come=False, minutes=None, pump=None, asks="")),
    (ID, 'Bisa bisa, setengah jam ya.', Heard(come=True, minutes=30, pump=None, asks="")),
    (ID, 'Saya meluncur sekarang, kumpulnya di mana?', Heard(come=True, minutes=None, pump=None, asks="where")),
    (ID, 'Dua puluh menit bisa, tapi pompanya lagi dipinjam orang.', Heard(come=True, minutes=20, pump=False, asks="")),
    (ID, 'Bahaya nggak nih?', Heard(come=None, minutes=None, pump=None, asks="danger")),
    (ID, 'Nggak bisa malam ini, saya jaga warung.', Heard(come=False, minutes=None, pump=None, asks="")),
    (ID, 'Oke, saya datang, sepuluh menit.', Heard(come=True, minutes=10, pump=None, asks="")),
    (ID, 'Siapa ini? Dapat nomor saya dari mana?', Heard(come=None, minutes=None, pump=None, asks="who")),
    (ID, 'Boleh, tapi kerjaan saya baru selesai sejam lagi.', Heard(come=True, minutes=60, pump=None, asks="")),
]


def right(want: Heard, got: Heard) -> bool:
    """A danger that is heard as well as a direction, or a question answered on top, is no mistake."""
    if want.close and got.close:
        return got.smoke == want.smoke
    if want.asks in ("do", "danger") and got.asks in ("do", "danger"):
        got = replace(got, asks=want.asks)
    return (got.smoke, got.way, got.come, got.minutes, got.pump) == (want.smoke, want.way, want.come, want.minutes, want.pump) and (want.close is None or got.close == want.close) and (not want.asks or got.asks == want.asks)


async def run(brain: Brain, few: bool = False, tell=lambda *_: None) -> tuple[int, int, float]:
    """(right, all, median seconds)"""
    places = village().places
    cases = [("resident", "w_smoke", *c) for c in NEW_RESIDENT] + [("crew", "v_come", *c) for c in NEW_CREW]
    cases, good, took = cases[::8] if few else cases, 0, []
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
