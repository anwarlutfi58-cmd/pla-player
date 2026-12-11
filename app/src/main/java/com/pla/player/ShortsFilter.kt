package com.pla.player

/**
 * Saringan video pendek/Shorts (permintaan Lutfi 2026-12-12:
 * "untuk yang video pendek atau shoot itu jangan masuk").
 *
 * Aturan yang dinyatakan terus terang:
 *  1. Penanda eksplisit Shorts dari sumber: URL /shorts/, judul
 *     mengandung #shorts, atau penanda reelWatchEndpoint/
 *     shortsLockupViewModel di data InnerTube (diperiksa parser).
 *  2. Durasi 1-60 detik dianggap video pendek dan dibuang.
 *     Lagu sah di bawah 1 menit (jingle/intro) ikut terbuang —
 *     itu harga yang disengaja supaya Shorts tidak masuk.
 *  3. Durasi tidak diketahui (0) TIDAK dibuang hanya karena durasi,
 *     dan lagu 61 detik ke atas selalu lolos saringan durasi —
 *     lagu pendek yang sah (2-3 menit) tidak ikut terbuang.
 *     Shorts 61-180 detik tanpa penanda eksplisit bisa lolos;
 *     penanda eksplisit di parser menutup sebagian besar celah itu.
 */
object ShortsFilter {
    const val MAX_SHORT_SECONDS = 60L

    fun isShort(song: Song): Boolean {
        if (song.pageUrl.contains("/shorts/", ignoreCase = true)) return true
        if (song.title.contains("#shorts", ignoreCase = true)) return true
        if (song.durationSeconds in 1..MAX_SHORT_SECONDS) return true
        return false
    }

    /** Buang Shorts; urutan lagu lain dipertahankan. */
    fun filter(songs: List<Song>): List<Song> = songs.filterNot { isShort(it) }

    /**
     * Penanda eksplisit Shorts di potongan JSON InnerTube mentah
     * (reelWatchEndpoint = endpoint pemutar Shorts;
     * shortsLockupViewModel = kartu Shorts halaman channel).
     */
    fun hasExplicitShortsMarker(rawJson: String): Boolean =
        rawJson.contains("reelWatchEndpoint") ||
            rawJson.contains("shortsLockupViewModel") ||
            rawJson.contains("reelItemRenderer")
}
