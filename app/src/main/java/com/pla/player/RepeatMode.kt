package com.pla.player

/** Mode ulang pemutar (standar aplikasi musik profesional). */
enum class RepeatMode(val label: String) {
    OFF("Mati"),
    ALL("Ulang Semua"),
    ONE("Ulang Satu Lagu");

    companion object {
        fun fromName(name: String?): RepeatMode =
            values().firstOrNull { it.name == name } ?: OFF

        /** Urutan ketuk tombol: Mati -> Ulang Semua -> Ulang Satu -> Mati. */
        fun next(mode: RepeatMode): RepeatMode = when (mode) {
            OFF -> ALL
            ALL -> ONE
            ONE -> OFF
        }
    }
}

/**
 * Keputusan murni lanjut-otomatis terhadap mode ulang:
 * - ONE: lagu yang sama diulang (dihormati pemutar; tombol Berikutnya
 *   manual tetap pindah lagu seperti YouTube/Spotify).
 * - ALL: di ujung antrean kembali ke lagu pertama.
 * - OFF: perilaku mode lanjut biasa.
 */
object RepeatPlanner {
    /** Indeks tujuan ulang-semua di ujung antrean, atau -1. */
    fun wrapIndex(queueSize: Int, currentIndex: Int, mode: RepeatMode): Int =
        if (mode == RepeatMode.ALL && queueSize > 1 && currentIndex == queueSize - 1) 0 else -1

    fun shouldRepeatOne(mode: RepeatMode, manualNext: Boolean): Boolean =
        mode == RepeatMode.ONE && !manualNext
}
