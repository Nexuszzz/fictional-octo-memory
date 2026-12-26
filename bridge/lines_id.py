"""Semua kalimat yang diucapkan Halo dalam bahasa Indonesia. Angka ditulis sebagai kata."""
from __future__ import annotations

from .plan import Action, Verb, merge

CODE = "id-ID"
NAME = "Indonesian"
HINTS = "semua sudah keluar,masih di dalam,terjebak,lantai atas,tidak bisa jalan,siapa yang masih di dalam,rumah,berikutnya,lepas landas,mendarat,berhenti,maju,mundur,kiri,kanan,naik,turun,belok kiri,belok kanan,meter,apa yang kamu lihat,kode,Halo"

TEXT = {
    "greeting": "Ini Halo, mode latihan. Bukan keadaan darurat sungguhan.",
    "first": "Kebakaran di rumah {fire}. Anda di rumah {you}. Apa semua orang di rumah Anda sudah keluar?",
    "first_live": "Ini Halo, alarm kebakaran. Ada kebakaran di rumah {fire}. Keluar sekarang. Apa semua orang di rumah Anda sudah keluar?",
    "first_neighbor": "Ini Halo, alarm kebakaran. Ada kebakaran di dekat rumah {you}, dan di sana tidak ada yang menjawab. Apa semua penghuni rumah {you} sudah keluar?",
    "report_ask": "Ini Halo. Mau melaporkan kebakaran di rumah Anda? Tekan satu untuk ya.",
    "report_started": "Saya menelepon semua warga gang. Telepon damkar di satu satu tiga. Apa semua orang di rumah Anda sudah keluar?",
    "warden_ask": "Ini Halo. Sensor melaporkan api di rumah {fire}. Apa benar? Tekan satu untuk ya, dua kalau alarm palsu.",
    "warden_yes": "Saya menelepon semua rumah sekarang. Tolong telepon damkar di satu satu tiga.",
    "warden_no": "Terima kasih. Saya tidak menelepon siapa pun.",
    "no_fire": "Saat ini tidak ada kebakaran di daftar saya.",
    "r_again": "Tekan satu kalau semua sudah keluar. Tekan dua kalau masih ada orang di dalam.",
    "r_count": "Ada berapa orang bersama Anda sekarang, termasuk Anda?",
    "r_short": "Di daftar saya ada {people} di rumah Anda, jadi {missing} mungkin masih di dalam. Apa mereka bisa keluar sendiri?",
    "r_inside_count": "Berapa orang yang masih di dalam?",
    "r_walk": "Apa mereka bisa keluar sendiri?",
    "r_room": "Di kamar atau lantai mana?",
    "r_trapped": "Tutup pintu supaya asap tidak masuk, dan tunggu di dekat jendela. Anda di ruangan mana?",
    "r_told": "Petugas akan dengar ini lebih dulu. Tetap di luar, jangan masuk lagi.",
    "r_told_trapped": "Petugas akan dengar ini lebih dulu. Merunduk, tetap di dekat jendela.",
    "r_out": "Bagus. Tetap di luar, jangan masuk lagi.",
    "r_away_sure": "Jadi sekarang tidak ada orang di rumah Anda?",
    "r_away": "Baik. Jangan ke sana dulu sampai api padam.",
    "r_confused": "Saya belum paham. Rumah Anda tetap ada di daftar petugas.",
    "r_silence": "Halo, masih di sana? Tekan satu kalau semua sudah keluar, dua kalau masih ada orang di dalam.",
    "role_change": "Sekarang Anda petugasnya. Tanya saya: siapa yang masih di dalam?",
    "b_ready": "Halo, untuk petugas. Kebakaran di rumah {fire}. Tanya saya: siapa yang masih di dalam?",
    "code_again": "Untuk menonton langsung, buka situsnya dan ketik {code}.",
    "b_hint": "Tanya saya: siapa yang masih di dalam? Atau kirim drone: cek gang di depan, dua meter.",
    "b_open": "{homes} belum aman.",
    "b_next": "Bilang berikutnya untuk rumah berikutnya.",
    "b_last": "Itu yang terakhir.",
    "b_none": "Semua rumah bilang sudah kosong. Tolong tetap diperiksa.",
    "b_clear_ask": "Rumah {n}, semua sudah keluar. Betul?",
    "b_cleared": "Rumah {n} saya tutup.",
    "b_kept": "Rumah {n} tetap di daftar.",
    "b_no_home": "Rumah {n} tidak ada di daftar saya.",
    "drone_locked": "Drone belum tersambung. Tekan bintang lalu ketik PIN.",
    "greeting_code": "Kode tontonan Anda {code}.",
    "other_language": "Tekan delapan untuk Bahasa Indonesia.",
    "language": "Baik, Bahasa Indonesia.",
    "again": "Saya kembali.",
    "help": "Tanya siapa yang masih di dalam. Atau kirim drone: cek gang di depan, dua meter.",
    "chat": "Saya mendengarkan.",
    "not_understood": "Saya belum paham. Tanya siapa yang masih di dalam, atau bilang maju satu meter.",
    "key": "Tekan satu untuk daftar orang di dalam. Untuk drone: nol berhenti, sembilan mendarat, lima melihat.",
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
    "thinking_slow": "Asisten saya sedang lambat. Anda tetap bisa tanya siapa yang di dalam, atau bilang maju satu meter.",
    "not_allowed": "Itu di luar batas terbang saya.",
    "vision_down": "Gambar sudah saya ambil, tapi belum bisa saya jelaskan sekarang.",
    "vision_none": "Gambar sudah saya ambil, tapi layanan penglihatan belum dipasang.",
    "cannot_judge": "Saya tidak bisa menilai apakah jalannya aman.",
    "training_description": "Deskripsi latihan.",
    "seen": "Saya melihat {things}.",
    "seen_nothing": "Saya hanya melihat dinding rumah dan langit malam.",
    "unclear": "Di balik asap dan di dalam rumah tidak terlihat.",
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
    "motorbikes": "motor yang diparkir",
    "cart": "gerobak makanan",
    "drums": "drum air",
    "cables": "kabel yang menggantung rendah",
    "fire": "rumah yang terbakar dengan asap tebal",
    "post": "pos ronda",
    "truck": "mobil damkar di jalan besar",
}
SIDES = {"left": "di kiri", "center": "di depan", "right": "di kanan"}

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


