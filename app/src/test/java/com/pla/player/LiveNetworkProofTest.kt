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

        val (header, ranked) = YoutubeRepository.searchSmart("lutfi anwar")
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

    /**
     * Bukti live ronde 2026-12-11: saran online untuk satu kata, dan
     * hasil pencarian TIDAK berhenti di ±20 — halaman lanjutan
     * (continuation) menambah hasil baru untuk contoh Lutfi
     * "Simpati musik".
     */
    @Test
    fun liveSuggestionsAndSearchContinuation() {
        assumeTrue("PLA_LIVE != 1 — live proof dilewati", System.getenv("PLA_LIVE") == "1")

        val suggestions = YoutubeRepository.suggestions("dangdut")
        println("LIVE_SUGGESTIONS=${suggestions.size}")
        println("LIVE_SUGGESTIONS_FIRST=${suggestions.take(3)}")
        assertTrue("Saran online kosong untuk 'dangdut'", suggestions.isNotEmpty())

        val page1 = YoutubeRepository.searchFirstPage("Simpati musik")
        println("LIVE_PAGE1=${page1.songs.size} token=${page1.continuationToken != null}")
        assertTrue("Halaman pertama kosong", page1.songs.isNotEmpty())
        assertTrue("Token lanjutan tidak ada", page1.continuationToken != null)
        val (more, nextToken) = YoutubeRepository.searchNextPage(page1.continuationToken!!)
        val merged = SearchPaging.appendUnique(page1.songs, more)
        println("LIVE_PAGE2_NEW=${merged.size - page1.songs.size} total=${merged.size} tokenBerikut=${nextToken != null}")
        assertTrue("Halaman lanjutan tidak menambah hasil", merged.size > page1.songs.size)
        println("LIVE_PAGING_PROOF=PASS")
    }

    /**
     * Bukti live perbaikan 2026-12-11 (tangkapan layar Lutfi): lagu
     * serupa untuk contoh persisnya "Melati - Fira Cantika" benar-benar
     * terambil dari jaringan, bukan daftar kosong.
     */
    @Test
    fun liveSimilarSongsForMelatiFiraCantika() {
        assumeTrue("PLA_LIVE != 1 — live proof dilewati", System.getenv("PLA_LIVE") == "1")

        val results = YoutubeRepository.search("Melati Fira Cantika")
        assertTrue("Pencarian Melati kosong", results.isNotEmpty())
        val melati = results.firstOrNull {
            it.title.contains("Melati", ignoreCase = true)
        } ?: results[0]
        println("LIVE_MELATI=${melati.title} | ${melati.channel} | id=${melati.id}")

        val similar = YoutubeRepository.similarSongs(melati)
        println("LIVE_SIMILAR=${similar.size}")
        similar.take(5).forEach { println("LIVE_SIMILAR_ITEM=${it.title} | ${it.channel}") }
        assertTrue("Lagu serupa Melati kosong", similar.isNotEmpty())
        assertTrue("Lagu serupa tidak boleh memuat lagu itu sendiri",
            similar.none { it.id == melati.id })
        println("LIVE_SIMILAR_PROOF=PASS")
    }

    /**
     * Bukti live saringan Shorts (Lutfi 2026-12-12): pencarian yang
     * biasanya memunculkan video pendek tidak boleh mengembalikan
     * Shorts, sementara lagu biasa tetap masuk.
     */
    @Test
    fun liveSearchFiltersShorts() {
        assumeTrue("PLA_LIVE != 1 — live proof dilewati", System.getenv("PLA_LIVE") == "1")
        val results = YoutubeRepository.search("dangdut koplo terbaru")
        println("LIVE_SHORTS_FILTER=${results.size}")
        results.take(5).forEach {
            println("LIVE_SHORTS_ITEM=${it.title} | ${it.channel} | ${it.durationSeconds}dtk")
        }
        assertTrue("Hasil pencarian kosong", results.isNotEmpty())
        assertTrue(
            "Tidak boleh ada Shorts/video <=60 detik di hasil",
            results.none { ShortsFilter.isShort(it) }
        )
        println("LIVE_SHORTS_PROOF=PASS")
    }

    /**
     * Bukti live mood/kategori Beranda (Lutfi 2026-12-12): beberapa
     * kategori termasuk Berita benar-benar menghasilkan daftar nyata
     * tanpa Shorts — bukan kategori kosong/pajangan.
     */
    @Test
    fun liveMoodCategoriesProduceRealLists() {
        assumeTrue("PLA_LIVE != 1 — live proof dilewati", System.getenv("PLA_LIVE") == "1")
        for (label in listOf("Mood Santai", "Mood Semangat", "Berita", "Dangdut")) {
            val category = MoodCategories.categories.first { it.label == label }
            val results = YoutubeRepository.search(category.query)
            println("LIVE_CATEGORY $label=${results.size} first=${results.firstOrNull()?.title}")
            assertTrue("Kategori $label kosong", results.isNotEmpty())
            assertTrue(
                "Kategori $label tidak boleh memuat Shorts",
                results.none { ShortsFilter.isShort(it) }
            )
        }
        println("LIVE_CATEGORY_PROOF=PASS")
    }
}
