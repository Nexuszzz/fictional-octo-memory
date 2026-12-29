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
    "none": r"\b(?:no|not any|any sign of) (?:smoke|fire|flames?|smell|sign)\b|\b(?:do|does|did|can|could|have|has) not (?:really |even )?(?:see|seen|smell|smelled|notice|noticed)\b|\b(?:is|was|are|were) not (?:any|anything)\b|\bnothing\b|\bnot (?:burning|on fire)\b",
    "smells": r"\b(?:smells?|smelling|smelly|stinks?)\b",
    "sees": r"\b(?:see|seen|saw|smoke|smoky|fire|flames?|burning|burns?|glow|glowing|red sky)\b",
    "yes": r"\b(?:yes|yeah|yep|yup|correct|right|sure|okay|ok|of course|(?:i can|i do|i will|it is)(?! not)|coming|on my way)\b",
    "no": r"\b(?:no|nope|not|never|negative|can not|cannot)\b",
    "far": r"\b(?:(?<!as )(?<!so )far(?! (?:as|left|right|side|end|corner)\b)|so far (?:away|off|from)|not (?:(?:that|too|so|very|really|all that) )*(?:close|near))\b",
    "not_far": r"\bnot (?:(?:that|too|so|very|really|all that|at all) )*far\b(?: (?:away|off))?",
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
    "far": r"\b(?:jauh|(?:tidak|nggak|enggak|gak|ga|belum|tak) (?:(?:terlalu|begitu|seberapa|gitu|sebegitu) )*dekat)\b",
    "not_far": r"\b(?:tidak|nggak|enggak|gak|ga|belum|tak|bukan) (?:(?:terlalu|begitu|seberapa|gitu|sebegitu) )*jauh\b(?: amat| banget)?",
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
           "farm": r"farm ?(?:house|hut)?", "forest": r"forest|woods", "canal": r"canal|ditch",
           "woods": r"woods?|forest|trees", "stream": r"stream|creek|brook", "lake": r"lake|pond", "sea": r"sea|ocean|coast|beach", "church": r"church|chapel", "temple": r"temple|pagoda", "school": r"school",
           "station": r"(?:train |railway |bus )?station", "railway": r"railway(?: line| tracks?)?|rail(?:road|s)|train (?:line|tracks?)", "main_road": r"main road|highway|motorway"},
    "id": {"palms": r"(?:kebun )?sawit", "tree": r"pohon(?: tua| besar)?", "mosque": r"mas?jid|mus?hol+a", "tower": r"menara(?: air)?|tandon", "pump_house": r"rumah pompa", "post": r"pos(?: api)?", "bridge": r"jembatan",
           "estate": r"perumahan|kompleks|perum", "crossing": r"perlintasan(?: kereta)?|palang pintu|palang kereta", "river": r"sungai|kali", "warehouse": r"gudang", "farm": r"rumah kebun|gubuk|pondok",
           "forest": r"hutan(?: gelam)?", "canal": r"kanal|parit|saluran",
           "woods": r"hutan|pepohonan", "stream": r"kali kecil|anak sungai|sungai kecil", "lake": r"danau|telaga|situ|waduk|kolam", "sea": r"laut|pantai", "church": r"gereja|kapel", "temple": r"kuil|pura|wihara|vihara|kelenteng|candi",
           "school": r"sekolah(?:an)?", "station": r"stasiun", "railway": r"rel(?: kereta)?", "main_road": r"jalan (?:raya|besar)"},
}
COMPASS = {
    "en": ((r"north ?east", 45), (r"south ?east", 135), (r"south ?west", 225), (r"north ?west", 315), (r"north", 0), (r"east", 90), (r"south", 180), (r"west", 270)),
    "id": ((r"timur laut", 45), (r"tenggara", 135), (r"barat daya", 225), (r"barat laut", 315), (r"utara", 0), (r"timur", 90), (r"selatan", 180), (r"barat", 270)),
}

