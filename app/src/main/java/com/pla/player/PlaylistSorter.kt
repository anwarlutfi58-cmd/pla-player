package com.pla.player

/**
 * Urutan tampilan & putar untuk halaman Playlist (dulu Favorit),
 * meniru playlist YouTube. Logika murni — tanpa Android — agar bisa
 * dites unit sepenuhnya.
 *
 * Pilihan urutan (permintaan Lutfi 2026-12-10):
 *  - [FIRST_ADDED] "Pertama ditambahkan": lagu yang paling dulu
 *    ditambahkan ke Playlist tampil & diputar lebih dulu, berdasarkan
 *    cap waktu penambahan.
 *  - [LAST_ADDED] "Terakhir ditambahkan": kebalikannya.
 *  - [NAME] "Nama": judul A–Z, tidak peka huruf besar/kecil.
 *
 * Lagu tanpa cap waktu (seharusnya tidak terjadi setelah migrasi
 * Store) diperlakukan sebagai paling lama (timestamp 0).
 */
enum class PlaylistOrder(val label: String) {
    FIRST_ADDED("Pertama ditambahkan"),
    LAST_ADDED("Terakhir ditambahkan"),
    NAME("Nama (A-Z)");

    companion object {
        fun fromName(name: String?): PlaylistOrder =
            values().firstOrNull { it.name == name } ?: FIRST_ADDED
    }
}

object PlaylistSorter {

    fun sort(
        songs: List<Song>,
        addedAt: Map<String, Long>,
        order: PlaylistOrder
    ): List<Song> = when (order) {
        // sortedBy / sortedByDescending are stable in Kotlin.
        PlaylistOrder.FIRST_ADDED -> songs.sortedBy { addedAt[it.id] ?: 0L }
        PlaylistOrder.LAST_ADDED -> songs.sortedByDescending { addedAt[it.id] ?: 0L }
        PlaylistOrder.NAME -> songs.sortedBy { it.title.lowercase() }
    }
}
