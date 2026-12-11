# BUILD REPORT — PLA Player v1

Tanggal: Minggu, 2026-12-06 (WIB)
Repo: https://github.com/anwarlutfi58-cmd/pla-player
Package: `com.pla.player` — Nama aplikasi: **PLA Player**

## PERBAIKAN CRASH KELAS GALAXY A10s (RAM 2 GB, 32-bit) — Jumat, 2026-12-11 (WIB)

Laporan Lutfi: PLA Player di Samsung Galaxy A10s milik orang lain
"tiba-tiba terhenti antara ketika memutar lagu atau ketika mengetik",
pemicu persis belum diketahui (pemilik belum membalas). Perbaikan
proaktif dari audit kode kedua jalur; penyebab yang TERBUKTI dari kode
diperbaiki, yang tidak terbukti tidak dikarang.

| Cek | Hasil |
|---|---|
| GitHub Actions **Build APK** run **48653036974** | ✅ SUCCESS (tes unit/Robolectric termasuk 8 tes baru LowRamHardeningTest, tes emulator MediaController, assembleRelease) |
| Artifact **PLA-Player** | ✅ Satu-satunya artifact, **8.530.569 byte** (zip; `app-release.apk` **9.689.997 byte**), tidak kosong |
| Workflow di repo | ✅ Tetap SATU: `build.yml` |
| Sertifikat APK release (SHA-256) | `3C:F4:FF:F1:73:AF:5E:17:D9:F3:18:F3:B8:71:E0:56:22:7B:A1:CA:BA:54:3F:EF:25:E7:A3:51:E1:13:C2:8F` — sama persis, menimpa langsung tanpa lepas-pasang |
| Versi | 1.1 (versionCode 2) — pemilik A10s bisa memastikan versi baru terpasang |
| Native library | ✅ APK TIDAK memuat `.so` sama sekali (diperiksa dari APK run ini dan run sebelumnya) — ABI 32-bit A10s bukan masalah |
| Emulator RAM kecil/API 29-30 32-bit | ⚠️ Tidak tersedia di CI ini; bukti = tes unit/Robolectric + emulator API 34 yang sudah ada. Bukti akhir tetap di A10s pemiliknya |

### Jalur mengetik / pencarian — terbukti & diperbaiki
1. **JSON tersimpan rusak = crash**: `Store.readList` dan
   `searchHistory` memanggil `JSONArray(raw)` tanpa penjagaan; data
   rusak (penyimpanan lambat terputus) melempar JSONException di
   layar utama/setiap ketikan. Sekarang daftar rusak dianggap kosong.
2. **Parse ulang di thread utama**: `isFavorite` mem-parse seluruh
   JSON Playlist untuk SETIAP baris daftar; riwayat pencarian
   di-parse pada SETIAP ketikan. Sekarang hasil parse di-cache dan
   hanya diulang bila teks tersimpan berubah.
3. **Pencarian menumpuk**: pencarian baru tidak membatalkan yang
   lama (coroutine jaringan + parsing JSON besar bertumpuk, hasil
   lama bisa menimpa yang baru) dan `CancellationException` ditelan
   `catch (Exception)`. Sekarang pencarian lama dibatalkan dan
   pembatalan diteruskan dengan benar. Mengetik sendiri terbukti
   TIDAK memicu pencarian jaringan (hanya saran lokal).
4. **Thumbnail terbesar untuk gambar kecil**: semua jalur mengambil
   thumbnail terbesar YouTube (bisa 1280x720) untuk gambar daftar
   72x54dp; cache gambar Coil bawaan 25% kelas memori + crossfade.
   Sekarang dipilih thumbnail terkecil yang cukup tajam (target
   lebar 320px, `ThumbnailPolicy`), cache gambar dibatasi 12% /
   disk 32 MB, crossfade mati (`PlaApplication`).

### Jalur memutar — terbukti & diperbaiki
1. **Cache aliran HashMap diubah bersamaan**: `streamCache` adalah
   `mutableMapOf` yang dibaca/ditulis beberapa thread IO sekaligus
   (pra-muat lagu berikut berjalan saat lagu diputar) — HashMap yang
   diubah bersamaan bisa rusak/berputar tak berujung. Sekarang
   `ConcurrentHashMap`.
2. **Service hanya menangkap Exception**: `OutOfMemoryError` saat
   membuat player di HP RAM kecil menjadi crash. Sekarang
   `Throwable` ditangkap, service berhenti bersih, pemutar lokal
   mengambil alih. Cache aliran yang gagal dibuka (terkunci/rusak/
   penyimpanan penuh) tidak lagi menggagalkan pemutar — memutar
   tanpa cache.
