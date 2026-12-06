package com.pla.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Pure tests for the three continuation modes (Campur / Channel / Acak).
 */
class NextPlannerTest {

    private fun song(id: String, channel: String) =
        Song(id, "Judul $id", channel, 185, "", "https://www.youtube.com/watch?v=$id")

    @Test
    fun mixIsSequentialAndStopsAtEnd() {
        assertEquals(1, NextPlanner.sequentialNext(3, 0))
        assertEquals(2, NextPlanner.sequentialNext(3, 1))
        assertEquals(-1, NextPlanner.sequentialNext(3, 2))
        assertEquals(-1, NextPlanner.sequentialNext(0, -1))
    }

    @Test
    fun channelPicksOnlySameChannelSongs() {
        val queue = listOf(
            song("a", "Lutfi anwar"),
            song("x", "NOAH"),
            song("b", "Lutfi anwar"),
            song("y", "Peterpan"),
            song("c", "Lutfi anwar")
        )
        // From a (idx 0): nearest same-channel after current is b (idx 2).
        assertEquals(2, NextPlanner.channelNext(queue, 0, setOf("a")))
        // From b (idx 2): next same-channel is c (idx 4).
        assertEquals(4, NextPlanner.channelNext(queue, 2, setOf("a", "b")))
        // From c (idx 4): a and b already played -> nothing unplayed left.
        val idx = NextPlanner.channelNext(queue, 4, setOf("a", "b", "c"))
        assertTrue("idx harus -1 atau lagu channel sama; idx=$idx",
            idx == -1 || queue[idx].channel == "Lutfi anwar")
        // A queue with a single channel song: no next.
        val single = listOf(song("a", "Lutfi anwar"), song("x", "NOAH"))
        assertEquals(-1, NextPlanner.channelNext(single, 0, setOf("a")))
        // Channel matching is case/space insensitive.
        val messy = listOf(song("a", "Lutfi  Anwar"), song("b", "lutfi anwar"))
        assertEquals(1, NextPlanner.channelNext(messy, 0, setOf("a")))
    }

    @Test
    fun shuffleNeverRepeatsUntilQueueExhaustedThenReshuffles() {
        val queue = (0 until 6).map { song("s$it", "Ch") }
        val played = mutableSetOf<String>()
        var current = 0
        played.add(queue[current].id)
        val seen = mutableListOf<Int>()
        repeat(5) {
            val next = NextPlanner.shuffleNext(queue, current, played, Random(42 + it))
            assertTrue("shuffle tidak boleh -1 selama masih ada yang belum diputar", next != -1)
            assertTrue("shuffle mengulang lagu yang sudah diputar: $next", queue[next].id !in played)
            assertTrue("shuffle tidak boleh lagu yang sama dengan sekarang", next != current)
            played.add(queue[next].id)
            seen.add(next)
            current = next
        }
        assertEquals("semua lagu harus terputar tepat sekali sebelum acak ulang",
            6, played.size)
        // Everything played: a new round may pick anything except current.
        val again = NextPlanner.shuffleNext(queue, current, played, Random(7))
        assertTrue(again != -1 && again != current)
        // Single-song queue: nothing to advance to.
        assertEquals(-1, NextPlanner.shuffleNext(listOf(song("a", "Ch")), 0, setOf("a"), Random(1)))
    }

    @Test
    fun modeCycleAndParsing() {
        assertEquals(NextMode.CHANNEL, NextMode.next(NextMode.MIX))
        assertEquals(NextMode.SHUFFLE, NextMode.next(NextMode.CHANNEL))
        assertEquals(NextMode.MIX, NextMode.next(NextMode.SHUFFLE))
        assertEquals(NextMode.MIX, NextMode.fromName(null))
        assertEquals(NextMode.MIX, NextMode.fromName("tidak-ada"))
        assertEquals(NextMode.CHANNEL, NextMode.fromName("CHANNEL"))
    }
}
