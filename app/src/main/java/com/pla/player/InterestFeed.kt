package com.pla.player

/**
 * Beranda cerdas (permintaan Lutfi 2026-12-10): seperti Beranda
 * YouTube, bila pengguna pernah memutar / menyimpan lagu dari channel
 * tertentu, Beranda otomatis menampilkan lagu-lagu LAIN dari
 * channel-channel tersebut.
 *
 * File ini berisi logika MURNI (tanpa Android / jaringan) agar bisa
 * dites unit: peringkat channel minat, dan pembangunan umpan dari
 * karya per-channel. Pengambilan karya channel lewat jaringan ada di
 * YoutubeRepository.channelSongsByName.
 */
object InterestFeed {

    /** Bobot sumber minat: riwayat putar paling kuat. */
    private const val WEIGHT_HISTORY = 3
    private const val WEIGHT_PLAYLIST = 2
    private const val WEIGHT_SEARCH_TERM = 2

    const val MAX_CHANNELS = 3
    const val MAX_FEED_SONGS = 30

    /**
     * Peringkat nama channel yang diminati pengguna, teratas = paling
     * diminati, dibatasi [maxChannels].
     *
     * Sumber (semua lokal):
     *  - channel dari riwayat putar (bobot tertinggi, per lagu),
     *  - channel dari lagu Playlist/favorit (per lagu),
     *  - istilah riwayat pencarian yang cocok dengan nama channel yang
     *    dikenal dari riwayat/Playlist (per istilah).
     * Urutan seri dipecahkan oleh kemunculan pertama di riwayat
     * (yang lebih baru diputar menang), lalu urutan Playlist.
     */
    fun rankChannels(
        history: List<Song>,
        playlist: List<Song>,
        searchTerms: List<String>,
        maxChannels: Int = MAX_CHANNELS
    ): List<String> {
        val scores = mutableMapOf<String, Int>()
        val displayName = mutableMapOf<String, String>()
        val firstSeen = mutableMapOf<String, Int>()
        var seq = 0

        fun note(channelRaw: String, weight: Int) {
            val key = SearchRanker.normalize(channelRaw)
            if (key.isBlank()) return
            if (!firstSeen.containsKey(key)) {
                firstSeen[key] = seq++
                displayName[key] = channelRaw.trim()
            }
            scores[key] = (scores[key] ?: 0) + weight
        }

        history.forEach { note(it.channel, WEIGHT_HISTORY) }
        playlist.forEach { note(it.channel, WEIGHT_PLAYLIST) }

        // Istilah pencarian hanya berarti bila cocok dengan channel
        // yang sudah dikenal dari riwayat / Playlist.
        val known = scores.keys.toList()
        for (term in searchTerms) {
            val t = SearchRanker.normalize(term)
            if (t.isBlank()) continue
            for (key in known) {
                if (key == t || key.contains(t) || t.contains(key)) {
                    scores[key] = (scores[key] ?: 0) + WEIGHT_SEARCH_TERM
                }
            }
        }

        return scores.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, Int>> { it.value }
                    .thenBy { firstSeen[it.key] ?: Int.MAX_VALUE }
            )
            .take(maxChannels)
            .map { displayName[it.key] ?: it.key }
    }

    /**
     * Bangun umpan Beranda dari karya per-channel:
     *  - lagu yang sudah pernah diputar (id ada di [playedIds]) dibuang,
     *  - duplikat antar-channel dibuang (kemunculan pertama menang),
     *  - channel dicampur selang-seling (round-robin) mengikuti urutan
     *    peringkat channel di [perChannel],
     *  - dibatasi [limit] lagu.
     */
    fun buildFeed(
        perChannel: List<List<Song>>,
        playedIds: Set<String>,
        limit: Int = MAX_FEED_SONGS
    ): List<Song> {
        val queues = perChannel.map { songs ->
            ArrayDeque(songs.filter { it.id !in playedIds })
        }
        val seen = HashSet<String>()
        val out = mutableListOf<Song>()
        var progressed = true
        while (out.size < limit && progressed) {
            progressed = false
            for (queue in queues) {
                if (out.size >= limit) break
                while (queue.isNotEmpty()) {
                    val song = queue.removeFirst()
                    if (seen.add(song.id)) {
                        out.add(song)
                        progressed = true
                        break
                    }
                }
            }
        }
        return out
    }
}
