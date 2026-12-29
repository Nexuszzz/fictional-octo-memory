"""Semua kalimat yang diucapkan Halo dalam bahasa Indonesia. Angka ditulis sebagai kata."""
from __future__ import annotations

from .locate import compass, rounded
from .plan import Action, Verb, merge

CODE = "id-ID"
NAME = "Indonesian"
HINTS = "asap,bau asap,tidak ada asap,di belakang pohon tua,masjid,menara air,rumah pompa,kebun sawit,jembatan,perlintasan kereta,perumahan,sungai,gudang,kanal,hutan,rumah kebun,kali kecil,danau,gereja,kuil,sekolah,stasiun,rel kereta,jalan raya,utara,selatan,timur,barat,di mana apinya,siapa yang datang,bilang ke regu,alarm palsu,lepas landas,mendarat,berhenti,maju,mundur,kiri,kanan,naik,turun,belok kiri,belok kanan,meter,apa yang kamu lihat,kode,Halo"

TEXT = {
    "first": "Sensor di lahan gambut melaporkan panas. Anda di rumah {you}, dan ada asap di belakang pohon tua. Apa Anda melihat asap dari rumah?",
    "drill": "Ini hanya latihan.",
    "first_cane": "Sensor di kebun tebu melaporkan panas. Anda di rumah {you}, di perumahan, dan ada asap di selatan, di seberang rel. Apa Anda melihat asap dari rumah?",
    "first_peat": "Sensor di lahan gambut melaporkan panas. Anda di rumah {you}, di tepi desa, dan ada asap di selatan. Apa Anda melihat asap dari rumah?",
    "first_field": "Sensor di lahan melaporkan panas. Anda di rumah {you}, dan ada asap di {way}. Apa Anda melihat asap dari rumah?",
    "first_live": "Halo, ini Halo, jalur siaga api desa Anda. Sensor melaporkan panas di lahan. Apa Anda melihat asap dari rumah?",
    "first_crew": "Halo, ini Halo, jalur siaga api desa Anda. Lahan terbakar di dekat {place}. Bisa datang membantu?",
    "first_message": "Halo, ini Halo, ada pesan dari ketua regu. {said}",
    "message_again": "Tekan satu kalau sudah paham.",
    "message_thanks": "Terima kasih.",
    "w_smoke": "Apa Anda melihat asap dari rumah?",
    "w_way_short": "Asapnya ke arah mana?",
    "v_come": "Bisa datang membantu?",
    # Cara orang bicara di telepon
    "sorry": "Maaf, saya kurang dengar.",
    "here": "Ya, saya di sini.",
    "take_time": "Silakan, saya tunggu.",
    "moment": "Baik, sebentar.",
    "right": "{what}, betul?",
    "right_again": "Tekan satu kalau betul, dua kalau bukan.",
    "a_who": "Ini Halo, suara komputer dari regu api desa Anda.",
    "a_who_training": "Saya Halo, AI yang menelepon warga di sekitar kebakaran dan bertanya apa yang mereka lihat. Ini hanya latihan, dan Anda berperan sebagai warga.",
    "a_do": "Jauhi asapnya, dan tolong jangan pergi memeriksa.",
    "a_danger": "Kalau asapnya mendekat, segera pergi dan telepon satu satu tiga.",
    "a_danger_field": "Kalau asapnya mendekat, segera pergi dan telepon pemadam kebakaran.",
    "a_where": "Saya belum tahu, karena itu saya bertanya ke rumah di sekitarnya.",
    "a_other": "Saya hanya bisa bicara soal apinya.",
    "a_meet": "Kumpul di pos api, ketua regu akan menjelaskan sisanya.",
    "a_wait": "Tidak ada yang masuk ke lahan sebelum ketua regu mengizinkan.",
    # Disambungkan ke orang
    "rescue": "Keluar kalau bisa, jauhi asapnya. Jangan tutup telepon, saya sambungkan ke ketua regu.",
    "rescue_alone": "Keluar kalau bisa, jauhi asapnya, dan telepon satu satu tiga sekarang. Ketua regu saya kabari.",
    "rescue_training": "Keluar kalau bisa, jauhi asapnya. Kalau ini alarm sungguhan, sekarang Anda saya sambungkan ke ketua regu.",
    "connecting": "Sebentar, saya sambungkan ke ketua regu.",
    "connecting_training": "Kalau ini alarm sungguhan, Anda saya sambungkan ke ketua regu. Dalam latihan ini, Anda bicara dengan saya.",
    "connecting_none": "Saat ini saya tidak bisa menyambungkan ke orang, tapi semua yang Anda katakan sampai ke regu.",
    "whisper": "Ini Halo. {who} butuh pertolongan dan sedang di telepon. Tekan tombol apa saja untuk bicara dengan mereka.",
    "whisper_plain": "Ini Halo. {who} ingin bicara dengan Anda. Tekan tombol apa saja untuk menerima.",
    "not_taken": "Belum ada yang bisa menerima telepon. Jauhi asapnya kalau bisa, dan telepon satu satu tiga.",
    "not_taken_plain": "Belum ada yang bisa menerima telepon. Silakan telepon lagi kalau Anda melihat atau mencium asap.",
    "b_help": "Rumah {n} butuh pertolongan. Mungkin ada orang dalam bahaya di sana.",
    # Pengunjung situs yang minta ditelepon
    "invited": "Halo, ini Halo. Anda minta ditelepon lewat situs kami. Ini hanya latihan, tidak ada kebakaran sungguhan. Sudah siap?",
    "invited_ask": "Sudah siap?",
    "invited_when": "Bilang ya kalau sudah siap.",
    "invited_who": "Saya Halo, AI yang menelepon warga di sekitar kebakaran dan bertanya apa yang mereka lihat. Seseorang mengetik nomor Anda di situs kami untuk mencobanya.",
    "invited_no": "Baik, maaf mengganggu. Nomor ini tidak akan saya telepon lagi.",
    "b_tell_how": "Katakan begini: bilang ke regu, bawa masker.",
    "w_smoke_again": "Tekan satu kalau Anda melihat asap, dua kalau tidak.",
    "w_smell": "Apa Anda mencium bau asap?",
    "w_smell_again": "Tekan satu kalau tercium bau asap, dua kalau tidak.",
    "w_way": "Ke arah mana? Sebut satu tempat atau arah, misalnya jembatan atau selatan.",
    "w_way_again": "Pakai tombol seperti kompas: dua utara, enam timur, delapan selatan, empat barat.",
    "w_close": "Apa dekat dengan rumah Anda?",
    "w_close_again": "Tekan satu kalau dekat rumah Anda, dua kalau tidak.",
    "w_leave": "Jauhi asapnya sekarang, dan telepon damkar di satu satu tiga.",
    "w_leave_field": "Jauhi asapnya sekarang, dan telepon pemadam kebakaran.",
    "w_thanks": "Terima kasih. Tolong jangan ke sana sendiri. Regu yang akan datang.",
    "w_smells": "Terima kasih. Tutup jendela, dan tolong jangan pergi memeriksa.",
    "w_clear": "Terima kasih. Telepon lagi kalau Anda melihat atau mencium asap.",
    "v_come_again": "Tekan satu kalau bisa datang, dua kalau tidak.",
    "v_minutes": "Berapa menit lagi Anda sampai di pos api?",
    "v_minutes_again": "Sebut jumlah menitnya, misalnya lima belas.",
    "v_pump": "Bisa bawa pompa?",
    "v_pump_again": "Tekan satu kalau bisa bawa pompa, dua kalau tidak.",
    "v_thanks": "Terima kasih. Kumpul di pos api, dan tunggu ketua regu di sana.",
    "v_cannot": "Baik. Saya tanya orang lain.",
    "confused": "Saya belum paham. Nanti saya telepon lagi.",
    "silence": "Halo, masih di sana?",
    "report_ask": "Halo, ini Halo, jalur siaga api desa Anda. Mau melaporkan asap?",
    "no_alarm": "Saat ini tidak ada alarm.",
    "role_change": "Sekarang Anda ketua regunya. Tanya saya: di mana apinya?",
    "b_ready": "Halo, untuk ketua regu. Tanya saya: di mana apinya?",
    "b_hint": "Tanya saya: di mana apinya, atau siapa yang datang? Atau kirim drone: maju satu meter lalu lihat.",
    "b_nobody_saw": "Belum ada yang melihat asap. Saya masih menelepon.",
    "b_nobody": "Belum ada yang bisa datang. Saya masih menelepon.",
    "b_wind": "Angin datang dari {way}.",
    "b_wind_none": "Saya tidak punya data angin.",
    "b_telling": "Saya telepon mereka sekarang.",
    "b_told": "{people} di perjalanan sudah mendengar pesan Anda.",
    "b_told_none": "Belum ada yang di perjalanan.",
    "b_out_ask": "Jadi tidak ada api sama sekali. Semua orang saya suruh pulang?",
    "b_out": "Saya kabari semua orang bahwa ini alarm palsu.",
    "b_out_message": "Ini alarm palsu. Tidak perlu datang. Terima kasih.",
    "b_kept": "Alarmnya tetap menyala.",
    "b_fire": "Dicatat: apinya benar ada. Bilang tambah orang kalau perlu.",
    "b_more": "Saya telepon dua orang lagi.",
    "b_more_none": "Tidak ada nama lagi di daftar saya.",
    "b_close": "Rumah {n} bilang apinya dekat dengan mereka.",
    "help": "Tanya saya di mana apinya, atau siapa yang datang. Atau kirim drone: maju satu meter lalu lihat.",
    "not_understood": "Saya belum paham. Tanya di mana apinya, atau bilang maju satu meter.",
    "key": "Tekan satu untuk lokasi api, dua untuk siapa yang datang. Untuk drone: nol berhenti, sembilan mendarat, lima melihat.",
    "thinking_slow": "Asisten saya sedang lambat. Anda tetap bisa tanya di mana apinya, atau bilang maju satu meter.",
    "cannot_judge": "Saya tidak bisa menilai apakah tanahnya aman.",
    "seen_nothing": "Saya hanya melihat pakis dan kabut asap.",
    "unclear": "Seberapa jauh api menjalar di bawah tanah tidak terlihat.",
    "greeting": "Ini Halo, mode latihan. Bukan keadaan darurat sungguhan.",
    "code_again": "Untuk menonton langsung, buka situsnya dan ketik {code}.",
    "drone_locked": "Drone belum tersambung. Tekan bintang lalu ketik PIN.",
    "greeting_code": "Kode tontonan Anda {code}.",
    "other_language": "Tekan delapan untuk Bahasa Indonesia.",
    "language": "Baik, Bahasa Indonesia.",
    "again": "Saya kembali.",
    "chat": "Saya mendengarkan.",
    "ask_unit": "{number} senti atau {number} meter?",
    "ask_distance": "Berapa jauh {way}?",
    "ask_direction": "{distance}, ke arah mana?",
    "ask_side": "Putar ke kiri atau ke kanan?",
    "ask_turn_or_slide": "Putar, atau geser {distance}?",
    "going": "{actions}.",
    "after_this": "Setelah langkah ini: {actions}.",
    "queue_full": "Satu rencana dulu. Bilang berhenti untuk mengubahnya.",
    "looking": "Saya lihat dulu.",
    "arrived": "Selesai. Saya {distance} dari titik awal.",
    "arrived_start": "Selesai. Saya di titik awal.",
    "stopping": "Berhenti setelah langkah ini, paling jauh satu meter.",
    "stopped": "Sudah berhenti. Saya diam di tempat.",
    "holding": "Saya diam di tempat.",
    "on_ground": "Saya di tanah, tidak bergerak.",
    "landing": "Mendarat sekarang.",
    "landing_battery": "Baterai hampir habis, jadi saya mendarat.",
    "landing_silence": "Suara Anda tidak terdengar, jadi saya mendarat.",
    "landing_time": "Waktu panggilan habis, jadi saya mendarat.",
    "landing_already": "Saya sedang mendarat.",
    "landed": "Drone sudah di tanah.",
    "land_failed": "Pendaratan belum bisa dipastikan. Tolong awasi dronenya.",
    "contact_lost": "Hubungan ke HP drone terputus. Drone mendarat sendiri setelah empat detik.",
    "status_ground": "Saya di tanah. Baterai {battery} persen.",
    "status_air": "Tinggi saya {height}, jarak {distance} dari titik awal. Baterai {battery} persen.",
    "camera": "Kamera hanya melihat lurus ke depan. Saya bisa putar ke kiri atau kanan.",
    "code": "Kode tontonan Anda {code}.",
    "no_code": "Drone sungguhan tidak punya kode tontonan.",
    "bye": "Sampai jumpa. Jaga diri.",
    "bye_time": "Lima menit sudah habis. Silakan telepon lagi.",
    "bye_silence": "Tidak ada suara, jadi saya tutup teleponnya. Silakan telepon lagi.",
    "still_there": "Masih di sana? Saya mendarat tiga puluh detik lagi.",
    "time_warning": "Sisa waktu panggilan tiga puluh detik.",
    "full": "Semua jalur latihan sedang dipakai. Silakan telepon lagi beberapa menit lagi.",
    "cap": "Waktu latihan Halo hari ini sudah habis. Silakan telepon lagi besok.",
    "lost": "Sambungan terputus. Drone mendarat sendiri. Silakan telepon lagi.",
    "not_allowed": "Itu di luar batas terbang saya.",
    "vision_down": "Gambar sudah saya ambil, tapi belum bisa saya jelaskan sekarang.",
    "vision_none": "Gambar sudah saya ambil, tapi layanan penglihatan belum dipasang.",
    "training_description": "Deskripsi latihan.",
    "seen": "Saya melihat {things}.",
    "pin_ask": "Ketik PIN Anda, lalu tekan pagar.",
    "pin_wrong": "PIN salah.",
    "pin_locked": "PIN terlalu sering salah. Panggilan ini tetap mode latihan.",
    "training_only": "Nomor ini hanya bisa memakai mode latihan.",
    "land_first": "Daratkan dronenya dulu.",
    "real_off": "PIN benar, tapi HP drone belum tersambung.",
    "real_busy": "Drone sungguhan sedang dipakai orang lain.",
    "real_wait": "Drone sungguhan. Operator di lokasi harus menekan Izinkan.",
    "real_ready": "Operator sudah mengizinkan. Bilang lepas landas kalau siap.",
    "real_not_armed": "Operator di lokasi belum mengizinkan penerbangan ini.",
    "real_takeoff_first": "Drone masih di tanah. Bilang lepas landas dulu.",
}

