package com.pla.player

/**
 * Pilihan mood musik + kategori di Beranda (permintaan Lutfi
 * 2026-12-12): saran berkumpul menurut mood, ada juga Berita dan
 * kategori lain. Tiap kategori adalah kata kunci pencarian terkurasi
 * yang datanya benar-benar diambil dari sumber pencarian aplikasi —
 * bukan kategori kosong/pajangan. Hasilnya tetap tersaring Shorts
 * dan lagu Tidak Disukai lewat YoutubeRepository.
 */
object MoodCategories {

    data class Category(val label: String, val query: String, val isMood: Boolean)

    /** Label jalan kembali ke Beranda Cerdas biasa. */
    const val HOME_LABEL = "Saran Beranda (biasa)"

    val categories: List<Category> = listOf(
        Category("Mood Santai", "lagu santai akustik indonesia", isMood = true),
        Category("Mood Semangat", "lagu semangat pagi indonesia", isMood = true),
        Category("Mood Bahagia", "lagu bahagia ceria indonesia", isMood = true),
        Category("Mood Sedih", "lagu sedih galau indonesia", isMood = true),
        Category("Mood Fokus", "musik fokus belajar instrumental", isMood = true),
        Category("Mood Tidur dan Relaksasi", "musik relaksasi tidur tenang", isMood = true),
        Category("Berita", "berita terbaru hari ini indonesia", isMood = false),
        Category("Dangdut", "dangdut koplo terbaru", isMood = false),
        Category("Pop Indonesia", "lagu pop indonesia terbaru", isMood = false),
        Category("Religi dan Sholawat", "sholawat religi terbaru", isMood = false),
        Category("Lagu Anak", "lagu anak indonesia", isMood = false),
        Category("Campursari dan Jawa", "campursari lagu jawa", isMood = false)
    )

    /** Daftar vertikal untuk dialog: jalan pulang dulu, lalu kategori. */
    fun dialogLabels(): List<String> = listOf(HOME_LABEL) + categories.map { it.label }
}