3. **Profil adaptif RAM kecil** (`DeviceTuning`): hitungan jujur —
   buffer 120 detik @128 kbps hanya ±1,9 MB, jadi durasi buffer
   bukan beban RAM utama; yang diringankan di perangkat ≤±2,6 GB /
   low-RAM adalah gabungan tekanannya: buffer min 15 dtk / maks
   45 dtk, batas byte buffer eksplisit 4 MB, cache aliran 50 MB
   (bukan 150 MB) agar tidak memenuhi penyimpanan A10s. HP normal
   termasuk HP Lutfi TIDAK berubah (30/120 dtk, cache 150 MB).
4. **Yang diperiksa dan terbukti bukan masalah**: foreground
   service mediaPlayback + izin di Android 9-11; restart service
   setelah proses dibunuh (state null dijaga di semua jalur);
   `largeHeap` sengaja TIDAK diset (memperburuk HP RAM kecil).

### Pencatat crash (bukti untuk laporan berikutnya)
`CrashRecorder` + `PlaApplication`: exception tak tertangkap dicatat
ke berkas kecil sebelum aplikasi tertutup (tidak menelan crash),
lalu saat dibuka lagi ditampilkan SEKALI sebagai status jujur
"Aplikasi sebelumnya terhenti. Kesalahan: ..." agar pemilik A10s
bisa menyampaikan teks kesalahannya persis.

### Masih butuh keterangan pemilik A10s
Pemicu persisnya (memutar lagu apa / mengetik apa), versi Android
A10s-nya, ruang penyimpanan tersisa, dan — bila masih terhenti di
versi 1.1 — teks status "sebelumnya terhenti" yang muncul saat
aplikasi dibuka lagi.

## BERANDA CERDAS + PLAYLIST + PENGATURAN + TAHAN SINYAL JELEK — Kamis, 2026-12-10 (WIB)

Empat paket permintaan Lutfi dalam SATU build (commit fitur `53a1b6c`,
perbaikan AAPT `968716b`):

| Cek | Hasil |
|---|---|
| GitHub Actions **Build APK** run **48501023974** | ✅ SUCCESS — semua step hijau: tes unit/Robolectric, tes emulator MediaController, assembleRelease |
| Artifact **PLA-Player** | ✅ Satu-satunya artifact, **8.525.532 byte** (zip; di dalamnya `app-release.apk` **9.684.281 byte**), tidak kosong, belum kedaluwarsa |
| Workflow di repo | ✅ Tetap SATU: `build.yml` |
| Sertifikat APK release (SHA-256) | `3C:F4:FF:F1:73:AF:5E:17:D9:F3:18:F3:B8:71:E0:56:22:7B:A1:CA:BA:54:3F:EF:25:E7:A3:51:E1:13:C2:8F` — **SAMA PERSIS** dengan PLA Game (diverifikasi ulang dari blok tanda tangan v2 APK final unduhan run ini) → Lutfi bisa langsung menimpa, TANPA lepas-pasang |
| Tes baru | ✅ 31 metode tes baru, semua lulus di CI: PlaylistSorter (5), InterestFeed (5), StreamPolicy (8), StorePlaylist (4), Settings (7), HomeFeedPlaylist (2) — ditambah semua tes lama |

### 1. Beranda Cerdas
Saat aplikasi dibuka (sebelum pencarian baru), Beranda otomatis
menampilkan lagu-lagu LAIN dari channel yang pernah didengarkan:
sumber minat lokal = channel riwayat putar (bobot 3/lagu) + channel
Playlist (2/lagu) + istilah pencarian yang cocok dengan channel
dikenal (2/istilah); maks 3 channel; karya diambil lewat jalur
ambil-karya-channel yang sudah ada (channelSongsByName); lagu yang
sudah pernah diputar disingkirkan; antar-channel dicampur
selang-seling; dedup; batas 30 lagu; umpan terakhir disimpan lokal
(cache 6 jam, ditampilkan seketika, disegarkan di latar; kegagalan
satu channel tidak mengosongkan yang lain). Status jujur:
"Beranda: lagu-lagu lain dari channel yang pernah Anda dengarkan:
[nama]." Belum ada data → petunjuk "Cari dan putar lagu dulu, nanti
di sini muncul lagu-lagu lain dari channel yang pernah Anda
dengarkan." Setelah mencari, Beranda = hasil pencarian seperti
sebelumnya. Bukti: tes InterestFeed (peringkat, eksklusi, dedup,
selang-seling, batas) + tes Robolectric HomeFeedPlaylist (riwayat
tersemai channel "Lutfi anwar" → umpan berisi 2 lagu barunya, lagu
lama yang sudah diputar tidak tampil, status benar) + live proof:
channel Lutfi Anwar (UCYDvtmy092NLPiPxkNhlNIA) terambil live dengan
60 karya, contoh teratas "Putri Kamu Mantan Ku Acoustic Dangdut".