REFUSED = {
    "too_long": "Terlalu jauh untuk satu kalimat. Paling jauh tiga meter.",
    "step_size": "Gerakan terkecil dua puluh senti.",
    "too_high": "Terlalu tinggi. Batas saya satu setengah meter.",
    "too_low": "Terlalu rendah. Saya tetap di atas tiga puluh senti, atau mendarat.",
    "too_far": "Itu di luar lingkaran saya. Batasnya lima meter dari titik awal.",
    "battery_low": "Baterai tidak cukup untuk itu.",
    "not_flying": "Saya masih di tanah. Bilang lepas landas dulu.",
    "already_flying": "Saya sudah di udara.",
}
FAILED = {
    "no_app": "Hubungan ke HP drone terputus. Drone mendarat sendiri setelah empat detik.",
    "no_answer": "Drone tidak menjawab, jadi rencananya saya hentikan.",
    "not_armed": "Operator di lokasi belum mengizinkan penerbangan ini.",
    "old_frame": "Gambar kamera sudah terlalu lama. Tolong minta lagi.",
    "no_picture": "Tidak ada gambar dari kamera.",
}
FAILED_OTHER = "Langkah itu gagal, jadi rencananya saya hentikan."

THINGS = {
    "holes": "asap keluar dari tanah",
    "flames": "api kecil",
    "burnt": "tanah yang hangus",
    "canal": "kanal",
    "tree": "pohon tua",
    "pump": "pompa air",
    "post": "pos api",
    "engine": "mobil damkar",
    "cane": "tebu",
    "rail": "rel kereta",
    "forest": "hutan",
}
SIDES = {"left": "di kiri", "center": "di depan", "right": "di kanan"}
AND, ALL_OVER = " dan ", "di seluruh gambar"
GLIMPSED = {"flames": "api", "smoke": "asap", "person": "seseorang", "burnt ground": "tanah hangus", "house": "rumah", "tree": "pohon", "water": "air", "plants": "tanaman"}

