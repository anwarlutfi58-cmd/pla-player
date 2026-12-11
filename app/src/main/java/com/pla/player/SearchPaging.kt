package com.pla.player

/**
 * Satu halaman hasil pencarian. [continuationToken] non-null berarti
 * masih ada hasil lanjutan yang bisa dimuat saat daftar digulir ke
 * bawah (jalur utama InnerTube WEB). Sumber cadangan yang tidak
 * mendukung lanjutan mengembalikan token null — jujur, bukan pura-pura.
 */
data class SearchPage(
    val header: ChannelResult?,
    val songs: List<Song>,
    val continuationToken: String?
)

/** Logika murni pemuatan lanjutan hasil pencarian (bisa dites unit). */
object SearchPaging {

    /** Tambahkan halaman baru tanpa menduplikasi id yang sudah tampil. */
    fun appendUnique(existing: List<Song>, more: List<Song>): List<Song> {
        val known = existing.map { it.id }.toHashSet()
        val fresh = more.filter { known.add(it.id) }
        return if (fresh.isEmpty()) existing else existing + fresh
    }

    /**
     * Boleh memuat lanjutan? Hanya bila ada token, tidak sedang memuat,
     * dan posisi gulir sudah dekat ujung daftar (5 baris terakhir) —
     * mencegah muat ganda dan muat terlalu dini.
     */
    fun shouldLoadMore(
        hasToken: Boolean,
        loading: Boolean,
        lastVisibleIndex: Int,
        itemCount: Int
    ): Boolean =
        hasToken && !loading && itemCount > 0 && lastVisibleIndex >= itemCount - 5
}
