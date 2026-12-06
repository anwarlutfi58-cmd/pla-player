package com.pla.player

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Home screen, YouTube / YT Music pattern: search on top, song list with
 * small thumbnails, mini player bar at the bottom while a song plays.
 */
class MainActivity : AppCompatActivity() {

    private enum class Mode { RESULTS, HISTORY, FAVORITES }

    private lateinit var searchInput: EditText
    private lateinit var statusText: TextView
    private lateinit var loadingBar: ProgressBar
    private lateinit var miniPlayer: View
    private lateinit var miniTitle: TextView
    private lateinit var miniThumb: ImageView
    private lateinit var miniPlayPause: ImageButton

    private lateinit var adapter: SongAdapter
    private var connection: PlayerConnection? = null
    private lateinit var coordinator: PlayerCoordinator
    private var mode: Mode = Mode.RESULTS
    private var lastResults: List<Song> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        searchInput = findViewById(R.id.searchInput)
        statusText = findViewById(R.id.statusText)
        loadingBar = findViewById(R.id.loadingBar)
        miniPlayer = findViewById(R.id.miniPlayer)
        miniTitle = findViewById(R.id.miniTitle)
        miniThumb = findViewById(R.id.miniThumb)
        miniPlayPause = findViewById(R.id.miniPlayPause)

        adapter = SongAdapter(emptyList()) { index -> onSongClicked(index) }
        val list = findViewById<RecyclerView>(R.id.songList)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter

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
        requestNotificationPermissionIfNeeded()

