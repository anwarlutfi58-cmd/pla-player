package com.pla.player

import android.util.Log
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/**
 * Layered YouTube search + audio-stream resolution. No official API key.
 *
 * Search chain (perbaikan 2026-12-07 — pencarian di HP Lutfi selalu
 * kosong karena rantai lama hanya jatuh ke cadangan bila ada EXCEPTION;
 * hasil KOSONG dari extractor langsung ditampilkan sebagai
 * "Tidak ada hasil", dan 3 dari 4 instance Invidious hardcoded sudah
 * mati). Rantai baru, urutan berdasarkan bukti reproduksi live:
 *   1. InnerTube WEB_REMIX (music.youtube.com) — terbukti 20+ hasil
 *   2. InnerTube WEB (www.youtube.com)         — terbukti 19+ hasil
 *   3. NewPipeExtractor                        — terbukti di CI
 *   4. Invidious (instance dinamis)            — terbukti 20 hasil
 * Hasil kosong dari satu jalur = LANJUT ke jalur berikutnya. Bila semua
 * jalur gagal/kosong, [SearchFailedException] dilempar dengan detail
 * singkat per sumber — aplikasi menampilkan pesan gagal yang jujur,
 * BUKAN "Tidak ada hasil". Sumber yang berhasil dicatat di log
 * (tag PLA-Search / PLA-Audio) untuk diagnosa.
 *
 * All calls are blocking and must run on a background thread.
 */
object YoutubeRepository {
    private const val TAG = "PLA-Search"
    @Volatile private var initialized = false
    private val streamCache = mutableMapOf<String, String>()

    @Synchronized
    private fun ensureInit() {
        if (!initialized) {
            NewPipe.init(DownloaderImpl(), Localization.DEFAULT, ContentCountry("US"))
            initialized = true
        }
    }

    fun search(query: String): List<Song> {
        val (source, results) = SearchChain.firstNonEmpty(
            listOf(
                "InnerTubeMusic" to { InnerTubeClient.searchMusic(query) },
                "InnerTubeWeb" to { InnerTubeClient.searchWeb(query) },
                "NewPipe" to { searchViaExtractor(query) },
                "Invidious" to { InvidiousFallback.search(query) }
            )
        )
        Log.i(TAG, "search '$query' OK via $source: ${results.size} results, first='${results.firstOrNull()?.title}'")
        return results
    }

    private fun searchViaExtractor(query: String): List<Song> {
        ensureInit()
        val service = NewPipe.getService(ServiceList.YouTube.serviceId)
        val handler = service.searchQHFactory.fromQuery(
            query,
            listOf(YoutubeSearchQueryHandlerFactory.VIDEOS),
            ""
        )
        val extractor = service.getSearchExtractor(handler)
        extractor.fetchPage()
        return extractor.initialPage.items
            .filterIsInstance<StreamInfoItem>()
            .map { item ->
                Song(
                    id = videoIdOf(item.url),
                    title = item.name ?: "(tanpa judul)",
                    channel = item.uploaderName ?: "",
                    durationSeconds = item.duration,
                    thumbnailUrl = item.thumbnails.maxByOrNull { it.height }?.url ?: "",
                    pageUrl = item.url
                )
            }
    }

    /** Resolve a direct audio-only stream URL (highest bitrate) for a song. */
    fun resolveAudioUrl(song: Song): String {
        streamCache[song.id]?.let { return it }
        val (source, url) = SearchChain.firstSuccess(
            listOf(
                "NewPipe" to { resolveViaExtractor(song) },
                "Invidious" to { InvidiousFallback.resolveAudioUrl(song.id) },
                "InnerTube" to { InnerTubeClient.resolveAudioUrl(song.id) }
            )
        )
        Log.i(TAG, "audio '${song.title}' OK via $source")
        streamCache[song.id] = url
        return url
    }

    private fun resolveViaExtractor(song: Song): String {
        ensureInit()
        val service = NewPipe.getService(ServiceList.YouTube.serviceId)
        val extractor = service.getStreamExtractor(song.pageUrl)
        extractor.fetchPage()
        val best = extractor.audioStreams
            .filter { !it.content.isNullOrBlank() }
            .maxByOrNull { it.bitrate }
            ?: throw IllegalStateException("Aliran audio tidak ditemukan untuk lagu ini.")
        return best.content
    }

    fun clearCachedStream(song: Song) {
        streamCache.remove(song.id)
    }

    private fun videoIdOf(url: String): String {
        val match = Regex("[?&]v=([A-Za-z0-9_-]{6,})").find(url)
        return match?.groupValues?.get(1) ?: url
    }
}
