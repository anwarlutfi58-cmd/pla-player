package com.pla.player

import android.content.Context
import android.os.Looper
import android.view.View
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlertDialog

/**
 * Beranda Cerdas + Playlist di layar utama (Robolectric):
 *  - Beranda awal dengan riwayat tersemai menampilkan lagu-lagu LAIN
 *    dari channel yang pernah didengarkan (fetcher diinjeksi agar
 *    deterministik; lagu yang sudah diputar disingkirkan).
 *  - Halaman Playlist: label navigasi "Playlist", pemilih urutan
 *    mengubah urutan tampil, Putar Semua menyusun antrean sesuai
 *    urutan aktif.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HomeFeedPlaylistTest {

    private val appCtx: Context get() = ApplicationProvider.getApplicationContext()

    private fun song(id: String, title: String, channel: String) =
        Song(id, title, channel, 185, "", "https://www.youtube.com/watch?v=$id")

    private fun waitFor(timeoutMs: Long = 5_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond() && System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(50)
        }
    }

    @Test
    fun smartHomeFeedShowsOtherSongsFromListenedChannel() {
        val played = song("played1", "Lagu Lama", "Lutfi anwar")
        Store.addToHistory(appCtx, played)
        MainActivity.homeFeedFetcherOverride = { name ->
            listOf(
                played, // already played -> must be excluded
                song("new1", "Karya Baru Satu", name),
                song("new2", "Karya Baru Dua", name)
            )
        }
        try {
            val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
            val activity = controller.get()
            val list = activity.findViewById<RecyclerView>(R.id.songList)
            val status = activity.findViewById<TextView>(R.id.statusText)

            waitFor { (list.adapter?.itemCount ?: 0) == 2 }
            assertEquals(2, list.adapter?.itemCount)
            val adapter = list.adapter as SongAdapter
            assertEquals(listOf("new1", "new2"), adapter.currentSongs().map { it.id })
            assertTrue(status.text.toString().contains("Beranda"))
            assertTrue(status.text.toString().contains("Lutfi anwar"))
            controller.pause().stop().destroy()
        } finally {
            MainActivity.homeFeedFetcherOverride = null
        }
    }

    @Test
    fun playlistPageSortChooserAndPlayAllFollowActiveOrder() {
        Store.toggleFavoriteAt(appCtx, song("1", "Beta", "Ch"), 100L)
        Store.toggleFavoriteAt(appCtx, song("2", "Alfa", "Ch"), 200L)
        Store.toggleFavoriteAt(appCtx, song("3", "Citra", "Ch"), 300L)

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val list = activity.findViewById<RecyclerView>(R.id.songList)
        val status = activity.findViewById<TextView>(R.id.statusText)

        // Navigasi bawah bernama Playlist sekarang.
        val navPlaylist = activity.findViewById<View>(R.id.navFavorites)
        assertEquals("Playlist", navPlaylist.contentDescription.toString())
        assertTrue(navPlaylist.performClick())
        assertTrue(status.text.toString().contains("Playlist: 3 lagu"))
        var adapter = list.adapter as SongAdapter
        // Bawaan: Pertama ditambahkan (100, 200, 300).
        assertEquals(listOf("1", "2", "3"), adapter.currentSongs().map { it.id })

        // Pemilih urutan: pilih "Nama (A-Z)" dari dialog daftar.
        val sortButton = activity.findViewById<View>(R.id.playlistSort)
        assertTrue(sortButton.performClick())
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertTrue(dialog.isShowing)
        dialog.listView.performItemClick(null, 2, 2)
        shadowOf(Looper.getMainLooper()).idle()
        adapter = list.adapter as SongAdapter
        assertEquals(listOf("2", "1", "3"), adapter.currentSongs().map { it.id })
        assertTrue(
            activity.findViewById<TextView>(R.id.playlistSort).text.toString().contains("Nama")
        )

        // Putar Semua: antrean mengikuti urutan aktif (Nama), mulai dari pertama.
        assertTrue(activity.findViewById<View>(R.id.playlistPlayAll).performClick())
        assertEquals(listOf("2", "1", "3"), QueueManager.queue.map { it.id })
        assertEquals(0, QueueManager.currentIndex)

        controller.pause().stop().destroy()
    }
}
