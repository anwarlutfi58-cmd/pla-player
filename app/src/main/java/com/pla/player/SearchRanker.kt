package com.pla.player

/** A YouTube channel that matched the search query (header result row). */
data class ChannelResult(
    /** InnerTube browseId (UC...), blank when derived from song results. */
    val id: String,
    val name: String,
    val thumbnailUrl: String
) {
    /** Single TalkBack announcement for the channel row. */
    fun announcement(): String =
        "Channel, $name. Ketuk dua kali untuk membuka karya-karya dari channel ini."
}

/**
 * Smart search ranking (permintaan Lutfi): when the query matches a
 * CHANNEL name, that channel's songs rise to the top as a group.
 *
 * Pure logic — no Android, no network — so it is fully unit-testable.
 * Scoring (normalized text: lowercase, punctuation collapsed):
 *  - channel name EXACTLY equals the query        -> 3 (biggest boost)
 *  - channel name contains query / query contains channel -> 2
 *  - title contains the query                      -> 1
 *  - otherwise                                     -> 0
 * The sort is STABLE: inside each score group the original order from
 * the search source is preserved. Works for any channel name — nothing
 * is hardcoded.
 */
object SearchRanker {

    fun normalize(text: String): String =
        text.lowercase()
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")

    fun score(song: Song, query: String): Int {
        val q = normalize(query)
        if (q.isBlank()) return 0
        val channel = normalize(song.channel)
        if (channel.isNotBlank()) {
            if (channel == q) return 3
            if (channel.contains(q) || q.contains(channel)) return 2
        }
        val title = normalize(song.title)
        if (title.contains(q)) return 1
        return 0
    }

    /** Stable re-rank: channel-matching songs first, original order kept. */
    fun rank(songs: List<Song>, query: String): List<Song> =
        songs.sortedByDescending { score(it, query) }

    /**
     * Decide whether a channel header row should be shown for [query]:
     * a channel whose normalized name exactly equals the query, or
     * contains / is contained by it. Returns the best-matching channel
     * (from explicit channel results when given, else derived from the
     * songs' channel names), or null for ordinary song searches.
     */
    fun channelMatch(
        query: String,
        songs: List<Song>,
        channels: List<ChannelResult> = emptyList()
    ): ChannelResult? {
        val q = normalize(query)
        if (q.isBlank()) return null
        fun matchScore(name: String): Int {
            val n = normalize(name)
            if (n.isBlank()) return -1
            return when {
                n == q -> 3
                n.contains(q) || q.contains(n) -> 2
                else -> -1
            }
        }
        val fromChannels = channels
            .map { it to matchScore(it.name) }
            .filter { it.second >= 2 }
            .maxByOrNull { it.second }
            ?.first
        if (fromChannels != null) return fromChannels
        val derived = songs
            .map { it.channel to it.thumbnailUrl }
            .distinctBy { normalize(it.first) }
            .map { (name, thumb) -> ChannelResult("", name, thumb) to matchScore(name) }
            .filter { it.second >= 2 }
            .maxByOrNull { it.second }
            ?.first
        return derived
    }
}
