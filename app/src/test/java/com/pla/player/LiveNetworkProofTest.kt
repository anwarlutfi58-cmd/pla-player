package com.pla.player

import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.TimeUnit

/**
 * LIVE proof (not a mock): runs the app's real search chain
 * ([YoutubeRepository.search]) against the real network for the three
 * queries from Lutfi's 2026-12-07 phone report, then resolves audio for
 * the first "Separuh Aku" hit and range-requests it.
 *
 * Self-skips unless env PLA_LIVE=1, so the normal Build APK workflow is
 * never failed by YouTube/network flakiness. Run it deliberately via a
 * temporary workflow_dispatch/push workflow, or locally:
 *   PLA_LIVE=1 gradle testDebugUnitTest --tests "*LiveNetworkProofTest*"
 */
@RunWith(RobolectricTestRunner::class)
class LiveNetworkProofTest {

    @Test
    fun liveSearchThreeQueriesAndAudio() {
        assumeTrue("PLA_LIVE != 1 — live proof dilewati", System.getenv("PLA_LIVE") == "1")

        val queries = listOf("Separuh Aku", "Peterpan Ada Apa Denganmu", "Pijat Lutfi Anwar")
        var separuhAkuFirst: Song? = null
        for (q in queries) {
            val results = YoutubeRepository.search(q)
            println("LIVE_QUERY=$q")
            println("LIVE_RESULTS=${results.size}")
            if (results.isNotEmpty()) {
                val f = results[0]
                println("LIVE_FIRST=${f.title} | ${f.channel} | ${f.durationSeconds}s | id=${f.id}")
            }
            assertTrue("Pencarian live kosong/gagal untuk: $q", results.isNotEmpty())
            if (q == "Separuh Aku") separuhAkuFirst = results[0]
        }

        // Audio proof for the first "Separuh Aku" hit.
        val song = separuhAkuFirst!!
        val url = YoutubeRepository.resolveAudioUrl(song)
        println("LIVE_AUDIO_URL_HOST=${java.net.URL(url).host}")
        val http = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build()
        val req = Request.Builder().url(url).header("Range", "bytes=0-1023").build()
        http.newCall(req).execute().use { resp ->
            val bytes = resp.body?.bytes() ?: ByteArray(0)
            println("LIVE_AUDIO_HTTP=${resp.code}")
            println("LIVE_AUDIO_CONTENT_TYPE=${resp.header("Content-Type")}")
            println("LIVE_AUDIO_BYTES=${bytes.size}")
            assertTrue("Audio HTTP bukan 2xx: ${resp.code}", resp.isSuccessful)
            assertTrue("Audio bytes kosong", bytes.isNotEmpty())
            val ct = resp.header("Content-Type") ?: ""
            assertTrue("Content-Type bukan audio: $ct", ct.startsWith("audio") || ct.contains("octet"))
        }
        println("LIVE_PROOF=PASS")
    }

    /**
     * Smart search proof: query "lutfi anwar" (persis seperti yang
     * Lutfi ketik) must surface his channel as the header row AND his
     * channel's songs first; the channel's works list must be non-empty;
     * related songs for Campur mode are fetched and reported.
     */
    @Test
    fun liveSmartSearchChannelWorksAndRelated() {
        assumeTrue("PLA_LIVE != 1 — live proof dilewati", System.getenv("PLA_LIVE") == "1")

        val (header, ranked) = YoutubeRepository.searchRanked("lutfi anwar")
        println("LIVE_SMART_HEADER=${header?.name} | id=${header?.id}")
        println("LIVE_SMART_TOP5=" + ranked.take(5).joinToString(" ;; ") { "${it.title} | ${it.channel}" })
        assertTrue("Hasil pencarian kosong", ranked.isNotEmpty())
        assertTrue("Baris channel tidak ditemukan untuk 'lutfi anwar'", header != null)
        assertTrue(
            "Channel header bukan 'lutfi anwar': ${header!!.name}",
            SearchRanker.normalize(header.name) == "lutfi anwar"
        )
        assertTrue(
            "Lagu teratas bukan dari channel Lutfi anwar: ${ranked[0].channel}",
            SearchRanker.normalize(ranked[0].channel) == "lutfi anwar"
        )

        val works = YoutubeRepository.channelSongs(header)
        println("LIVE_CHANNEL_WORKS=${works.size}")
        if (works.isNotEmpty()) println("LIVE_CHANNEL_FIRST=${works[0].title} | ${works[0].channel}")
        assertTrue("Daftar karya channel kosong", works.isNotEmpty())

        val related = try {
            YoutubeRepository.relatedSongs(ranked[0])
        } catch (e: Exception) {
            println("LIVE_RELATED_ERROR=${e.message}")
            emptyList()
        }
        println("LIVE_RELATED=${related.size}")
        if (related.isNotEmpty()) println("LIVE_RELATED_FIRST=${related[0].title} | ${related[0].channel}")
        println("LIVE_SMART_PROOF=DONE")
    }
}