_ONES = "nol satu dua tiga empat lima enam tujuh delapan sembilan".split()


def number(n: float) -> str:
    if n != int(n):
        whole, part = f"{n:.1f}".split(".")
        return f"{number(int(whole))} koma {_ONES[int(part)]}"
    n = int(n)
    if n < 0 or n > 999:
        return str(n)
    if n < 10:
        return _ONES[n]
    if n < 12:
        return ("sepuluh", "sebelas")[n - 10]
    if n < 20:
        return f"{_ONES[n - 10]} belas"
    if n < 100:
        return f"{_ONES[n // 10]} puluh" + (" " + _ONES[n % 10] if n % 10 else "")
    head = "seratus" if n < 200 else f"{_ONES[n // 100]} ratus"
    return head + (" " + number(n % 100) if n % 100 else "")


def distance(cm: float) -> str:
    cm = int(round(cm))
    if cm == 50:
        return "setengah meter"
    if cm < 100:
        return f"{number(cm)} senti"
    if cm % 100 == 50:
        return f"{number(cm // 100)} setengah meter"
    return f"{number(round(cm / 100, 1))} meter"


def digits(code: str) -> str:
    return ", ".join(_ONES[int(c)] for c in code)


WAYS = {Verb.FORWARD: "maju", Verb.BACK: "mundur", Verb.LEFT: "ke kiri", Verb.RIGHT: "ke kanan", Verb.UP: "naik", Verb.DOWN: "turun"}