        findViewById<Button>(R.id.searchButton).setOnClickListener { doSearch() }
        searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                doSearch(); true
            } else false
        }
        // Bottom navigation (pola YouTube) — menggantikan deretan tombol
        // tab lama di atas. Fungsi halamannya sama persis.
        findViewById<View>(R.id.navHome).setOnClickListener { showMode(Mode.RESULTS) }
        findViewById<View>(R.id.navHistory).setOnClickListener { showMode(Mode.HISTORY) }
        findViewById<View>(R.id.navFavorites).setOnClickListener { showMode(Mode.FAVORITES) }
        updateNavSelection()

        miniPlayPause.setOnClickListener { coordinator.togglePlayPause() }
        findViewById<ImageButton>(R.id.miniNext).setOnClickListener { coordinator.playNext() }
        miniPlayer.setOnClickListener {
            if (QueueManager.current != null) {
                startActivity(Intent(this, NowPlayingActivity::class.java))
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Refresh history/favorites if returning from Now Playing.
        if (mode != Mode.RESULTS) showMode(mode)
        QueueManager.current?.let { showMiniPlayer(it) }
        refreshPlayPauseIcon()
    }

    /**
     * Mark the active bottom-navigation item as selected (TalkBack
     * announces the selected state) and highlight its icon + label;
     * inactive items go back to grey.
     */
    private fun updateNavSelection() {
        val activeColor = android.graphics.Color.WHITE
        val inactiveColor = android.graphics.Color.parseColor("#AAAAAA")
        val items = listOf(
            Triple(R.id.navHome, R.id.navHomeIcon to R.id.navHomeLabel, mode == Mode.RESULTS),
            Triple(R.id.navHistory, R.id.navHistoryIcon to R.id.navHistoryLabel, mode == Mode.HISTORY),
            Triple(R.id.navFavorites, R.id.navFavoritesIcon to R.id.navFavoritesLabel, mode == Mode.FAVORITES)
        )
        for ((itemId, iconLabel, active) in items) {
            val item = findViewById<View>(itemId)
            item.isSelected = active
            val color = if (active) activeColor else inactiveColor
            findViewById<ImageView>(iconLabel.first).setColorFilter(color)
            findViewById<TextView>(iconLabel.second).setTextColor(color)
        }
    }

    private fun showMode(newMode: Mode) {
        mode = newMode
        updateNavSelection()
        val songs = when (newMode) {
            Mode.RESULTS -> lastResults
            Mode.HISTORY -> Store.history(this)
            Mode.FAVORITES -> Store.favorites(this)
        }
        QueueManager.setQueue(songs, QueueManager.current?.let { cur -> songs.indexOfFirst { it.id == cur.id } } ?: -1)
        adapter.submit(songs)
        statusText.text = when (newMode) {
            Mode.RESULTS -> if (songs.isEmpty()) getString(R.string.status_ready) else "Hasil pencarian: ${songs.size} lagu."
            Mode.HISTORY -> if (songs.isEmpty()) "Riwayat putar masih kosong." else "Riwayat putar: ${songs.size} lagu."
            Mode.FAVORITES -> if (songs.isEmpty()) "Belum ada lagu favorit." else "Lagu favorit: ${songs.size} lagu."
        }
    }

    /** Hide the soft keyboard and drop focus from the search field. */
    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(searchInput.windowToken, 0)
        searchInput.clearFocus()
    }

    private fun doSearch() {
        val query = searchInput.text.toString().trim()
        // Keyboard must disappear as soon as a search starts — both when
        // the CARI button is tapped and on IME_ACTION_SEARCH — and stay
        // hidden after results are shown (focus is cleared).
        hideKeyboard()
        if (query.isBlank()) {
            statusText.text = "Ketik dulu judul lagu yang mau dicari."
            return
        }
        loadingBar.visibility = View.VISIBLE
        statusText.text = "Mencari lagu: $query"
        lifecycleScope.launch {
            try {
                val results = withContext(Dispatchers.IO) { YoutubeRepository.search(query) }
                lastResults = results
                mode = Mode.RESULTS
                updateNavSelection()
                QueueManager.setQueue(results)
                adapter.submit(results)
                statusText.text =
                    if (results.isEmpty()) "Pencarian gagal dari semua sumber. Periksa internet lalu coba lagi."
                    else "Ditemukan ${results.size} lagu. Pilih satu untuk memutar."
            } catch (e: SearchFailedException) {
                // Honest total-failure message (with short per-source
                // detail) — never disguised as "Tidak ada hasil".
                statusText.text = e.message
            } catch (e: Exception) {
                statusText.text = "Pencarian gagal dari semua sumber. Periksa internet lalu coba lagi. (${e.message ?: "kesalahan tidak diketahui"})"
            } finally {
                loadingBar.visibility = View.GONE
            }
        }
    }

    private fun onSongClicked(index: Int) {
        if (index !in adapter.currentSongs().indices) return
        // Ensure the queue matches what is on screen before playing.
        if (QueueManager.queue !== adapter.currentSongs()) {
            QueueManager.setQueue(adapter.currentSongs())
        }
        coordinator.playIndex(index)
    }

    private fun showMiniPlayer(song: Song) {
        miniPlayer.visibility = View.VISIBLE
        miniTitle.text = "${song.title} — ${song.channel}"
        miniPlayer.contentDescription =
            "Mini player. Sedang diputar: ${song.title}, oleh ${song.channel}. Ketuk dua kali untuk membuka layar lagu penuh."
        if (song.thumbnailUrl.isNotBlank()) miniThumb.load(song.thumbnailUrl)
        refreshPlayPauseIcon()
    }

    private fun refreshPlayPauseIcon() {
        val playing = coordinator.isPlaying()
        miniPlayPause.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        miniPlayPause.contentDescription = if (playing) getString(R.string.pause) else getString(R.string.play)
    }

    /**
     * Android 13+ needs a runtime grant for the media playback
     * notification. Asked once, with the standard system dialog (fully
     * TalkBack-operable); playback itself does not depend on the answer.
     */
    private fun requestNotificationPermissionIfNeeded() {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
                REQUEST_POST_NOTIFICATIONS
            )
        }
    }

    companion object {
        private const val REQUEST_POST_NOTIFICATIONS = 1001
    }

    override fun onDestroy() {
        connection?.release()
        connection = null
        super.onDestroy()
    }
}
