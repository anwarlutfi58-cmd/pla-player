package com.pla.player

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Playlist (dulu Favorit) di Store: cap waktu penambahan, migrasi
 * data lama, dan pilihan urutan yang tersimpan.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StorePlaylistTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun song(id: String, title: String = "Judul $id") =
        Song(id, title, "Channel", 185, "", "https://www.youtube.com/watch?v=$id")

    @Test
    fun migrationAssignsSyntheticTimesPreservingOldOrder() {
        // Simulate pre-update data: stored list newest-first [c, b, a]
        // means a was added FIRST. No timestamp map exists yet.
        val arr = JSONArray()
        listOf(song("c"), song("b"), song("a")).forEach { arr.put(it.toJson()) }
        ctx.getSharedPreferences("pla_player", Context.MODE_PRIVATE)
            .edit().putString("favorites", arr.toString()).commit()

        val times = Store.playlistAddedAt(ctx)
        assertTrue(times.getValue("a") < times.getValue("b"))
        assertTrue(times.getValue("b") < times.getValue("c"))

        // Pertama ditambahkan: a, b, c — makna urutan lama utuh.
        assertEquals(
            listOf("a", "b", "c"),
            PlaylistSorter.sort(Store.favorites(ctx), times, PlaylistOrder.FIRST_ADDED).map { it.id }
        )
        assertEquals(
            listOf("c", "b", "a"),
            PlaylistSorter.sort(Store.favorites(ctx), times, PlaylistOrder.LAST_ADDED).map { it.id }
        )
    }

    @Test
    fun toggleRecordsAndRemovesAddTime() {
        assertTrue(Store.toggleFavoriteAt(ctx, song("x"), 5_000L))
        assertEquals(5_000L, Store.playlistAddedAt(ctx)["x"])
        assertTrue(Store.isFavorite(ctx, song("x")))
        // Toggle off removes both the song and its timestamp.
        assertEquals(false, Store.toggleFavoriteAt(ctx, song("x"), 9_000L))
        assertTrue(Store.playlistAddedAt(ctx)["x"] == null)
    }

    @Test
    fun playlistOrderPersistsAndDefaultsToFirstAdded() {
        assertEquals(PlaylistOrder.FIRST_ADDED, Store.playlistOrder(ctx))
        Store.setPlaylistOrder(ctx, PlaylistOrder.NAME)
        assertEquals(PlaylistOrder.NAME, Store.playlistOrder(ctx))
    }

    @Test
    fun playlistSortedFollowsPersistedOrder() {
        Store.toggleFavoriteAt(ctx, song("1", "Beta"), 100L)
        Store.toggleFavoriteAt(ctx, song("2", "Alfa"), 200L)
        Store.toggleFavoriteAt(ctx, song("3", "Citra"), 300L)
        assertEquals(listOf("1", "2", "3"), Store.playlistSorted(ctx).map { it.id })
        Store.setPlaylistOrder(ctx, PlaylistOrder.NAME)
        assertEquals(listOf("2", "1", "3"), Store.playlistSorted(ctx).map { it.id })
        Store.setPlaylistOrder(ctx, PlaylistOrder.LAST_ADDED)
        assertEquals(listOf("3", "2", "1"), Store.playlistSorted(ctx).map { it.id })
    }
}