def action(a: Action) -> str:
    if a.verb in WAYS:
        return f"{WAYS[a.verb]} {distance(a.amount)}"
    if a.verb in (Verb.CW, Verb.CCW):
        if a.amount == 180:
            return "putar balik"
        if a.amount == 360:
            return "berputar penuh"
        side = "kanan" if a.verb == Verb.CW else "kiri"
        return f"putar {side}" if a.amount == 90 else f"putar {side} {number(a.amount)} derajat"
    return {Verb.TAKEOFF: "lepas landas", Verb.LAND: "mendarat", Verb.LOOK: "melihat"}[a.verb]


def actions(items) -> str:
    parts = [action(a) for a in merge(items)]
    text = parts[0] if len(parts) == 1 else ", ".join(parts[:-1]) + ", lalu " + parts[-1]
    return text[0].upper() + text[1:]


def seen(things) -> str:
    if not things:
        return TEXT["seen_nothing"]
    parts = [f"{THINGS[name]} {SIDES[side]}" for name, side in things]
    return TEXT["seen"].format(things=parts[0] if len(parts) == 1 else ", ".join(parts[:-1]) + " dan " + parts[-1])


# ---- api dan regu ----------------------------------------------------------------------------------------

PLACES = {"tree": "pohon tua", "mosque": "masjid", "tower": "menara air", "palms": "kebun sawit", "pump_house": "rumah pompa", "post": "pos api", "bridge": "jembatan",
          "estate": "perumahan", "crossing": "perlintasan kereta", "river": "sungai", "warehouse": "gudang", "farm": "rumah kebun", "forest": "hutan gelam", "canal": "kanal",
          "woods": "hutan", "stream": "kali kecil", "lake": "danau", "sea": "laut", "church": "gereja", "temple": "kuil", "school": "sekolah", "station": "stasiun", "railway": "rel kereta", "main_road": "jalan raya"}
