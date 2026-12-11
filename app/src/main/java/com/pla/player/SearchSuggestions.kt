package com.pla.player

import org.json.JSONArray

/** Satu baris saran pencarian: dari riwayat lokal atau saran online YouTube. */
data class SuggestionItem(val term: String, val fromHistory: Boolean) {
    fun announcement(): String =
        if (fromHistory) {
            "Pencarian sebelumnya: $term. Ketuk dua kali untuk mencari lagi."
        } else {
            "Saran pencarian: $term. Ketuk dua kali untuk mencari."
        }
}

/**
 * Parser balasan endpoint saran YouTube (suggestqueries), format JSONP:
 * window.google.ac.h(["dangdut",[["dangdut koplo",0,[512]],...],{...}])
 * Murni & bisa dites tanpa jaringan. Balasan rusak -> daftar kosong,
 * tidak pernah melempar (saran lokal tetap tampil).
 */
object SuggestionParser {
    fun parse(raw: String): List<String> {
        return try {
            val start = raw.indexOf('[')
            val end = raw.lastIndexOf(']')
            if (start < 0 || end <= start) return emptyList()
            val root = JSONArray(raw.substring(start, end + 1))
            val items = root.optJSONArray(1) ?: return emptyList()
            val out = mutableListOf<String>()
            for (i in 0 until items.length()) {
                val term = items.optJSONArray(i)?.optString(0)?.trim().orEmpty()
                if (term.isNotBlank()) out.add(term)
            }
            out.distinctBy { it.lowercase() }
        } catch (_: Exception) {
            emptyList()
        }
    }
}

/**
 * Gabungan saran seperti YouTube: riwayat lokal yang cocok tampil dulu
 * (dengan tombol hapus), lalu saran online; tanpa duplikat
 * (tidak peka huruf besar/kecil), dibatasi [MAX].
 */
object SuggestionMerger {
    const val MAX = 12

    fun merge(historyMatches: List<String>, online: List<String>): List<SuggestionItem> {
        val seen = HashSet<String>()
        val out = mutableListOf<SuggestionItem>()
        for (term in historyMatches) {
            val clean = term.trim()
            if (clean.isNotBlank() && seen.add(clean.lowercase())) {
                out.add(SuggestionItem(clean, fromHistory = true))
            }
        }
        for (term in online) {
            val clean = term.trim()
            if (clean.isNotBlank() && seen.add(clean.lowercase())) {
                out.add(SuggestionItem(clean, fromHistory = false))
            }
        }
        return out.take(MAX)
    }
}
