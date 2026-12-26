"""What residents and firefighters say about a fire, in English and Indonesian. Fixed words, no model.

Danger words are checked before all-clear words, so "everyone is out except my mother" means somebody is inside.
"""
from __future__ import annotations

import re
from dataclasses import dataclass

from . import parser, parser_en


@dataclass(frozen=True)
class Heard:
    kind: str  # machine, trapped, cannot_walk, inside, out, away, yes, no, number, unknown
    number: int | None = None


@dataclass(frozen=True)
class Asked:
    kind: str  # who, next, home, clear
    home: int | None = None


EN = {
    "machine": r"leave (?:a|your|me a) message|after the (?:tone|beep)|voice ?mail|mailbox|can not (?:come to|take|answer) (?:the|your)|not available|record your|the (?:number|person|customer|subscriber) you|try again later",
    "trapped": r"\b(?:trapped|stuck|help (?:me|us)|(?:i|we) (?:can not|cannot|can t) (?:get|go|come) out|(?:i am|we are) (?:still )?(?:inside|in here|upstairs)|exit is blocked|door is (?:blocked|hot))\b",
    "cannot_walk": r"\b(?:can not|cannot|can t) (?:walk|move|stand|get up)\b|\b(?:wheelchair|bedridden|paraly[sz]ed|unconscious|not breathing)\b",
    "nobody_inside": r"\b(?:no ?one|nobody|none|not anyone)\b.*\b(?:inside|left|in there|in the house)\b",
    "inside": r"\b(?:still (?:inside|in|there|in there|upstairs|asleep|sleeping)|(?:is|are) (?:inside|upstairs|asleep|sleeping|missing|left)|left behind|missing|not out|except|but (?:my|the|our|one|two)|not (?:all|everyone|everybody|yet)|(?:nobody|no ?one) (?:got |is |came )?out|could not (?:get|find|carry)|inside|in there|in the house|indoors)\b",
    "away": r"\b(?:not (?:at )?home|(?:nobody|no ?one) (?:is |was )?(?:at )?home|at work|out of town|on (?:vacation|holiday)|we are away|not there tonight)\b",
    "out": r"\b(?:(?:everyone|everybody|all|we|i)(?: of us)?(?: is| are| am| have| has)?(?: all)?(?: got| made it| gotten)? (?:out|outside|safe)|all out|got out|outside now)\b",
    "yes": r"\b(?:yes|yeah|yep|yup|correct|right|sure|okay|ok|they can|he can|she can|affirmative)\b",
    "no": r"\b(?:no|nope|not|never|negative|can not|cannot)\b",
    "false_alarm": r"\b(?:false alarm|not (?:a )?real|(?:no|not a|not any) (?:fire|smoke|flames)|just (?:cooking|a test|smoke from cooking))\b",
    "burning": r"\b(?:real|burning|fire|smoke|flames|hurry|quick)\b",
    "next": r"^\W*(?:and )?(?:next|who else|anyone else|more|go on|continue|after that|then who)\b",
    "clear": r"\b(?:clear|cleared|empty|everyone (?:is )?out|everybody (?:is )?out|all out|found|rescued|saved|evacuated|got (?:him|her|them)|is out|are out)\b",
    "who": r"\b(?:who|anyone|anybody|somebody|someone|how many|still inside|missing|unaccounted|not out|left inside|which (?:house|home|houses|homes)|status|report|summary|update|list|the homes|the houses)\b",
    "eyes": r"\b(?:see|look|ahead|camera|picture|drone)\b",
    "home": r"\b(?:house|home|number|door|unit)\s+(?:number\s+)?",
}
ID = {
    "machine": r"tinggalkan pesan|setelah (?:nada|bunyi)|kotak suara|nomor yang anda|tidak dapat dihubungi|sedang sibuk|di luar jangkauan|tidak aktif|cobalah beberapa saat",
    "trapped": r"\b(?:terjebak|kejebak|tolong(?:in)? (?:saya|kami|aku)|(?:saya|kami|aku|kita) (?:tidak|nggak|gak|ga) (?:bisa|dapat) keluar|(?<!ibu )(?<!bapak )(?<!ayah )(?<!anak )(?<!adik )(?<!kakak )(?<!nenek )(?<!kakek )(?<!istri )(?<!suami )(?<!teman )(?<!mertua )(?:saya|kami|aku|kita) (?:masih )?di (?:dalam|atas)|pintu(?:nya)? (?:panas|terkunci|macet))\b",
    "cannot_walk": r"\b(?:tidak|nggak|gak|ga) (?:bisa|dapat|kuat) (?:jalan|berjalan|berdiri|bangun|bergerak)\b|\b(?:kursi roda|lumpuh|pingsan|tidak sadar|tidak bernapas)\b",
    "nobody_inside": r"\b(?:tidak ada|nggak ada|gak ada|kosong|tak ada)\b.*\b(?:di dalam|orang|siapa)\b",
    "inside": r"\b(?:masih (?:di dalam|ada|di atas|tidur)|di dalam|belum (?:keluar|semua|ketemu)|ketinggalan|tertinggal|kecuali|tapi (?:ibu|bapak|anak|nenek|kakek|adik|kakak)|lagi tidur|sedang tidur|hilang|belum)\b",
    "away": r"\b(?:tidak di rumah|nggak di rumah|gak di rumah|lagi (?:di )?(?:kerja|luar kota)|di tempat kerja|di kantor|luar kota|rumah(?:nya)? kosong|mudik)\b",
    "out": r"\b(?:(?:semua(?:nya)?|kami|kita|saya)(?: \w+)?(?: sudah| udah)? (?:keluar|di luar|selamat|aman)|sudah (?:keluar|di luar)(?: semua)?|udah (?:keluar|di luar)(?: semua)?|di luar semua)\b",
    "yes": r"\b(?:ya|iya|betul|benar|bisa|oke|ok|sudah|udah|sip)\b",
    "no": r"\b(?:tidak|nggak|enggak|gak|ga|bukan|belum|tak)\b",
    "false_alarm": r"\b(?:palsu|(?:tidak|nggak|gak) ada (?:api|asap|kebakaran)|bukan (?:kebakaran|api)|cuma (?:masak|latihan|tes))\b",
    "burning": r"\b(?:benar|betul|terbakar|kebakaran|api|asap|cepat)\b",
    "next": r"^\W*(?:berikutnya|selanjutnya|lanjut|terus siapa|siapa lagi|lagi)\b",
    "clear": r"\b(?:aman|kosong|bersih|sudah keluar|udah keluar|semua keluar|ketemu|selamat|sudah dievakuasi)\b",
    "who": r"\b(?:siapa|berapa (?:rumah|orang)|masih di dalam|belum (?:keluar|menjawab|jawab)|daftar|laporan|status|rumah mana|ada orang)\b",
    "eyes": r"\b(?:lihat|kamera|drone|foto|depan)\b",
    "home": r"\b(?:rumah|nomor|pintu)\s+(?:nomor\s+)?",
}


