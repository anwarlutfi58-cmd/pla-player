package com.pla.player

import android.content.Context
import org.json.JSONArray

/**
 * Persists play history and the Playlist (formerly "favorites" —
 * same stored list, same SharedPreferences key, so old favorites
 * migrate automatically into the Playlist), plus the smart home
 * feed cache. Simple JSON in SharedPreferences.
 */
object Store {
    private const val PREFS = "pla_player"
    private const val KEY_HISTORY = "history"
    private const val KEY_FAVORITES = "favorites"
    private const val KEY_PLAYLIST_ADDED_AT = "playlist_added_at"
    private const val KEY_PLAYLIST_ORDER = "playlist_order"
    private const val KEY_HOME_FEED = "home_feed"
    private const val KEY_HOME_FEED_AT = "home_feed_at"
    private const val KEY_NEXT_MODE = "next_mode"
    private const val KEY_SEARCH_HISTORY = "search_history"
    private const val KEY_REMEMBER_HISTORY = "remember_history"
    private const val KEY_REMEMBER_SEARCH = "remember_search"
    private const val KEY_REMEMBER_POSITION = "remember_position"
    private const val KEY_POSITIONS = "last_positions"
    private const val KEY_DOWNLOAD_FOLDER = "download_folder"
    private const val KEY_STREAM_QUALITY = "stream_quality"
    private const val KEY_ACCENT_COLOR = "accent_color"
    private const val KEY_TEXT_SIZE = "text_size"
    private const val MAX_HISTORY = 50

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * Cache hasil parse per kunci (perbaikan A10s 2026-12-11).
     * Sebelumnya [isFavorite] mem-parse ULANG seluruh JSON Playlist
     * untuk SETIAP baris daftar yang digambar, dan riwayat pencarian
     * di-parse ulang pada SETIAP ketikan — semua di thread utama HP
     * RAM 2 GB berpenyimpanan lambat. Sekarang parse hanya terjadi
     * bila teks tersimpan benar-benar berubah.
     */
    private val listCache = mutableMapOf<String, Pair<String, List<Song>>>()
    private var searchHistoryCache: Pair<String, List<String>>? = null