# ---- rumah-rumah, untuk petugas ---------------------------------------------------------------------------

NEEDS = {"cannot_walk": "tidak bisa jalan", "cannot_hear": "tidak bisa mendengar telepon"}
ROOMS = {"upstairs": "di lantai atas"}


def people(n: int) -> str:
    return f"{number(n)} orang"


def homes(n: int) -> str:
    return f"{number(n).capitalize()} rumah"


def home_report(e) -> str:
    h, name = e.home, f"Rumah {number(e.home.n)}"
    if e.status.value in ("help", "inside"):
        who = people(e.inside) if e.inside else "ada orang"
        text = f"{name}: {who} di dalam" + (f", {ROOMS.get(e.room, e.room)}" if e.room else "") + (", tidak bisa keluar sendiri." if e.status.value == "help" else ".")
        return text + (" Pintunya dibuka ke arah luar." if h.door == "outward" else "")
    if e.status.value == "no_answer":
        need = f" dan {NEEDS[h.needs]}" if h.needs else ""
        return f"{name} tidak menjawab. Penghuninya {people(h.people)}{need}."
    if e.status.value == "out":
        return f"{name} bilang semua sudah keluar."
    if e.status.value == "away":
        return f"{name} bilang tidak ada orang di rumah."
    return f"{name}: masih saya telepon." if e.status.value == "calling" else f"{name}: belum ditelepon."
