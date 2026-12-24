# SKOM DRONE 2.0.1 (`id.skom.drone`)

Aplikasi kontrol Android multi-drone yang menyatukan kontrol **DJI Neo 1** (Wi-Fi DUML/WLM + USB-C O4 RC-N3) dan **DJI Tello** (UDP + misi otonom + perintah suara Vosk) dalam satu hub terisolasi proses (`:app`, `:neo`, `:tello`), lengkap dengan deteksi orang lokal berbasis **EfficientDet-Lite0 INT8 (Google AI Edge LiteRT + XNNPACK)** dan peringatan suara kustom.

## Arsitektur Modul

| Modul | Proses Android | Peran Utama |
|---|---|---|
| `:app` | `id.skom.drone` | Hub pemilih drone (`SkomHubActivity`, `activity_skom_hub.xml`) & kebijakan isolasi (`HubPolicy`) |
| `:neo` | `id.skom.drone:neo` | Kontrol & FPV HEVC 1080p **DJI Neo 1** lewat Wi-Fi (DUML/WLM + Auto-GDR + `08/72` IDR) dan **DJI RC-N3 O4 USB-C** (`RcN3O4Protocol`, `HevcDecoder`, `NeoClient`, `activity_neo_main.xml`) |
| `:tello` | `id.skom.drone:tello` | Kontrol & FPV H.264 **DJI Tello** (`UdpTransport`, `ControlSession`, `MissionActivity`, perintah suara Vosk, `activity_tello_main.xml`, `activity_mission.xml`) |

## Fitur Utama
- **Isolasi 3 Proses**: Modul `:neo` dan `:tello` berjalan di proses terpisah agar tidak saling menurunkan performa, socket, atau decoder video.
- **DJI Neo 1 Wi-Fi + O4 RC-N3**:
  - Mode **O4 USB-C RC-N3** dengan FPV HEVC + OSD live + Auto-GDR (`c2.android.hevc.decoder` -> otomatis naik ke hardware saat IDR asli tiba).
  - Mode **Wi-Fi** dengan Auto-GDR otomatis (`1,5 detik`), berbagi cache `VPS/SPS/PPS` lintas mode O4 ↔ Wi-Fi, permintaan IDR AirLink `08/72`, penjagaan anti-loop UDP reopen, dan Hybrid Landing (`0x02` + `0x1E` + throttle-down).
- **AI Deteksi Orang Lokal**: EfficientDet-Lite0 INT8 berjalan on-device via LiteRT + XNNPACK tanpa internet, dengan overlay bounding box (`PeopleOverlay`) dan peringatan suara (`HARI_IBU` `"Selamat Hari Ibu!"`, `KAKASHI`, `ORIGINAL`) pada kedua drone.
- **Layout XML Standar Android Studio**: Seluruh tampilan utama tersedia di `res/layout/activity_*.xml` dengan komentar fungsi berbahasa Indonesia.

## Dokumentasi
- [Panduan Visual — Mudah Dipahami (PDF)](docs/Panduan-Visual-SKOM-DRONE-2.0.1-Mudah-Dipahami.pdf)
- [Panduan Visual — Formal Akademik (PDF)](docs/Panduan-Visual-SKOM-DRONE-2.0.1-Formal-Akademik.pdf)
- [Penjelajah Kode Offline (HTML)](docs/BACA-KODE-SKOM-DRONE-2.0.1.html)

## Build & Pengujian
Prasyarat: **JDK 17+** dan **Android SDK Platform 35** (`compileSdk 35`, `minSdk 26`, `targetSdk 35`).

```powershell
# Jalankan seluruh unit test (Neo Java/JS + Tello + Hub) lalu bangun APK debug ke dist/
.\build.ps1 -Test

# Atau langsung bangun APK debug via Gradle
.\gradlew.bat :app:assembleDebug
```

Hasil APK akan tersimpan di `dist/SKOM-DRONE-2.0.1-arm64-debug.apk` dan `dist/SKOM-DRONE-2.0.1-universal-debug.apk` (dikecualikan dari Git karena ukuran > 100 MB untuk versi universal).
