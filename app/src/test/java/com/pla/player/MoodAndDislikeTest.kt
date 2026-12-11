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
 * Permintaan Lutfi 2026-12-12:
 *  - Pilihan mood/kategori di Beranda (termasuk Berita), daftar
 *    vertikal, jalan kembali ke Saran Beranda biasa.
 *  - Sukai / Tidak disukai: yang tidak disukai tidak tampil lagi
 *    selamanya (tersimpan permanen), bisa dibatalkan di Pengaturan.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@Ignore("biseksi sementara")
class MoodAndDislikeTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @After
    fun cleanupSharedState() {
        QueueManager.clear()
        Store.savePlaybackState(ctx, emptyList(), -1, wantPlaying = false)
    }

    private fun song(id: String) =
        Song(id, "Judul $id", "Channel", 240, "", "https://www.youtube.com/watch?v=$id")

    @Test
    fun moodCategoriesIncludeMoodsAndBeritaWithQueries() {
        val labels = MoodCategories.categories.map { it.label }
        assertTrue(labels.any { it.contains("Santai") })
        assertTrue(labels.any { it.contains("Semangat") })
        assertTrue(labels.any { it.contains("Tidur") })
        assertTrue("Berita" in labels)
        assertTrue(MoodCategories.categories.all { it.query.isNotBlank() })
        // Jalan pulang ke Beranda Cerdas selalu pilihan pertama.
        assertEquals(MoodCategories.HOME_LABEL, MoodCategories.dialogLabels().first())
        assertEquals(
            MoodCategories.categories.size + 1,
            MoodCategories.dialogLabels().size
        )
    }

    @Test
    fun dislikedSongIsFilteredEverywhereAndPersisted() {
        val bad = song("bad1")
        val good = song("good1")
        DislikedSongs.mark(ctx, bad)
        try {
            assertTrue(DislikedSongs.isDisliked(bad))
            assertEquals(
                listOf("good1"),
                DislikedSongs.filter(listOf(bad, good)).map { it.id }
            )
            // Persistensi: muat ulang dari Store (seperti aplikasi
            // dibuka lagi) tanda tetap ada.
            DislikedSongs.load(ctx)
            assertTrue(DislikedSongs.isDisliked(bad))
            assertTrue(DislikedSongs.all(ctx).any { it.id == "bad1" })
            // Antrean: lagu tidak disukai dikeluarkan.
            QueueManager.setQueue(listOf(good, bad), 0)
            assertTrue(QueueManager.removeById("bad1"))
            assertEquals(listOf("good1"), QueueManager.queue.map { it.id })
        } finally {
            DislikedSongs.unmark(ctx, bad)
        }
        // Batalkan tanda -> boleh tampil lagi.
        assertFalse(DislikedSongs.isDisliked(bad))
        assertEquals(
            listOf("bad1", "good1"),
            DislikedSongs.filter(listOf(bad, good)).map { it.id }
        )
    }
}
