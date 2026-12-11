package com.pla.player

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.widget.EditText

/**
 * Menu titik-tiga lagu yang sama di semua halaman (standar profesional):
 * Bagikan, Putar Berikutnya, Tambah ke Antrean, Simpan ke Playlist
 * (pilih playlist-nya), Unduh Audio, dan Hapus dari Playlist bila lagu
 * ada di playlist aktif. Semua pilihan daftar vertikal satu per baris.
 */
object SongMenu {

    fun show(
        activity: Activity,
        song: Song,
        coordinator: PlayerCoordinator?,
        onStatus: (String) -> Unit,
        onDownload: (Song) -> Unit,
        onPlaylistChanged: () -> Unit = {},
        onDisliked: (Song) -> Unit = {}
    ) {
        val inActive = Store.isInActivePlaylist(activity, song)
        val items = mutableListOf(
            if (inActive) "Sukai, terpilih" else "Sukai",
            "Tidak disukai",
            "Bagikan",
            "Putar Berikutnya",
            "Tambah ke Antrean",
            "Simpan ke Playlist...",
            "Unduh Audio"
        )
        if (inActive) items.add("Hapus dari Playlist ${Store.activePlaylist(activity).name}")
        AlertDialog.Builder(activity)
            .setTitle(song.title)
            .setItems(items.toTypedArray()) { _, which ->
                when (items[which]) {
                    "Sukai", "Sukai, terpilih" -> {
                        // Sukai = tersimpan di Playlist aktif yang sama
                        // dengan tombol hati/Simpan ke Playlist.
                        val nowLiked = Store.toggleActivePlaylist(activity, song)
                        onStatus(
                            if (nowLiked) "Disukai dan disimpan ke Playlist " +
                                "${Store.activePlaylist(activity).name}: ${song.title}"
                            else "Sukai dibatalkan, dihapus dari Playlist: ${song.title}"
                        )
                        onPlaylistChanged()
                    }
                    "Tidak disukai" -> {
                        if (coordinator != null) {
                            coordinator.dislikeSong(song)
                        } else {
                            DislikedSongs.mark(activity, song)
                            QueueManager.removeById(song.id)
                            onStatus(
                                "Tidak disukai: ${song.title}. " +
                                    "Lagu ini tidak akan tampil lagi."
                            )
                        }
                        onDisliked(song)
                    }
                    "Bagikan" -> {
                        activity.startActivity(
                            Intent.createChooser(ShareHelper.shareIntent(song), "Bagikan lagu")
                        )
                        onStatus("Membagikan: ${song.title}")
                    }
                    "Putar Berikutnya" -> {
                        QueueManager.playNextInsert(song)
                        coordinator?.refreshPreparedNext()
                        onStatus("Akan diputar berikutnya: ${song.title}")
                    }
                    "Tambah ke Antrean" -> {
                        val added = QueueManager.appendToQueue(song)
                        if (added) coordinator?.refreshPreparedNext()
                        onStatus(
                            if (added) "Ditambahkan ke antrean: ${song.title}"
                            else "Lagu ini sudah ada di antrean: ${song.title}"
                        )
                    }
                    "Simpan ke Playlist..." ->
                        choosePlaylist(activity, song, onStatus, onPlaylistChanged)
                    "Unduh Audio" -> onDownload(song)
                    else -> {
                        Store.removeFromActivePlaylist(activity, song)
                        onStatus("Dihapus dari Playlist: ${song.title}")
                        onPlaylistChanged()
                    }
                }
            }
            .show()
    }

    /** Pilih playlist tujuan (daftar vertikal) atau buat playlist baru. */
    fun choosePlaylist(
        activity: Activity,
        song: Song,
        onStatus: (String) -> Unit,
        onPlaylistChanged: () -> Unit = {}
    ) {
        val lists = Store.playlists(activity)
        val names = lists.map { it.name } + "Buat Playlist Baru..."
        AlertDialog.Builder(activity)
            .setTitle("Simpan ke Playlist")
            .setItems(names.toTypedArray()) { _, which ->
                if (which == lists.size) {
                    promptNewPlaylist(activity) { name ->
                        val created = Store.createPlaylist(activity, name)
                        val added = Store.addToPlaylist(activity, created.id, song)
                        onStatus(
                            if (added) "Playlist ${created.name} dibuat, lagu disimpan: ${song.title}"
                            else "Lagu sudah ada di Playlist ${created.name}."
                        )
                        onPlaylistChanged()
                    }
                } else {
                    val target = lists[which]
                    val added = Store.addToPlaylist(activity, target.id, song)
                    onStatus(
                        if (added) "Disimpan ke Playlist ${target.name}: ${song.title}"
                        else "Lagu ini sudah ada di Playlist ${target.name}."
                    )
                    onPlaylistChanged()
                }
            }
            .show()
    }

    /** Dialog nama playlist baru (kolom teks berlabel jelas). */
    fun promptNewPlaylist(activity: Activity, onNamed: (String) -> Unit) {
        val input = EditText(activity).apply {
            hint = "Nama playlist"
            contentDescription = "Kolom nama playlist baru"
        }
        AlertDialog.Builder(activity)
            .setTitle("Buat Playlist Baru")
            .setView(input)
            .setPositiveButton("Buat") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotBlank()) onNamed(name)
            }
            .setNegativeButton("Batal", null)
            .show()
    }
}
