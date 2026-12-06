package com.pla.player

import android.app.AlertDialog
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.Cursor
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Home screen, YouTube / YT Music pattern: search on top (with
 * search-history suggestions), results list (optional channel header
 * row first, then songs with favorite + ⋮ buttons), mini player bar,
 * bottom navigation Beranda / Riwayat / Favorit.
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
    private lateinit var suggestionBox: View
    private lateinit var suggestionAdapter: SuggestionAdapter

    private lateinit var adapter: SongAdapter
    private var connection: PlayerConnection? = null
    private lateinit var coordinator: PlayerCoordinator
    private var mode: Mode = Mode.RESULTS

    /** Songs of the last search (ranked), before any channel is opened. */
    private var lastResults: List<Song> = emptyList()
    private var channelHeader: ChannelResult? = null

    /** Songs currently shown (search results / channel works / page). */
    private var displayedSongs: List<Song> = emptyList()
    private var showingChannelWorks = false

    private val pendingDownloads = mutableMapOf<Long, String>()

    private val downloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            val title = pendingDownloads.remove(id) ?: return
            var success = false
            try {
                val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                val cursor: Cursor = dm.query(DownloadManager.Query().setFilterById(id))
                cursor.use {
                    if (it.moveToFirst()) {
                        val idx = it.getColumnIndex(DownloadManager.COLUMN_STATUS)
                        success = idx >= 0 && it.getInt(idx) == DownloadManager.STATUS_SUCCESSFUL
                    }
                }
            } catch (_: Exception) {
            }
            statusText.text = if (success) {
                "Unduhan selesai: $title. Tersimpan di folder Unduhan."
            } else {
                "Unduhan gagal: $title"
            }
        }
    }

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
        suggestionBox = findViewById(R.id.suggestionBox)

        adapter = SongAdapter(
            items = emptyList(),
            onSongClick = { song -> onSongClicked(song) },
            onChannelClick = { channel -> openChannel(channel) },
            onMoreClick = { song -> showSongMenu(song) },
            onFavoriteClick = { song -> onFavoriteClicked(song) },
            isFavorite = { song -> Store.isFavorite(this, song) }
        )
        val list = findViewById<RecyclerView>(R.id.songList)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter

        suggestionAdapter = SuggestionAdapter(
            terms = emptyList(),
            onClick = { term -> onSuggestionClicked(term) },
            onDelete = { term -> onSuggestionDeleted(term) }
        )
        val suggestionList = findViewById<RecyclerView>(R.id.suggestionList)
        suggestionList.layoutManager = LinearLayoutManager(this)
        suggestionList.adapter = suggestionAdapter
        findViewById<Button>(R.id.clearHistoryButton).setOnClickListener {
            Store.clearSearchHistory(this)
            hideSuggestions()
            statusText.text = "Semua riwayat pencarian dihapus."
        }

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

        ContextCompat.registerReceiver(
            this,
            downloadReceiver,
            IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
            ContextCompat.RECEIVER_EXPORTED
        )

        findViewById<Button>(R.id.searchButton).setOnClickListener { doSearch() }
        searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                doSearch(); true
            } else false
        }
        searchInput.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) refreshSuggestions() else hideSuggestions()
        }
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (searchInput.hasFocus()) refreshSuggestions()
            }
        })

        // Bottom navigation (pola YouTube).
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

        // Back: close suggestions first, then leave channel works back
        // to the search results, otherwise let the system finish.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    suggestionBox.visibility == View.VISIBLE -> hideSuggestions()
                    showingChannelWorks -> showSearchResults()
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })
    }

    override fun onResume() {
        super.onResume()
        if (mode != Mode.RESULTS) showMode(mode)
        QueueManager.current?.let { showMiniPlayer(it) }
        refreshPlayPauseIcon()
    }

    // ------------------------------------------------------------ pages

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

    private fun rowsFor(songs: List<Song>, header: ChannelResult?): List<RowItem> {
        val rows = mutableListOf<RowItem>()
        if (header != null) rows.add(RowItem.ChannelRow(header))
        songs.forEach { rows.add(RowItem.SongRow(it)) }
        return rows
    }

    private fun showSearchResults() {
        showingChannelWorks = false
        displayedSongs = lastResults
        adapter.submit(rowsFor(lastResults, channelHeader))
        statusText.text =
            if (lastResults.isEmpty()) getString(R.string.status_ready)
            else "Hasil pencarian: ${lastResults.size} lagu."
    }

    private fun showMode(newMode: Mode) {
        mode = newMode
        updateNavSelection()
        when (newMode) {
            Mode.RESULTS -> showSearchResults()
            Mode.HISTORY -> {
                showingChannelWorks = false
                val songs = Store.history(this)
                displayedSongs = songs
                adapter.submit(rowsFor(songs, null))
                statusText.text =
                    if (songs.isEmpty()) "Riwayat putar masih kosong." else "Riwayat putar: ${songs.size} lagu."
            }
            Mode.FAVORITES -> {
                showingChannelWorks = false
                val songs = Store.favorites(this)
                displayedSongs = songs
                adapter.submit(rowsFor(songs, null))
                statusText.text =
                    if (songs.isEmpty()) "Belum ada lagu favorit." else "Lagu favorit: ${songs.size} lagu."
            }
        }
    }

    // ----------------------------------------------------------- search

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(searchInput.windowToken, 0)
        searchInput.clearFocus()
    }

    private fun doSearch() {
        val query = searchInput.text.toString().trim()
        hideKeyboard()
        hideSuggestions()
        if (query.isBlank()) {
            statusText.text = "Ketik dulu judul lagu yang mau dicari."
            return
        }
        runSearch(query)
    }

    private fun runSearch(query: String) {
        hideKeyboard()
        hideSuggestions()
        Store.addSearchTerm(this, query)
        loadingBar.visibility = View.VISIBLE
        statusText.text = "Mencari lagu: $query"
        lifecycleScope.launch {
            try {
                val (header, results) = withContext(Dispatchers.IO) {
                    YoutubeRepository.searchRanked(query)
                }
                lastResults = results
                channelHeader = header
                mode = Mode.RESULTS
                updateNavSelection()
                showSearchResults()
                statusText.text = when {
                    header != null ->
                        "Ditemukan ${results.size} lagu. Hasil pertama adalah channel ${header.name}. Pilih satu lagu untuk memutar, atau buka channel-nya."
                    results.isEmpty() ->
                        "Pencarian gagal dari semua sumber. Periksa internet lalu coba lagi."
                    else ->
                        "Ditemukan ${results.size} lagu. Pilih satu untuk memutar."
                }
            } catch (e: SearchFailedException) {
                statusText.text = e.message
            } catch (e: Exception) {
                statusText.text = "Pencarian gagal dari semua sumber. Periksa internet lalu coba lagi. (${e.message ?: "kesalahan tidak diketahui"})"
            } finally {
                loadingBar.visibility = View.GONE
            }
        }
    }

    // ------------------------------------------------------- suggestions

    private fun refreshSuggestions() {
        val terms = SearchHistory.filter(
            Store.searchHistory(this),
            searchInput.text.toString()
        )
        if (terms.isEmpty()) {
            hideSuggestions()
            return
        }
        suggestionAdapter.submit(terms)
        suggestionBox.visibility = View.VISIBLE
    }

    private fun hideSuggestions() {
        suggestionBox.visibility = View.GONE
    }

    private fun onSuggestionClicked(term: String) {
        searchInput.setText(term)
        runSearch(term)
    }

    private fun onSuggestionDeleted(term: String) {
        Store.removeSearchTerm(this, term)
        statusText.text = "Dihapus dari riwayat pencarian: $term"
        refreshSuggestions()
    }

    // ---------------------------------------------------------- channel

    private fun openChannel(channel: ChannelResult) {
        statusText.text = "Membuka karya dari channel ${channel.name}..."
        loadingBar.visibility = View.VISIBLE
        lifecycleScope.launch {
            try {
                val works = withContext(Dispatchers.IO) { YoutubeRepository.channelSongs(channel) }
                showingChannelWorks = true
                displayedSongs = works
                adapter.submit(rowsFor(works, null))
                statusText.text =
                    "Karya dari channel ${channel.name}: ${works.size} lagu. Tekan tombol Kembali untuk hasil pencarian."
            } catch (e: Exception) {
                statusText.text =
                    "Gagal membuka channel ${channel.name}. ${e.message ?: "Periksa koneksi internet lalu coba lagi."}"
            } finally {
                loadingBar.visibility = View.GONE
            }
        }
    }

    // ------------------------------------------------------- row actions

    private fun onSongClicked(song: Song) {
        val index = displayedSongs.indexOfFirst { it.id == song.id }
        if (index < 0) return
        // Ensure the queue matches what is on screen before playing.
        if (QueueManager.queue.map { it.id } != displayedSongs.map { it.id }) {
            QueueManager.setQueue(displayedSongs)
        }
        coordinator.playIndex(index)
    }

    private fun onFavoriteClicked(song: Song) {
        val nowFavorite = Store.toggleFavorite(this, song)
        statusText.text =
            if (nowFavorite) "Ditambahkan ke favorit: ${song.title}"
            else "Dihapus dari favorit: ${song.title}"
        if (mode == Mode.FAVORITES) showMode(Mode.FAVORITES) else adapter.refreshSong(song)
    }

    private fun showSongMenu(song: Song) {
        val favLabel = if (Store.isFavorite(this, song)) "Hapus dari Favorit" else "Tambah ke Favorit"
        AlertDialog.Builder(this)
            .setTitle(song.title)
            .setItems(arrayOf("Bagikan", "Unduh Audio", favLabel)) { _, which ->
                when (which) {
                    0 -> shareSong(song)
                    1 -> downloadSong(song)
                    2 -> onFavoriteClicked(song)
                }
            }
            .show()
    }

    private fun shareSong(song: Song) {
        val chooser = Intent.createChooser(ShareHelper.shareIntent(song), "Bagikan lagu")
        startActivity(chooser)
        statusText.text = "Membagikan: ${song.title}"
    }

    private fun downloadSong(song: Song) {
        statusText.text = "Menyiapkan unduhan audio: ${song.title}"
        lifecycleScope.launch {
            try {
                val stream = withContext(Dispatchers.IO) { YoutubeRepository.resolveAudioStream(song) }
                val plan = AudioDownloader.plan(song, stream)
                val id = AudioDownloader.enqueue(this@MainActivity, plan)
                pendingDownloads[id] = song.title
                statusText.text =
                    "Mengunduh audio: ${song.title}. Berkas ${plan.fileName} akan tersimpan di folder Unduhan."
            } catch (e: Exception) {
                statusText.text =
                    "Unduhan gagal: ${song.title}. ${e.message ?: "Periksa koneksi internet lalu coba lagi."}"
            }
        }
    }

    // --------------------------------------------------------- mini player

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
        try {
            unregisterReceiver(downloadReceiver)
        } catch (_: Exception) {
        }
        connection?.release()
        connection = null
        super.onDestroy()
    }
}
