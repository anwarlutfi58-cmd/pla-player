package com.pla.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure tests for smart search ranking + the channel-header decision:
 * when the query matches a channel name, that channel's songs group at
 * the top (stable order) and the channel row is offered first.
 */
class SearchRankerTest {

    private fun song(id: String, title: String, channel: String) =
        Song(id, title, channel, 185, "", "https://www.youtube.com/watch?v=$id")

    private val results = listOf(
        song("1", "Separuh Aku", "NOAH"),
        song("2", "Mengapa Balasanmu Begini", "Lutfi anwar"),
        song("3", "Lutfi Anwar - Lagu Baru", "Orang Lain"),
        song("4", "Rinduku Pada Tuhan", "Lutfi anwar"),
        song("5", "Andaikan Kau Datang", "Koes Plus")
    )

    @Test
    fun exactChannelMatchRisesToTopStably() {
        val ranked = SearchRanker.rank(results, "lutfi anwar")
        // Both Lutfi anwar songs first, original relative order kept.
        assertEquals(listOf("2", "4"), ranked.take(2).map { it.id })
        // Title-mention song (score 1) comes after channel matches,
        // before unrelated songs (score 0, original order kept).
        assertEquals("3", ranked[2].id)
        assertEquals(listOf("1", "5"), ranked.drop(3).map { it.id })
    }

    @Test
    fun containsMatchAlsoBoosts() {
        val songs = listOf(
            song("1", "Apa Saja", "NOAH"),
            song("2", "Apa Saja 2", "Lutfi Anwar Official")
        )
        val ranked = SearchRanker.rank(songs, "lutfi anwar")
        assertEquals("2", ranked[0].id)
    }

    @Test
    fun noMatchKeepsOriginalOrder() {
        val ranked = SearchRanker.rank(results, "xyz tidak cocok")
        assertEquals(results.map { it.id }, ranked.map { it.id })
    }

    @Test
    fun scoresAreAsSpecified() {
        assertEquals(3, SearchRanker.score(song("a", "X", "Lutfi Anwar"), "lutfi anwar"))
        assertEquals(2, SearchRanker.score(song("a", "X", "Lutfi Anwar Official"), "lutfi anwar"))
        assertEquals(1, SearchRanker.score(song("a", "Lutfi Anwar Terbaik", "Orang"), "lutfi anwar"))
        assertEquals(0, SearchRanker.score(song("a", "Biasa", "Orang"), "lutfi anwar"))
    }

    @Test
    fun channelHeaderOnlyWhenChannelNameMatches() {
        // Exact channel match among the songs -> header offered.
        val header = SearchRanker.channelMatch("lutfi anwar", results)
        assertEquals("Lutfi anwar", header?.name)
        // Ordinary song search -> no header.
        assertNull(SearchRanker.channelMatch("separuh aku", results))
        // Explicit channel results win and carry the browseId.
        val explicit = listOf(ChannelResult("UC123", "Lutfi anwar", "http://t"))
        val h2 = SearchRanker.channelMatch("Lutfi Anwar", results, explicit)
        assertEquals("UC123", h2?.id)
        assertTrue(h2!!.announcement().contains("Channel, Lutfi anwar"))
    }
}
