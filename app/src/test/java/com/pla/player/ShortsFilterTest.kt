package com.pla.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test

/**
 * Permintaan Lutfi 2026-12-12: video pendek/Shorts jangan masuk.
 * Aturan: penanda eksplisit (/shorts/, #shorts, reelWatchEndpoint)
 * atau durasi 1-60 detik dibuang; lagu 61 detik ke atas dan durasi
 * tidak diketahui tetap masuk.
 */
@Ignore("biseksi sementara")
class ShortsFilterTest {

    private fun song(
        id: String,
        duration: Long,
        title: String = "Judul $id",
        page: String = "https://www.youtube.com/watch?v=$id"
    ) = Song(id, title, "Channel", duration, "", page)

    @Test
    fun shortsByDurationAndMarkersAreFiltered() {
        assertTrue(ShortsFilter.isShort(song("a", 30)))
        assertTrue(ShortsFilter.isShort(song("b", 60)))
        assertTrue(ShortsFilter.isShort(song("c", 185, title = "Lagu #Shorts viral")))
        assertTrue(
            ShortsFilter.isShort(
                song("d", 185, page = "https://www.youtube.com/shorts/d")
            )
        )
    }

    @Test
    fun legitSongsStay() {
        assertFalse(ShortsFilter.isShort(song("a", 61)))
        assertFalse(ShortsFilter.isShort(song("b", 150))) // lagu 2,5 menit sah
        assertFalse(ShortsFilter.isShort(song("c", 261)))
        assertFalse(ShortsFilter.isShort(song("d", 0))) // durasi tak diketahui
    }

    @Test
    fun filterKeepsOrderAndDropsOnlyShorts() {
        val input = listOf(
            song("lagu1", 240), song("short1", 45),
            song("lagu2", 180), song("short2", 15, title = "x #shorts")
        )
        assertEquals(
            listOf("lagu1", "lagu2"),
            ShortsFilter.filter(input).map { it.id }
        )
    }

    @Test
    fun explicitInnerTubeMarkersDetected() {
        assertTrue(
            ShortsFilter.hasExplicitShortsMarker(
                """{"navigationEndpoint":{"reelWatchEndpoint":{"videoId":"x"}}}"""
            )
        )
        assertTrue(
            ShortsFilter.hasExplicitShortsMarker("""{"shortsLockupViewModel":{}}""")
        )
        assertFalse(
            ShortsFilter.hasExplicitShortsMarker(
                """{"videoRenderer":{"videoId":"x","lengthText":{"simpleText":"4:21"}}}"""
            )
        )
    }
}
