# PLA Player

Pemutar lagu YouTube **audio saja** untuk Android, pola tampilan seperti
YouTube / YT Music: pencarian di atas, daftar lagu dengan thumbnail kecil,
mini player bar di bawah, dan layar **Sedang Diputar** (Now Playing) penuh.

Dibuat untuk Lutfi — wajib ramah TalkBack/CSR: setiap tombol dan setiap baris
lagu punya label jelas, dan satu baris lagu dibaca sebagai **satu pengumuman
utuh** (judul, channel, durasi).

## Fitur v1

1. **Cari lagu apa pun di YouTube** dari dalam aplikasi; hasil tampil sebagai
   daftar bersih (thumbnail, judul, channel, durasi).
2. **Putar audio saja** — ketuk lagu untuk memutar.
3. **Tetap berbunyi di latar** (layar mati / pindah aplikasi) lewat
   Media3 `MediaSessionService` + ExoPlayer, lengkap dengan notifikasi media
   (putar/jeda/berikutnya/sebelumnya).
4. **Mini player bar** di bawah; ketuk untuk membuka layar Now Playing penuh
   dengan seek bar, tombol sebelumnya/putar-jeda/berikutnya.
5. **Antrean** dari daftar yang sedang tampil, putar otomatis ke lagu
   berikutnya, **riwayat putar**, dan **favorit** (disimpan di HP).

## Cara kerja pencarian & stream

Menggunakan **NewPipeExtractor** (sumber terbuka, proyek TeamNewPipe — pola
yang sama dengan NewPipe dan keluarga ViMusic/InnerTune):

- Pencarian memakai extractor pencarian YouTube dari NewPipeExtractor
  (tanpa API key resmi YouTube).
- Saat lagu dipilih, extractor mengambil daftar aliran **audio saja** dari
  halaman video dan memilih bitrate tertinggi; URL aliran itu diputar oleh
  ExoPlayer. URL aliran bisa kedaluwarsa — aplikasi otomatis memuat ulang
  URL baru satu kali bila putar gagal.

## Batas jujur

- Aplikasi seperti ini **tidak bisa masuk Play Store**; dipasang dari APK
  (sideload).
- Bila YouTube mengubah sistem internalnya, pencarian/stream bisa macet
  sampai extractor diperbarui / aplikasi diperbaiki lagi.

## Build

Build lewat GitHub Actions (`.github/workflows/build.yml`): unit test +
Robolectric click test + `assembleDebug`, artifact bernama **PLA-Player**.

Lokal:

```bash
gradle testDebugUnitTest assembleDebug
```

## Bukti tes

Lihat `BUILD-REPORT.md` untuk bukti fitur yang terverifikasi di komputer
(tes pencarian & stream live, click test, dan hasil build).
