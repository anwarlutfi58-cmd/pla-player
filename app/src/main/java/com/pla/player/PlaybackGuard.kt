package com.pla.player

import androidx.media3.common.Player

/**
 * Penjaga lanjut-otomatis (laporan Lutfi 2026-12-11: "baru berapa
 * detik tiba-tiba lagu itu melanjutkan lagu selanjutnya, padahal lagu
 * itu belum selesai" dan lagu lain terlewati).
 *
 * Akar yang terbukti dari kode lama, dua:
 *  1. Menyiapkan lagu berikutnya menghapus SEMUA item timeline selain
 *     satu (`while (mediaItemCount > 1) removeMediaItem(terakhir)`).
 *     Sesudah perpindahan otomatis ke lagu yang disiapkan, timeline
 *     berisi [lagu lama, lagu berjalan] — jadi yang terhapus justru
 *     LAGU YANG SEDANG DIPUTAR, beberapa detik sesudah mulai (begitu
 *     URL lagu sesudahnya selesai diselesaikan). Pemutar lalu meloncat
 *     ke lagu berikutnya dan satu lagu terlewati.
 *  2. STATE_ENDED langsung memajukan antrean tanpa memeriksa posisi:
 *     aliran terpotong / URL kedaluwarsa di tengah lagu diperlakukan
 *     sama seperti lagu selesai sungguhan.
 *
 * Logika murni di sini dites unit; penerapannya di PlayerCoordinator.
 */
object PlaybackGuard {

    enum class EndedDecision {
        /** Lagu benar-benar selesai: pindah satu lagu. */
        ADVANCE,

        /** Berakhir jauh sebelum durasi: pulihkan lagu yang sama dulu. */
        RECOVER_SAME,

        /** Kejadian selesai yang sama sudah ditangani: abaikan. */
        IGNORE_DUPLICATE
    }

    /** Berakhir lebih awal dari ini sebelum durasi = aliran terpotong. */
    const val EARLY_END_TOLERANCE_MS = 10_000L

    fun endedDecision(
        positionMs: Long,
        durationMs: Long,
        alreadyHandled: Boolean,
        alreadyRecovered: Boolean
    ): EndedDecision {
        if (alreadyHandled) return EndedDecision.IGNORE_DUPLICATE
        val endedEarly = durationMs > 0 && positionMs >= 0 &&
            positionMs < durationMs - EARLY_END_TOLERANCE_MS
        return if (endedEarly && !alreadyRecovered) {
            EndedDecision.RECOVER_SAME
        } else {
            EndedDecision.ADVANCE
        }
    }

    /**
     * Posisi lanjut yang aman dipakai. Posisi tersimpan yang terlalu
     * dekat akhir lagu (mis. disimpan sesaat sebelum lagu habis) membuat
     * lagu yang diputar lagi berakhir dalam beberapa detik lalu meloncat
     * — itu juga yang dirasakan Lutfi. Dekat akhir = mulai dari awal.
     */
    fun safeResumePosition(savedMs: Long, durationSeconds: Long): Long? {
        if (savedMs <= 5_000L) return null
        if (durationSeconds > 0 && savedMs >= durationSeconds * 1000L - 15_000L) {
            return null
        }
        return savedMs
    }

    /** Posisi yang layak disimpan sebagai posisi terakhir. */
    fun shouldSavePosition(positionMs: Long, durationMs: Long): Boolean {
        if (positionMs <= 0) return false
        if (durationMs > 0 && positionMs >= durationMs - 15_000L) return false
        return true
    }

    /**
     * Rencana membersihkan timeline sebelum menambahkan lagu berikutnya
     * yang disiapkan: HANYA item SESUDAH lagu berjalan yang boleh
     * dibuang, dan item SEBELUM lagu berjalan boleh dibuang supaya
     * timeline tidak tumbuh tanpa batas. Lagu berjalan tidak pernah
     * disentuh — inilah perbaikan akar cacat nomor 1 di atas.
     */
    data class PrunePlan(val removeAfterCount: Int, val removeBeforeCount: Int)

    fun prunePlan(currentIndex: Int, itemCount: Int): PrunePlan {
        if (itemCount <= 0 || currentIndex < 0 || currentIndex >= itemCount) {
            return PrunePlan(0, 0)
        }
        return PrunePlan(
            removeAfterCount = itemCount - currentIndex - 1,
            removeBeforeCount = currentIndex
        )
    }

    /** Terapkan [prunePlan] ke pemutar nyata; kembalikan indeks berjalan. */
    fun pruneTimeline(player: Player): Int {
        val plan = prunePlan(player.currentMediaItemIndex, player.mediaItemCount)
        repeat(plan.removeAfterCount) {
            player.removeMediaItem(player.mediaItemCount - 1)
        }
        repeat(plan.removeBeforeCount) {
            player.removeMediaItem(0)
        }
        return player.currentMediaItemIndex
    }
}
