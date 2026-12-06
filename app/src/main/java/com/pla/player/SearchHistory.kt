package com.pla.player

/**
 * Pure search-history list logic (newest first, no duplicates,
 * capped) — unit-testable without Android. [Store] persists the list.
 */
object SearchHistory {
    const val MAX_ITEMS = 20

    /** Add [term] at the front; case-insensitive dedup; blank ignored. */
    fun add(list: List<String>, term: String): List<String> {
        val clean = term.trim()
        if (clean.isBlank()) return list
        val rest = list.filter { !it.equals(clean, ignoreCase = true) }
        return (listOf(clean) + rest).take(MAX_ITEMS)
    }

    fun remove(list: List<String>, term: String): List<String> =
        list.filter { !it.equals(term, ignoreCase = true) }

    /** Suggestions for the current typing: blank -> all; else matches. */
    fun filter(list: List<String>, typing: String): List<String> {
        val t = typing.trim()
        if (t.isBlank()) return list
        return list.filter { it.contains(t, ignoreCase = true) }
    }
}
