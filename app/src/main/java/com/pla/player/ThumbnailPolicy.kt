package com.pla.player

/**
 * Pemilih ukuran thumbnail (perbaikan A10s 2026-12-11).
 *
 * Sebelumnya kode selalu mengambil thumbnail TERBESAR dari daftar
 * YouTube (elemen terakhir, bisa 1280x720) untuk gambar daftar yang
 * hanya tampil 72x54dp. Coil memang mengecilkan bitmap hasil decode,
 * tetapi berkas besar tetap diunduh dan di-decode di HP RAM 2 GB,
 * berulang untuk tiap baris daftar. Sekarang dipilih thumbnail
 * TERKECIL yang masih cukup tajam untuk layar lagu penuh (lebar
 * target 320px); bila semua lebih kecil, ambil yang terbesar.
 * Logika murni, dites unit.
 */
object ThumbnailPolicy {

    const val TARGET_WIDTH_PX = 320

    /**
     * Indeks thumbnail pilihan dari daftar lebar (px; 0 = tidak
     * diketahui). Daftar kosong -> -1. Semua lebar tak diketahui ->
     * elemen terakhir (perilaku lama, biasanya terbesar).
     */
    fun pickIndex(widths: List<Int>, targetWidth: Int = TARGET_WIDTH_PX): Int {
        if (widths.isEmpty()) return -1
        val known = widths.indices.filter { widths[it] > 0 }
        if (known.isEmpty()) return widths.lastIndex
        val enough = known.filter { widths[it] >= targetWidth }
        return if (enough.isNotEmpty()) {
            enough.minByOrNull { widths[it] } ?: known.last()
        } else {
            known.maxByOrNull { widths[it] } ?: known.last()
        }
    }
}
