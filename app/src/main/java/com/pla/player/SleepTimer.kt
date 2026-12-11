package com.pla.player

/**
 * Timer tidur: berhenti halus (jeda) saat waktu habis. Keadaan disimpan
 * di proses supaya layar mana pun membaca sisa waktu yang sama.
 * Logika waktu murni di sini supaya bisa dites unit.
 */
object SleepTimer {
    val OPTIONS_MINUTES: List<Int> = listOf(5, 10, 15, 30, 45, 60)

    @Volatile
    var endsAtMillis: Long = 0L
        private set

    fun start(minutes: Int, nowMillis: Long = System.currentTimeMillis()): Long {
        endsAtMillis = if (minutes <= 0) 0L else nowMillis + minutes * 60_000L
        return endsAtMillis
    }

    fun cancel() {
        endsAtMillis = 0L
    }

    fun isActive(nowMillis: Long = System.currentTimeMillis()): Boolean =
        endsAtMillis > nowMillis

    /** Sisa waktu dalam milidetik; 0 bila mati/sudah habis. */
    fun remainingMillis(nowMillis: Long = System.currentTimeMillis()): Long =
        (endsAtMillis - nowMillis).coerceAtLeast(0L)

    /** Label manusiawi: "Timer tidur: 12 menit lagi" / "Timer tidur: mati". */
    fun label(nowMillis: Long = System.currentTimeMillis()): String {
        val remaining = remainingMillis(nowMillis)
        if (remaining <= 0L) return "Timer tidur: mati"
        val minutes = (remaining + 59_999L) / 60_000L
        return "Timer tidur: berhenti dalam $minutes menit"
    }
}
