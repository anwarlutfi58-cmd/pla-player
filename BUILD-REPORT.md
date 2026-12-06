# BUILD REPORT — PLA Player v1

Tanggal: Minggu, 2026-12-06 (WIB)
Repo: https://github.com/anwarlutfi58-cmd/pla-player
Package: `com.pla.player` — Nama aplikasi: **PLA Player**

## Hasil akhir (setelah koreksi workflow, commit `2915a95`)

| Cek | Hasil |
|---|---|
| GitHub Actions **Build APK** run 47659290189 | ✅ SUCCESS — https://github.com/anwarlutfi58-cmd/pla-player/actions/runs/47659290189 |
| Artifact **PLA-Player** | ✅ Satu-satunya artifact di run itu, 10.723.552 byte (±10,2 MB), tidak kosong, belum kedaluwarsa |
| Workflow di repo | ✅ Tinggal SATU: `.github/workflows/build.yml` ("Build APK") — sama seperti proyek PLA lain |
| Unit + Robolectric test | ✅ 7/7 lulus di CI (termasuk di run build di atas) |

## Koreksi struktur workflow — Minggu, 2026-12-06 malam (WIB)

Menindaklanjuti teguran Lutfi: sebelumnya repo ini punya DUA workflow —
`build.yml` (artifact APK) dan `live-proof.yml` (artifact `live-proof-log`,
berkas log teks). Run Live Proof muncul di daftar Actions aplikasi GitHub
dan log itu terunduh seolah-olah APK, lalu ditolak ("Artefak bukan berkas
aplikasi"). Itu kesalahan penempatan kami, bukan kesalahan Lutfi.

Perbaikan (commit `2915a9503484706ad34a13277c55125f3c06e032`, hanya struktur
workflow — fitur aplikasi tidak diubah sama sekali):

- `.github/workflows/live-proof.yml` DIHAPUS dari repo. Kode `liveproof/`
  tetap ada sebagai alat tes manual, tetapi tidak lagi menjadi workflow
  dan tidak mengunggah artifact apa pun.
- Sekarang `.github/workflows/` berisi tepat satu file, `build.yml`, yang
  menghasilkan tepat satu artifact: **PLA-Player** (`app-debug.apk`) —
  persis pola pla-game, pla-Manager, pla-voice-keyboard, dan tts2.
- Run Actions paling atas sekarang selalu "Build APK" dengan artifact
  PLA-Player, jadi mudah diunduh dari aplikasi GitHub.
- Bukti live proof pada bagian (a) di bawah tetap berlaku: tes itu memang
  pernah dijalankan sebagai workflow Live Proof run 47656081601
  (`LIVE_TEST=PASS`) sebelum workflow-nya dihapus; yang dihapus hanya
  workflow/artifact-nya, bukan hasil buktinya.
- Commit pembaruan laporan ini sendiri bersifat docs-only (`[skip ci]`),
  supaya run Actions teratas tetap run Build APK 47659290189 di atas.

## (a) Yang TERBUKTI berfungsi di komputer

### 1. Pencarian YouTube — LIVE, bukan mock
Tes `liveproof/LiveTest.java` (dulu dijalankan lewat workflow `Live Proof`
yang kini sudah dihapus — lihat bagian koreksi di atas; sekarang tersimpan
sebagai alat tes manual di folder `liveproof/`, tanpa workflow/artifact)
memakai library yang sama dengan aplikasi (NewPipeExtractor v0.24.8),
query contoh: **"Peterpan Ada Apa Denganmu"**.

- `SEARCH_RESULTS=20`
- Hasil pertama terbukti: **"Peterpan - Ada Apa Denganmu (Official Music Video)" — Musica Studios — 282 detik**
- Hasil ke-3: "Peterpan - Ada Apa Denganmu (Official Audio)" — NOAH OFFICIAL — 281 detik

### 2. Ekstraksi stream audio — LIVE
- Dari IP datacenter GitHub, jalur utama NewPipeExtractor ditolak YouTube
  ("Sign in to confirm that you're not a bot") — **jalur cadangan Invidious
  yang juga ada di aplikasi mengambil alih dan terbukti bekerja**:
  - 5 format audio ditemukan; terbaik **opus, bitrate 142.263**
  - Durasi video terbukti 281 detik
  - Range request ke URL audio (dibawa lewat proxy instance, karena URL
    googlevideo terikat IP): **HTTP 206, content-type `audio/webm`,
    1.024 byte pertama terbaca** → `LIVE_TEST=PASS`
- Jalur yang sama juga dibuktikan langsung dari mesin lokal
  (metadata Invidious + fetch audio 206 audio/webm).

### 3. Klik & state — Robolectric + unit test (di repo, jalan di CI setiap push)
File: `app/src/test/java/com/pla/player/ClickAndServiceTest.kt` dan
`SongAndQueueTest.kt` — total **7 tes, semua lulus**:

- Setiap baris hasil pencarian (3 baris uji): `performClick()` berhasil dan
  memanggil callback dengan posisi yang benar; contentDescription baris
  berisi judul + channel + durasi sebagai satu pengumuman utuh.
- Layar Now Playing: tombol Putar/Jeda, Berikutnya, Sebelumnya, Favorit
  semua diklik; Berikutnya/Sebelumnya mengubah lagu aktif di antrean
  (a→b→a); Favorit mengubah state tersimpan dan label tombolnya;
  seek bar menerima posisi baru.
- `PlaybackService` terdaftar di manifest sebagai turunan
  `MediaSessionService` (layanan putar latar Media3).
- Logika antrean murni: next/previous berhenti di ujung antrean tanpa
  wrap-around; format durasi 0:00 / 3:05 / 1:02:03 benar.

### 4. Build lokal
Build Gradle lokal di mesin ini terkendala sertifikat proxy sandbox
(bahkan proyek PLA lama ikut gagal hari ini), jadi bukti build memakai
GitHub Actions di atas; APK hasil Actions terverifikasi ada dan ±10,2 MB.

## Arsitektur singkat

- UI pola YouTube/YT Music: cari di atas, daftar + thumbnail, **mini player
  bar** di bawah, tap mini bar → layar **Sedang Diputar** penuh (seek bar,
  prev/play-pause/next, favorit). Tab Hasil / Riwayat / Favorit.
- Putar latar: Media3 ExoPlayer + `MediaSessionService` (foreground service
  + notifikasi media otomatis), audio focus ditangani.
- Pencarian/stream: NewPipeExtractor (utama) → cadangan Invidious
  (search + adaptiveFormats, URL audio dibawa via proxy instance).
  Stream kedaluwarsa → aplikasi memuat ulang URL baru otomatis 1×.

## (b) Yang hanya bisa dibuktikan di HP Lutfi (langkah seminimal mungkin)

1. Pasang APK **PLA-Player** dari Actions run terbaru, buka aplikasi.
2. Cari satu lagu, ketuk dua kali pada hasilnya → lagu harus berbunyi.
3. Matikan layar → lagu harus tetap berbunyi (putar latar + notifikasi).
4. Dari mini player / layar Sedang Diputar: jeda, putar lagi, berikutnya.

Fokus/announce TalkBack nyata dan routing audio HP memang hanya terbukti
di perangkat; semua label (contentDescription) sudah disiapkan dan diuji
di komputer.

## Batas jujur

- Aplikasi tidak masuk Play Store — pasang dari APK (sideload).
- Bila YouTube mengubah sistemnya, pencarian/stream bisa macet dan perlu
  perbaikan lagi (sudah ada 2 jalur: NewPipeExtractor + Invidious).
- Instance Invidious publik bisa mati sewaktu-waktu; daftar instance ada
  di `InvidiousFallback.kt` dan mudah diganti.