class FireWords:
    def __init__(self, table: dict, language):
        self.re = {name: re.compile(pattern) for name, pattern in table.items()}
        self.re["machine"] = re.compile(EN["machine"] + "|" + ID["machine"])  # operators play their messages in both languages
        self.language = language

    def _text(self, text: str) -> str:
        t = self.language.normalize(text)
        return re.sub(r"\b(every(?:one|body))s\b", r"\1 is", t)

    def _numbers(self, t: str) -> list[int]:
        words, out, i = re.findall(r"\d+(?:\.\d+)?|[a-z]+", t), [], 0
        while i < len(words):
            value, used = self.language._number(words, i)
            if value is not None and value == int(value) and words[i] not in ("a", "half"):
                out.append(int(value))
            i += max(1, used)
        return out

    def resident(self, text: str) -> Heard:
        t = self._text(text)
        numbers = self._numbers(re.sub(r"\bno one\b", "nobody", t))
        n = numbers[0] if len(set(numbers)) == 1 else None
        for kind in ("machine", "trapped", "cannot_walk"):
            if self.re[kind].search(t):
                return Heard(kind, n)
        if self.re["away"].search(t) and not re.search(r"\bstill\b|\bmasih\b", t):
            return Heard("away")
        if self.re["nobody_inside"].search(t):
            return Heard("out")
        for kind in ("inside", "out"):
            if self.re[kind].search(t):
                return Heard(kind, n)
        # "no" before "yes": "no, yes, I mean no" must not close a home
        for kind in ("no", "yes"):
            if self.re[kind].search(t):
                return Heard(kind, n)
        return Heard("number", n) if n is not None else Heard("unknown")

    def is_real(self, text: str) -> bool | None:
        """The warden about an alarm. Only a plain "no" or a clear "false alarm" is a no: "no, it is burning!" is not."""
        t = self._text(text)
        if self.re["false_alarm"].search(t):
            return False
        if self.re["burning"].search(t):
            return True
        if self.re["no"].search(t):
            return False if len(t.replace(",", " ").split()) <= 2 else None
        return True if self.re["yes"].search(t) else None

    def firefighter(self, text: str) -> Asked | None:
        """A question about the homes, or None when it is about something else (such as the drone)."""
        t = self._text(text)
        if self.re["next"].search(t):
            return Asked("next")
        m = self.re["home"].search(t)
        if m:
            numbers = self._numbers(t[m.end():])
            if numbers:
                return Asked("clear" if self.re["clear"].search(t) and not self.re["inside"].search(t) else "home", numbers[0])
        if self.re["who"].search(t) and not self.re["eyes"].search(t):
            return Asked("who")
        return None


WORDS = {"en": FireWords(EN, parser_en), "id": FireWords(ID, parser)}
