"""What residents, helpers and crew leaders say about a peat fire, in English and Indonesian. Fixed words, no model.

Smoke counts even beside a "no": "no, I see smoke" is smoke. Only "no smoke" and a plain "no" mean that there is none.
"""
from __future__ import annotations

import difflib
import re
from dataclasses import dataclass

from . import parser, parser_en
from .incident import Way


@dataclass(frozen=True)
class Asked:
    kind: str  # where, who, saw, wind, tell, out, fire, more
    say: str = ""


EN = {
    "machine": r"leave (?:a|your|me a) message|after the (?:tone|beep)|voice ?mail|mailbox|can not (?:come to|take|answer) (?:the|your)|not available|record your|the (?:number|person|customer|subscriber) you|try again later",
    "split": r",|\b(?:but|though|however|only|and|yes|yeah)\b",
    "none": r"\b(?:no|not any|any sign of) (?:smoke|fire|flames?|smell|sign)\b|\b(?:do|does|did|can|could) not (?:really )?(?:see|smell|notice)\b|\bnothing\b|\bnot (?:burning|on fire)\b",
    "smells": r"\b(?:smells?|smelling|smelly|stinks?)\b",
    "sees": r"\b(?:see|seen|saw|smoke|smoky|fire|flames?|burning|burns?|glow|glowing|red sky)\b",
    "yes": r"\b(?:yes|yeah|yep|yup|correct|right|sure|okay|ok|of course|(?:i can|i do|i will|it is)(?! not)|coming|on my way)\b",
    "no": r"\b(?:no|nope|not|never|negative|can not|cannot)\b",
    "far": r"\b(?:far|not (?:close|near))\b",
    "near": r"\b(?:close|near|next to|right here|very close)\b",
    "minutes": ((r"half an hour", 30), (r"quarter of an hour", 15), (r"\ban hour\b", 60), (r"\b(?:right now|immediately|already (?:here|there)|i am (?:here|there))\b", 0)),
    "hour": r"\bhours?\b",
    "house": ((r"\b(?:behind|back|backyard)\b", 180), (r"\bleft\b", 270), (r"\bright\b", 90), (r"\b(?:front|ahead|straight)\b", 0)),
    "tell": r"^\W*(?:please\W+|halo\W+|can you\W+|could you\W+)*(?:tell|ask|remind)\s+(?:the\s+)?(?:whole\s+)?(?:crew|team|everyone|everybody|them|all of them|others|helpers)\s*(?:that\s|to\s|,|:)?\s*(?P<say>\S.*)$",
    "out": r"\b(?:false alarm|(?:there is |is there )?no (?:fire|smoke)(?: here| at all)?|nothing (?:is )?burning|only (?:steam|fog|dust|mist))\b",
    "fire": r"\b(?:(?:i|we) (?:can )?(?:see|found|have found|confirm)\b.*\b(?:fire|flames?|smoke|it)|(?:fire|it) is (?:real|confirmed)|confirmed)\b",
    "more": r"\b(?:more (?:people|help|helpers|hands|crew|pumps?)|call (?:more|everyone))\b",
    "saw": r"\b(?:who (?:saw|sees|has seen|reported)|witness(?:es)?|how many (?:saw|homes|houses)|what do (?:they|people) see)\b",
    "wind": r"\bwind\b",
    "who": r"\b(?:who (?:is|are) (?:coming|on)|who comes|how many (?:people|are|helpers)|the crew|the team|on the way|when (?:do|will|are) they|helpers|alone|by myself|on my own)\b",
    "where": r"\b(?:where|which (?:spot|way|direction)|position|location|search area|how big)\b",
    "drone": r"\b(?:drone|are you|the camera)\b",
}
ID = {
    "machine": r"tinggalkan pesan|setelah (?:nada|bunyi)|kotak suara|nomor yang anda|tidak dapat dihubungi|sedang sibuk|di luar jangkauan|tidak aktif|cobalah beberapa saat",
    "split": r",|\b(?:tapi|tetapi|namun|cuma|hanya|dan|ya|iya)\b",
    "none": r"\b(?:tidak|nggak|enggak|gak|ga|tak|belum) (?:ada|lihat|melihat|kelihatan|terlihat|cium|mencium|tercium|bau|kebakaran|terbakar)\b",
    "smells": r"\b(?:bau|baunya|cium|mencium|tercium|kecium)\b",
    "sees": r"\b(?:lihat|melihat|kelihatan|terlihat|asap|asapnya|berasap|api|apinya|terbakar|kebakaran|menyala|merah)\b",
    "yes": r"\b(?:ya|iya|betul|benar|bisa|siap|oke|ok|sudah|udah|sip|berangkat|datang)\b",
    "no": r"\b(?:tidak|nggak|enggak|gak|ga|bukan|belum|tak)\b",
    "far": r"\b(?:jauh|(?:tidak|nggak|gak) dekat)\b",
    "near": r"\b(?:dekat|sebelah|di sini|disini)\b",
    "minutes": ((r"setengah jam", 30), (r"seperempat jam", 15), (r"\bsejam\b", 60), (r"\b(?:sekarang juga|sudah (?:di sini|di sana|sampai))\b", 0)),
    "hour": r"\bjam\b",
    "house": ((r"\bbelakang\b", 180), (r"\bkiri\b", 270), (r"\bkanan\b", 90), (r"\b(?:depan|lurus)\b", 0)),
    "tell": r"^\W*(?:tolong\W+|halo\W+)*(?:bilang(?:in|kan)?|sampaikan|kasih tahu|beri ?tahu|ingatkan|suruh)\s+(?:ke\s+|kepada\s+|pada\s+|sama\s+)?(?:semua(?:nya)?|regu|tim|mereka|semua orang)\s*(?:bahwa\s|kalau\s|untuk\s|,|:)?\s*(?P<say>\S.*)$",
    "out": r"\b(?:alarm palsu|(?:tidak|nggak|gak) ada (?:api|asap|kebakaran)|bukan (?:api|asap|kebakaran)|cuma (?:uap|kabut|debu))\b",
    "fire": r"\b(?:(?:saya|kami|kita) (?:sudah )?(?:lihat|melihat|menemukan|temukan|ketemu)\b.*\b(?:api|asap)(?:nya)?|api(?:nya)? (?:ketemu|benar|sudah ketemu)|benar ada (?:api|asap)|benar kebakaran)\b",
    "more": r"\b(?:tambah (?:orang|bantuan|regu|pompa)|(?:orang|bantuan) lagi|panggil (?:lagi|semua))\b",
    "saw": r"\b(?:siapa (?:saja )?yang (?:lihat|melihat|melapor)|saksi|berapa rumah)\b",
    "wind": r"\bangin(?:nya)?\b",
    "who": r"\b(?:siapa (?:saja )?(?:yang )?(?:datang|berangkat|ikut|bisa)|berapa orang|regu(?:nya)?|timnya|kapan (?:sampai|datang|mereka)|sendirian)\b",
    "where": r"\b(?:di mana|dimana|lokasi(?:nya)?|posisi(?:nya)?|sebelah mana|titik api(?:nya)?|seberapa (?:luas|besar))\b",
    "drone": r"\b(?:drone(?:nya)?|kamu di mana|kameranya)\b",
}
# How people call the places of the training village. A real village adds its own words in its private file.
PLACES = {
    "en": {"palms": r"palm(?: ?oil)?s?(?: trees| block| plantation| field)?", "tree": r"(?:old |big )?tree", "mosque": r"mosque", "tower": r"(?:water )?tower", "pump_house": r"pump ?house|pump station",
           "post": r"(?:fire )?post", "bridge": r"bridge",
           "estate": r"(?:housing )?estate|housing complex", "crossing": r"(?:railway |rail |train |level )?crossing", "river": r"river(?:side|bank)?", "warehouse": r"warehouse|storehouse",
           "farm": r"farm ?(?:house|hut)?", "forest": r"forest|woods", "canal": r"canal|ditch"},
    "id": {"palms": r"(?:kebun )?sawit", "tree": r"pohon(?: tua| besar)?", "mosque": r"mas?jid|mus?hol+a", "tower": r"menara(?: air)?|tandon", "pump_house": r"rumah pompa", "post": r"pos(?: api)?", "bridge": r"jembatan",
           "estate": r"perumahan|kompleks|perum", "crossing": r"perlintasan(?: kereta)?|palang pintu|palang kereta", "river": r"sungai|kali", "warehouse": r"gudang", "farm": r"rumah kebun|gubuk|pondok",
           "forest": r"hutan(?: gelam)?", "canal": r"kanal|parit|saluran"},
}
COMPASS = {
    "en": ((r"north ?east", 45), (r"south ?east", 135), (r"south ?west", 225), (r"north ?west", 315), (r"north", 0), (r"east", 90), (r"south", 180), (r"west", 270)),
    "id": ((r"timur laut", 45), (r"tenggara", 135), (r"barat daya", 225), (r"barat laut", 315), (r"utara", 0), (r"timur", 90), (r"selatan", 180), (r"barat", 270)),
}


