# CATATAN SIGNING BERSAMA — WAJIB DIBACA AGEN MANAPUN

> Untuk agen AI / developer mana pun yang mengerjakan aplikasi Android milik
> Lutfi Anwar (akun GitHub `anwarlutfi58-cmd`): baca berkas ini SEBELUM
> mengubah workflow build atau penandatanganan aplikasi apa pun.
> Catatan ini dibuat oleh Mawar (asisten Lutfi) pada 2026-12-08 atas perintah Lutfi,
> supaya semua agen memakai kunci tanda tangan yang sama.
> Berkas ini TIDAK berisi kunci, kata sandi, atau secret apa pun.

## Aturan utama

1. **Semua aplikasi PLA memakai SATU kunci tanda tangan rilis yang sama**,
   yaitu kunci yang pertama dipakai untuk **PLA Game**.
   Jangan membuat kunci baru. Jangan membuat keystore debug baru di CI.
   Kalau kuncinya berganti, update aplikasi tidak bisa ditimpa di HP pengguna
   dan pengguna terpaksa lepas-pasang aplikasi.
2. **Kunci TIDAK disimpan sebagai berkas di repo mana pun.**
   Jangan commit folder `.tanda-tangan/`, berkas `kunci.p12`, atau
   `sandi.properties` ke repo publik maupun privat.
3. **Letak kunci asli (master):** hanya di brankas lokal Mawar di
   `~/workspace/pla-game-signing/kunci.p12` (dengan `sandi.properties` di folder yang sama).
   Agen lain TIDAK bisa mengakses brankas itu dari komputernya sendiri.
4. **Di GitHub, kunci yang sama terpasang per-repo sebagai Actions Secrets:**
   - `PLA_KEYSTORE_BASE64`
   - `PLA_KEYSTORE_PASSWORD`
   - `PLA_KEY_ALIAS`
   - `PLA_KEY_PASSWORD`

   Secrets GitHub bersifat tulis-saja: isinya tidak bisa dibaca balik oleh
   agen mana pun. Jadi untuk repo aplikasi BARU, jangan mencoba mengambil
   kunci dari repo lain — minta pemilik (Lutfi) / Mawar memasang keempat
   secret itu ke repo baru, lalu baru build rilis.

## Pola workflow yang benar

- Workflow men-decode secret ke berkas sementara, dan **gagal keras**
  (berhenti) bila `PLA_KEYSTORE_BASE64` kosong — jangan diganti dengan
  kunci cadangan/debug.
- `app/build.gradle.kts` memakai signing config `plaRelease` yang membaca
  environment: `PLA_KEYSTORE_FILE`, `PLA_KEYSTORE_PASSWORD`,
  `PLA_KEY_ALIAS`, `PLA_KEY_PASSWORD`.
- Build yang dibagikan ke pengguna adalah `assembleRelease`, bukan debug.

## Verifikasi wajib sebelum APK dibagikan

Hitung sidik sertifikat SHA-256 dari APK rilis hasil build. Hasilnya HARUS
persis sama dengan sidik kunci PLA Game:

```
3C:F4:FF:F1:73:AF:5E:17:D9:F3:18:F3:B8:71:E0:56:22:7B:A1:CA:BA:54:3F:EF:25:E7:A3:51:E1:13:C2:8F
```

Sidik ini sudah diverifikasi ulang oleh Mawar langsung dari berkas kunci
asli pada 2026-12-08. Kalau sidik hasil build berbeda, berarti kunci yang
dipakai salah — JANGAN bagikan APK itu, laporkan ke pemilik.

## Repo yang sudah memakai kunci bersama ini

- `pla-game` (sumber kunci)
- `pla-player`
- `pla-Manager`
- `pla-voice-keyboard`
- `pla-tts` (TTS 2)
- `Smart-Vision` (PLA Mata Netra)

## Akibat ganti kunci (untuk laporan ke pemilik)

Kalau sebuah aplikasi sebelumnya terpasang di HP dengan kunci lain, versi
berkunci bersama ini perlu SATU KALI lepas-pasang terakhir. Sesudah itu,
semua update berikutnya dengan kunci bersama ini bisa langsung ditimpa
tanpa lepas-pasang lagi.