# What people say on the phone that is no answer to the question. Looked at first, because "yes, hello?" is not a witness and
# "is there a fire?" is not a report. The order counts: the first that fits is taken.
ASKING = {
    "en": {
        "danger": r"\b(?:(?:am i|are we|is it|is this) (?:safe|dangerous|in danger)|(?:should|shall|must) (?:i|we) (?:leave|go|run|evacuate|get out)|do (?:i|we) (?:have|need) to (?:leave|go|run|evacuate|get out))\b",
        "do": r"\bwhat (?:should|shall|can|must|do) (?:i|we) (?:have to |need to )?(?:do|bring)\b|\bwhat do you want (?:me|us) to do\b",
        "where": r"\b(?:where (?:is|are) (?:the |it|this )?(?:fire|smoke|flames|it|this)|is there (?:really )?(?:a |any )?(?:real )?(?:fire|smoke)|(?:what|which) (?:fire|smoke|sensor))\b",
        "who": r"\b(?:who (?:is (?:this|that|it|calling|speaking|there)|are you|am i (?:talking|speaking) (?:to|with))|what is (?:this|halo|going on|happening)(?: about)?|what (?:is )?this call|why (?:are you|did you|do you) call(?:ing)?(?: me)?"
               r"|(?:are you|is this|am i talking to) (?:a |an )?(?:real|human|robot|machine|computer|ai|bot|person|recording|scam|joke|prank|spam|halo)(?: (?:person|human|call))?|where are you calling from|how did you get (?:my|this) number|what do you (?:want|mean))\b",
        "language": r"\b(?:bahasa(?: indonesia)?|(?:speak|talk|in) indonesian|indonesian please)\b",
        "human": r"\b(?:speak|talk|connect me|put me through|transfer me)(?: to| with)? (?:a |an |the |some ?|your |my )?(?:real |actual |live )?(?:human(?: being)?|person|one|body|people|operator|crew leader|leader|chief|officer)\b|\b(?:a )?(?:real|actual|live) (?:person|human) please\b",
        "again": r"\b(?:pardon(?: me)?|(?:say|repeat) (?:that|it)(?: again)?|(?:can|could|would) you (?:please )?repeat|come again|repeat please|what (?:did you (?:say|ask)|was that)|(?:did|could|can|do) not (?:hear|catch|understand)(?: you| that| it)?|speak (?:up|louder|slower|more slowly))\b"
                 r"|^(?:sorry|what|huh|excuse me)$",
        "wait": r"\b(?:(?:please )?(?:hold|hang) on(?: a (?:moment|second|sec|minute))?|just a (?:moment|second|sec|minute)|one (?:moment|second|sec)|wait(?! for)(?: a (?:moment|second|sec|minute))?|(?:let me|i will|ill|i am going to) (?:just )?(?:go (?:and )?)?(?:take a look|have a look|look|check|see)|not yet|(?:i am )?not ready)\b",
        "hello": r"^(?:(?:yes|yeah|oh|um|uh|well)[\s,]+)*(?:hello|hallo|halo|hi|hey|good (?:morning|afternoon|evening|day)|speaking|(?:this is|it is|my name is) (?!smoke|smoky|fire|haze|all|not|burning|very|too|quite|close|far)\w+(?: speaking| here)?)(?:[\s,]+(?:hello|halo|hi|there|yes|speaking|here))*$",
    },
    "id": {
        "danger": r"\b(?:apa(?:kah)? (?:(?:di sini |ini |saya |kami )?(?:aman|bahaya|berbahaya))|(?:aman|bahaya|berbahaya) (?:tidak|nggak|enggak|gak|ga)|(?:harus|perlu) (?:mengungsi|ngungsi|pergi|lari|keluar))\b",
        "do": r"\b(?:(?:saya|kami|kita) )?(?:harus|mesti|perlu) (?:apa|gimana|bagaimana|bawa apa|ngapain)\b|\bbawa apa\b|\bapa yang harus\b(?: \w+){0,2}",
        "where": r"\b(?:(?:di mana|dimana|sebelah mana) (?:api|asap|kebakaran)(?:nya)?|(?:api|asap|kebakaran)(?:nya)? (?:di mana|dimana|sebelah mana|yang mana|apa)|apa(?:kah)? (?:benar |memang )?ada (?:api|asap|kebakaran)|(?:benar|beneran|memang)(?:kah)? ada (?:api|asap|kebakaran))\b",
        "who": r"\b(?:(?:ini|itu) (?:siapa|dari mana|apa|dengan siapa)|siapa (?:ini|itu|kamu|anda)|dari mana (?:ini|ya)|dengan siapa(?: ini)?|(?:(?:apa(?:kah)? )?(?:kamu|anda|ini) (?:robot|manusia|mesin|komputer|rekaman|penipuan|orang)(?: (?:asli|beneran|sungguhan))?)"
               r"|(?<!tidak )(?<!nggak )(?<!enggak )(?<!gak )(?<!ga )ada apa(?! apa)|(?:kenapa|mengapa|ngapain) (?:telepon|menelepon|nelpon|menghubungi)|mau apa|dapat nomor(?: saya)? dari mana|halo itu apa)\b",
        "language": r"\b(?:(?:bahasa|pakai|dalam|bisa) (?:inggris|english)|speak english|english please|english)\b",
        "human": r"\b(?:(?:bisa|boleh|mau|ingin)(?:kah)? (?:saya )?)?(?:bicara|ngomong|sambungkan|hubungkan|disambungkan)(?: langsung)?(?: saya)?(?: dengan| ke| sama)? (?:orang(?:nya)?|manusia|petugas(?:nya)?|operator|ketua(?: regu)?)(?: (?:asli|beneran|sungguhan))?\b",
        "again": r"\b(?:(?:tolong |coba |bisa )?(?:ulangi|diulangi|diulang|ulang)(?: lagi)?|(?:tidak|nggak|enggak|gak|ga|kurang) (?:dengar|kedengaran|jelas|paham|mengerti|ngerti)|(?:apa|gimana|bagaimana) tadi|lebih (?:keras|pelan))\b|^(?:apa|hah|gimana|bagaimana|maaf)$",
        "wait": r"\b(?:(?:sebentar|bentar|tunggu)(?! lagi)(?: dulu| ya)*(?:[\s,]+(?:coba )?saya (?:lihat|cek|tengok))?(?: dulu)?|(?:coba )?saya (?:lihat|cek|tengok) dulu|belum siap|nanti dulu)\b",
        "hello": r"^(?:(?:ya|iya|oh|eh)[\s,]+)*(?:halo|hallo|hello|hai|selamat (?:pagi|siang|sore|malam)|assalamu ?alaikum(?: \w+)?|wa ?alaikum ?salam|(?:ini |saya )?dengan (?!jelas)(?:pak |bu |ibu |bapak )?\w+)(?:[\s,]+(?:halo|ya|iya|pak|bu|mas|mbak|selamat (?:pagi|siang|sore|malam)))*$",
    },
}
# Left over after a question was taken out: none of it is an answer.
_FILLER = re.compile(r"[\s,]*(?:(?:yes|yeah|ok|okay|oh|um|uh|er|well|so|and|but|sorry|excuse me|please|hello|hi|hey|halo|sir|madam|ya|iya|oke|eh|lho|loh|maaf|permisi|pak|bu|mas|mbak|sih|nih|dong|tolong|kok)[\s,]*)*")
_BARE_YES = re.compile(r"[\s,]*(?:(?:yes|yeah|yep|ok|okay|ya|iya|oke)[\s,]*)+")
# Somebody is in danger. This is never left to the model.
TRAPPED = {
    "en": (r"\b(?:trapped|(?:am|are|is|got|get) stuck|can not (?:get out|escape|breathe|walk)|surrounded by|(?:am|is|are|got|badly) (?:hurt|injured|burnt|burned)|unconscious|(?:help|save|rescue) (?:me|us)|(?:i|we) need (?:some |your )?(?:help|an ambulance|rescue)|(?:someone|somebody|people|children) (?:is |are )?(?:still )?inside"
           r"|house is (?:on fire|burning)|send (?:help|an ambulance))\b", r"\b(?:not|nobody|no one|never)(?: is| are| was)? (?:\w+ )?(?:trapped|stuck|hurt|injured|surrounded|inside)\b"),
    "id": (r"\b(?:terjebak|terkepung|terkurung|(?:tidak|nggak|enggak|gak|ga) bisa (?:keluar|lari|napas|bernapas|bernafas|nafas|jalan)|sesak napas|terluka|luka bakar|pingsan|(?:tolong|selamatkan) (?:saya|kami)$|tolong[\s,]+tolong|minta tolong|butuh (?:bantuan|pertolongan|ambulans)"
           r"|rumah(?: saya| kami|nya)? (?:terbakar|kebakaran|dilalap))\b", r"\b(?:tidak|nggak|enggak|gak|ga|bukan)(?: ada)?(?: yang)? (?:terjebak|terkepung|terluka|pingsan|luka bakar|sesak napas)\b"),
}
UNSURE = {"en": r"\b(?:(?:do|did) not know|not (?:so |really |quite )?sure|no idea|hard to (?:say|tell)|can not (?:say|tell))\b", "id": r"\b(?:(?:tidak|nggak|enggak|gak|ga|kurang) (?:tahu|tau|yakin|pasti)|entah(?:lah)?|susah bilangnya)\b"}
READY = {"en": r"\b(?:ready|go ahead|go on|start|begin|let us (?:go|start|do it)|all set|why not|fine)\b", "id": r"\b(?:siap|mulai|lanjut(?:kan)?|silakan|boleh|ayo)\b"}
UNASKED = {"en": r"\b(?:wrong number|did not (?:ask|sign|request|order)|never asked|stop calling|(?:do|please) not call|not interested|leave me alone|remove my number)\b",
           "id": r"\b(?:salah (?:nomor|sambung)|(?:tidak|nggak|enggak|gak|ga) (?:pernah )?(?:minta|daftar|pesan|merasa minta)|jangan (?:telepon|hubungi|ganggu)|(?:tidak|nggak|gak) (?:tertarik|minat))\b"}


