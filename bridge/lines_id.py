"""Semua kalimat yang diucapkan Halo Drone dalam bahasa Indonesia. Angka ditulis sebagai kata."""
from __future__ import annotations

from .plan import Action, Verb, merge

CODE = "id-ID"
NAME = "Indonesian"
HINTS = "lepas landas,mendarat,berhenti,stop,maju,mundur,kiri,kanan,naik,turun,putar balik,belok kiri,belok kanan,meter,senti,apa yang kamu lihat,lihat,kode,Halo Drone"

TEXT = {
    "greeting": "Halo Drone, mode latihan. Mau terbang ke mana? Tekan nol untuk berhenti.",
    "greeting_code": "Kode tontonan Anda {code}.",
    "other_language": "Tekan satu untuk Bahasa Indonesia.",
    "language": "Baik, Bahasa Indonesia. Mau terbang ke mana?",
    "again": "Saya kembali. Mau terbang ke mana?",
    "help": "Contohnya, cek jalan di depan, dua meter. Tekan lima untuk melihat, nol untuk berhenti, sembilan untuk mendarat.",
    "chat": "Saya mendengarkan. Mau terbang ke mana?",
    "not_understood": "Saya belum paham. Contohnya, maju satu meter.",
    "key": "Tekan nol untuk berhenti, sembilan untuk mendarat, atau lima untuk melihat.",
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
    "full": "Semua drone latihan sedang dipakai. Silakan telepon lagi beberapa menit lagi.",
    "cap": "Waktu terbang Halo Drone hari ini sudah habis. Silakan telepon lagi besok.",
    "lost": "Sambungan terputus. Drone mendarat sendiri. Silakan telepon lagi.",
    "thinking_slow": "Asisten saya sedang lambat. Perintah dasar tetap jalan, misalnya maju satu meter.",
    "not_allowed": "Itu di luar batas terbang saya.",
    "vision_down": "Gambar sudah saya ambil, tapi belum bisa saya jelaskan sekarang.",
    "vision_none": "Gambar sudah saya ambil, tapi layanan penglihatan belum dipasang.",
    "cannot_judge": "Saya tidak bisa menilai apakah jalannya bisa dilewati.",
    "training_description": "Deskripsi latihan.",
    "seen": "Saya melihat {things}.",
    "seen_nothing": "Saya hanya melihat air banjir dan langit senja.",
    "unclear": "Kedalaman airnya belum jelas.",
    "pin_ask": "Ketik PIN Anda, lalu tekan pagar.",
    "pin_wrong": "PIN salah.",
    "pin_locked": "PIN terlalu sering salah. Panggilan ini tetap mode latihan.",
    "training_only": "Nomor ini hanya bisa menerbangkan drone latihan.",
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
    "branch": "dahan besar di air",
    "bridge": "jembatan kayu kecil dengan dua papan hilang",
    "fence": "pagar bambu",
    "house": "rumah yang kebanjiran",
    "boat": "perahu kayu",
    "pole": "tiang listrik miring",
    "sandbags": "deretan karung pasir",
    "banana": "pohon pisang",
    "tent": "tenda posko",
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
