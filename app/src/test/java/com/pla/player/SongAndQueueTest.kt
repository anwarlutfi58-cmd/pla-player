package com.pla.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SongAndQueueTest {

    private fun song(id: String) = Song(id, "Judul $id", "Channel $id", 185, "", "https://example.com/$id")

    @Test
    fun formatDurationFormats() {
        assertEquals("0:00", Song.formatDuration(0))
        assertEquals("1:05", Song.formatDuration(65))
        assertEquals("3:05", Song.formatDuration(185))
        assertEquals("1:02:03", Song.formatDuration(3723))
    }

    @Test
    fun announcementIsOneCompleteUnit() {
        val a = song("a").announcement()
        assertTrue(a.contains("Judul a"))
        assertTrue(a.contains("Channel a"))
        assertTrue(a.contains("3:05"))
    }

    @Test
    fun queueNextPreviousTransitions() {
        QueueManager.setQueue(listOf(song("a"), song("b"), song("c")))
        assertNull(QueueManager.current)
        assertEquals("a", QueueManager.select(0)?.id)
        assertTrue(QueueManager.hasNext)
        assertFalse(QueueManager.hasPrevious)
        assertEquals("b", QueueManager.moveNext()?.id)
        assertEquals("c", QueueManager.moveNext()?.id)
        // End of queue: next is null and position stays.
        assertNull(QueueManager.moveNext())
        assertEquals("c", QueueManager.current?.id)
        assertEquals("b", QueueManager.movePrevious()?.id)
        assertEquals("a", QueueManager.movePrevious()?.id)
        assertNull(QueueManager.movePrevious())
        QueueManager.clear()
    }

    @Test
    fun queueSelectOutOfRangeIsIgnored() {
        QueueManager.setQueue(listOf(song("a")))
        assertNull(QueueManager.select(5))
        assertEquals(-1, QueueManager.currentIndex)
        QueueManager.clear()
    }
}
