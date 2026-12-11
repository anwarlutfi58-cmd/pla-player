package com.pla.player

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Laporan Lutfi 2026-12-12: di luar aplikasi pemutaran mati sendiri
 * sesudah beberapa lagu, notifikasi ikut hilang; ia menghapus
 * aplikasi dari daftar aplikasi terakhir tetapi lagu tetap berputar.
 *
 * Akar yang dibuktikan di sini:
 *  1. Antrean tumbuh tanpa batas dan appendSongs menolak semua lagu
 *     serupa yang id-nya sudah pernah ada -> antrean habis diam-diam.
 *     prunePlayed membuang yang sudah jauh terlewati sehingga lagu
 *     serupa bisa ditambahkan lagi dan antrean tidak pernah buntu.
 *  2. Keadaan antrean + niat memutar tersimpan, supaya proses yang
 *     dibunuh sistem sesudah task dihapus bisa melanjutkan lagu.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@Ignore("biseksi sementara")
class BackgroundContinuationTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @After
    fun cleanupSharedState() {
        QueueManager.clear()
        Store.savePlaybackState(ctx, emptyList(), -1, wantPlaying = false)
    }

    private fun song(id: String) =
        Song(id, "Judul $id", "Channel", 185, "", "https://www.youtube.com/watch?v=$id")

    @Test
    fun prunePlayedKeepsPreviousWindowAndFreesOldIds() {
        val queue = (1..30).map { song("s$it") }
        QueueManager.setQueue(queue, 25)
        val dropped = QueueManager.prunePlayed(keepBefore = 10)
        assertEquals(15, dropped)
        assertEquals(10, QueueManager.currentIndex)
        assertEquals("s26", QueueManager.current?.id)
        // Tombol Sebelumnya masih punya jendela 10 lagu.
        assertEquals(9, QueueManager.previousIndex())
        // Lagu lama yang sudah terbuang boleh masuk lagi sebagai serupa.
        val start = QueueManager.appendSongs(listOf(song("s1"), song("baru")))
        assertTrue(start != -1)
        assertEquals("baru", QueueManager.queue.last().id)
    }

    @Test
    fun prunePlayedDoesNothingNearStart() {
        QueueManager.setQueue((1..5).map { song("a$it") }, 2)
        assertEquals(0, QueueManager.prunePlayed(keepBefore = 10))
        assertEquals(2, QueueManager.currentIndex)
        assertEquals(2, QueueManager.remainingAfterCurrent())
    }

    @Test
    fun longBackgroundWalkNeverRunsDry() {
        // Simulasi pemutaran latar panjang: tiap lagu selesai, lagu
        // serupa yang sama ditawarkan lagi (hasil terkait YouTube
        // memang berulang). Dengan prune, antrean selalu bisa diisi.
        QueueManager.setQueue((1..10).map { song("s$it") }, 0)
        val similar = (1..10).map { song("s$it") }
        repeat(60) {
            val next = QueueManager.nextIndex()
            if (next == -1) {
                QueueManager.prunePlayed(keepBefore = 3)
                val start = QueueManager.appendSongs(similar)
                assertTrue("antrean buntu pada putaran $it", start != -1)
                QueueManager.select(start)
            } else {
                QueueManager.select(next)
            }
        }
    }

    @Test
    fun playbackStateRoundTripsForProcessDeathRecovery() {
        val songs = (1..20).map { song("q$it") }
        Store.savePlaybackState(ctx, songs, index = 15, wantPlaying = true)
        val (restored, index) = Store.playbackQueue(ctx)
        assertTrue(Store.playbackWantPlaying(ctx))
        assertEquals("q16", restored[index].id)
        // Jendela tersimpan dibatasi di sekitar lagu berjalan.
        assertTrue(restored.size <= 61)
        Store.savePlaybackState(ctx, songs, index = 15, wantPlaying = false)
        assertFalse(Store.playbackWantPlaying(ctx))
    }
}