COMPASS = {"north": "utara", "north_east": "timur laut", "east": "timur", "south_east": "tenggara", "south": "selatan", "south_west": "barat daya", "west": "barat", "north_west": "barat laut"}


def people(n: int) -> str:
    return f"{number(n)} orang"


def homes(n: int) -> str:
    return f"{number(n)} rumah"


def house(n: int) -> str:
    return f"Rumah {number(n)}"


def pumps(n: int) -> str:
    return "tanpa pompa" if n == 0 else f"dengan {number(n)} pompa"


def place(name: str) -> str:
    return PLACES.get(name, name.replace("_", " "))


def hectares(n: float) -> str:
    return f"{number(round(n, 1))} hektare"


def cap(text: str) -> str:
    return text[0].upper() + text[1:]


def where(i) -> str:
    f, seen = i.fix, i.witnesses()
    if not seen:
        return TEXT["b_nobody_saw"]
    if not f.sure:
        e = next((e for e in seen if e.way), None)
        if not e:
            return f"{cap(homes(len(seen)))} melihat asap, tapi arahnya belum jelas."
        return f"Saya baru punya satu arah. Dari rumah {number(e.who.n)}, apinya ke {COMPASS[compass(e.way.bearing(e.who, i.village.places))]}."
    name, meters, way = i.nearest_place()
    far = f"sekitar {number(rounded(meters))} meter di {COMPASS[compass(way)]} {place(name)}" if meters >= 25 else f"tepat di dekat {place(name)}"
    return f"Perkiraan saya {far}. {cap(homes(len(seen)))} melihat asap, dan areanya tinggal {hectares(f.hectares)}."


