# BUILD REPORT — PLA Player v1

Tanggal: Minggu, 2026-12-06 (WIB)
Repo: https://github.com/anwarlutfi58-cmd/pla-player
Package: `com.pla.player` — Nama aplikasi: **PLA Player**

## PERBAIKAN PENCARIAN + KEYBOARD + NAVIGASI BAWAH — Senin, 2026-12-07 dini hari (WIB)

Laporan NYATA dari HP Lutfi (2026-12-07 02:45 WIB, dengan screenshot):
pencarian "Separuh Aku" selalu kosong ("Tidak ada hasil"), channel
sendiri pun tidak ketemu, dan keyboard tidak hilang saat mencari.
Ditambah permintaan Lutfi: tombol tab (HASIL/RIWAYAT/FAVORIT) dipindah
ke BAWAH sebagai navigasi bawah pola YouTube (Beranda dll).

### Hasil akhir putaran ini

| Cek | Hasil |
|---|---|
| GitHub Actions **Build APK** run 47694394317 (commit `0a86e2b`) | ✅ SUCCESS — https://github.com/anwarlutfi58-cmd/pla-player/actions/runs/47694394317 |
| Artifact **PLA-Player** | ✅ Satu-satunya artifact, 10.736.719 byte (±10,2 MB), tidak kosong, belum kedaluwarsa |
| Workflow di repo | ✅ Tetap SATU: `build.yml` ("Build APK") — workflow live-proof sementara yang dipakai untuk bukti SUDAH dihapus di commit yang sama |
| Unit + Robolectric test | ✅ 13/13 lulus di CI (7 lama + 5 SearchChainTest + 1 BottomNavTest; LiveNetworkProofTest self-skip tanpa PLA_LIVE=1) |
| Live proof (kode aplikasi asli, CI run 47693953559) | ✅ `LIVE_PROOF=PASS` — detail di bawah |

### Akar masalah yang TERBUKTI (reproduksi dulu, baru perbaiki)

1. **Bug pasti di kode lama**: `YoutubeRepository.search()` hanya jatuh
   ke cadangan bila jalur utama MELEMPAR exception. Bila NewPipeExtractor
   mengembalikan daftar KOSONG (tanpa exception — bisa terjadi karena
   jaringan/locale), hasil kosong langsung ditampilkan sebagai
   "Tidak ada hasil" dan cadangan tidak pernah dicoba.
2. **3 dari 4 instance Invidious hardcoded sudah mati** (direproduksi
   2026-12-07): inv.nadeko.net → HTTP 403, invidious.nerdvpn.de → 401,
   invidious.f5.si → 530. Hanya yt.chocolatemoo53.com yang hidup.
3. Jalur tambahan diuji live: InnerTube **WEB_REMIX** (music.youtube.com)
   dan **WEB** (www.youtube.com) mengembalikan hasil untuk semua query
   uji; InnerTube ANDROID search ditolak (HTTP 400); endpoint player
   InnerTube dari IP datacenter kena bot-wall (ANDROID 400, WEB
   UNPLAYABLE, TVHTML5 LOGIN_REQUIRED) — jadi player InnerTube hanya
   lapisan terakhir, bukan satu-satunya harapan.

### Rantai baru (tidak pernah mengembalikan kosong diam-diam)

- **Pencarian**: InnerTube Music (WEB_REMIX) → InnerTube Web → NewPipeExtractor
  → Invidious. Hasil kosong dari satu jalur = lanjut ke jalur berikutnya
  (`SearchChain.firstNonEmpty`). Sumber yang berhasil dicatat di log
  (tag `PLA-Search`).
- **Instance Invidious dinamis**: diambil dari
  https://api.invidious.io/instances.json (hanya type=https & api=true),
  cache 30 menit; hardcoded hanya cadangan terakhir.
- **Audio**: NewPipeExtractor → Invidious → InnerTube player.
- **Gagal total** (semua jalur gagal/kosong): aplikasi menampilkan
  "Pencarian gagal dari semua sumber. Periksa internet lalu coba lagi."
  + detail singkat per sumber — BUKAN "Tidak ada hasil" lagi.
- **Bug keyboard**: `doSearch()` kini menyembunyikan IME
  (`hideSoftInputFromWindow`) + `clearFocus()` kolom cari — berlaku untuk
  tombol CARI maupun IME_ACTION_SEARCH, dan fokus tetap lepas setelah
  hasil tampil.
- **Navigasi bawah (permintaan Lutfi)**: deretan tombol merah di atas
  DIHAPUS. Atas bersih pola YouTube (judul + cari saja). Di bawah kini
  ada bilah navigasi tetap: **Beranda / Riwayat / Favorit** — mini player
  duduk tepat di atasnya, daftar bisa discroll sampai item terakhir.
  Setiap item satu pemberhentian TalkBack dengan contentDescription
  jelas dan status terpilih (selected) pada halaman aktif; fungsinya
  sama persis dengan tab lama.

### Bukti live (komputer/CI, kode aplikasi yang sama persis)

Tes `LiveNetworkProofTest` (env PLA_LIVE=1, workflow sementara yang
sudah dihapus) menjalankan `YoutubeRepository.search()` asli di CI,
run 47693953559 ✅:

- "Separuh Aku" → **20 hasil**, pertama: **"Separuh Aku" — NOAH — 267 detik**
  (via InnerTube Music).
- "Peterpan Ada Apa Denganmu" → hasil pertama **"Ada Apa Denganmu" —
  Peterpan — 281 detik**.
- "Pijat Lutfi Anwar" → hasil pertama dari channel Lutfi sendiri:
  **"Mengapa Balasanmu Begini" — Lutfi anwar — 240 detik**.
- **Audio** untuk hasil pertama "Separuh Aku": URL ter-resolve (lapisan
  Invidious dari IP datacenter), range request → **HTTP 206,
  content-type audio/webm, 1.024 byte terbaca** → `LIVE_PROOF=PASS`.
- Repro mentah per jalur (Python, bisa diulang):
  `liveproof/repro_search_chain.py`; tes live tertulis di repo:
  `app/src/test/java/com/pla/player/LiveNetworkProofTest.kt`.
- Tes logika baru: `SearchChainTest` (kosong → lanjut fallback; exception
  → lanjut; semua gagal → pesan gagal jujur + detail; rantai audio) dan
  `BottomNavTest` (klik tiap item navigasi bawah mengganti daftar, label
  status, dan status terpilih dengan benar) — lulus di CI pada run final.

### Yang hanya bisa dibuktikan di HP Lutfi (langkah minimal)

1. Pasang APK **PLA-Player** dari run 47694394317, buka aplikasi.
2. Cari "Separuh Aku" → hasil harus muncul DAN keyboard harus langsung
   hilang begitu pencarian dimulai.
3. Ketuk dua kali satu hasil → lagu berbunyi; matikan layar → tetap
   berbunyi; coba Beranda/Riwayat/Favorit di bilah bawah.

Fokus TalkBack nyata, perilaku keyboard di HP-nya, dan routing audio
memang hanya terbukti di perangkat; pencarian dari jaringan rumah
(IP residensial) justru biasanya LEBIH mudah lolos daripada dari IP
datacenter tempat tes ini dijalankan.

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
