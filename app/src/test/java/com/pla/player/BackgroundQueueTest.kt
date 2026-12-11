package com.pla.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Laporan Lutfi 2026-12-11 (di luar aplikasi):
 *  1. Tombol Berikutnya/Sebelumnya notifikasi tidak berfungsi.
 *  2. Hanya mengulang dua lagu padahal daftar di bawah masih banyak.
 *  3. Mode Berdasarkan Channel harus memutar channel itu sampai habis.
 *
 * Akar (2)+(3) di perencana murni: channelNext lama mengembalikan lagu
 * channel yang SUDAH diputar bila tidak ada yang belum diputar, sehingga
 * dua lagu channel yang sama berputar ping-pong selamanya dan karya
 * channel lain / lagu Campur tidak pernah dicapai. Tes ini membuktikan
 * channel berjalan sampai habis lalu berhenti (-1) untuk dicarikan karya
 * channel lain, dan baru sesudah itu Campur mengambil alih.
 */
class BackgroundQueueTest {

    private fun song(id: String, channel: String) =
        Song(id, "Judul $id", channel, 185, "", "https://www.youtube.com/watch?v=$id")

    @Test
    fun channelModeWalksSameChannelUntilExhaustedThenStops() {
        // Daftar di bawah: campuran, karya channel A ada tiga.
        val queue = listOf(
            song("a1", "Channel A"),
            song("b1", "Channel B"),
            song("a2", "Channel A"),
            song("c1", "Channel C"),
            song("a3", "Channel A"),
            song("b2", "Channel B")
        )
        val played = mutableSetOf("a1")
        var current = 0
        val walked = mutableListOf("a1")
        while (true) {
            val next = NextPlanner.channelNext(queue, current, played)
            if (next == -1) break
            // Yang terputar HANYA channel A selama belum habis.
            assertEquals("Channel A", queue[next].channel)
            assertTrue("tidak boleh mengulang: ${queue[next].id}", queue[next].id !in played)
            played.add(queue[next].id)
            walked.add(queue[next].id)
            current = next
        }
        assertEquals(listOf("a1", "a2", "a3"), walked)
        // Habis: -1 (koordinator mencari karya A lain; tidak ada -> Campur).
        assertEquals(-1, NextPlanner.channelNext(queue, current, played))
    }

    @Test
    fun twoSongsOfChannelDoNotPingPongForever() {
        // Regresi persis laporan "mengulang hanya dua lagu itu saja".
        val queue = listOf(
            song("a1", "Channel A"),
            song("a2", "Channel A"),
            song("b1", "Channel B"),
            song("b2", "Channel B")
        )
        assertEquals(1, NextPlanner.channelNext(queue, 0, setOf("a1")))
        // a2 selesai, keduanya sudah diputar: HARUS -1, bukan kembali a1.
        assertEquals(-1, NextPlanner.channelNext(queue, 1, setOf("a1", "a2")))
    }

    @Test
    fun mixWalksQueueThenExhaustedForSimilarContinuation() {
        // Campur: antrean berjalan urut dulu; habis -> -1, koordinator
        // melanjutkan MUSIK SERUPA (segenre), bukan campuran acak dan
        // bukan pergantian mode otomatis.
        val queue = listOf(song("p1", "Pop A"), song("p2", "Pop B"), song("p3", "Pop C"))
        assertEquals(1, NextPlanner.sequentialNext(queue.size, 0))
        assertEquals(2, NextPlanner.sequentialNext(queue.size, 1))
        assertEquals(-1, NextPlanner.sequentialNext(queue.size, 2))
    }

    @Test
    fun shuffleStaysInsideQueueWithoutRepeatsUntilExhausted() {
        // Acak: hanya di dalam antrean yang ada, tanpa pengulangan
        // sampai habis; tidak mencari keluar antrean.
        val queue = (1..5).map { song("s$it", "Channel $it") }
        val played = mutableSetOf(queue[0].id)
        var current = 0
        repeat(4) {
            val next = NextPlanner.shuffleNext(queue, current, played, kotlin.random.Random(7 + it))
            assertTrue(next in queue.indices)
            assertTrue(queue[next].id !in played)
            played.add(queue[next].id)
            current = next
        }
        assertEquals(5, played.size)
    }

    @Test
    fun queueVersionRisesOnSetQueueButNotOnAppend() {
        val v0 = QueueManager.queueVersion
        QueueManager.setQueue(listOf(song("a1", "Channel A")), 0)
        assertEquals(v0 + 1, QueueManager.queueVersion)
        // Lagu lanjutan yang ditambahkan bukan antrean baru: ingatan
        // lagu terputar tidak boleh tereset karenanya.
        QueueManager.appendSongs(listOf(song("a2", "Channel A")))
        assertEquals(v0 + 1, QueueManager.queueVersion)
        QueueManager.clear()
    }
}
