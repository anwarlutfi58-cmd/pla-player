package com.pla.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kualitas Streaming (pengaturan WAJIB dari Lutfi): pemilih format
 * untuk Rendah / Menengah / Tinggi + konstanta tahan sinyal jelek.
 */
class StreamPolicyTest {

    private data class Fmt(val name: String, val bitrate: Long, val audio: Boolean = true)

    private val formats = listOf(
        Fmt("video1080", 2_000_000, audio = false),
        Fmt("opus48", 48_000),
        Fmt("opus64", 64_000),
        Fmt("m4a128", 128_000),
        Fmt("opus160", 160_000),
        Fmt("m4a256", 256_000)
    )

    private fun pick(q: StreamingQuality, fmts: List<Fmt> = formats): String? =
        AudioQualityPolicy.pick(fmts, q, { it.bitrate }, { it.audio })?.name

    @Test
    fun lowPicksLowestBandFormat() {
        assertEquals("opus48", pick(StreamingQuality.RENDAH))
    }

    @Test
    fun lowFallsBackToLowestWhenAllHigh() {
        val high = listOf(Fmt("a", 128_000), Fmt("b", 256_000))
        assertEquals("a", pick(StreamingQuality.RENDAH, high))
    }

    @Test
    fun midPicksClosestTo112k() {
        assertEquals("m4a128", pick(StreamingQuality.MENENGAH))
    }

    @Test
    fun highPicksHighestAudioIgnoringVideo() {
        assertEquals("m4a256", pick(StreamingQuality.TINGGI))
    }

    @Test
    fun singleFormatUsedForEveryQuality() {
        val one = listOf(Fmt("only", 96_000))
        for (q in StreamingQuality.values()) assertEquals("only", pick(q, one))
    }

    @Test
    fun noAudioReturnsNull() {
        assertNull(pick(StreamingQuality.TINGGI, listOf(Fmt("v", 100_000, audio = false))))
        assertNull(pick(StreamingQuality.RENDAH, emptyList()))
    }

    @Test
    fun qualityFromNameDefaultsToMid() {
        assertEquals(StreamingQuality.MENENGAH, StreamingQuality.fromName(null))
        assertEquals(StreamingQuality.MENENGAH, StreamingQuality.fromName("aneh"))
        assertEquals(StreamingQuality.RENDAH, StreamingQuality.fromName("RENDAH"))
    }

    @Test
    fun playbackTuningConstantsStayLarge() {
        assertEquals(30_000, PlaybackTuning.MIN_BUFFER_MS)
        assertEquals(120_000, PlaybackTuning.MAX_BUFFER_MS)
        assertEquals(2_500, PlaybackTuning.BUFFER_FOR_PLAYBACK_MS)
        assertEquals(5_000, PlaybackTuning.BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS)
        assertTrue(PlaybackTuning.CACHE_MAX_BYTES in (100L * 1024 * 1024)..(200L * 1024 * 1024))
    }
}