class PeatWords:
    def __init__(self, name: str, table: dict, language):
        self.name, self.language = name, language
        self.re = {k: re.compile(v, re.I) for k, v in table.items() if isinstance(v, str)}
        self.re["machine"] = re.compile(EN["machine"] + "|" + ID["machine"])  # operators play their messages in both languages
        self.minutes_words, self.house = table["minutes"], table["house"]
        self.asking = {k: re.compile(v) for k, v in ASKING[name].items()}
        self.help, self.no_help = (re.compile(p) for p in TRAPPED[name])
        self.doubt, self.go, self.unasked = (re.compile(t[name]) for t in (UNSURE, READY, UNASKED))

    def _plain(self, text: str) -> str:
        """The parser of the drone reads "there's" as a question; here it is a report."""
        return self.language.normalize(re.sub(r"\bthere['\u2019]s\b", "there is", text, flags=re.I)).strip(" ,")

    def asks(self, text: str) -> tuple[str, str]:
        """(what they want from Halo, what is left of the sentence). Only what is left can be an answer."""
        t = self._plain(text)
        for kind, pattern in self.asking.items():
            if pattern.search(t):
                rest = pattern.sub(" ", t)  # all of them: "hold on, let me see" is no "I see"
                return kind, "" if _FILLER.fullmatch(rest) else rest.strip(" ,")
        return "", t

    def trapped(self, text: str) -> bool:
        """Somebody in this home is in danger and needs a person, not a question."""
        return bool(self.help.search(self.no_help.sub(" ", self._plain(text))))

    def bare_yes(self, text: str) -> bool:
        return bool(_BARE_YES.fullmatch(self._plain(text)))

    def unsure(self, text: str) -> bool:
        return bool(self.doubt.search(self._plain(text)))

    def ready(self, text: str) -> bool | None:
        """The answer to "are you ready?"."""
        t = self._plain(text)
        if self.unasked.search(t):
            return False
        yes = self.agrees(text)
        return True if yes is None and self.go.search(t) and not self.re["no"].search(t) else yes

    def machine(self, text: str) -> bool:
        return bool(self.re["machine"].search(self.language.normalize(text)))

    def smoke(self, text: str) -> str | None:
        """sees, smells, yes, no or None. Smoke in any part of the sentence wins over every "no"."""
        t = self.re["far"].sub(" ", self.re["not_far"].sub(" ", self.language.normalize(text)))  # "yes, not far from here": this "not" is about the way
        doubt = bool(self.doubt.search(t))  # "I don't know" is no yes, also not with a polite "ya" at its end
        yes = bool(self.re["yes"].search(t)) and not doubt
        found = {"no"} if doubt else set()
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
        if self.doubt.search(t):
            return None
        t, not_far = self.re["not_far"].subn(" ", t)
        if self.re["far"].search(t):
            return False
        if self.re["no"].search(t):
            return None if not_far or self.re["yes"].search(re.sub(self.re["no"].pattern + r" \w+", "", t)) else False
        return True if not_far or self.re["yes"].search(t) or self.re["near"].search(t) or self.number(text) is not None else None

    def far(self, text: str) -> bool | None:
        """True: "quite far off". False: "not far", which is easy to mishear and dangerous to get wrong. None: neither was said."""
        t, not_far = self.re["not_far"].subn(" ", self.language.normalize(text))
        return False if not_far else True if self.re["far"].search(t) else None

    def close(self, text: str) -> bool | None:
        """The answer to "is it close to your house?". "No, it is very close" is asked again: a wrong "no" would keep somebody at home."""
        if self.doubt.search(self.language.normalize(text)):
            return None
        far = self.far(text)
        if far is not None:
            return not far
        near = self.re["near"].search(self.language.normalize(text))
        return None if near and self.yes(text) is False else self.yes(text)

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
