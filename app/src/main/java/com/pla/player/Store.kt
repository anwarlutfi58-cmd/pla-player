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
    private const val KEY_REPEAT_MODE = "repeat_mode"
    private const val KEY_PLAYBACK_SPEED = "playback_speed"
    private const val KEY_PLAYLISTS = "playlists_v2"
    private const val KEY_ACTIVE_PLAYLIST = "active_playlist_id"
    private const val KEY_DOWNLOADS = "downloads"
    private const val KEY_QUEUE_STATE = "queue_state"
    private const val KEY_QUEUE_INDEX = "queue_state_index"
    private const val KEY_WANT_PLAYING = "want_playing"
    private const val KEY_DISLIKED = "disliked_songs"
    private const val MAX_HISTORY = 50

    /**
     * Keamanan data (2026-12-14): data peka — riwayat putar, riwayat
     * pencarian, posisi terakhir, cache Beranda, dan keadaan antrean —
     * disimpan di berkas prefs TERPISAH yang dikecualikan dari cadangan
     * Android (lihat res/xml/backup_rules.xml dan
     * data_extraction_rules.xml: hanya pla_player.xml yang dicadangkan).
     * Playlist, lagu tidak disukai, daftar unduhan, dan pengaturan tetap
     * di berkas utama supaya pemulihan ke HP baru tetap wajar.
     */
    private const val PRIVATE_PREFS = "pla_player_private"
    private val PRIVATE_KEYS = setOf(
        KEY_HISTORY, KEY_HOME_FEED, KEY_HOME_FEED_AT, KEY_SEARCH_HISTORY,
        KEY_POSITIONS, KEY_QUEUE_STATE, KEY_QUEUE_INDEX, KEY_WANT_PLAYING
    )

    /**
     * Pindahkan kunci peka dari berkas utama (data versi lama / hasil
     * pulihan cadangan lama) ke berkas privat, lalu hapus dari utama.
     * Diperiksa pada setiap akses: murah (peta di memori) dan memastikan
     * tidak ada data peka yang tertinggal di berkas yang dicadangkan.
     * Nilai yang sudah ada di berkas privat tidak ditimpa.
     */
    @Synchronized
    private fun ensurePrivateKeysMoved(ctx: Context) {
        try {
            val main = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val present = PRIVATE_KEYS.filter { main.contains(it) }
            if (present.isEmpty()) return
            val priv = ctx.getSharedPreferences(PRIVATE_PREFS, Context.MODE_PRIVATE)
            val edit = priv.edit()
            for (key in present) {
                if (priv.contains(key)) continue
                when (val value = main.all[key]) {
                    is String -> edit.putString(key, value)
                    is Boolean -> edit.putBoolean(key, value)
                    is Int -> edit.putInt(key, value)
                    is Long -> edit.putLong(key, value)
                    is Float -> edit.putFloat(key, value)
                }
            }
            edit.commit()
            val remove = main.edit()
            present.forEach { remove.remove(it) }
            remove.commit()
        } catch (_: Exception) {
            // Gagal pindah tidak boleh meng-crashing aplikasi; akses
            // berikutnya mencoba lagi.
        }
    }

    private fun prefs(ctx: Context): android.content.SharedPreferences {
        ensurePrivateKeysMoved(ctx)
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    private fun privatePrefs(ctx: Context): android.content.SharedPreferences {
        ensurePrivateKeysMoved(ctx)
        return ctx.getSharedPreferences(PRIVATE_PREFS, Context.MODE_PRIVATE)
    }

    /** Berkas yang benar untuk sebuah kunci daftar (peka = privat). */
    private fun prefsFor(ctx: Context, key: String) =
        if (key in PRIVATE_KEYS) privatePrefs(ctx) else prefs(ctx)

    /**
     * Cache hasil parse per kunci (perbaikan A10s 2026-12-11).
     * Sebelumnya [isFavorite] mem-parse ULANG seluruh JSON Playlist
     * untuk SETIAP baris daftar yang digambar, dan riwayat pencarian
     * di-parse ulang pada SETIAP ketikan — semua di thread utama HP
     * RAM 2 GB berpenyimpanan lambat. Sekarang parse hanya terjadi
     * bila teks tersimpan benar-benar berubah.
     */
    private val listCache = mutableMapOf<String, Pair<String, List<Song>>>()
    private var playlistsCache: Pair<String, List<NamedPlaylist>>? = null
    private var searchHistoryCache: Pair<String, List<String>>? = null

    @Synchronized
    private fun readList(ctx: Context, key: String): MutableList<Song> {
        val raw = prefsFor(ctx, key).getString(key, "[]") ?: "[]"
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
        prefsFor(ctx, key).edit().putString(key, raw).apply()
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
            syncFirstPlaylist(ctx, list, addedAt)
            false
        } else {
            list.add(0, song)
            addedAt[song.id] = addedAtMillis
            writeList(ctx, KEY_FAVORITES, list)
            writePlaylistAddedAt(ctx, addedAt)
            syncFirstPlaylist(ctx, list, addedAt)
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
        privatePrefs(ctx).getLong(KEY_HOME_FEED_AT, 0L)

    fun saveHomeFeed(ctx: Context, songs: List<Song>) {
        writeList(ctx, KEY_HOME_FEED, songs)
        privatePrefs(ctx).edit().putLong(KEY_HOME_FEED_AT, System.currentTimeMillis()).apply()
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
        val raw = privatePrefs(ctx).getString(KEY_SEARCH_HISTORY, "[]") ?: "[]"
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
        privatePrefs(ctx).edit().putString(KEY_SEARCH_HISTORY, raw).apply()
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
        val raw = privatePrefs(ctx).getString(KEY_POSITIONS, null) ?: return map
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
        privatePrefs(ctx).edit().putString(KEY_POSITIONS, obj.toString()).apply()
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
            privatePrefs(ctx).edit().putString(KEY_POSITIONS, obj.toString()).apply()
        }
    }


    /** Samakan playlist pertama dengan kunci lama sesudah toggle hati. */
    @Synchronized
    private fun syncFirstPlaylist(ctx: Context, songs: List<Song>, addedAt: Map<String, Long>) {
        if (prefs(ctx).getString(KEY_PLAYLISTS, null) == null) return
        val lists = playlists(ctx).toMutableList()
        if (lists.isEmpty()) return
        lists[0] = lists[0].copy(songs = songs.toList(), addedAt = addedAt.toMap())
        writePlaylists(ctx, lists)
    }

    // ------------------------------------------------ mode ulang & kecepatan

    fun repeatMode(ctx: Context): RepeatMode =
        RepeatMode.fromName(prefs(ctx).getString(KEY_REPEAT_MODE, null))

    fun setRepeatMode(ctx: Context, mode: RepeatMode) {
        prefs(ctx).edit().putString(KEY_REPEAT_MODE, mode.name).apply()
    }

    /** Kecepatan putar tersimpan (0,5x-2x). Bawaan 1x. */
    fun playbackSpeed(ctx: Context): Float =
        prefs(ctx).getFloat(KEY_PLAYBACK_SPEED, 1.0f).coerceIn(0.5f, 2.0f)

    fun setPlaybackSpeed(ctx: Context, speed: Float) {
        prefs(ctx).edit().putFloat(KEY_PLAYBACK_SPEED, speed.coerceIn(0.5f, 2.0f)).apply()
    }

    // ------------------------------------------------ playlist lebih dari satu

    /**
     * Playlist bernama. Playlist LAMA (kunci favorites) bermigrasi jadi
     * playlist pertama "Playlist Saya" — tidak ada lagu yang hilang, dan
     * kunci lama tetap dicerminkan dari playlist pertama supaya jalur
     * lama (hati, urutan, Beranda Cerdas) tidak berubah perilaku.
     */
    data class NamedPlaylist(
        val id: String,
        val name: String,
        val songs: List<Song>,
        val addedAt: Map<String, Long>
    )

    @Synchronized
    fun playlists(ctx: Context): List<NamedPlaylist> {
        val raw = prefs(ctx).getString(KEY_PLAYLISTS, null)
        // Cache parse: isInActivePlaylist dipanggil untuk SETIAP baris
        // daftar; mem-parse seluruh JSON playlist per baris adalah
        // churn memori/CPU di HP RAM kecil saat daftar digambar.
        if (raw != null) playlistsCache?.let { (cachedRaw, lists) ->
            if (cachedRaw == raw) return lists
        }
        if (raw != null) {
            try {
                val arr = JSONArray(raw)
                val out = mutableListOf<NamedPlaylist>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val songs = mutableListOf<Song>()
                    val songArr = o.optJSONArray("songs") ?: JSONArray()
                    for (j in 0 until songArr.length()) {
                        songArr.optJSONObject(j)?.let { songs.add(Song.fromJson(it)) }
                    }
                    val added = mutableMapOf<String, Long>()
                    val addedObj = o.optJSONObject("addedAt")
                    if (addedObj != null) {
                        val keys = addedObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            added[k] = addedObj.optLong(k)
                        }
                    }
                    out.add(
                        NamedPlaylist(
                            o.optString("id").ifBlank { "pl-$i" },
                            o.optString("name").ifBlank { "Playlist ${i + 1}" },
                            songs, added
                        )
                    )
                }
                if (out.isNotEmpty()) {
                    playlistsCache = raw to out.toList()
                    return out
                }
            } catch (_: Throwable) {
                // JSON rusak: jatuh ke migrasi dari kunci lama di bawah.
            }
        }
        val migrated = NamedPlaylist(
            id = "utama",
            name = "Playlist Saya",
            songs = readList(ctx, KEY_FAVORITES),
            addedAt = playlistAddedAt(ctx)
        )
        writePlaylists(ctx, listOf(migrated))
        return listOf(migrated)
    }

    @Synchronized
    private fun writePlaylists(ctx: Context, lists: List<NamedPlaylist>) {
        val arr = JSONArray()
        for (pl in lists) {
            val o = org.json.JSONObject()
            o.put("id", pl.id)
            o.put("name", pl.name)
            val songArr = JSONArray()
            pl.songs.forEach { songArr.put(it.toJson()) }
            o.put("songs", songArr)
            val addedObj = org.json.JSONObject()
            pl.addedAt.forEach { (k, v) -> addedObj.put(k, v) }
            o.put("addedAt", addedObj)
            arr.put(o)
        }
        val raw = arr.toString()
        prefs(ctx).edit().putString(KEY_PLAYLISTS, raw).apply()
        playlistsCache = raw to lists.toList()
        // Cerminkan playlist pertama ke kunci lama (jalur hati/urutan).
        lists.firstOrNull()?.let { first ->
            writeList(ctx, KEY_FAVORITES, first.songs)
            writePlaylistAddedAt(ctx, first.addedAt)
        }
    }

    fun activePlaylistId(ctx: Context): String {
        val lists = playlists(ctx)
        val saved = prefs(ctx).getString(KEY_ACTIVE_PLAYLIST, null)
        return lists.firstOrNull { it.id == saved }?.id ?: lists.first().id
    }

    fun setActivePlaylist(ctx: Context, id: String) {
        prefs(ctx).edit().putString(KEY_ACTIVE_PLAYLIST, id).apply()
    }

    fun activePlaylist(ctx: Context): NamedPlaylist =
        playlists(ctx).first { it.id == activePlaylistId(ctx) }

    /** Lagu playlist aktif dalam urutan tampil/putar terpilih. */
    fun activePlaylistSorted(ctx: Context): List<Song> {
        val pl = activePlaylist(ctx)
        return PlaylistSorter.sort(pl.songs, pl.addedAt, playlistOrder(ctx))
    }

    fun createPlaylist(ctx: Context, name: String): NamedPlaylist {
        val clean = name.trim().ifBlank { "Playlist Baru" }
        val lists = playlists(ctx).toMutableList()
        val created = NamedPlaylist(
            id = "pl-${System.currentTimeMillis()}",
            name = clean,
            songs = emptyList(),
            addedAt = emptyMap()
        )
        lists.add(created)
        writePlaylists(ctx, lists)
        setActivePlaylist(ctx, created.id)
        return created
    }

    fun renamePlaylist(ctx: Context, id: String, name: String): Boolean {
        val clean = name.trim()
        if (clean.isBlank()) return false
        val lists = playlists(ctx).map {
            if (it.id == id) it.copy(name = clean) else it
        }
        writePlaylists(ctx, lists)
        return true
    }

    /** Hapus playlist; playlist terakhir tidak bisa dihapus. */
    fun deletePlaylist(ctx: Context, id: String): Boolean {
        val lists = playlists(ctx)
        if (lists.size <= 1) return false
        val remaining = lists.filter { it.id != id }
        if (remaining.size == lists.size) return false
        writePlaylists(ctx, remaining)
        if (activePlaylistId(ctx) == id) setActivePlaylist(ctx, remaining.first().id)
        return true
    }

    /** Simpan lagu ke playlist pilihan. false bila sudah ada di sana. */
    @Synchronized
    fun addToPlaylist(ctx: Context, playlistId: String, song: Song): Boolean {
        var added = false
        val lists = playlists(ctx).map { pl ->
            if (pl.id != playlistId || pl.songs.any { it.id == song.id }) {
                pl
            } else {
                added = true
                pl.copy(
                    songs = listOf(song) + pl.songs,
                    addedAt = pl.addedAt + (song.id to System.currentTimeMillis())
                )
            }
        }
        if (added) writePlaylists(ctx, lists)
        return added
    }

    /** Hapus lagu dari playlist aktif (tombol hati di halaman Playlist). */
    @Synchronized
    fun removeFromActivePlaylist(ctx: Context, song: Song) {
        val activeId = activePlaylistId(ctx)
        val lists = playlists(ctx).map { pl ->
            if (pl.id != activeId) pl
            else pl.copy(
                songs = pl.songs.filter { it.id != song.id },
                addedAt = pl.addedAt - song.id
            )
        }
        writePlaylists(ctx, lists)
    }

    fun isInActivePlaylist(ctx: Context, song: Song): Boolean =
        activePlaylist(ctx).songs.any { it.id == song.id }

    /**
     * Tombol hati: simpan/hapus dari playlist AKTIF. Bila playlist aktif
     * adalah playlist pertama, jalur lama (favorites) yang dipakai
     * supaya semua cermin tetap sama. True = sekarang tersimpan.
     */
    @Synchronized
    fun toggleActivePlaylist(ctx: Context, song: Song): Boolean {
        val lists = playlists(ctx)
        val activeId = activePlaylistId(ctx)
        if (lists.firstOrNull()?.id == activeId) return toggleFavorite(ctx, song)
        return if (isInActivePlaylist(ctx, song)) {
            removeFromActivePlaylist(ctx, song)
            false
        } else {
            addToPlaylist(ctx, activeId, song)
        }
    }

    // ------------------------------------------------------------ unduhan

    /** Satu unduhan tercatat: lagunya, berkasnya, dan status selesainya. */
    data class DownloadedSong(
        val song: Song,
        val fileName: String,
        val downloadId: Long,
        val localUri: String,
        val done: Boolean
    )

    @Synchronized
    fun downloads(ctx: Context): List<DownloadedSong> {
        val raw = prefs(ctx).getString(KEY_DOWNLOADS, null) ?: return emptyList()
        val out = mutableListOf<DownloadedSong>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val songObj = o.optJSONObject("song") ?: continue
                out.add(
                    DownloadedSong(
                        Song.fromJson(songObj),
                        o.optString("fileName"),
                        o.optLong("downloadId", -1L),
                        o.optString("localUri"),
                        o.optBoolean("done", false)
                    )
                )
            }
        } catch (_: Exception) {
            return emptyList()
        }
        return out
    }

    @Synchronized
    private fun writeDownloads(ctx: Context, list: List<DownloadedSong>) {
        val arr = JSONArray()
        for (d in list) {
            val o = org.json.JSONObject()
            o.put("song", d.song.toJson())
            o.put("fileName", d.fileName)
            o.put("downloadId", d.downloadId)
            o.put("localUri", d.localUri)
            o.put("done", d.done)
            arr.put(o)
        }
        prefs(ctx).edit().putString(KEY_DOWNLOADS, arr.toString()).apply()
    }

    /** Catat unduhan yang baru dimulai (satu catatan per lagu). */
    @Synchronized
    fun recordDownload(ctx: Context, song: Song, fileName: String, downloadId: Long) {
        val list = downloads(ctx).filter { it.song.id != song.id }.toMutableList()
        list.add(0, DownloadedSong(song, fileName, downloadId, "", done = false))
        writeDownloads(ctx, list)
    }

    /** Tandai unduhan selesai + alamat berkas lokalnya untuk putar offline. */
    @Synchronized
    fun markDownloadDone(ctx: Context, downloadId: Long, localUri: String) {
        val list = downloads(ctx).map {
            if (it.downloadId == downloadId) it.copy(localUri = localUri, done = true) else it
        }
        writeDownloads(ctx, list)
    }

    @Synchronized
    fun removeDownload(ctx: Context, songId: String): DownloadedSong? {
        val list = downloads(ctx)
        val removed = list.firstOrNull { it.song.id == songId } ?: return null
        writeDownloads(ctx, list.filter { it.song.id != songId })
        return removed
    }

    fun removeSearchTerm(ctx: Context, term: String) {
        writeSearchHistory(ctx, SearchHistory.remove(searchHistory(ctx), term))
    }

    fun clearSearchHistory(ctx: Context) {
        writeSearchHistory(ctx, emptyList())
    }

    /**
     * Keadaan antrean terakhir + niat memutar, disimpan supaya
     * pemutaran latar bisa HIDUP LAGI bila proses aplikasi dibunuh
     * sistem/HP sesudah aplikasi dihapus dari daftar aplikasi
     * terakhir (laporan Lutfi 2026-12-12: lagu mati sendiri sesudah
     * beberapa lagu di latar, notifikasi ikut hilang). Tanpa ini,
     * service yang hidup lagi tidak tahu lagu apa yang harus jalan.
     * Yang disimpan dibatasi di sekitar lagu berjalan.
     */
    @Synchronized
    fun savePlaybackState(ctx: Context, songs: List<Song>, index: Int, wantPlaying: Boolean) {
        val from = (index - 10).coerceAtLeast(0)
        val window = songs.drop(from).take(61)
        writeList(ctx, KEY_QUEUE_STATE, window)
        privatePrefs(ctx).edit()
            .putInt(KEY_QUEUE_INDEX, (index - from).coerceAtLeast(0))
            .putBoolean(KEY_WANT_PLAYING, wantPlaying)
            .apply()
    }

    /** Antrean tersimpan + indeks lagu berjalan; kosong bila belum ada. */
    fun playbackQueue(ctx: Context): Pair<List<Song>, Int> {
        val songs = readList(ctx, KEY_QUEUE_STATE)
        val index = privatePrefs(ctx).getInt(KEY_QUEUE_INDEX, -1)
        return songs to if (index in songs.indices) index else -1
    }

    /** Pengguna terakhir memang ingin lagu berbunyi (bukan berhenti). */
    fun playbackWantPlaying(ctx: Context): Boolean =
        privatePrefs(ctx).getBoolean(KEY_WANT_PLAYING, false)

    /** Lagu Tidak Disukai: tersimpan permanen, tidak tampil lagi. */
    fun dislikedSongs(ctx: Context): List<Song> = readList(ctx, KEY_DISLIKED)

    @Synchronized
    fun addDisliked(ctx: Context, song: Song) {
        val list = readList(ctx, KEY_DISLIKED)
        if (list.none { it.id == song.id }) {
            list.add(0, song)
            writeList(ctx, KEY_DISLIKED, list)
        }
    }

    @Synchronized
    fun removeDisliked(ctx: Context, song: Song) {
        writeList(ctx, KEY_DISLIKED, readList(ctx, KEY_DISLIKED).filter { it.id != song.id })
    }
}
