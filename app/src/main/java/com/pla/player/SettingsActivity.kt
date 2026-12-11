package com.pla.player

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.app.AlertDialog
import android.widget.Button
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.TextView

/**
 * Halaman Pengaturan (item ke-4 di bilah navigasi bawah):
 *  - Mengingat data ketika memutar (3 saklar yang benar-benar bekerja)
 *  - Kualitas Streaming: Rendah / Menengah / Tinggi (WAJIB dari Lutfi)
 *  - Folder Unduhan
 *  - Warna Keseluruhan
 *  - Ukuran Teks Keseluruhan
 * Semua pilihan daftar vertikal satu per baris, tersimpan di Store,
 * dan perubahan langsung mengubah perilaku aplikasi.
 */
class SettingsActivity : PlaBaseActivity() {

    private lateinit var statusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        statusText = findViewById(R.id.settingsStatus)
        statusText.text = "Atur aplikasi di halaman ini. Semua pilihan langsung tersimpan."

        val switchHistory = findViewById<Switch>(R.id.switchHistory)
        val switchSearch = findViewById<Switch>(R.id.switchSearch)
        val switchPosition = findViewById<Switch>(R.id.switchPosition)
        switchHistory.isChecked = Store.rememberHistory(this)
        switchSearch.isChecked = Store.rememberSearch(this)
        switchPosition.isChecked = Store.rememberPosition(this)
        switchHistory.setOnCheckedChangeListener { _, checked ->
            Store.setRememberHistory(this, checked)
            statusText.text = if (checked) "Ingat riwayat putar: hidup." else "Ingat riwayat putar: mati. Lagu yang diputar tidak dicatat ke Riwayat."
        }
        switchSearch.setOnCheckedChangeListener { _, checked ->
            Store.setRememberSearch(this, checked)
            statusText.text = if (checked) "Ingat riwayat pencarian: hidup." else "Ingat riwayat pencarian: mati. Kata yang dicari tidak dicatat."
        }
        switchPosition.setOnCheckedChangeListener { _, checked ->
            Store.setRememberPosition(this, checked)
            statusText.text = if (checked) "Ingat posisi terakhir lagu: hidup." else "Ingat posisi terakhir lagu: mati. Lagu selalu mulai dari awal."
        }

        val qualityGroup = findViewById<RadioGroup>(R.id.qualityGroup)
        qualityGroup.check(
            when (Store.streamingQuality(this)) {
                StreamingQuality.RENDAH -> R.id.qualityLow
                StreamingQuality.MENENGAH -> R.id.qualityMid
                StreamingQuality.TINGGI -> R.id.qualityHigh
            }
        )
        qualityGroup.setOnCheckedChangeListener { _, checkedId ->
            val quality = when (checkedId) {
                R.id.qualityLow -> StreamingQuality.RENDAH
                R.id.qualityHigh -> StreamingQuality.TINGGI
                else -> StreamingQuality.MENENGAH
            }
            Store.setStreamingQuality(this, quality)
            statusText.text = "Kualitas streaming diganti: ${quality.label}."
        }

        val folderGroup = findViewById<RadioGroup>(R.id.folderGroup)
        folderGroup.check(
            when (Store.downloadFolder(this)) {
                DownloadFolder.DOWNLOADS -> R.id.folderDownloads
                DownloadFolder.MUSIC -> R.id.folderMusic
                DownloadFolder.APP -> R.id.folderApp
            }
        )
        folderGroup.setOnCheckedChangeListener { _, checkedId ->
            val folder = when (checkedId) {
                R.id.folderMusic -> DownloadFolder.MUSIC
                R.id.folderApp -> DownloadFolder.APP
                else -> DownloadFolder.DOWNLOADS
            }
            Store.setDownloadFolder(this, folder)
            statusText.text = "Folder unduhan diganti: ${folder.label}. Unduh Audio berikutnya masuk ke sana."
        }

        val colorGroup = findViewById<RadioGroup>(R.id.colorGroup)
        colorGroup.check(
            when (Store.accentColor(this)) {
                AccentColor.MERAH -> R.id.colorRed
                AccentColor.BIRU -> R.id.colorBlue
                AccentColor.HIJAU -> R.id.colorGreen
                AccentColor.UNGU -> R.id.colorPurple
                AccentColor.ORANYE -> R.id.colorOrange
            }
        )
        colorGroup.setOnCheckedChangeListener { _, checkedId ->
            val color = when (checkedId) {
                R.id.colorBlue -> AccentColor.BIRU
                R.id.colorGreen -> AccentColor.HIJAU
                R.id.colorPurple -> AccentColor.UNGU
                R.id.colorOrange -> AccentColor.ORANYE
                else -> AccentColor.MERAH
            }
            Store.setAccentColor(this, color)
            statusText.text = "Warna keseluruhan diganti: ${color.label}. Berlaku di seluruh aplikasi."
        }

        val textSizeGroup = findViewById<RadioGroup>(R.id.textSizeGroup)
        textSizeGroup.check(
            when (Store.textSize(this)) {
                TextSize.KECIL -> R.id.textSmall
                TextSize.SEDANG -> R.id.textMedium
                TextSize.BESAR -> R.id.textLarge
                TextSize.SANGAT_BESAR -> R.id.textXLarge
            }
        )
        textSizeGroup.setOnCheckedChangeListener { _, checkedId ->
            val size = when (checkedId) {
                R.id.textSmall -> TextSize.KECIL
                R.id.textLarge -> TextSize.BESAR
                R.id.textXLarge -> TextSize.SANGAT_BESAR
                else -> TextSize.SEDANG
            }
            if (size != Store.textSize(this)) {
                Store.setTextSize(this, size)
                statusText.text = "Ukuran teks diganti: ${size.label}."
                // Buat ulang halaman ini agar ukuran baru langsung terlihat.
                recreate()
            }
        }

        findViewById<Button>(R.id.dislikedButton).setOnClickListener { showDislikedList() }

        findViewById<View>(R.id.setNavHome).setOnClickListener { openMain("RESULTS") }
        findViewById<View>(R.id.setNavHistory).setOnClickListener { openMain("HISTORY") }
        findViewById<View>(R.id.setNavPlaylist).setOnClickListener { openMain("PLAYLIST") }
        findViewById<View>(R.id.setNavSettings).isSelected = true
    }

    private fun openMain(mode: String) {
        val intent = Intent(this, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_MODE, mode)
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(intent)
        finish()
    }

    /**
     * Daftar Lagu Tidak Disukai: jalan membatalkan tanda bila berubah
     * pikiran. Selama tanda ada, lagu benar-benar tidak tampil di
     * pencarian, Beranda, mood/kategori, lagu serupa, dan antrean.
     */
    private fun showDislikedList() {
        val songs = DislikedSongs.all(this)
        if (songs.isEmpty()) {
            statusText.text =
                "Belum ada lagu yang ditandai Tidak disukai. " +
                    "Tandai lewat tombol Tidak disukai di layar lagu atau menu titik tiga."
            return
        }
        val labels = songs.map { "${it.title} — ${it.channel}. Ketuk untuk membatalkan tanda." }
        AlertDialog.Builder(this)
            .setTitle("Lagu Tidak Disukai (${songs.size})")
            .setItems(labels.toTypedArray()) { _, which ->
                val song = songs[which]
                DislikedSongs.unmark(this, song)
                statusText.text =
                    "Tanda Tidak disukai dibatalkan: ${song.title}. Lagu ini boleh tampil lagi."
            }
            .setNegativeButton("Tutup", null)
            .show()
    }
}
