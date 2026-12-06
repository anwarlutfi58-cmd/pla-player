package com.pla.player

import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/**
 * Search + audio-stream extraction from YouTube using the open-source
 * NewPipeExtractor (the same approach as NewPipe / ViMusic-family apps).
 * No official YouTube API key is needed. All calls are blocking and must
 * run on a background thread.
 */
object YoutubeRepository {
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
        try {
            return searchViaExtractor(query)
        } catch (e: Exception) {
            // Jalur cadangan: Invidious (GET API) bila extractor gagal.
            return InvidiousFallback.search(query)
        }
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
        try {
            return resolveViaExtractor(song)
        } catch (e: Exception) {
            // Jalur cadangan: Invidious adaptiveFormats (terverifikasi live).
            val url = InvidiousFallback.resolveAudioUrl(song.id)
            streamCache[song.id] = url
            return url
        }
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
        val url = best.content
        streamCache[song.id] = url
        return url
    }

    fun clearCachedStream(song: Song) {
        streamCache.remove(song.id)
    }

    private fun videoIdOf(url: String): String {
        val match = Regex("[?&]v=([A-Za-z0-9_-]{6,})").find(url)
        return match?.groupValues?.get(1) ?: url
    }
}
