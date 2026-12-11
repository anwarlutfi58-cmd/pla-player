package com.pla.player

import android.content.Context
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Row-level actions (permintaan Lutfi): the ⋮ button and the heart
 * button on a song row must NEVER trigger playback; the heart toggles
 * the shared favorites Store and announces via status; a suggestion row
 * click re-runs that search with the keyboard/suggestions hidden.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RowActionsTest {

    private fun song(id: String, channel: String = "Channel $id") =
        Song(id, "Judul $id", channel, 185, "", "https://www.youtube.com/watch?v=$id")

    private fun layoutList(list: RecyclerView) {
        list.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.AT_MOST)
        )
        list.layout(0, 0, 1080, 1200)
    }

    @Test
    fun moreAndHeartButtonsDoNotTriggerPlay() {
        val appCtx = ApplicationProvider.getApplicationContext<Context>()
        val ctx = android.view.ContextThemeWrapper(appCtx, R.style.Theme_PLAPlayer)
        var played: Song? = null
        var moreFor: Song? = null
        var favFor: Song? = null
        val s = song("a")
        val adapter = SongAdapter(
            items = listOf(RowItem.SongRow(s)),
            onSongClick = { played = it },
            onChannelClick = {},
            onMoreClick = { moreFor = it },
            onFavoriteClick = { favFor = it },
            isFavorite = { false }
        )
        val parent = FrameLayout(ctx)
        val holder = adapter.onCreateViewHolder(parent, 0) as SongAdapter.SongHolder
        adapter.onBindViewHolder(holder, 0)

        // Labels are explicit and carry the song title.
        assertEquals("Pilihan lain untuk Judul a", holder.moreBtn.contentDescription.toString())
        assertEquals("Simpan ke Playlist Judul a", holder.favoriteBtn.contentDescription.toString())
        assertFalse(holder.favoriteBtn.isSelected)

        assertTrue(holder.moreBtn.performClick())
        assertEquals("a", moreFor?.id)
        assertEquals(null, played)

        assertTrue(holder.favoriteBtn.performClick())
        assertEquals("a", favFor?.id)
        assertEquals(null, played)
    }

    @Test
    fun channelRowOpensChannelAndDoesNotPlay() {
        val appCtx = ApplicationProvider.getApplicationContext<Context>()
        val ctx = android.view.ContextThemeWrapper(appCtx, R.style.Theme_PLAPlayer)
        var played: Song? = null
        var opened: ChannelResult? = null
        val channel = ChannelResult("UC1", "Lutfi anwar", "")
        val adapter = SongAdapter(
            items = listOf(RowItem.ChannelRow(channel)),
            onSongClick = { played = it },
            onChannelClick = { opened = it },
            onMoreClick = {},
            onFavoriteClick = {},
            isFavorite = { false }
        )
        val parent = FrameLayout(ctx)
        val holder = adapter.onCreateViewHolder(parent, 1)
        adapter.onBindViewHolder(holder, 0)
        assertTrue(holder.itemView.contentDescription.toString().startsWith("Channel, Lutfi anwar"))
        assertTrue(holder.itemView.performClick())
        assertEquals("Lutfi anwar", opened?.name)
        assertEquals(null, played)
    }

    @Test
    fun heartOnHistoryRowSavesToPlaylistAndAnnouncesAndAppearsOnPlaylistPage() {
        val appCtx = ApplicationProvider.getApplicationContext<Context>()
        // Clean slate for the shared stores.
        Store.toggleFavorite(appCtx, song("h1")).let { if (it) Store.toggleFavorite(appCtx, song("h1")) }
        Store.addToHistory(appCtx, song("h1"))

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val status = activity.findViewById<TextView>(R.id.statusText)
        val list = activity.findViewById<RecyclerView>(R.id.songList)

        activity.findViewById<View>(R.id.navHistory).performClick()
        layoutList(list)
        assertEquals(1, list.childCount)
        val row = list.getChildAt(0)
        val heart = row.findViewById<View>(R.id.rowFavorite)
        assertEquals("Simpan ke Playlist Judul h1", heart.contentDescription.toString())

        assertTrue(heart.performClick())
        assertTrue(Store.isFavorite(activity.applicationContext, song("h1")))
        assertTrue(status.text.toString().contains("Ditambahkan ke Playlist"))
        assertTrue(status.text.toString().contains("Judul h1"))

        // And it is now on the Playlist page.
        activity.findViewById<View>(R.id.navFavorites).performClick()
        assertEquals(1, list.adapter?.itemCount)
        assertTrue(status.text.toString().contains("1 lagu"))

        controller.pause().stop().destroy()
    }

    @Test
    fun searchBarOpensDedicatedSearchPageAndHomeUnaffected() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val input = activity.findViewById<EditText>(R.id.searchInput)
        assertTrue(input.performClick())
        val next = org.robolectric.Shadows.shadowOf(activity).nextStartedActivity
        assertEquals(SearchActivity::class.java.name, next.component?.className)
        controller.pause().stop().destroy()
    }

    @Test
    fun suggestionClickOnSearchPageRunsSearch() {
        val appCtx = ApplicationProvider.getApplicationContext<Context>()
        Store.clearSearchHistory(appCtx)
        Store.addSearchTerm(appCtx, "Separuh Aku")
        Store.addSearchTerm(appCtx, "lutfi anwar")
        SearchActivity.suggestionFetcherOverride = { listOf("lutfi anwar terbaru") }
        SearchActivity.searchFetcherOverride = { q ->
            SearchPage(null, listOf(song("s1")), "token-1")
        }
        try {
            val controller = Robolectric.buildActivity(SearchActivity::class.java).setup()
            val activity = controller.get()
            val suggestions = activity.findViewById<RecyclerView>(R.id.suggestionList)
            val status = activity.findViewById<TextView>(R.id.searchStatus)
            layoutList(suggestions)
            assertTrue(suggestions.childCount >= 1)
            val firstRow = suggestions.getChildAt(0)
            assertTrue(
                firstRow.contentDescription.toString()
                    .startsWith("Pencarian sebelumnya: lutfi anwar")
            )
            assertTrue(firstRow.performClick())
            // Pencarian palsu bisa selesai sebelum baris ini (balapan
            // waktu yang membuat tes ini gagal sesekali di CI): status
            // sah adalah "sedang mencari" ATAU hasil akhirnya.
            assertTrue(
                "status sesudah ketuk saran: ${status.text}",
                status.text.toString() == "Mencari lagu: lutfi anwar" ||
                    status.text.toString().startsWith("Ditemukan 1 lagu")
            )
            assertEquals(View.GONE, suggestions.visibility)
            controller.pause().stop().destroy()
        } finally {
            SearchActivity.suggestionFetcherOverride = null
            SearchActivity.searchFetcherOverride = null
        }
    }
}