def coming(i) -> str:
    on = i.coming()
    if not on:
        return TEXT["b_nobody"]
    first = i.minutes_left(on[0])
    text = f"{cap(people(len(on)))} datang, {pumps(sum(e.pump is True for e in on))}. "
    return text + (f"Yang pertama, {on[0].who.name}, kira-kira sampai {number(first)} menit lagi." if first else f"{on[0].who.name} seharusnya sudah sampai.")


def saw(i) -> str:
    count = lambda status: sum(e.status.value == status for e in i.homes.values())  # noqa: E731
    return f"{cap(homes(count('sees')))} melihat asap, dan {homes(count('smells'))} hanya mencium baunya. {cap(homes(count('clear')))} tidak merasakan apa-apa."

# ---- what the model understood, read back ----------------------------------------------------------------

SIDES_OF_HOME = {0: "di depan rumah", 90: "di kanan rumah", 180: "di belakang rumah", 270: "di kiri rumah"}


def toward(way) -> str:
    if way.kind == "place":
        return f"ke arah {place(way.value)}"
    return f"di arah {COMPASS[compass(way.value)]}" if way.kind == "compass" else SIDES_OF_HOME[way.value]


def claim(h) -> str:
    if h.come is False:
        return "Anda tidak bisa datang"
    if h.come:
        when = "" if h.minutes is None else " sekarang juga" if h.minutes == 0 else f" dalam {number(h.minutes)} menit"
        return f"Anda bisa datang{when}" + ("" if h.pump is None else " dan membawa pompa" if h.pump else " tanpa pompa")
    if h.smoke == "no":
        return "Anda tidak melihat asap"
    if not h.way:
        return "asapnya tidak dekat rumah Anda"
    return f"Anda melihat asap {toward(h.way)}" + (", tidak dekat rumah" if h.close is False else "")


def facts(h) -> list[str]:
    """The same in a few words, for the website."""
    return [f for f in (
        {"sees": "asap", "smells": "bau asap", "no": "tidak ada asap"}.get(h.smoke), toward(h.way) if h.way else None, {True: "dekat", False: "tidak dekat"}.get(h.close), {True: "bisa datang", False: "tidak bisa datang"}.get(h.come),
        f"{h.minutes} menit" if h.minutes is not None else None, {True: "pompa", False: "tanpa pompa"}.get(h.pump), "bertanya" if h.asks else None) if f]
