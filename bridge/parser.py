"""Indonesian speech to a Plan. Same tokens and grammar as parser_en.py."""
from __future__ import annotations

import re

from . import grammar
from .plan import Action, Kind, Plan, Question, Verb

LANGUAGE = "id-ID"

_STOP = re.compile(
    r"\b(berhenti|brenti|stop|setop|tunggu|tahan|diam|jangan|batal|batalkan|cukup|awas|bahaya|darurat|tidak jadi)\b|^\W*(?:tidak|nggak|enggak|bukan)\W*$"
)
_LAND = re.compile(r"\b(mendarat|mendaratlah|daratkan|pendaratan|landing|turun ke (?:tanah|bawah sampai tanah)|turunkan drone(?:nya)?)\b")
_NOT_LAND = re.compile(r"\b(?:jangan|tidak|batal)\b[^,]*\b(?:mendarat|daratkan|landing)\b")
_TAIL = re.compile(r"^(?P<head>.+?)\W+(?:setelah itu|habis itu|lalu|terus|kemudian|dan)\s+(?:(?:tolong|langsung)\s+)*(?P<word>mendarat|landing|berhenti|stop)(?:\s+(?:di situ|di sana|ya|dulu))*\W*$")

_STATUS = re.compile(r"\b(baterai|batre|status|ketinggian|seberapa (?:tinggi|jauh)|tinggi(?:nya)? berapa|berapa tinggi|(?:di mana|dimana) (?:posisi|kamu|drone)|posisi(?:mu|nya)?)\b")
_HELP = re.compile(r"\b(bantuan|bisa apa(?: saja)?|perintah(?:nya)? apa|apa saja perintah|cara (?:pakai|menggunakan)|harus bilang apa)\b")
_CODE = re.compile(r"\bkode(?:nya)?\b")
_BYE = re.compile(r"\b(sampai jumpa|dadah|tutup telepon|selesai|akhiri panggilan)\b")
_CHAT = re.compile(r"^(?:\W*(?:oke|ok|ya|iya|baik|bagus|mantap|makasih|terima kasih|sip|halo|hai|siap|banyak)\b)+\W*$")

_UNITS = {
    **dict.fromkeys(("meter", "meteran", "m"), 100.0),
    **dict.fromkeys(("senti", "sentimeter", "centimeter", "senti meter", "cm"), 1.0),
    "kaki": 30.48,
}
_DEGREES = ("derajat",)
_ONES = {w: n for n, w in enumerate("nol satu dua tiga empat lima enam tujuh delapan sembilan".split())}

_F, _B, _L, _R, _U, _D = (("dir", v) for v in (Verb.FORWARD, Verb.BACK, Verb.LEFT, Verb.RIGHT, Verb.UP, Verb.DOWN))
_PHRASES = {
    "lepas landas": ("takeoff", 0), "take off": ("takeoff", 0), "takeoff": ("takeoff", 0), "terbang": ("takeoff", 0), "terbangkan": ("takeoff", 0),
    "maju": _F, "majulah": _F, "depan": _F, "lurus": _F,
    "mundur": _B, "belakang": _B, "kiri": _L, "kanan": _R,
    "naik": _U, "naikkan": _U, "atas": _U, "turun": _D, "turunkan": _D, "bawah": _D,
    "putar balik": ("turn", 180), "balik badan": ("turn", 180), "berbalik": ("turn", 180), "balik arah": ("turn", 180), "berputar balik": ("turn", 180),
    "putar": ("turn", 0), "berputar": ("turn", 0), "belok": ("turn", 0), "hadap": ("turn", 0), "menghadap": ("turn", 0), "menoleh": ("turn", 0),
    "searah jarum jam": ("cw", 0), "berlawanan arah jarum jam": ("ccw", 0),
    "geser": ("slide", 0), "bergeser": ("slide", 0),
    "sedikit": ("bit", 0), "dikit": ("bit", 0), "sedikit lagi": ("bit", 0),
    "lihat": ("look", 0), "lihatkan": ("look", 0), "melihat": ("look", 0), "cek": ("look", 0), "periksa": ("look", 0), "pantau": ("look", 0), "foto": ("look", 0),
    "potret": ("look", 0), "gambarkan": ("look", 0), "ada apa": ("look", 0), "apa yang kamu lihat": ("look", 0), "apa yang terlihat": ("look", 0), "kelihatan apa": ("look", 0),
    "lalu": ("sep", 0), "terus": ("sep", 0), "kemudian": ("sep", 0), "dan": ("sep", 0), "setelah itu": ("sep", 0), "habis itu": ("sep", 0), ",": ("sep", 0),
    "kalau": ("if", 0), "jika": ("if", 0), "sampai": ("if", 0), "hingga": ("if", 0), "kecuali": ("if", 0), "apakah": ("if", 0), "apa bisa": ("if", 0), "sebelum": ("if", 0),
}
_FILLER = set(
    "tolong coba dong ya yuk kak bang pak bu ke di drone dronenya nya halo jalan jalannya jalur arah sebelah sisi bagian lagi saja aja sekarang "
    "dulu dengan pelan perlahan cepat itu ini yang ada apa sana situ sini bergerak gerak sejauh setinggi kira oke ok iya baik kamu saya mau agar supaya juga".split()
)
_LONGEST = max(len(p.split()) for p in _PHRASES)


