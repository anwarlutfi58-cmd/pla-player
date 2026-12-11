package com.pla.player

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import java.io.File

/**
 * Halaman Unduhan: rumah bagi lagu terunduh. Ketuk = putar OFFLINE dari
 * berkasnya (tanpa internet), titik tiga = hapus unduhan (berkas +
 * catatan). Unduhan yang belum selesai disebut jujur, tidak diputar.
 */
class DownloadsActivity : PlaBaseActivity() {

    private lateinit var statusText: TextView
    private lateinit var adapter: SongAdapter
    private lateinit var miniPlayer: View
    private lateinit var miniTitle: TextView
    private lateinit var miniThumb: ImageView
    private lateinit var miniPlayPause: ImageButton
    private var connection: PlayerConnection? = null
    private lateinit var coordinator: PlayerCoordinator

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_list)
        findViewById<TextView>(R.id.listTitle).text = "Unduhan"
        statusText = findViewById(R.id.listStatus)
        miniPlayer = findViewById(R.id.miniPlayer)
        miniTitle = findViewById(R.id.miniTitle)
        miniThumb = findViewById(R.id.miniThumb)
        miniPlayPause = findViewById(R.id.miniPlayPause)

        adapter = SongAdapter(
            items = emptyList(),
            onSongClick = { song -> playOffline(song) },
            onChannelClick = {},
            onMoreClick = { song -> showDownloadMenu(song) },
            onFavoriteClick = { song -> onFavoriteClicked(song) },
            isFavorite = { song -> Store.isInActivePlaylist(this, song) }
        )
        val list = findViewById<RecyclerView>(R.id.listItems)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter
        list.contentDescription = "Daftar lagu terunduh"

        coordinator = PlayerCoordinator(
            appContext = applicationContext,
            scope = lifecycleScope,
            onSongStarted = { song -> showMiniPlayer(song) },
            onStatus = { msg -> statusText.text = msg },
            onPlaybackStateChanged = { refreshPlayPauseIcon() },
            onNeedReconnect = { connection?.reconnect() }
        )
        connection = PlayerConnection(
            this,
            onConnected = { controller ->
                coordinator.attach(controller)
                QueueManager.current?.let { showMiniPlayer(it) }
                refreshPlayPauseIcon()
            },
            onFailed = { error -> coordinator.onServiceConnectionFailed(error) }
        )
        miniPlayPause.setOnClickListener { coordinator.togglePlayPause() }
        findViewById<ImageButton>(R.id.miniNext).setOnClickListener { coordinator.playNext() }
        miniPlayer.setOnClickListener {
            if (QueueManager.current != null) {
                startActivity(Intent(this, NowPlayingActivity::class.java))
            }
        }
        QueueManager.current?.let { showMiniPlayer(it) }
        showDownloads()
    }

    override fun onResume() {
        super.onResume()
        showDownloads()
    }

    private fun showDownloads() {
        val downloads = Store.downloads(this)
        adapter.submit(downloads.map { RowItem.SongRow(it.song) })
        val doneCount = downloads.count { it.done }
        statusText.text = when {
            downloads.isEmpty() ->
                "Belum ada unduhan. Unduh lagu dari menu titik tiga di baris lagu, " +
                    "nanti lagunya tersimpan di sini dan bisa diputar tanpa internet."
            doneCount < downloads.size ->
                "Unduhan: ${downloads.size} lagu, $doneCount sudah selesai dan bisa diputar offline. " +
                    "Sisanya masih mengunduh."
            else ->
                "Unduhan: ${downloads.size} lagu, semuanya bisa diputar offline tanpa internet. " +
                    "Ketuk lagu untuk memutar, titik tiga untuk menghapus."
        }
    }

    private fun playOffline(song: Song) {
        val record = Store.downloads(this).firstOrNull { it.song.id == song.id }
        if (record == null || !record.done || record.localUri.isBlank()) {
            statusText.text =
                "Unduhan lagu ini belum selesai: ${song.title}. Tunggu sampai selesai, lalu ketuk lagi."
            return
        }
        val songs = Store.downloads(this).filter { it.done }.map { it.song }
        QueueManager.setQueue(songs, songs.indexOfFirst { it.id == song.id })
        coordinator.playLocal(song, record.localUri)
    }

    private fun showDownloadMenu(song: Song) {
        AlertDialog.Builder(this)
            .setTitle(song.title)
            .setItems(arrayOf("Putar Offline", "Hapus Unduhan")) { _, which ->
                when (which) {
                    0 -> playOffline(song)
                    1 -> deleteDownload(song)
                }
            }
            .show()
    }

    private fun deleteDownload(song: Song) {
        val removed = Store.removeDownload(this, song.id)
        var fileDeleted = false
        if (removed != null && removed.localUri.isNotBlank()) {
            fileDeleted = try {
                val uri = Uri.parse(removed.localUri)
                if (uri.scheme == "file") {
                    File(uri.path ?: "").delete()
                } else {
                    contentResolver.delete(uri, null, null) > 0
                }
            } catch (_: Exception) {
                false
            }
        }
        statusText.text = if (removed == null) {
            "Unduhan tidak ditemukan: ${song.title}"
        } else if (fileDeleted) {
            "Unduhan dihapus: ${song.title}. Berkasnya juga sudah dihapus."
        } else {
            "Catatan unduhan dihapus: ${song.title}. Berkasnya mungkin masih ada di folder Unduhan."
        }
        showDownloads()
    }

    private fun onFavoriteClicked(song: Song) {
        val now = Store.toggleActivePlaylist(this, song)
        val name = Store.activePlaylist(this).name
        statusText.text =
            if (now) "Ditambahkan ke Playlist $name: ${song.title}"
            else "Dihapus dari Playlist $name: ${song.title}"
        adapter.refreshSong(song)
    }

    private fun showMiniPlayer(song: Song) {
        miniPlayer.visibility = View.VISIBLE
        miniTitle.text = "${song.title} — ${song.channel}"
        miniPlayer.contentDescription =
            "Mini player. Sedang diputar: ${song.title}, oleh ${song.channel}. Ketuk dua kali untuk membuka layar lagu penuh."
        if (song.thumbnailUrl.isNotBlank()) miniThumb.load(song.thumbnailUrl) { crossfade(false) }
        refreshPlayPauseIcon()
    }

    private fun refreshPlayPauseIcon() {
        val playing = coordinator.isPlaying()
        miniPlayPause.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        miniPlayPause.contentDescription = if (playing) getString(R.string.pause) else getString(R.string.play)
    }

    override fun onDestroy() {
        connection?.release()
        connection = null
        super.onDestroy()
    }
}
