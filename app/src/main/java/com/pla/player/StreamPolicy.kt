package com.pla.player

/**
 * Kualitas Streaming — PENGATURAN WAJIB dari Lutfi (2026-12-10):
 * pengguna sendiri yang memilih Rendah / Menengah / Tinggi di
 * halaman Pengaturan; BUKAN kebijakan otomatis diam-diam.
 *
 * Pemetaan ke format audio yang tersedia (logika murni, dites unit):
 *  - RENDAH   : bitrate terendah yang tersedia (target ±48 kbps —
 *               ambil yang tertinggi di antara yang ≤56 kbps; bila
 *               semua di atas itu, ambil yang terendah).
 *  - MENENGAH : terdekat ke ±112 kbps (rentang target 96–128 kbps).
 *               Ini bawaannya.
 *  - TINGGI   : bitrate tertinggi yang tersedia.
 * Bila hanya ada satu format, format itu dipakai untuk semua tingkat.
 * Format non-audio selalu diabaikan; bitrate tak diketahui (0) hanya
 * dipakai bila tidak ada pilihan ber-bitrate sama sekali.
 *
 * Pilihan ini hanya berlaku untuk STREAMING. Unduhan tetap memakai
 * kualitas terbaik (resolveAudioStream) dan cache tidak terpengaruh.
 */
enum class StreamingQuality(val label: String) {
    RENDAH("Rendah"),
    MENENGAH("Menengah"),
    TINGGI("Tinggi");

    companion object {
        fun fromName(name: String?): StreamingQuality =
            values().firstOrNull { it.name == name } ?: MENENGAH
    }
}

object AudioQualityPolicy {
    const val LOW_TARGET_BPS = 48_000L
    const val LOW_CEILING_BPS = 56_000L
    const val MID_TARGET_BPS = 112_000L

    fun <T> pick(
        formats: List<T>,
        quality: StreamingQuality,
        bitrateOf: (T) -> Long,
        isAudio: (T) -> Boolean
    ): T? {
        val audio = formats.filter(isAudio)
        if (audio.isEmpty()) return null
        if (audio.size == 1) return audio[0]
        val known = audio.filter { bitrateOf(it) > 0 }
        if (known.isEmpty()) return audio[0]
        return when (quality) {
            StreamingQuality.TINGGI -> known.maxByOrNull { bitrateOf(it) }
            StreamingQuality.MENENGAH ->
                known.minByOrNull { kotlin.math.abs(bitrateOf(it) - MID_TARGET_BPS) }
            StreamingQuality.RENDAH -> {
                val lowBand = known.filter { bitrateOf(it) <= LOW_CEILING_BPS }
                if (lowBand.isNotEmpty()) lowBand.maxByOrNull { bitrateOf(it) }
                else known.minByOrNull { bitrateOf(it) }
            }
        }
    }
}

/**
 * Konstanta penyetelan pemutar untuk sinyal jelek: buffer panjang
 * (sekali jalan, cadangan suaranya banyak) + cache putar terbatas.
 * Konstanta ini DITES unit agar tidak diam-diam mengecil lagi.
 */
object PlaybackTuning {
    const val MIN_BUFFER_MS = 30_000
    const val MAX_BUFFER_MS = 120_000
    const val BUFFER_FOR_PLAYBACK_MS = 2_500
    const val BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 5_000

    /** Batas cache aliran yang pernah diputar: 150 MB, LRU. */
    const val CACHE_MAX_BYTES = 150L * 1024 * 1024
    const val CACHE_DIR_NAME = "pla_stream_cache"
}