class PeatWords:
    def __init__(self, name: str, table: dict, language):
        self.name, self.language = name, language
        self.re = {k: re.compile(v, re.I) for k, v in table.items() if isinstance(v, str)}
        self.re["machine"] = re.compile(EN["machine"] + "|" + ID["machine"])  # operators play their messages in both languages
        self.minutes_words, self.house = table["minutes"], table["house"]

    def machine(self, text: str) -> bool:
        return bool(self.re["machine"].search(self.language.normalize(text)))

    def smoke(self, text: str) -> str | None:
        """sees, smells, yes, no or None. Smoke in any part of the sentence wins over every "no"."""
        t = self.language.normalize(text)
        yes = bool(self.re["yes"].search(t))
        found = set()
        for part in self.re["split"].split(t):
            if self.re["none"].search(part):
                found.add("no")
            elif self.re["smells"].search(part):
                found.add("smells")
            elif self.re["sees"].search(part):
                found.add("sees")
            elif self.re["no"].search(part):
                found.add("no")
        for kind in ("sees", "smells"):
            if kind in found:
                return kind
        if yes and "no" in found:
            return None
        return "yes" if yes else "no" if "no" in found else None

    def yes(self, text: str) -> bool | None:
        t = self.language.normalize(text)
        if self.re["far"].search(t):
            return False
        if self.re["no"].search(t):
            return None if self.re["yes"].search(re.sub(self.re["no"].pattern + r" \w+", "", t)) else False
        return True if self.re["yes"].search(t) or self.re["near"].search(t) or self.number(text) is not None else None

    def agrees(self, text: str) -> bool | None:
        """The answer to "is that right?". Both a yes and a no in one sentence is no answer."""
        t = self.language.normalize(text)
        if re.search(r"\b(?:not|bukan|tidak|nggak|gak|kurang) (?:right|correct|quite|betul|benar|tepat)\b|\b(?:wrong|salah|keliru)\b", t):
            return False
        yes, no = bool(self.re["yes"].search(t)), bool(self.re["no"].search(t))
        return yes if yes != no else None

    def way(self, text: str, places) -> Way | None:
        """A place wins over a compass word, and both over "left" and "behind": "behind the mosque" is the mosque."""
        t = self.language.normalize(text)
        for place, words in PLACES[self.name].items():
            if place in places and re.search(rf"\b(?:{words})\b", t):
                return Way("place", place)
        for place in places:
            if place not in PLACES[self.name] and re.search(rf"\b{re.escape(place.replace('_', ' ').lower())}\b", t):
                return Way("place", place)
        for words, degrees in COMPASS[self.name]:
            if re.search(rf"\b(?:{words})\b", t):
                return Way("compass", degrees)
        for pattern, degrees in self.house:
            if re.search(pattern, t):
                return Way("house", degrees)
        return None

    def says(self, text: str, place: str, name: str) -> bool:
        """Did they name this place? Also as speech recognition may have misspelt it."""
        t = self.language.normalize(text)
        if re.search(rf"\b(?:{PLACES[self.name].get(place, re.escape(name.lower()))})\b", t):
            return True
        heard = [w for w in re.findall(r"\w+", t) if len(w) > 3]
        return all(difflib.get_close_matches(w, heard, 1, 0.6) for w in re.findall(r"\w{4,}", name.lower()) or [name.lower()])

    def numbers(self, text: str) -> set[int]:
        """Every number of minutes in a sentence."""
        found = {self.number(part) for part in re.split(r",|\b(?:and|to|or|dan|sampai|atau)\b", self.language.normalize(text))} | {self.number(text)}
        return found - {None}

    def number(self, text: str) -> int | None:
        """Minutes, as people say them."""
        t = self.language.normalize(text)
        for pattern, minutes in self.minutes_words:
            if re.search(pattern, t):
                return minutes
        words, i = re.findall(r"\d+(?:\.\d+)?|[a-z]+", t), 0
        while i < len(words):
            value, used = self.language._number(words, i)
            if value is not None and value == int(value) and words[i] not in ("a", "half"):
                return int(value) * (60 if self.re["hour"].search(t) else 1)
            i += max(1, used)
        return None

    def leader(self, text: str) -> Asked | None:
        """A question or order about the fire and the crew, or None when it is about something else, such as the drone."""
        m = self.re["tell"].match(text.strip())
        if m:
            return Asked("tell", m["say"].strip())
        t = self.language.normalize(text)
        for kind in ("out", "fire", "more", "saw", "wind", "who"):
            if self.re[kind].search(t):
                return Asked(kind)
        if self.re["where"].search(t) and not self.re["drone"].search(t):
            return Asked("where")
        return None


WORDS = {"en": PeatWords("en", EN, parser_en), "id": PeatWords("id", ID, parser)}