    @Synchronized
    private fun readList(ctx: Context, key: String): MutableList<Song> {
        val raw = prefs(ctx).getString(key, "[]") ?: "[]"
        listCache[key]?.let { (cachedRaw, songs) ->
            if (cachedRaw == raw) return songs.toMutableList()
        }
        // JSON rusak (mis. penyimpanan lambat terputus daya) TIDAK
        // boleh meng-crashing aplikasi: daftar dianggap kosong.
        // Sebelumnya JSONArray(raw) di sini tanpa penjagaan.
        val out = mutableListOf<Song>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { out.add(Song.fromJson(it)) }
            }
        } catch (_: Exception) {
            out.clear()
        }
        listCache[key] = raw to out.toList()
        return out
    }

    @Synchronized
    private fun writeList(ctx: Context, key: String, songs: List<Song>) {
        val arr = JSONArray()
        songs.forEach { arr.put(it.toJson()) }
        val raw = arr.toString()
        prefs(ctx).edit().putString(key, raw).apply()
        listCache[key] = raw to songs.toList()
    }

    fun history(ctx: Context): List<Song> = readList(ctx, KEY_HISTORY)

    fun addToHistory(ctx: Context, song: Song) {
        // Saklar Pengaturan: "Ingat riwayat putar" mati = tidak dicatat.
        if (!rememberHistory(ctx)) return
        val list = readList(ctx, KEY_HISTORY)
        list.removeAll { it.id == song.id }
        list.add(0, song)
        writeList(ctx, KEY_HISTORY, list.take(MAX_HISTORY))
    }

    fun favorites(ctx: Context): List<Song> = readList(ctx, KEY_FAVORITES)

    fun isFavorite(ctx: Context, song: Song): Boolean =
        readList(ctx, KEY_FAVORITES).any { it.id == song.id }

    /** Returns true if the song is in the Playlist after the toggle. */
    fun toggleFavorite(ctx: Context, song: Song): Boolean =
        toggleFavoriteAt(ctx, song, System.currentTimeMillis())

    /** Toggle with an explicit add-time (used by migration/tests). */
    fun toggleFavoriteAt(ctx: Context, song: Song, addedAtMillis: Long): Boolean {
        val list = readList(ctx, KEY_FAVORITES)
        val addedAt = playlistAddedAt(ctx).toMutableMap()
        return if (list.any { it.id == song.id }) {
            list.removeAll { it.id == song.id }
            addedAt.remove(song.id)
            writeList(ctx, KEY_FAVORITES, list)
            writePlaylistAddedAt(ctx, addedAt)
            false
        } else {
            list.add(0, song)
            addedAt[song.id] = addedAtMillis
            writeList(ctx, KEY_FAVORITES, list)
            writePlaylistAddedAt(ctx, addedAt)
            true
        }
    }

    // ------------------------------------------------- playlist times

    /**
     * Add-time (epoch millis) per Playlist song id.
     *
     * MIGRATION: songs saved before timestamps existed get synthetic,
     * strictly increasing times that preserve the old meaning — the
     * stored list is newest-first, so the BOTTOM entry was added
     * first. Synthetic times start at 1 and stay far below any real
     * currentTimeMillis, so migrated songs always sort before songs
     * added after the update in "Pertama ditambahkan" order.
     */
    fun playlistAddedAt(ctx: Context): Map<String, Long> {
        val songs = readList(ctx, KEY_FAVORITES)
        val raw = prefs(ctx).getString(KEY_PLAYLIST_ADDED_AT, null)
        val map = mutableMapOf<String, Long>()
        if (raw != null) {
            try {
                val obj = org.json.JSONObject(raw)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    map[k] = obj.optLong(k)
                }
            } catch (_: Exception) {
            }
        }
        var changed = false
        // Drop times for songs no longer in the Playlist.
        val ids = songs.map { it.id }.toHashSet()
        val stale = map.keys.filter { it !in ids }
        if (stale.isNotEmpty()) {
            stale.forEach { map.remove(it) }
            changed = true
        }
        // Assign synthetic times to songs that lack one, oldest first:
        // walk the stored list from the bottom (earliest added) up.
        var nextSynthetic = (map.values.maxOrNull() ?: 0L) + 1
        for (i in songs.indices.reversed()) {
            val id = songs[i].id
            if (!map.containsKey(id)) {
                map[id] = nextSynthetic++
                changed = true
            }
        }
        if (changed) writePlaylistAddedAt(ctx, map)
        return map
    }

    private fun writePlaylistAddedAt(ctx: Context, map: Map<String, Long>) {
        val obj = org.json.JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        prefs(ctx).edit().putString(KEY_PLAYLIST_ADDED_AT, obj.toString()).apply()
    }

    // ------------------------------------------------ playlist order

    /** Persisted Playlist sort order. Default: Pertama ditambahkan. */
    fun playlistOrder(ctx: Context): PlaylistOrder =
        PlaylistOrder.fromName(prefs(ctx).getString(KEY_PLAYLIST_ORDER, null))

    fun setPlaylistOrder(ctx: Context, order: PlaylistOrder) {
        prefs(ctx).edit().putString(KEY_PLAYLIST_ORDER, order.name).apply()
    }

    /** Playlist songs in the currently selected display/play order. */
    fun playlistSorted(ctx: Context): List<Song> =
        PlaylistSorter.sort(favorites(ctx), playlistAddedAt(ctx), playlistOrder(ctx))

    // ---------------------------------------------------- home feed

    /** Last smart-home feed (cached so reopening the app is fast). */
    fun homeFeed(ctx: Context): List<Song> = readList(ctx, KEY_HOME_FEED)

    fun homeFeedSavedAt(ctx: Context): Long =
        prefs(ctx).getLong(KEY_HOME_FEED_AT, 0L)

    fun saveHomeFeed(ctx: Context, songs: List<Song>) {
        writeList(ctx, KEY_HOME_FEED, songs)
        prefs(ctx).edit().putLong(KEY_HOME_FEED_AT, System.currentTimeMillis()).apply()
    }

    // ------------------------------------------------------ next mode

    /** Persisted auto-next mode (Campur / Channel / Acak). Default Campur. */
    fun nextMode(ctx: Context): NextMode =
        NextMode.fromName(prefs(ctx).getString(KEY_NEXT_MODE, null))

    fun setNextMode(ctx: Context, mode: NextMode) {
        prefs(ctx).edit().putString(KEY_NEXT_MODE, mode.name).apply()
    }

    // ------------------------------------------------- search history

    @Synchronized
    fun searchHistory(ctx: Context): List<String> {
        val raw = prefs(ctx).getString(KEY_SEARCH_HISTORY, "[]") ?: "[]"
        searchHistoryCache?.let { (cachedRaw, terms) ->
            if (cachedRaw == raw) return terms
        }
        // Sama seperti readList: JSON rusak = kosong, bukan crash
        // (jalur ini berjalan pada setiap ketikan di kotak cari).
        val out = mutableListOf<String>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) out.add(arr.optString(i))
        } catch (_: Exception) {
            out.clear()
        }
        searchHistoryCache = raw to out.toList()
        return out
    }

    @Synchronized
    private fun writeSearchHistory(ctx: Context, terms: List<String>) {
        val arr = JSONArray()
        terms.forEach { arr.put(it) }
        val raw = arr.toString()
        prefs(ctx).edit().putString(KEY_SEARCH_HISTORY, raw).apply()
        searchHistoryCache = raw to terms.toList()
    }

    fun addSearchTerm(ctx: Context, term: String) {
        // Saklar Pengaturan: "Ingat riwayat pencarian" mati = tidak dicatat.
        if (!rememberSearch(ctx)) return
        writeSearchHistory(ctx, SearchHistory.add(searchHistory(ctx), term))
    }

    // ------------------------------------------------------ pengaturan

    fun rememberHistory(ctx: Context): Boolean =
        prefs(ctx).getBoolean(KEY_REMEMBER_HISTORY, true)

    fun setRememberHistory(ctx: Context, value: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_REMEMBER_HISTORY, value).apply()
    }

    fun rememberSearch(ctx: Context): Boolean =
        prefs(ctx).getBoolean(KEY_REMEMBER_SEARCH, true)

    fun setRememberSearch(ctx: Context, value: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_REMEMBER_SEARCH, value).apply()
    }

    fun rememberPosition(ctx: Context): Boolean =
        prefs(ctx).getBoolean(KEY_REMEMBER_POSITION, true)

    fun setRememberPosition(ctx: Context, value: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_REMEMBER_POSITION, value).apply()
    }

    /** Kualitas Streaming pilihan pengguna (wajib dari Lutfi). Bawaan: Menengah. */
    fun streamingQuality(ctx: Context): StreamingQuality =
        StreamingQuality.fromName(prefs(ctx).getString(KEY_STREAM_QUALITY, null))

    fun setStreamingQuality(ctx: Context, quality: StreamingQuality) {
        prefs(ctx).edit().putString(KEY_STREAM_QUALITY, quality.name).apply()
        // Terapkan seketika ke pemilih format streaming.
        YoutubeRepository.streamingQuality = quality
    }

    fun downloadFolder(ctx: Context): DownloadFolder =
        DownloadFolder.fromName(prefs(ctx).getString(KEY_DOWNLOAD_FOLDER, null))

    fun setDownloadFolder(ctx: Context, folder: DownloadFolder) {
        prefs(ctx).edit().putString(KEY_DOWNLOAD_FOLDER, folder.name).apply()
    }

    fun accentColor(ctx: Context): AccentColor =
        AccentColor.fromName(prefs(ctx).getString(KEY_ACCENT_COLOR, null))

    fun setAccentColor(ctx: Context, color: AccentColor) {
        prefs(ctx).edit().putString(KEY_ACCENT_COLOR, color.name).apply()
    }

    fun textSize(ctx: Context): TextSize =
        TextSize.fromName(prefs(ctx).getString(KEY_TEXT_SIZE, null))

    fun setTextSize(ctx: Context, size: TextSize) {
        prefs(ctx).edit().putString(KEY_TEXT_SIZE, size.name).apply()
    }

    // ------------------------------------------------ posisi terakhir

    private fun readPositions(ctx: Context): MutableMap<String, Long> {
        val map = mutableMapOf<String, Long>()
        val raw = prefs(ctx).getString(KEY_POSITIONS, null) ?: return map
        try {
            val obj = org.json.JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                map[k] = obj.optLong(k)
            }
        } catch (_: Exception) {
        }
        return map
    }

    /** Simpan posisi putar terakhir (tidak melakukan apa-apa bila saklar ingat posisi mati). */
    fun saveLastPosition(ctx: Context, songId: String, positionMs: Long) {
        if (!rememberPosition(ctx)) return
        if (positionMs <= 0) return
        val map = readPositions(ctx)
        map[songId] = positionMs
        val obj = org.json.JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        prefs(ctx).edit().putString(KEY_POSITIONS, obj.toString()).apply()
    }

    /** Posisi terakhir untuk dilanjutkan; 0 bila tidak ada / saklar mati. */
    fun lastPosition(ctx: Context, songId: String): Long {
        if (!rememberPosition(ctx)) return 0L
        return readPositions(ctx)[songId] ?: 0L
    }

    fun clearLastPosition(ctx: Context, songId: String) {
        val map = readPositions(ctx)
        if (map.remove(songId) != null) {
            val obj = org.json.JSONObject()
            map.forEach { (k, v) -> obj.put(k, v) }
            prefs(ctx).edit().putString(KEY_POSITIONS, obj.toString()).apply()
        }
    }

    fun removeSearchTerm(ctx: Context, term: String) {
        writeSearchHistory(ctx, SearchHistory.remove(searchHistory(ctx), term))
    }

    fun clearSearchHistory(ctx: Context) {
        writeSearchHistory(ctx, emptyList())
    }
}
