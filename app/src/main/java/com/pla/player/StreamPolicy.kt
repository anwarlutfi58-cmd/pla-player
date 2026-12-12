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

/** Profil buffer + cache untuk satu kelas perangkat. */
data class PlaybackProfile(
    val minBufferMs: Int,
    val maxBufferMs: Int,
    val bufferForPlaybackMs: Int,
    val bufferForPlaybackAfterRebufferMs: Int,
    val cacheMaxBytes: Long,
    /** Batas keras byte buffer di memori (jaring pengaman bitrate tinggi). */
    val targetBufferBytes: Int,
    /** Profil HP RAM kecil (C30/A10s): kerja berat diserialkan & ditunda. */
    val lowRam: Boolean = false
)

/**
 * Penyetelan adaptif per RAM perangkat (perbaikan A10s 2026-12-11).
 *
 * Hitungan jujur dulu: buffer 120 detik pada 128 kbps hanya ±1,9 MB
 * data audio, jadi durasi buffer sendiri BUKAN beban RAM besar.
 * Yang diringankan di perangkat kecil adalah gabungan tekanannya:
 * cadangan buffer yang lebih pendek (tetap 45 detik, jauh di atas
 * bawaan ExoPlayer 50/50 detik untuk min/max), batas byte buffer
 * yang eksplisit, dan cache aliran 50 MB (bukan 150 MB) agar tidak
 * memenuhi penyimpanan internal HP kelas A10s yang lambat dan
 * sering hampir penuh. HP normal (termasuk HP Lutfi) TIDAK berubah:
 * profilnya persis konstanta [PlaybackTuning] lama.
 * Logika murni, dites unit.
 */
object DeviceTuning {

    /** Di bawah ini perangkat dianggap kelas kecil (A10s: RAM 2 GB). */
    const val LOW_RAM_TOTAL_BYTES = 3_400_000_000L

    /** Kelas memori aplikasi sekecil ini = HP Go/RAM kecil (C30). */
    const val LOW_MEMORY_CLASS_MB = 192

    val NORMAL = PlaybackProfile(
        minBufferMs = PlaybackTuning.MIN_BUFFER_MS,
        maxBufferMs = PlaybackTuning.MAX_BUFFER_MS,
        bufferForPlaybackMs = PlaybackTuning.BUFFER_FOR_PLAYBACK_MS,
        bufferForPlaybackAfterRebufferMs = PlaybackTuning.BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
        cacheMaxBytes = PlaybackTuning.CACHE_MAX_BYTES,
        targetBufferBytes = 16 * 1024 * 1024
    )

    val LOW_RAM = PlaybackProfile(
        minBufferMs = 12_000,
        maxBufferMs = 40_000,
        bufferForPlaybackMs = PlaybackTuning.BUFFER_FOR_PLAYBACK_MS,
        bufferForPlaybackAfterRebufferMs = 3_500,
        cacheMaxBytes = 40L * 1024 * 1024,
        targetBufferBytes = 3 * 1024 * 1024,
        lowRam = true
    )

    /**
     * Profil untuk perangkat dengan total RAM [totalMemBytes]
     * (0 = tidak diketahui -> normal) dan tanda low-RAM sistem.
     */
    fun profile(
        totalMemBytes: Long,
        isLowRamDevice: Boolean,
        memoryClassMb: Int = 0
    ): PlaybackProfile =
        if (isLowRamDevice || totalMemBytes in 1..LOW_RAM_TOTAL_BYTES ||
            memoryClassMb in 1..LOW_MEMORY_CLASS_MB
        ) LOW_RAM else NORMAL
}
