package com.pla.player

import org.junit.Assert.assertEquals
import org.junit.Test

/** Pure tests: Playlist orderings (Pertama ditambahkan / Terakhir ditambahkan / Nama). */
class PlaylistSorterTest {

    private fun song(id: String, title: String) =
        Song(id, title, "Channel", 185, "", "https://www.youtube.com/watch?v=$id")

    private val songs = listOf(
        song("b", "Beta"),
        song("a", "alfa"),
        song("c", "Citra")
    )
    private val addedAt = mapOf("b" to 100L, "a" to 200L, "c" to 300L)

    @Test
    fun firstAddedSortsByAddTimeAscending() {
        val out = PlaylistSorter.sort(songs, addedAt, PlaylistOrder.FIRST_ADDED)
        assertEquals(listOf("b", "a", "c"), out.map { it.id })
    }

    @Test
    fun lastAddedSortsByAddTimeDescending() {
        val out = PlaylistSorter.sort(songs, addedAt, PlaylistOrder.LAST_ADDED)
        assertEquals(listOf("c", "a", "b"), out.map { it.id })
    }

    @Test
    fun nameSortsAlphabeticallyCaseInsensitive() {
        val out = PlaylistSorter.sort(songs, addedAt, PlaylistOrder.NAME)
        assertEquals(listOf("a", "b", "c"), out.map { it.id })
    }

    @Test
    fun missingTimestampTreatedAsOldest() {
        val out = PlaylistSorter.sort(songs, emptyMap(), PlaylistOrder.FIRST_ADDED)
        // All zero -> stable original order.
        assertEquals(listOf("b", "a", "c"), out.map { it.id })
    }

    @Test
    fun orderFromNameDefaultsToFirstAdded() {
        assertEquals(PlaylistOrder.FIRST_ADDED, PlaylistOrder.fromName(null))
        assertEquals(PlaylistOrder.FIRST_ADDED, PlaylistOrder.fromName("tidak-ada"))
        assertEquals(PlaylistOrder.NAME, PlaylistOrder.fromName("NAME"))
    }
}
