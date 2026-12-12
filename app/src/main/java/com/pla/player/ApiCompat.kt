package com.pla.player

/**
 * Penjaga kompatibilitas API Android lama (crash Realme C30
 * 2026-12-12, terbukti dari screenshot Lutfi):
 *
 * "Aplikasi sebelumnya terhenti. Kesalahan: NoSuchMethodError:
 * No static method decode(Ljava/lang/String;Ljava/nio/charset/Charset;)
 * in class Ljava/net/URLDecoder; ..."
 *
 * Overload decode dengan objek charset baru ada di Android API 33.
 * Pemanggilan itu BUKAN di kode PLA Player sendiri (kode ini hanya
 * memakai overload lama encode(x, "UTF-8") sejak API 1), melainkan
 * di dalam pustaka NewPipeExtractor v0.24.8 pada jalur penyelesaian
 * aliran lagu. Di C30 (Android 11, API 30) jalur itu melempar
 * NoSuchMethodError — sebuah Error, bukan Exception — sehingga
 * dulu lolos dari semua catch dan aplikasi terhenti persis saat
 * lagu mau diputar.
 *
 * Perbaikannya berlapis:
 *  1. Jalur extractor TIDAK dipakai sama sekali di API < 33
 *     ([ExtractorCompat]); pencarian/resolusi memakai InnerTube dan
 *     Invidious yang terbukti jalan di Android lama.
 *  2. SearchChain dan jalur putar menangkap Throwable, jadi Error
 *     apa pun dari pustaka menjadi "sumber gagal, coba berikutnya",
 *     bukan crash.
 *
 * Logika murni, dites unit.
 */
object ExtractorCompat {

    /** API minimum yang aman untuk NewPipeExtractor (decode Charset). */
    const val MIN_SDK = 33

    fun isSupported(sdkInt: Int): Boolean = sdkInt >= MIN_SDK

    /** Lempar kegagalan jujur bila extractor tidak aman di HP ini. */
    fun requireSupported(sdkInt: Int) {
        if (!isSupported(sdkInt)) {
            throw IllegalStateException(
                "Jalur extractor tidak dipakai di Android lama (API $sdkInt)"
            )
        }
    }
}
