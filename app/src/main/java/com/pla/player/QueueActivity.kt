package com.pla.player

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load

/**
 * Halaman Antrean (standar profesional): antrean yang sedang berjalan,
 * ketuk lagu untuk melompat ke sana, menu titik-tiga untuk menghapus
 * dari antrean. Lagu yang sedang diputar disebut di status.
 */
class QueueActivity : PlaBaseActivity() {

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
        findViewById<TextView>(R.id.listTitle).text = "Antrean"
        statusText = findViewById(R.id.listStatus)
        miniPlayer = findViewById(R.id.miniPlayer)
        miniTitle = findViewById(R.id.miniTitle)
        miniThumb = findViewById(R.id.miniThumb)
        miniPlayPause = findViewById(R.id.miniPlayPause)

        adapter = SongAdapter(
            items = emptyList(),
            onSongClick = { song ->
                val index = QueueManager.queue.indexOfFirst { it.id == song.id }
                if (index >= 0) coordinator.playIndex(index)
            },
            onChannelClick = {},
            onMoreClick = { song -> showQueueMenu(song) },
            onFavoriteClick = { song -> onFavoriteClicked(song) },
            isFavorite = { song -> Store.isInActivePlaylist(this, song) }
        )
        val list = findViewById<RecyclerView>(R.id.listItems)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter
        list.contentDescription = "Daftar antrean lagu"

        coordinator = PlayerCoordinator(
            appContext = applicationContext,
            scope = lifecycleScope,
            onSongStarted = { song -> showMiniPlayer(song); showQueue() },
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
        showQueue()
    }

    private fun showQueue() {
        val queue = QueueManager.queue
        adapter.submit(queue.map { RowItem.SongRow(it) })
        val current = QueueManager.current
        statusText.text = when {
            queue.isEmpty() ->
                "Antrean masih kosong. Cari dan putar lagu dulu, antreannya muncul di sini."
            current != null ->
                "Antrean: ${queue.size} lagu. Sedang diputar nomor ${QueueManager.currentIndex + 1}: " +
                    "${current.title}. Ketuk lagu untuk melompat, titik tiga untuk menghapus dari antrean."
            else -> "Antrean: ${queue.size} lagu. Ketuk satu lagu untuk memutar."
        }
    }

    private fun showQueueMenu(song: Song) {
        AlertDialog.Builder(this)
            .setTitle(song.title)
            .setItems(arrayOf("Putar Sekarang", "Hapus dari Antrean")) { _, which ->
                when (which) {
                    0 -> {
                        val index = QueueManager.queue.indexOfFirst { it.id == song.id }
                        if (index >= 0) coordinator.playIndex(index)
                    }
                    1 -> {
                        val index = QueueManager.queue.indexOfFirst { it.id == song.id }
                        val removed = if (index >= 0) QueueManager.removeAt(index) else null
                        if (removed != null) {
                            coordinator.refreshPreparedNext()
                            statusText.text = "Dihapus dari antrean: ${removed.title}"
                            showQueue()
                        }
                    }
                }
            }
            .show()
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
