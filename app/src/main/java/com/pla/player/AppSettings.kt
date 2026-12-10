package com.pla.player

import android.graphics.Color

/** Folder tujuan "Unduh Audio" (halaman Pengaturan). */
enum class DownloadFolder(val label: String) {
    DOWNLOADS("Folder Unduhan"),
    MUSIC("Folder Musik"),
    APP("Folder Aplikasi");

    companion object {
        fun fromName(name: String?): DownloadFolder =
            values().firstOrNull { it.name == name } ?: DOWNLOADS
    }
}

/** Warna aksen keseluruhan aplikasi (halaman Pengaturan). */
enum class AccentColor(val label: String, val hex: String) {
    MERAH("Merah", "#FF0000"),
    BIRU("Biru", "#1E88E5"),
    HIJAU("Hijau", "#43A047"),
    UNGU("Ungu", "#8E24AA"),
    ORANYE("Oranye", "#FB8C00");

    val colorInt: Int get() = Color.parseColor(hex)

    companion object {
        fun fromName(name: String?): AccentColor =
            values().firstOrNull { it.name == name } ?: MERAH
    }
}

/** Ukuran teks keseluruhan aplikasi, sebagai fontScale konfigurasi. */
enum class TextSize(val label: String, val fontScale: Float) {
    KECIL("Kecil", 0.85f),
    SEDANG("Sedang", 1.0f),
    BESAR("Besar", 1.15f),
    SANGAT_BESAR("Sangat Besar", 1.3f);

    companion object {
        fun fromName(name: String?): TextSize =
            values().firstOrNull { it.name == name } ?: SEDANG
    }
}
