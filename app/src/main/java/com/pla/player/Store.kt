package com.pla.player

import android.content.Context
import org.json.JSONArray

/** Persists play history and favorites (simple JSON in SharedPreferences). */
object Store {
    private const val PREFS = "pla_player"
    private const val KEY_HISTORY = "history"
    private const val KEY_FAVORITES = "favorites"
    private const val KEY_NEXT_MODE = "next_mode"
    private const val KEY_SEARCH_HISTORY = "search_history"
    private const val MAX_HISTORY = 50

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun readList(ctx: Context, key: String): MutableList<Song> {
        val raw = prefs(ctx).getString(key, "[]") ?: "[]"
        val arr = JSONArray(raw)
        val out = mutableListOf<Song>()
        for (i in 0 until arr.length()) out.add(Song.fromJson(arr.getJSONObject(i)))
        return out
    }

    private fun writeList(ctx: Context, key: String, songs: List<Song>) {
        val arr = JSONArray()
        songs.forEach { arr.put(it.toJson()) }
        prefs(ctx).edit().putString(key, arr.toString()).apply()
    }

    fun history(ctx: Context): List<Song> = readList(ctx, KEY_HISTORY)

    fun addToHistory(ctx: Context, song: Song) {
        val list = readList(ctx, KEY_HISTORY)
        list.removeAll { it.id == song.id }
        list.add(0, song)
        writeList(ctx, KEY_HISTORY, list.take(MAX_HISTORY))
    }

    fun favorites(ctx: Context): List<Song> = readList(ctx, KEY_FAVORITES)

    fun isFavorite(ctx: Context, song: Song): Boolean =
        readList(ctx, KEY_FAVORITES).any { it.id == song.id }

    /** Returns true if the song is a favorite after the toggle. */
    fun toggleFavorite(ctx: Context, song: Song): Boolean {
        val list = readList(ctx, KEY_FAVORITES)
        return if (list.any { it.id == song.id }) {
            list.removeAll { it.id == song.id }
            writeList(ctx, KEY_FAVORITES, list)
            false
        } else {
            list.add(0, song)
            writeList(ctx, KEY_FAVORITES, list)
            true
        }
    }

    // ------------------------------------------------------ next mode

    /** Persisted auto-next mode (Campur / Channel / Acak). Default Campur. */
    fun nextMode(ctx: Context): NextMode =
        NextMode.fromName(prefs(ctx).getString(KEY_NEXT_MODE, null))

    fun setNextMode(ctx: Context, mode: NextMode) {
        prefs(ctx).edit().putString(KEY_NEXT_MODE, mode.name).apply()
    }

    // ------------------------------------------------- search history

    fun searchHistory(ctx: Context): List<String> {
        val raw = prefs(ctx).getString(KEY_SEARCH_HISTORY, "[]") ?: "[]"
        val arr = JSONArray(raw)
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) out.add(arr.optString(i))
        return out
    }

    private fun writeSearchHistory(ctx: Context, terms: List<String>) {
        val arr = JSONArray()
        terms.forEach { arr.put(it) }
        prefs(ctx).edit().putString(KEY_SEARCH_HISTORY, arr.toString()).apply()
    }

    fun addSearchTerm(ctx: Context, term: String) {
        writeSearchHistory(ctx, SearchHistory.add(searchHistory(ctx), term))
    }

    fun removeSearchTerm(ctx: Context, term: String) {
        writeSearchHistory(ctx, SearchHistory.remove(searchHistory(ctx), term))
    }

    fun clearSearchHistory(ctx: Context) {
        writeSearchHistory(ctx, emptyList())
    }
}
