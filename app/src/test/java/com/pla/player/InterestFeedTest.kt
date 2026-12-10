package com.pla.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure tests: smart home feed — interest channel ranking + feed building. */
class InterestFeedTest {

    private fun song(id: String, channel: String) =
        Song(id, "Judul $id", channel, 185, "", "https://www.youtube.com/watch?v=$id")

    @Test
    fun rankChannelsWeightsHistoryAbovePlaylist() {
        val history = listOf(song("h1", "Alpha"), song("h2", "Alpha"), song("h3", "Beta"))
        val playlist = listOf(song("p1", "Beta"), song("p2", "Gamma"))
        val ranked = InterestFeed.rankChannels(history, playlist, emptyList())
        // Alpha: 2x3=6, Beta: 3+2=5, Gamma: 2
        assertEquals(listOf("Alpha", "Beta", "Gamma"), ranked)
    }

    @Test
    fun rankChannelsSearchTermBoostsKnownChannelOnly() {
        val history = listOf(song("h1", "Beta"))
        val playlist = listOf(song("p1", "Alpha"), song("p2", "Alpha"))
        // Without the term: Alpha 4 > Beta 3. Term "beta" boosts Beta by 2 -> 5.
        val ranked = InterestFeed.rankChannels(history, playlist, listOf("beta"))
        assertEquals("Beta", ranked.first())
        // Unknown channel names in terms change nothing.
        val ranked2 = InterestFeed.rankChannels(history, playlist, listOf("channel-asing"))
        assertEquals("Alpha", ranked2.first())
    }

    @Test
    fun rankChannelsLimitedToThree() {
        val history = (1..6).map { song("h$it", "Channel$it") }
        assertEquals(3, InterestFeed.rankChannels(history, emptyList(), emptyList()).size)
        assertTrue(InterestFeed.rankChannels(emptyList(), emptyList(), emptyList()).isEmpty())
    }

    @Test
    fun buildFeedExcludesPlayedDedupsAndInterleaves() {
        val a = listOf(song("played", "A"), song("a2", "A"), song("a3", "A"))
        val b = listOf(song("b1", "B"), song("a2", "B"), song("b2", "B"))
        val feed = InterestFeed.buildFeed(listOf(a, b), playedIds = setOf("played"))
        // Round-robin: a2, b1, a3, b2 (duplicate a2 from B dropped, played excluded).
        assertEquals(listOf("a2", "b1", "a3", "b2"), feed.map { it.id })
    }

    @Test
    fun buildFeedRespectsLimit() {
        val many = (1..50).map { song("s$it", "A") }
        assertEquals(30, InterestFeed.buildFeed(listOf(many), emptySet()).size)
        assertEquals(5, InterestFeed.buildFeed(listOf(many), emptySet(), limit = 5).size)
    }
}
