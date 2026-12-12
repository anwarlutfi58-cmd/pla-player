package com.pla.player

import android.os.Build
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
    // ConcurrentHashMap: cache ini dibaca/ditulis dari beberapa thread
    // IO sekaligus (pra-muat lagu berikut berjalan saat lagu diputar).
    // HashMap biasa yang diubah bersamaan bisa rusak/berputar tak
    // berujung di Android lama — tersangka terhenti saat memutar.
    private val streamCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * Mode HP RAM kecil (Realme C30/A10s, laporan crash saat putar
     * 2026-12-12). Ditanam PlaApplication/koordinator dari
     * PlayerFactory.isLowRam. Di mode ini:
     *  - resolusi aliran memakai jalur PALING RINGAN dulu (InnerTube
     *    JSON kecil -> Invidious -> NewPipe terakhir; NewPipe mengunduh
     *    + mem-parse halaman tonton utuh, paling berat memorinya);
     *  - kerja jaringan/parsing berat TIDAK berjalan bersamaan
     *    (gerbang satu-satu), karena lonjakan bersamaan itulah yang
     *    membuat heap HP Go habis lalu aplikasi terhenti;
     *  - lagu serupa diambil berurutan, bukan dua thread bersamaan.
     */
    @Volatile
    var lowRamMode: Boolean = false

    private val heavyGate = java.util.concurrent.locks.ReentrantLock()

    /** Jalankan kerja berat satu-satu di HP RAM kecil; bebas di HP normal. */
    fun <T> gatedHeavy(block: () -> T): T {
        if (!lowRamMode) return block()
        heavyGate.lock()
        try {
            return block()
        } finally {
            heavyGate.unlock()
        }
    }

    /** Extractor hanya aman di API 33+ (lihat ExtractorCompat). */
    private fun extractorSupported(): Boolean =
        ExtractorCompat.isSupported(Build.VERSION.SDK_INT)

    @Synchronized
    private fun ensureInit() {
        ExtractorCompat.requireSupported(Build.VERSION.SDK_INT)
        if (!initialized) {
            NewPipe.init(DownloaderImpl(), Localization.DEFAULT, ContentCountry("US"))
            initialized = true
        }
    }

    /** Saringan wajib semua hasil: Shorts + lagu Tidak Disukai. */
    private fun cleanResults(songs: List<Song>): List<Song> =
        DislikedSongs.filter(ShortsFilter.filter(songs))

    fun search(query: String): List<Song> {
        val sources = mutableListOf<Pair<String, () -> List<Song>>>(
            "InnerTubeMusic" to { InnerTubeClient.searchMusic(query) },
            "InnerTubeWeb" to { InnerTubeClient.searchWeb(query) }
        )
        if (extractorSupported()) {
            sources.add("NewPipe" to { searchViaExtractor(query) })
        }
        sources.add("Invidious" to { InvidiousFallback.search(query) })
        val (source, results) = SearchChain.firstNonEmpty(sources)
        // Shorts/video pendek jangan masuk (Lutfi 2026-12-12).
        val filtered = cleanResults(results)
        Log.i(TAG, "search '$query' OK via $source: ${filtered.size} results " +
            "(${results.size - filtered.size} Shorts disaring), first='${filtered.firstOrNull()?.title}'")
        return filtered
    }

    /**
     * Search + smart ranking: when the query matches a channel name,
     * that channel's songs are grouped at the top and the channel itself
     * is returned as a header result (null when nothing matches).
     */
    fun searchRanked(query: String): Pair<ChannelResult?, List<Song>> {
        val ranked = SearchRanker.rank(search(query), query)
        val channels = try {
            InnerTubeClient.searchChannels(query)
        } catch (e: Throwable) {
            Log.i(TAG, "searchChannels gagal untuk '$query': ${e.message}")
            emptyList()
        }
        val header = SearchRanker.channelMatch(query, ranked, channels)
        Log.i(TAG, "searchRanked '$query': header=${header?.name}, topChannel=${ranked.firstOrNull()?.channel}")
        return header to ranked
    }

    /**
     * Full smart search used by the UI: when a channel header matches,
     * the channel's OWN works are merged at the very top (above the
     * ranked results), so searching a channel name really does start
     * with that channel's songs — proven live for "lutfi anwar", whose
     * songs do not appear in the plain music search at all (the top
     * plain results are other artists), while the channel browse does
     * return his works.
     */
    fun searchSmart(query: String): Pair<ChannelResult?, List<Song>> {
        val (header, ranked) = searchRanked(query)
        if (header == null) return header to ranked
        return try {
            val works = channelSongs(header)
            if (works.isEmpty()) return header to ranked
            val known = works.map { it.id }.toHashSet()
            val merged = works + ranked.filter { it.id !in known }
            Log.i(TAG, "searchSmart '$query': ${works.size} karya channel di atas, total ${merged.size}")
            header to merged
        } catch (e: Throwable) {
            Log.i(TAG, "searchSmart gabung karya channel gagal untuk '$query': ${e.message}")
            header to ranked
        }
    }

    /**
     * Songs/works of a channel: InnerTube browse of the channel page
     * first; when that yields nothing, a ranked search for the channel
     * name (same-channel songs filtered to the top) as honest fallback.
     */
    fun channelSongs(channel: ChannelResult): List<Song> {
        if (channel.id.isNotBlank()) {
            try {
                val videos = InnerTubeClient.channelVideos(channel.id)
                if (videos.isNotEmpty()) {
                    Log.i(TAG, "channelSongs browse '${channel.name}': ${videos.size}")
                    // Browse items may lack the channel name (lockup rows);
                    // fill it in so mode Channel keeps working there.
                    return cleanResults(videos)
                        .map { if (it.channel.isBlank()) it.copy(channel = channel.name) else it }
                }
            } catch (e: Throwable) {
                Log.i(TAG, "channelVideos gagal untuk '${channel.name}': ${e.message}")
            }
        }
        val ranked = SearchRanker.rank(search(channel.name), channel.name)
        val own = ranked.filter {
            SearchRanker.normalize(it.channel) == SearchRanker.normalize(channel.name)
        }
        Log.i(TAG, "channelSongs fallback search '${channel.name}': own=${own.size} of ${ranked.size}")
        return if (own.isNotEmpty()) own else ranked
    }

    /**
     * Works of a channel known only by NAME (smart home feed): resolve
     * the channel via channel search so the browseId path of
     * [channelSongs] can be used; fall back to a name-only channel
     * (ranked-search path inside [channelSongs]).
     */
    fun channelSongsByName(channelName: String): List<Song> {
        val resolved = try {
            val channels = InnerTubeClient.searchChannels(channelName)
            SearchRanker.channelMatch(channelName, emptyList(), channels)
        } catch (e: Throwable) {
            Log.i(TAG, "channelSongsByName resolve gagal untuk '$channelName': ${e.message}")
            null
        }
        val channel = resolved ?: ChannelResult("", channelName, "")
        return channelSongs(channel)
    }


    /** Saran pencarian online; gagal -> daftar kosong (lokal tetap tampil). */
    fun suggestions(query: String): List<String> =
        try {
            InnerTubeClient.suggestions(query)
        } catch (e: Throwable) {
            Log.i(TAG, "saran online gagal untuk '$query': ${e.message}")
            emptyList()
        }

    /**
     * Halaman pertama pencarian DENGAN token lanjutan. Jalur utama
     * InnerTube WEB (terbukti bisa continuation); perankingan channel +
     * penggabungan karya channel sama seperti [searchSmart]. Bila jalur
     * utama gagal/kosong, jatuh ke rantai lama [searchSmart] dengan
     * token null — sumber cadangan itu tidak mendukung muat lanjutan,
     * dan itu dinyatakan apa adanya (tidak ada tombol pura-pura).
     */
    fun searchFirstPage(query: String): SearchPage {
        try {
            val (rawUnfiltered, token) = InnerTubeClient.searchWebPage(query)
            val raw = cleanResults(rawUnfiltered)
            if (raw.isNotEmpty()) {
                val ranked = SearchRanker.rank(raw, query)
                val channels = try {
                    InnerTubeClient.searchChannels(query)
                } catch (e: Throwable) {
                    emptyList()
                }
                val header = SearchRanker.channelMatch(query, ranked, channels)
                var songs = ranked
                if (header != null) {
                    try {
                        val works = channelSongs(header)
                        if (works.isNotEmpty()) {
                            val known = works.map { it.id }.toHashSet()
                            songs = works + ranked.filter { it.id !in known }
                        }
                    } catch (e: Throwable) {
                        Log.i(TAG, "searchFirstPage gabung karya channel gagal: ${e.message}")
                    }
                }
                Log.i(TAG, "searchFirstPage '$query': ${songs.size} lagu, token=${token != null}")
                return SearchPage(header, songs, token)
            }
        } catch (e: Throwable) {
            Log.i(TAG, "searchFirstPage jalur utama gagal untuk '$query': ${e.message}")
        }
        val (header, songs) = searchSmart(query)
        return SearchPage(header, songs, null)
    }

    /** Halaman lanjutan; token berikutnya null bila hasil sudah habis. */
    fun searchNextPage(token: String): Pair<List<Song>, String?> {
        val (rawSongs, nextToken) = InnerTubeClient.searchWebContinuation(token)
        val songs = cleanResults(rawSongs)
        Log.i(TAG, "searchNextPage: +${songs.size} lagu, tokenBerikut=${nextToken != null}")
        return songs to nextToken
    }

    /**
     * Lagu serupa untuk layar Sedang Diputar: terkait judul/genre +
     * karya lain channel yang sama. Satu jalur gagal tidak mengosongkan
     * yang lain; dua-duanya gagal -> exception jujur ke pemanggil.
     */
    fun similarSongs(song: Song): List<Song> {
        // Dua jalur diambil BERSAMAAN (perbaikan 2026-12-11): sebelumnya
        // berurutan — terkait dulu (rantai sampai 3 percobaan), baru
        // karya channel (cari channel + browse) — sehingga daftar lagu
        // serupa lama sekali munculnya di layar Sedang Diputar.
        var related: List<Song> = emptyList()
        var sameChannel: List<Song> = emptyList()
        var relatedError: Throwable? = null
        var channelError: Throwable? = null
        if (lowRamMode) {
            // HP RAM kecil: BERURUTAN. Dua rantai pencarian bersamaan
            // (masing-masing beberapa unduhan + parse JSON) adalah
            // lonjakan memori yang menghabiskan heap HP Go.
            try {
                related = relatedSongs(song)
            } catch (e: Throwable) {
                relatedError = e
            }
            try {
                sameChannel = channelSongs(ChannelResult("", song.channel, ""))
                    .filter { it.id != song.id }
            } catch (e: Throwable) {
                channelError = e
            }
        } else {
            val relatedThread = Thread {
                try {
                    related = relatedSongs(song)
                } catch (e: Throwable) {
                    // Error di thread mentah = crash proses bila lolos.
                    relatedError = e
                }
            }
            val channelThread = Thread {
                try {
                    sameChannel = channelSongs(ChannelResult("", song.channel, ""))
                        .filter { it.id != song.id }
                } catch (e: Throwable) {
                    channelError = e
                }
            }
            relatedThread.start()
            channelThread.start()
            relatedThread.join()
            channelThread.join()
        }
        val merged = cleanResults(SimilarSongs.merge(song, related, sameChannel))
        val lastError = relatedError ?: channelError
        if (merged.isEmpty() && lastError != null) throw SearchFailedException(lastError.message ?: lastError.javaClass.simpleName)
        Log.i(TAG, "similar '${song.title}': terkait=${related.size}, channel=${sameChannel.size}, gabung=${merged.size}")
        return merged
    }

    /** Related / mix songs for Campur mode when the queue runs out. */
    fun relatedSongs(song: Song): List<Song> {
        val (source, results) = SearchChain.firstNonEmpty(
            listOf(
                "InnerTubeNext" to { InnerTubeClient.related(song.id) },
                "InnerTubeWebTerkait" to {
                    InnerTubeClient.searchWeb("${song.title} ${song.channel}")
                        .filter { it.id != song.id }
                },
                "InvidiousTerkait" to {
                    InvidiousFallback.search(song.title).filter { it.id != song.id }
                }
            )
        )
        val filtered = cleanResults(results)
        Log.i(TAG, "related '${song.title}' OK via $source: ${filtered.size} " +
            "(${results.size - filtered.size} Shorts disaring)")
        return filtered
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
                    thumbnailUrl = item.thumbnails.getOrNull(
                        ThumbnailPolicy.pickIndex(item.thumbnails.map { it.height }, targetWidth = 180)
                    )?.url ?: "",
                    pageUrl = item.url
                )
            }
    }

    /**
     * Kualitas Streaming pilihan pengguna (Pengaturan, wajib dari
     * Lutfi). Ditanam dari Store saat aplikasi/pemutar mulai dan
     * setiap kali pengguna mengganti pilihan. Semua jalur resolusi
     * streaming WAJIB menghormati nilai ini.
     */
    @Volatile
    var streamingQuality: StreamingQuality = StreamingQuality.MENENGAH

    private fun cacheKey(song: Song): String = "${song.id}|${streamingQuality.name}"

    /** Resolve a direct audio-only stream URL at the user's streaming quality. */
    fun resolveAudioUrl(song: Song): String {
        streamCache[cacheKey(song)]?.let { return it }
        val quality = streamingQuality
        // HP RAM kecil: jalur ringan dulu. NewPipe mengunduh halaman
        // tonton utuh (beberapa MB teks + parse) — di C30 itu lonjakan
        // heap terbesar di jalur putar, jadi ia cadangan terakhir.
        val lightFirst = lowRamMode || !extractorSupported()
        val sources = mutableListOf<Pair<String, () -> String>>()
        if (lightFirst) {
            sources.add("InnerTube" to { InnerTubeClient.resolveAudioUrl(song.id, quality) })
            sources.add("Invidious" to { InvidiousFallback.resolveAudioUrl(song.id, quality) })
            if (extractorSupported()) {
                sources.add("NewPipe" to { resolveViaExtractor(song, quality) })
            }
        } else {
            sources.add("NewPipe" to { resolveViaExtractor(song, quality) })
            sources.add("Invidious" to { InvidiousFallback.resolveAudioUrl(song.id, quality) })
            sources.add("InnerTube" to { InnerTubeClient.resolveAudioUrl(song.id, quality) })
        }
        val (source, url) = gatedHeavy { SearchChain.firstSuccess(sources) }
        Log.i(TAG, "audio '${song.title}' OK via $source (kualitas $quality)")
        if (streamCache.size > 60) streamCache.clear()
        streamCache[cacheKey(song)] = url
        return url
    }

    /** Pra-muat lagu berikutnya: resolusi URL-nya saja (masuk cache), tanpa memutar. */
    fun prefetch(song: Song) {
        try {
            resolveAudioUrl(song)
        } catch (e: Throwable) {
            Log.i(TAG, "prefetch gagal untuk '${song.title}': ${e.message}")
        }
    }

    private fun resolveViaExtractor(song: Song, quality: StreamingQuality): String {
        ensureInit()
        val service = NewPipe.getService(ServiceList.YouTube.serviceId)
        val extractor = service.getStreamExtractor(song.pageUrl)
        extractor.fetchPage()
        val streams = extractor.audioStreams.filter { !it.content.isNullOrBlank() }
        val best = AudioQualityPolicy.pick(streams, quality, { it.bitrate.toLong() }, { true })
            ?: throw IllegalStateException("Aliran audio tidak ditemukan untuk lagu ini.")
        return best.content
    }

    /**
     * Stream info (URL + container) for downloads, m4a preferred.
     * Same layered spirit as [resolveAudioUrl]: NewPipe -> Invidious ->
     * InnerTube; the first source that answers wins.
     */
    fun resolveAudioStream(song: Song): AudioStreamInfo {
        val notes = mutableListOf<String>()
        val attempts = mutableListOf<Pair<String, () -> AudioStreamInfo>>()
        if (extractorSupported() && !lowRamMode) {
            attempts.add("NewPipe" to { resolveStreamViaExtractor(song) })
        }
        attempts.add("Invidious" to { InvidiousFallback.resolveAudioStream(song.id) })
        attempts.add("InnerTube" to { InnerTubeClient.resolveAudioStream(song.id) })
        if (extractorSupported() && lowRamMode) {
            attempts.add("NewPipe" to { resolveStreamViaExtractor(song) })
        }
        for ((name, supplier) in attempts) {
            try {
                val info = supplier()
                if (info.url.isNotBlank()) {
                    Log.i(TAG, "audioStream '${song.title}' OK via $name (${info.mimeType})")
                    return info
                }
                notes.add("$name: kosong")
            } catch (e: Throwable) {
                notes.add("$name: ${e.message?.take(70)}")
            }
        }
        throw SearchFailedException(notes.joinToString("; "))
    }

    private fun resolveStreamViaExtractor(song: Song): AudioStreamInfo {
        ensureInit()
        val service = NewPipe.getService(ServiceList.YouTube.serviceId)
        val extractor = service.getStreamExtractor(song.pageUrl)
        extractor.fetchPage()
        val streams = extractor.audioStreams.filter { !it.content.isNullOrBlank() }
        if (streams.isEmpty()) throw IllegalStateException("Aliran audio tidak ditemukan untuk lagu ini.")
        fun suffixOf(s: org.schabi.newpipe.extractor.stream.AudioStream): String =
            try {
                s.format?.suffix?.lowercase() ?: ""
            } catch (e: Throwable) {
                ""
            }
        val best = streams.filter { suffixOf(it) == "m4a" }.maxByOrNull { it.bitrate }
            ?: streams.maxByOrNull { it.bitrate }
            ?: throw IllegalStateException("Aliran audio tidak ditemukan untuk lagu ini.")
        val mime = when (suffixOf(best)) {
            "m4a" -> "audio/mp4"
            "webm" -> "audio/webm"
            "opus" -> "audio/opus"
            "mp3" -> "audio/mpeg"
            "ogg" -> "audio/ogg"
            else -> "audio/mp4"
        }
        return AudioStreamInfo(best.content, mime, AudioDownloader.extensionForMime(mime))
    }

    fun clearCachedStream(song: Song) {
        streamCache.keys.removeAll { it.startsWith("${song.id}|") }
    }

    private fun videoIdOf(url: String): String {
        val match = Regex("[?&]v=([A-Za-z0-9_-]{6,})").find(url)
        return match?.groupValues?.get(1) ?: url
    }
}