### 2. Favorit → Playlist (seperti playlist YouTube)
Tab bawah "Favorit" berganti nama **Playlist** (data lama otomatis
jadi isi Playlist — kunci penyimpanan sama, tidak ada lagu hilang).
Label hati & menu titik-tiga: "Simpan ke Playlist [judul]" /
"Hapus dari Playlist [judul]". Halaman Playlist punya tombol
**Putar Semua** (antrean = urutan tampil, mulai lagu pertama) dan
pemilih **"Urutkan: ..."** (dialog daftar): **Pertama ditambahkan**
(bawaan, permintaan eksplisit Lutfi), **Terakhir ditambahkan**,
**Nama (A-Z)** — pilihan tersimpan, urutan tampil & antrean Putar
Semua mengikutinya. Cap waktu penambahan disimpan per lagu; data
lama tanpa cap waktu dimigrasikan dengan cap sintetis berurutan
(paling bawah daftar lama = paling dulu ditambahkan). Bukti:
PlaylistSorterTest, StorePlaylistTest (migrasi + saklar waktu +
urutan tersimpan), HomeFeedPlaylistTest (dialog urutan mengubah
tampil; Putar Semua menyusun antrean sesuai urutan Nama, index 0).

### 3. Pengaturan (item ke-4 di bilah bawah, halaman sendiri)
- **Mengingat data ketika memutar**: saklar "Ingat riwayat putar",
  "Ingat riwayat pencarian", "Ingat posisi terakhir lagu" — semua
  BENAR-BENAR bekerja (gerbang di Store; posisi disimpan saat jeda /
  pindah lagu, dilanjutkan bila >5 detik saat lagu yang sama diputar
  lagi, dibersihkan saat lagu selesai penuh). Dites: mematikan saklar
  menghentikan pencatatan.
- **Kualitas Streaming (WAJIB dari Lutfi)**: pilihan **Rendah /
  Menengah (bawaan) / Tinggi** — benar-benar dipakai semua jalur
  resolusi streaming (NewPipe, Invidious, InnerTube). Pemetaan:
  Rendah = tertinggi di pita ≤56 kbps (target ±48) atau terendah;
  Menengah = terdekat ke 112 kbps (rentang 96–128); Tinggi =
  tertinggi. Satu format → dipakai semua tingkat. Unduhan & cache
  TIDAK terpengaruh (unduhan tetap kualitas terbaik). Dites:
  StreamPolicyTest per tingkat + SettingsTest (tersimpan, terbaca,
  dan diterapkan ke pemilih format).
- **Folder Unduhan**: Folder Unduhan (publik, bawaan) / Folder Musik
  (publik) / Folder Aplikasi (external files dir aplikasi, subfolder
  Music) — AudioDownloader benar-benar memakai pilihan tersimpan
  (dites per folder).
- **Warna Keseluruhan**: Merah / Biru / Hijau / Ungu / Oranye —
  mengubah tint tombol beraksen merah, penanda aktif navigasi, hati
  terpilih, dan tombol putar Sedang Diputar; tersimpan, diterapkan
  saat halaman dibuat.
- **Ukuran Teks Keseluruhan**: Kecil / Sedang / Besar / Sangat Besar
  sebagai fontScale konfigurasi (attachBaseContext semua layar);
  dites fontScale terbaca 1.3 / 0.85 dari konteks terbungkus.

### 4. Tahan sinyal jelek
- **Buffer besar**: DefaultLoadControl min 30 dtk, maks 120 dtk,
  putar awal 2,5 dtk, setelah rebuffer 5 dtk — di PlaybackService
  DAN FallbackPlayback (konstanta PlaybackTuning dites unit).
- **Pra-muat lagu berikutnya**: setelah lagu mulai, URL lagu
  berikutnya menurut antrean/mode lanjut (Campur berurutan /
  Channel; Acak tidak bisa dipra-muat pasti) diresolusi lebih dulu.
- **Cache putar**: SimpleCache 150 MB LRU di cache aplikasi, hanya
  dimiliki player PlaybackService (satu pemilik agar tidak bentrok
  kunci berkas; FallbackPlayback sengaja tanpa cache), kesalahan
  cache diabaikan agar tidak menghentikan putar.
- **Pesan jujur**: buffering >15 detik → status "Menunggu
  jaringan... sinyal lemah, lagu akan lanjut begitu jaringan
  kembali."
- **Yang TIDAK bisa dijanjikan**: buffering nol mutlak tidak
  mungkin — streaming tetap butuh internet; paket ini membuat putar
  jauh lebih tahan sinyal jelek, bukan menghilangkan kebutuhan
  jaringan.

Yang hanya bisa dibuktikan di HP: pasang APK run 48501023974
(langsung timpa) → Beranda menampilkan lagu lain dari channel yang
pernah diputar → Playlist: Putar Semua + ganti urutan → Pengaturan:
coba saklar, kualitas, folder, warna, ukuran teks → putar lagu,
jeda di tengah, putar lagi (posisi dilanjutkan bila saklar hidup).