def normalize(text: str) -> str:
    t = text.lower().replace("\u00b0", " derajat ").replace("-", " ")
    t = re.sub(r"(\d),(\d)", r"\1.\2", t)  # Indonesian decimals: "1,5 meter"
    t = re.sub(r"(\d)\s*(cm|m|meter|senti|sentimeter|derajat)\b", r"\1 \2", t)
    t = re.sub(r"\bse(meter|senti|kaki)\b", r"satu \1", t)
    t = re.sub(r"(?<!\d)[.,;:!?]+|[.,;:!?]+(?!\d)", " , ", t)
    return re.sub(r"\s+", " ", t).strip()


def urgent(text: str) -> str | None:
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
            land = tail["word"] in ("mendarat", "landing")
            return Plan(Kind.STEPS, plan.actions + ((Action(Verb.LAND),) if land else ()))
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
                out.append(_PHRASES[phrase])
                i += size
                break
        else:
            if words[i] in _UNITS:
                out.append(("unit", _UNITS[words[i]]))
            elif words[i] not in _FILLER and words[i] not in _DEGREES:
                out.append(("word", words[i]))
            i += 1
    return out


def _amount(words, i):
    value, n = _number(words, i)
    if value is None:
        return None, 0
    j = i + n
    if j < len(words) and words[j] in _UNITS:
        unit = _UNITS[words[j]]
        j += 1
        if words[j:j + 1] == ["setengah"]:
            value, j = value + 0.5, j + 1  # "satu meter setengah"
        return ("dist", value * unit), j - i
    if j < len(words) and words[j] in _DEGREES:
        return ("deg", value), j + 1 - i
    return ("num", value), j - i


def _number(words, i):
    if words[i][0].isdigit():
        value, n = float(words[i]), 1
    elif words[i] == "setengah":
        return 0.5, 1
    else:
        value, n = _words(words, i)
        if not n:
            return None, 0
    if words[i + n:i + n + 1] == ["koma"] and i + n + 1 < len(words) and words[i + n + 1] in _ONES:
        value, n = value + _ONES[words[i + n + 1]] / 10, n + 2
    if words[i + n:i + n + 1] == ["setengah"]:
        value, n = value + 0.5, n + 1
    return float(value), n


def _words(words, i):
    """dua, sepuluh, sebelas, dua belas, dua puluh lima, seratus lima puluh, dua ratus."""
    total, n = 0, 0
    if words[i] == "seratus":
        total, n = 100, 1
    elif words[i] in _ONES and words[i + 1:i + 2] == ["ratus"]:
        total, n = 100 * _ONES[words[i]], 2
    rest = words[i + n:i + n + 3]
    if not rest:
        return total, n
    if rest[0] == "sepuluh":
        return total + 10, n + 1
    if rest[0] == "sebelas":
        return total + 11, n + 1
    if rest[0] in _ONES:
        one = _ONES[rest[0]]
        if rest[1:2] == ["belas"]:
            return total + 10 + one, n + 2
        if rest[1:2] == ["puluh"]:
            extra = _ONES.get(rest[2], 0) if len(rest) > 2 else 0
            return total + 10 * one + extra, n + (3 if extra else 2)
        return total + one, n + 1
    return total, n
