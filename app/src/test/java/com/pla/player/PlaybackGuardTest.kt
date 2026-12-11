package com.pla.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Penjaga lanjut-otomatis (laporan Lutfi 2026-12-11: lagu meloncat
 * sesudah beberapa detik dan lagu lain terlewati).
 */
class PlaybackGuardTest {

    @Test
    fun `lagu selesai sungguhan pindah satu lagu`() {
        assertEquals(
            PlaybackGuard.EndedDecision.ADVANCE,
            PlaybackGuard.endedDecision(
                positionMs = 260_000, durationMs = 261_000,
                alreadyHandled = false, alreadyRecovered = false
            )
        )
    }

    @Test
    fun `berakhir di tengah lagu memulihkan lagu yang sama`() {
        assertEquals(
            PlaybackGuard.EndedDecision.RECOVER_SAME,
            PlaybackGuard.endedDecision(
                positionMs = 8_000, durationMs = 261_000,
                alreadyHandled = false, alreadyRecovered = false
            )
        )
    }

    @Test
    fun `kejadian selesai ganda diabaikan`() {
        assertEquals(
            PlaybackGuard.EndedDecision.IGNORE_DUPLICATE,
            PlaybackGuard.endedDecision(
                positionMs = 261_000, durationMs = 261_000,
                alreadyHandled = true, alreadyRecovered = false
            )
        )
        assertEquals(
            PlaybackGuard.EndedDecision.IGNORE_DUPLICATE,
            PlaybackGuard.endedDecision(
                positionMs = 8_000, durationMs = 261_000,
                alreadyHandled = true, alreadyRecovered = true
            )
        )
    }

    @Test
    fun `sesudah pemulihan gagal barulah pindah satu lagu`() {
        assertEquals(
            PlaybackGuard.EndedDecision.ADVANCE,
            PlaybackGuard.endedDecision(
                positionMs = 8_000, durationMs = 261_000,
                alreadyHandled = false, alreadyRecovered = true
            )
        )
    }

    @Test
    fun `durasi tidak diketahui dianggap selesai`() {
        assertEquals(
            PlaybackGuard.EndedDecision.ADVANCE,
            PlaybackGuard.endedDecision(
                positionMs = 8_000, durationMs = -1,
                alreadyHandled = false, alreadyRecovered = false
            )
        )
    }

    @Test
    fun `posisi lanjut dekat akhir lagu ditolak`() {
        // Tersimpan 3 detik sebelum habis: memutar lagi akan meloncat.
        assertNull(PlaybackGuard.safeResumePosition(258_000, 261))
        assertNull(PlaybackGuard.safeResumePosition(3_000, 261))
        assertEquals(120_000L, PlaybackGuard.safeResumePosition(120_000, 261))
        assertEquals(120_000L, PlaybackGuard.safeResumePosition(120_000, 0))
    }

    @Test
    fun `posisi dekat akhir tidak disimpan`() {
        assertFalse(PlaybackGuard.shouldSavePosition(258_000, 261_000))
        assertFalse(PlaybackGuard.shouldSavePosition(0, 261_000))
        assertTrue(PlaybackGuard.shouldSavePosition(120_000, 261_000))
        assertTrue(PlaybackGuard.shouldSavePosition(120_000, -1))
    }

    @Test
    fun `membersihkan timeline tidak pernah menyentuh lagu berjalan`() {
        // Keadaan persis cacat lama: sesudah perpindahan otomatis
        // timeline [lagu lama, lagu berjalan], indeks berjalan = 1.
        // Kode lama membuang item terakhir = lagu berjalan.
        val plan = PlaybackGuard.prunePlan(currentIndex = 1, itemCount = 2)
        assertEquals(0, plan.removeAfterCount)
        assertEquals(1, plan.removeBeforeCount)

        // Item siap lama sesudah lagu berjalan boleh dibuang.
        val plan2 = PlaybackGuard.prunePlan(currentIndex = 0, itemCount = 3)
        assertEquals(2, plan2.removeAfterCount)
        assertEquals(0, plan2.removeBeforeCount)

        // Satu item saja: tidak ada yang dibuang.
        val plan3 = PlaybackGuard.prunePlan(currentIndex = 0, itemCount = 1)
        assertEquals(0, plan3.removeAfterCount)
        assertEquals(0, plan3.removeBeforeCount)

        // Keadaan tidak sah: tidak menyentuh apa pun.
        assertEquals(
            PlaybackGuard.PrunePlan(0, 0),
            PlaybackGuard.prunePlan(currentIndex = -1, itemCount = 2)
        )
        assertEquals(
            PlaybackGuard.PrunePlan(0, 0),
            PlaybackGuard.prunePlan(currentIndex = 5, itemCount = 2)
        )
    }
}