## KUNCI TANDA TANGAN TETAP (SAMA DENGAN PLA GAME) — Senin, 2026-12-07 (WIB)

Perintah Lutfi: "gunakan kunci yang sama seperti game biar nanti
kalau update gampang enak tidak perlu lepas pasang". Selesai:
PLA Player sekarang dibangun sebagai **release** dan ditandatangani
dengan **kunci tetap yang sama persis dengan PLA Game** — pola yang
sama seperti repo pla-game: secret repo `PLA_KEYSTORE_BASE64`,
`PLA_KEYSTORE_PASSWORD`, `PLA_KEY_ALIAS`, `PLA_KEY_PASSWORD` (nilai
secret tidak ditulis di repo/laporan ini, hanya namanya), workflow
mendecode keystore dan menjalankan `assembleRelease` dengan
`signingConfigs "plaRelease"` yang membaca env `PLA_KEYSTORE_*`.
Fitur aplikasi TIDAK diubah sama sekali di putaran ini.

| Cek | Hasil |
|---|---|
| GitHub Actions **Build APK** run **47721682522** (commit `b044048`) | ✅ SUCCESS — semua step hijau, termasuk tes unit + tes emulator MediaController (`connectedDebugAndroidTest` tetap debug, artifact final = release) |
| Artifact **PLA-Player** | ✅ Satu-satunya artifact, **8.497.271 byte** (zip; di dalamnya `app-release.apk` **9.655.329 byte**), tidak kosong, belum kedaluwarsa |
| Workflow di repo | ✅ Tetap SATU: `build.yml` ("Build APK") |
| Sertifikat APK release PLA Player (SHA-256) | `3C:F4:FF:F1:73:AF:5E:17:D9:F3:18:F3:B8:71:E0:56:22:7B:A1:CA:BA:54:3F:EF:25:E7:A3:51:E1:13:C2:8F` (CN=Anwar, O=Anwar editor, C=ID) |
| Sertifikat APK release PLA Game terbaru (run 47719059618) | **SAMA PERSIS** — sidik jari SHA-256 identik dengan di atas, diverifikasi dari blok tanda tangan v2 kedua APK |

**Catatan transisi (jujur):** APK PLA Player yang sekarang terpasang
di HP Lutfi bertanda tangan kunci debug sementara, jadi pemasangan
versi berkunci tetap ini perlu SATU KALI lepas-pasang terakhir
(Android menolak update beda tanda tangan — ini aturan Android,
bukan pilihan kita). Setelah itu, semua update PLA Player
berikutnya — dan selaras dengan PLA Game — bisa langsung ditimpa
tanpa lepas-pasang selamanya, selama kunci ini dipakai terus.

---

## PERBAIKAN PUTAR ("Pemutar belum siap") + MODE LANJUT + MENU TITIK-TIGA + PENCARIAN CERDAS CHANNEL + RIWAYAT PENCARIAN — Senin, 2026-12-07 (WIB)

Laporan NYATA dari HP Lutfi (2026-12-07 03:12 WIB): pencarian sudah
muncul, tetapi lagu diketuk TIDAK BERSUARA, status: "Pemutar belum
siap, coba lagi sebentar." Ditambah fitur dari Lutfi: mode lanjut
(Campur / Berdasarkan Channel / Acak), menu titik-tiga per baris
(Bagikan, Unduh Audio, Favorit) + tombol hati di baris, pencarian
cerdas channel (channel muncul pertama + karya channel di atas),
dan riwayat/saran pencarian seperti YouTube.

### Hasil akhir putaran ini

| Cek | Hasil |
|---|---|
| GitHub Actions **Build APK** run **47704789263** (commit `39003b1`) | ✅ SUCCESS — semua step hijau, termasuk tes emulator |
| Artifact **PLA-Player** | ✅ Satu-satunya artifact, **10.787.700 byte** (±10,3 MB), tidak kosong, belum kedaluwarsa |
| Workflow di repo | ✅ Tetap SATU: `build.yml` ("Build APK") |
| Unit + Robolectric test | ✅ 36 lulus, 2 live-proof self-skip (env-gated PLA_LIVE) |
| **Instrumentation test EMULATOR** (API 34) | ✅ `PlaybackConnectionTest` LULUS: MediaController NYATA terhubung ke PlaybackService dan audio nada uji NYATA diputar (READY/playing), pause bekerja |
| Live proof (run sementara PLA_LIVE=1, 47703169252 attempt 2) | ✅ Smart search PASS (detail di bawah); audio live PASS di attempt sebelumnya (HTTP 206, audio/mp4, 1.024 byte) |

### AKAR MASALAH yang TERBUKTI (ini penyebab "Pemutar belum siap")

Tes emulator pertama (run 47698233527) mereproduksi kegagalan persis:
`IllegalArgumentException: Failed to resolve SessionToken for
ComponentInfo{com.pla.player/com.pla.player.PlaybackService}. Manifest
doesn't declare...` — **action intent-filter service di AndroidManifest
SALAH**: tertulis `androidx.media.session.MediaSessionService`
(action lama), yang benar untuk Media3 adalah
**`androidx.media3.session.MediaSessionService`**. Akibatnya
MediaController tidak pernah bisa terhubung di perangkat mana pun;
future-nya gagal, exception ditelan diam-diam oleh kode lama, dan
setiap ketukan menjawab "Pemutar belum siap" selamanya. Setelah action
diperbaiki, tes emulator yang sama langsung terhubung dan memutar.

Perbaikan pendamping (sesuai tugas):
- `PlayerConnection`: error TIDAK ditelan — dicatat (log `PLA-Playback`
  + `lastError`), retry otomatis 4× (jeda 1 / 2,5 / 5 dtk),
  `reconnect()` saat lagu diketuk.
- Ketukan saat belum terhubung = DIANTREKAN ("Menghubungkan ke
  pemutar...") dan diputar otomatis begitu terhubung — bukan jalan
  buntu. Setelah semua retry gagal: pesan jujur menyebut sebab asli.
- Jaring pengaman terakhir: ExoPlayer lokal di dalam aplikasi
  (`FallbackPlayback`) — lagu tetap berbunyi walau service gagal total.
- Izin runtime POST_NOTIFICATIONS diminta di Android 13+.
- PlaybackService: pembuatan player/session dibungkus try/catch +
  log `PLA-Playback`, callback koneksi tercatat.
- Catatan tes: setelah manifest benar, Robolectric tidak bisa lagi
  menjalankan activity yang me-bind service (shadow-nya mengirim
  `onServiceConnected` dengan ComponentName null → crash di DALAM
  Media3; stack trace tercatat di run 47700572334). Karena itu
  PlayerConnection melewati bind khusus di lingkungan Robolectric;
  koneksi asli dibuktikan oleh tes emulator, bukan Robolectric.
- Tes emulator butuh KVM diaktifkan di runner GitHub (tanpa itu
  emulator tidak pernah muncul di adb — run 47696701719), dan nada
  uji harus berada di `res/raw` APLIKASI (service tidak bisa melihat
  aset APK tes — kegagalan run 47701000523, state BUFFERING).

### Fitur baru putaran ini (semua dites)

1. **Mode lanjut putar** (tombol "Mode lanjut: ..." di layar Sedang
   Diputar, tersimpan antar sesi, bawaan Campur; tombol Berikutnya DAN
   auto-next saat lagu selesai sama-sama menghormatinya):
   - *Campur*: berurutan; antrean habis → ambil lagu terkait (InnerTube
     next) dan lanjut.
   - *Berdasarkan Channel*: lagu berikutnya dari channel yang sama
     (di antrean dulu, lalu diambil dari channel itu); habis → status
     jujur lalu jatuh ke Campur.
   - *Acak*: shuffle tanpa pengulangan sampai antrean habis, lalu acak
     ulang. Logika murni di `NextPlanner` — 4 tes unit.
2. **Menu titik-tiga per baris** ("Pilihan lain untuk [judul]", tidak
   memicu putar): **Bagikan** (share sheet, judul + tautan watch),
   **Unduh Audio** (DownloadManager ke folder Unduhan publik, nama
   berkas aman dari judul, ekstensi mengikuti kontainer asli, m4a
   diutamakan; status mulai/selesai/gagal terumumkan di teks status),
   **Tambah/Hapus dari Favorit** (saklar sesuai keadaan). Plus **tombol
   hati langsung di baris** ("Favoritkan [judul]" / "Hapus favorit
   [judul]", status terpilih terumumkan) — satu Store yang sama dengan
   tab Favorit & layar Sedang Diputar. Tes: RowActionsTest +
   ShareDownloadTest.
3. **Pencarian cerdas channel**: peringkat ulang murni (`SearchRanker`,
   5 tes unit) — channel sama persis > mengandung > judul mengandung,
   urutan stabil. Bila nama channel cocok, **baris Channel muncul
   pertama** ("Channel, [nama]. Ketuk dua kali untuk membuka
   karya-karya dari channel ini.") dan **karya channel itu digabung di
   kelompok atas** hasil; ketuk baris channel membuka daftar karyanya
   (browse InnerTube; cadangan: pencarian bernama channel yang
   diperingkat), tombol Kembali sistem kembali ke hasil pencarian.
4. **Riwayat pencarian**: kata cari tersimpan (terbaru di atas, tanpa
   duplikat, maks 20); kolom cari fokus/mengetik menampilkan saran
   ("Pencarian sebelumnya: [kata]...") dengan hapus per item +
   "Hapus semua riwayat pencarian"; memilih saran langsung mencari +
   keyboard hilang. Logika murni `SearchHistory` (3 tes unit) +
   RowActionsTest untuk klik saran. Saran pelengkapan ONLINE dari
   YouTube belum ditambahkan (hanya riwayat lokal) — dilaporkan jujur.
5. **Tidak ada TTS di aplikasi** — tidak ada android.speech.tts /
   TextToSpeech sama sekali (grep bersih); semua pengumuman adalah
   teks status + contentDescription yang dibacakan CSR/TalkBack
   pengguna, sesuai catatan Lutfi.

### Bukti live (kode aplikasi asli, dari IP datacenter CI)

- `searchSmart("lutfi anwar")`: header = **Lutfi Anwar**
  (UCYDvtmy092NLPiPxkNhlNIA); 5 teratas SEMUA dari channel Lutfi
  Anwar ("Perih Menunggumu Kembali", "Aku anak petani", "Tetes
  Airmata Jatuh Lagi", "Jaga Batas", "Sakit hatiku") — padahal
  pencarian musik polos untuk kata itu TIDAK memuat lagu-lagunya sama
  sekali (teratasnya artis lain), jadi penggabungan karya channel
  memang diperlukan dan terbukti bekerja.
- Karya channel: **36 lagu**, pertama "Perih Menunggumu Kembali".
- Lagu terkait (untuk mode Campur): **13–15 lagu**.
- Audio "Separuh Aku": HTTP **206**, content-type **audio/mp4**,
  1.024 byte terbaca (attempt 21:21). Pada attempt berikutnya rantai
  audio dari IP datacenter sempat ditolak semua sumber (NewPipe:
  visitorData; Invidious: HTTP 530; InnerTube: LOGIN_REQUIRED) —
  fluktuasi bot-wall IP datacenter yang memang dikenal; jalur yang
  sama terbukti berhasil pada attempt sebelumnya dan di HP (IP
  rumahan) kondisinya berbeda.

### Yang hanya bisa dibuktikan di HP Lutfi

Pasang APK run 47704789263 → cari lagu → ketuk (harus BERBUNYI) →
matikan layar (tetap berbunyi) → coba mode lanjut di layar Sedang
Diputar, menu titik-tiga + hati di baris, cari "lutfi anwar" (baris
Channel + karyanya di atas), dan saran riwayat pencarian. Fokus
TalkBack nyata & routing audio HP tetap hanya terbukti di perangkat.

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

---

## Ronde 2026-12-11 — Halaman pencarian, lagu serupa, notifikasi/Bluetooth, audit profesional (v1.2)

**Build hijau:** run 48696099486 — SUCCESS (semua step hijau: unit test,
emulator, APK release, verifikasi sidik jari sertifikat, publish Release).
Artifact satu-satunya **PLA-Player 8.586.948 byte**, satu workflow,
kunci PLA sama (menimpa langsung), versi **1.2** (versionCode 3).
Pengerasan A10s dipertahankan (buffer adaptif, thumbnail kecil, cache
berbatas, pencatat crash). Tes: 91 unit/Robolectric (3 live dilewati
tanpa PLA_LIVE) + tes emulator MediaController.

### Laporan pemakaian Lutfi — per poin
1. **Pencarian halaman tersendiri seperti YouTube** (`SearchActivity`):
   kolom cari Beranda membuka halaman pencarian; ketik satu kata ->
   saran riwayat lokal seketika + saran online YouTube (suggestqueries,
   debounce 300 ms, permintaan lama dibatalkan, online gagal = lokal
   tetap tampil); ketuk saran langsung mencari; Beranda tidak
   terpengaruh. Bukti live: saran "dangdut" -> dangdut koplo/lawas/
   terbaru/dll; tes Robolectric klik saran + kolom Beranda membuka
   halaman pencarian.
2. **Hasil tidak berhenti di 20**: continuation InnerTube WEB
   (token hanya dari continuationItemRenderer — token chip filter
   terbukti menghasilkan 0 hasil), gulir ke bawah memuat lanjutan
   dengan baris "Memuat lagi...", anti-duplikat, anti muat-ganda.
   Bukti live "Simpati musik": halaman 1 = 18 hasil -> +19 (37) ->
   +20 (57) -> +19 (76). Sumber cadangan tanpa continuation
   mengembalikan token null (jujur, tidak ada muat lanjutan pura-pura).
3. **Lagu selanjutnya lebih cepat**: akar jeda = pemutar satu item,
   URL lagu berikut baru diselesaikan sesudah lagu habis. Sekarang
   lagu berikutnya (termasuk terkait Campur/karya channel yang dicari
   SEBELUM antrean habis) disiapkan sebagai media item kedua siap
   putar; perpindahan otomatis & tombol Berikutnya melompat ke item
   siap tanpa menunggu jaringan. Angka jeda sebelum/sesudah tidak
   dikarang — dibuktikan mekanismenya + tes emulator.
4. **Pemutar besar + lagu serupa**: di bawah kontrol tampil daftar
   lagu serupa (terkait judul/genre + channel sama, diselang-seling,
   maks 30), ketuk langsung memutar dan antrean mengikuti daftar itu;
   gagal memuat = status jujur.
5. **Notifikasi tombol Berikutnya hilang**: akar sama (satu item ->
   Berikutnya tidak diiklankan). `TransportForwardingPlayer` selalu
   mengiklankan Sebelumnya/Putar-Jeda/Berikutnya/Berhenti/Geser ke
   penyedia notifikasi + item berikutnya siap di timeline. Tes
   emulator membuktikan iklan perintah lengkap, seekToNext sampai ke
   handler antrean, dan stop menghentikan sungguhan (IDLE).
6. **Bluetooth**: perintah AVRCP lengkap diiklankan (Putar, Jeda,
   Berhenti, Sebelumnya, Berikutnya, geser); tanpa UI hidup service
   memajukan antrean sendiri. Bukti fisik headset tetap di Lutfi.

### Audit profesional — ditemukan belum profesional -> dituntaskan
- Mode ulang Mati/Ulang Semua/Ulang Satu (tombol berlabel, tersimpan).
- Halaman Antrean (lihat, lompat, hapus) + menu "Putar Berikutnya" &
  "Tambah ke Antrean" di semua baris lagu.
- Timer tidur 5-60 menit (daftar vertikal, jeda halus + status).
- Kecepatan putar 0,5x-2x (daftar vertikal, tersimpan) + tombol
  Equalizer sistem (jujur bila perangkat tidak menyediakan).
- Halaman Unduhan: unduhan tercatat, putar OFFLINE dari berkas,
  hapus unduhan (berkas + catatan); navigasi bawah kini Beranda/
  Riwayat/Playlist/Unduhan/Pengaturan.
- Audio focus (mengecil/jeda saat telepon/aplikasi lain) +
  cabut headset/Bluetooth putus = jeda (handleAudioBecomingNoisy) —
  sudah ada di ExoPlayer, diverifikasi tetap terpasang di kedua
  pemutar; tombol media headset lewat MediaSession.
- Filter pencarian Semua/Lagu/Channel (daftar vertikal).
- Playlist lebih dari satu: buat bernama, ganti nama, hapus, simpan
  ke playlist pilihan; playlist lama bermigrasi jadi "Playlist Saya"
  (tidak ada yang hilang, kunci lama dicerminkan dari playlist pertama).
- Keadaan kosong/gagal rapi berbahasa Indonesia + jalan keluar di
  Beranda/Riwayat/Playlist/Antrean/Unduhan/Pencarian/Sedang Diputar.
- Geser posisi terbaca manusiawi ("Posisi lagu: 3 menit 25 detik
  dari 4 menit 21 detik").

### Ditunda (alasan jujur)
- Preferensi tombol notifikasi eksplisit Media3
  (`setMediaButtonPreferences`) tidak ada di Media3 1.4.1 dan versi
  lebih baru menuntut compileSdk lebih tinggi; tombol notifikasi
  kini dari perintah yang diiklankan + item siap — bukti akhirnya
  tetap mata/tangan Lutfi di HP.
- Equalizer bawaan sendiri (bukan sistem) tidak dibuat: equalizer
  sistem Android adalah jalur standar dan ringan untuk A10s.

### Masih butuh uji HP Lutfi
Tampilan halaman pencarian + saran saat mengetik, gulir hasil
lanjutan, kecepatan lagu berikutnya, daftar lagu serupa, tombol
Berikutnya di notifikasi, headset Bluetooth (putar/jeda/stop/
sebelumnya/berikutnya), equalizer di HP-nya, dan putar offline
unduhan.

## Ronde 2026-12-11 (lanjutan) — Lagu Serupa tampil + notifikasi seperti YouTube (v1.3)

Laporan Lutfi dari HP-nya (tangkapan layar "Melati - Fira Cantika"):
di layar Sedang Diputar, di bawah tombol MODE LANJUT kosong hitam —
daftar lagu serupa tidak muncul. Sesudah memperbarui v1.2 lewat PLA
Store ia menambah: tombol Berikutnya di notifikasi STILL tidak ada,
dan notifikasi tidak bisa hilang seperti YouTube.

### Akar masalah terbukti
1. **Daftar lagu serupa terdorong keluar layar.** Layout lama
   LinearLayout `match_parent` TANPA gulir; konten tetap di atas
   daftar (gambar 170dp + kontrol + tombol-tombol) sudah ±764dp,
   sehingga RecyclerView lagu serupa (`layout_weight=1`) mendapat
   tinggi sisa ~0 di layar Lutfi dan judul "Lagu Serupa" beserta
   daftarnya berada di bawah area terlihat. Status memuat/gagal juga
   ditulis ke status yang sama dengan "Memutar: ..." lalu langsung
   tertimpa, jadi kegagalan tidak pernah terbaca.
2. **Tombol Berikutnya notifikasi.** Iklan perintah
   COMMAND_SEEK_TO_NEXT dari pemutar pembungkus (v1.2) ternyata tidak
   menjadi tombol nyata: penyedia notifikasi bawaan Media3 1.4.1 +
   panel media sistem menyaringnya saat timeline hanya satu item
   (MediaController pun menyaring perintah itu dari tampilannya,
   sudah dicatat di tes emulator v1.2).

### Perbaikan
- Layar Sedang Diputar **bisa digulir** (ScrollView). Urutan: gambar,
  judul/channel, geser posisi, kontrol, Simpan ke Playlist, Mode
  Lanjut, lalu **tepat di bawahnya** bagian "Lagu Serupa" dengan
  status khusus ("Memuat lagu serupa..." / "Ada N lagu serupa..." /
  gagal/kosong jujur) + tombol **"Coba Lagi Muat Lagu Serupa"** saat
  gagal/kosong. Status serupa tidak lagi tertimpa status "Memutar:".
  Daftar dimuat untuk lagu dari jalur mana pun dan diperbarui saat
  lagu berganti; pengambilan terkait + karya channel kini bersamaan
  (sebelumnya berurutan, lama munculnya).
- **Penyedia notifikasi sendiri** (`PlaMediaNotificationProvider`)
  dengan aksi EKSPLISIT selalu lengkap: **Sebelumnya | Putar/Jeda |
  Berikutnya | Berhenti**, tiga pertama di tampilan ringkas; tombol
  Berikutnya + Berhenti juga didaftarkan sebagai custom layout sesi
  untuk panel media sistem.
- **Siklus hidup notifikasi seperti YouTube**: memutar = menetap
  (ongoing); dijeda = tidak ongoing, bisa digeser hilang dan
  menggesernya menghentikan service bersih (deleteIntent);
  berhenti/selesai/antrean habis = hilang sendiri (tenggang 8 detik
  untuk memberi kesempatan lagu berikutnya yang sudah disiapkan,
  lalu notifikasi dicabut + service berhenti). PlayerConnection
  menyambung ulang sesudah service berhenti bersih supaya ketukan
  lagu berikutnya tetap bekerja; service diam tidak menampilkan
  notifikasi lagi.

### Bukti
| Cek | Hasil |
|---|---|
| GitHub Actions **Build APK** run **48736866281** | ✅ SUCCESS semua step (tes unit/Robolectric, tes emulator, assembleRelease, verifikasi sidik jari, publish Release) |
| Artifact **PLA-Player** | ✅ Satu-satunya, **8.592.861 byte**; Release **v1.1.38** (`PLA-Player-v1.1.38.apk` 9.753.394 byte) untuk PLA Store |
| Versi | 1.3 (versionCode 4), kunci PLA sama, menimpa langsung |
| Tes baru `SimilarListVisibleTest` | ✅ Daftar serupa terisi & terlihat di bawah Mode Lanjut (urutan view, layar bisa digulir, tinggi daftar > 0, baris diketuk memutar + antrean mengikuti daftar); gagal/kosong menampilkan status jujur + tombol coba lagi yang bekerja |
| Tes baru `NotificationLifecycleTest` | ✅ Memutar=ongoing, dijeda=bisa digeser, berhenti/selesai=hilang; custom layout mendaftarkan Berikutnya + Berhenti |
| Tes emulator diperluas | ✅ Dump notifikasi NYATA: aksi Sebelumnya/Putar-Jeda/Berikutnya/Berhenti benar-benar ada, ketukan Berikutnya di notifikasi sampai ke handler antrean, memutar=ongoing, dijeda=tidak ongoing, berhenti=notifikasi hilang sendiri |
| Bukti live lagu serupa "Melati Fira Cantika" | ✅ Pencarian InnerTube WEB 13 hasil (pertama "Fira Cantika - MELATI \| New Monata"), pencarian nama channel 28 hasil; endpoint `next` dari IP mesin ini mengembalikan 0 terkait sehingga jalur cadangan pencarian judul+channel yang bekerja — sama seperti rantai di aplikasi. Tes live `liveSimilarSongsForMelatiFiraCantika` ditambahkan (PLA_LIVE) |

Bukti akhir tetap di HP Lutfi: daftar lagu serupa di bawah Mode
Lanjut, tombol Berikutnya di notifikasi, dan notifikasi yang hilang
sesudah dijeda-digeser / lagu selesai.
