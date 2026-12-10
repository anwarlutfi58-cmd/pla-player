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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Home screen, YouTube / YT Music pattern: search on top (with
 * search-history suggestions), results list (optional channel header
 * row first, then songs with Playlist + ⋮ buttons), mini player bar,
 * bottom navigation Beranda / Riwayat / Playlist.
 *
 * Beranda is SMART (like YouTube's home): before any new search, when
 * the user has listening history, it automatically shows OTHER songs
 * from the channels they have listened to / saved (see InterestFeed).
 * After a search, Beranda shows the search results as before.
 */
class MainActivity : PlaBaseActivity() {

    private enum class Mode { RESULTS, HISTORY, PLAYLIST }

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

    /** True once a search has run this session (Beranda = results). */
    private var searchDone = false

    /** Smart home feed songs; null = not loaded yet this session. */
    private var homeFeedSongs: List<Song>? = null
    private var homeFeedChannels: List<String> = emptyList()

    private lateinit var playlistBar: View
    private lateinit var playlistSortButton: Button

    private val pendingDownloads = mutableMapOf<Long, String>()

    /**
     * Pencarian/pembukaan channel yang sedang berjalan. Pencarian
     * baru MEMBATALKAN yang lama (perbaikan A10s): sebelumnya tiap
     * pencarian menumpuk coroutine jaringan+parsing JSON besar, dan
     * hasil pencarian lama yang lambat bisa menimpa yang baru.
     */
    private var searchJob: Job? = null

    /** Nomor urut pencarian aktif; yang lama tidak boleh menyentuh UI. */
    private var searchSeq = 0

    /** Catatan "sebelumnya terhenti" yang sedang ditampilkan, bila ada. */
    private var crashNote: String? = null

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
        playlistBar = findViewById(R.id.playlistBar)
        playlistSortButton = findViewById(R.id.playlistSort)
        findViewById<Button>(R.id.playlistPlayAll).setOnClickListener { playAllPlaylist() }
        playlistSortButton.setOnClickListener { showSortChooser() }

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
        findViewById<View>(R.id.navFavorites).setOnClickListener { showMode(Mode.PLAYLIST) }
        findViewById<View>(R.id.navSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        updateNavSelection()
        applyAccentToButtons()
        handleModeExtra(intent)
        loadHomeFeed()
        // Bila pembukaan sebelumnya terhenti (crash), tampilkan
        // catatan jujurnya SEKALI sebagai status — pemilik HP bisa
        // menyampaikan teks kesalahannya persis untuk perbaikan.
        CrashRecorder.consume(this)?.let { note ->
            crashNote =
                "Aplikasi sebelumnya terhenti. Kesalahan: ${CrashRecorder.summaryOf(note)}. " +
                    "Bila melapor, sampaikan teks kesalahan ini."
            statusText.text = crashNote
        }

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
        // Penanda aktif mengikuti warna keseluruhan pilihan pengguna.
        val activeColor = Store.accentColor(this).colorInt
        val inactiveColor = android.graphics.Color.parseColor("#AAAAAA")
        val items = listOf(
            Triple(R.id.navHome, R.id.navHomeIcon to R.id.navHomeLabel, mode == Mode.RESULTS),
            Triple(R.id.navHistory, R.id.navHistoryIcon to R.id.navHistoryLabel, mode == Mode.HISTORY),
            Triple(R.id.navFavorites, R.id.navFavoritesIcon to R.id.navFavoritesLabel, mode == Mode.PLAYLIST)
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
        playlistBar.visibility = if (newMode == Mode.PLAYLIST) View.VISIBLE else View.GONE
        when (newMode) {
            Mode.RESULTS -> {
                if (searchDone) {
                    showSearchResults()
                } else {
                    val feed = homeFeedSongs
                    if (!feed.isNullOrEmpty()) {
                        displayHomeFeed(feed)
                    } else {
                        showingChannelWorks = false
                        displayedSongs = emptyList()
                        adapter.submit(emptyList())
                        statusText.text = crashNote ?: if (homeFeedChannels.isEmpty()) {
                            HOME_HINT
                        } else {
                            "Beranda: belum ada lagu baru dari channel yang pernah Anda dengarkan: ${homeFeedChannels.joinToString(", ")}."
                        }
                    }
                }
            }
            Mode.HISTORY -> {
                showingChannelWorks = false
                val songs = Store.history(this)
                displayedSongs = songs
                adapter.submit(rowsFor(songs, null))
                statusText.text =
                    if (songs.isEmpty()) "Riwayat putar masih kosong." else "Riwayat putar: ${songs.size} lagu."
            }
            Mode.PLAYLIST -> showPlaylistPage()
        }
    }

    // --------------------------------------------------------- playlist

    private fun showPlaylistPage() {
        showingChannelWorks = false
        val order = Store.playlistOrder(this)
        val songs = Store.playlistSorted(this)
        displayedSongs = songs
        adapter.submit(rowsFor(songs, null))
        playlistSortButton.text = "Urutkan: ${order.label}"
        playlistSortButton.contentDescription = "Pilih urutan Playlist. Urutan sekarang: ${order.label}"
        statusText.text = if (songs.isEmpty()) {
            "Playlist masih kosong. Simpan lagu ke Playlist dengan tombol hati di baris lagu, atau dari menu titik tiga."
        } else {
            "Playlist: ${songs.size} lagu. Urutan: ${order.label}. Tekan Putar Semua untuk memutar dari lagu pertama."
        }
    }

    private fun showSortChooser() {
        val orders = PlaylistOrder.values()
        val current = Store.playlistOrder(this)
        AlertDialog.Builder(this)
            .setTitle("Urutkan Playlist")
            .setSingleChoiceItems(orders.map { it.label }.toTypedArray(), orders.indexOf(current)) { dialog, which ->
                Store.setPlaylistOrder(this, orders[which])
                dialog.dismiss()
                statusText.text = "Urutan Playlist diganti: ${orders[which].label}"
                showPlaylistPage()
            }
            .show()
    }

    private fun playAllPlaylist() {
        val songs = Store.playlistSorted(this)
        if (songs.isEmpty()) {
            statusText.text = "Playlist masih kosong, belum ada yang bisa diputar."
            return
        }
        displayedSongs = songs
        QueueManager.setQueue(songs)
        statusText.text = "Memutar semua Playlist dari lagu pertama: ${songs.first().title}"
        coordinator.playIndex(0)
    }

    // -------------------------------------------------------- home feed

    private fun displayHomeFeed(feed: List<Song>) {
        showingChannelWorks = false
        displayedSongs = feed
        adapter.submit(rowsFor(feed, null))
        // Catatan crash (bila ada) tetap tampil sampai pengguna
        // sendiri mencari/memutar lagu.
        statusText.text = crashNote
            ?: "Beranda: lagu-lagu lain dari channel yang pernah Anda dengarkan: ${homeFeedChannels.joinToString(", ")}."
    }

    /**
     * Build the smart home feed: interest channels from local history /
     * Playlist / search terms, then OTHER songs from those channels
     * (already-played songs excluded). Cached feed is shown instantly;
     * a stale or missing cache is refreshed in the background, and one
     * channel failing never empties the others.
     */
    private fun loadHomeFeed() {
        val channels = InterestFeed.rankChannels(
            Store.history(this),
            Store.favorites(this),
            Store.searchHistory(this)
        )
        homeFeedChannels = channels
        if (channels.isEmpty()) {
            homeFeedSongs = emptyList()
            if (mode == Mode.RESULTS && !searchDone) statusText.text = HOME_HINT
            return
        }
        val playedIds = Store.history(this).map { it.id }.toHashSet()
        val cached = Store.homeFeed(this).filter { it.id !in playedIds }
        val cacheFresh = System.currentTimeMillis() - Store.homeFeedSavedAt(this) < HOME_FEED_TTL_MS
        if (cached.isNotEmpty()) {
            homeFeedSongs = cached
            if (mode == Mode.RESULTS && !searchDone) displayHomeFeed(cached)
            if (cacheFresh) return
        } else {
            loadingBar.visibility = View.VISIBLE
        }
        lifecycleScope.launch {
            val perChannel = channels.map { name ->
                try {
                    withContext(Dispatchers.IO) {
                        homeFeedFetcherOverride?.invoke(name)
                            ?: YoutubeRepository.channelSongsByName(name)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    emptyList()
                }
            }
            val feed = InterestFeed.buildFeed(perChannel, playedIds)
            if (feed.isNotEmpty()) {
                Store.saveHomeFeed(this@MainActivity, feed)
                homeFeedSongs = feed
            } else if (homeFeedSongs == null) {
                homeFeedSongs = emptyList()
            }
            loadingBar.visibility = View.GONE
            if (mode == Mode.RESULTS && !searchDone) {
                val current = homeFeedSongs
                if (!current.isNullOrEmpty()) {
                    displayHomeFeed(current)
                } else if (cached.isEmpty()) {
                    statusText.text =
                        "Beranda: belum ada lagu baru dari channel yang pernah Anda dengarkan: ${channels.joinToString(", ")}."
                }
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
        crashNote = null
        hideKeyboard()
        hideSuggestions()
        Store.addSearchTerm(this, query)
        loadingBar.visibility = View.VISIBLE
        statusText.text = "Mencari lagu: $query"
        searchJob?.cancel()
        val mySeq = ++searchSeq
        searchJob = lifecycleScope.launch {
            try {
                val (header, results) = withContext(Dispatchers.IO) {
                    YoutubeRepository.searchSmart(query)
                }
                lastResults = results
                channelHeader = header
                searchDone = true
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
            } catch (e: CancellationException) {
                throw e
            } catch (e: SearchFailedException) {
                statusText.text = e.message
            } catch (e: Exception) {
                statusText.text = "Pencarian gagal dari semua sumber. Periksa internet lalu coba lagi. (${e.message ?: "kesalahan tidak diketahui"})"
            } finally {
                // Hanya pencarian terakhir yang boleh menyembunyikan
                // indikator; yang sudah dibatalkan/digantikan tidak.
                if (mySeq == searchSeq) loadingBar.visibility = View.GONE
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
        crashNote = null
        statusText.text = "Membuka karya dari channel ${channel.name}..."
        loadingBar.visibility = View.VISIBLE
        searchJob?.cancel()
        searchJob = lifecycleScope.launch {
            try {
                val works = withContext(Dispatchers.IO) { YoutubeRepository.channelSongs(channel) }
                showingChannelWorks = true
                displayedSongs = works
                adapter.submit(rowsFor(works, null))
                statusText.text =
                    "Karya dari channel ${channel.name}: ${works.size} lagu. Tekan tombol Kembali untuk hasil pencarian."
            } catch (e: CancellationException) {
                throw e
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
        crashNote = null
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
            if (nowFavorite) "Ditambahkan ke Playlist: ${song.title}"
            else "Dihapus dari Playlist: ${song.title}"
        if (mode == Mode.PLAYLIST) showMode(Mode.PLAYLIST) else adapter.refreshSong(song)
    }

    private fun showSongMenu(song: Song) {
        val favLabel = if (Store.isFavorite(this, song)) "Hapus dari Playlist" else "Simpan ke Playlist"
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
                val plan = AudioDownloader.plan(song, stream, Store.downloadFolder(this@MainActivity))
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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleModeExtra(intent)
    }

    /** Target page requested from the Settings page's bottom navigation. */
    private fun handleModeExtra(intent: Intent?) {
        when (intent?.getStringExtra(EXTRA_MODE)) {
            "HISTORY" -> showMode(Mode.HISTORY)
            "PLAYLIST" -> showMode(Mode.PLAYLIST)
            "RESULTS" -> showMode(Mode.RESULTS)
        }
    }

    companion object {
        const val EXTRA_MODE = "target_mode"
        private const val REQUEST_POST_NOTIFICATIONS = 1001
        private const val HOME_FEED_TTL_MS = 6 * 60 * 60 * 1000L
        private const val HOME_HINT =
            "Cari dan putar lagu dulu, nanti di sini muncul lagu-lagu lain dari channel yang pernah Anda dengarkan."

        /**
         * Test hook: deterministic channel-works fetcher for the smart
         * home feed (Robolectric cannot do real network). Null in
         * production — YoutubeRepository.channelSongsByName is used.
         */
        var homeFeedFetcherOverride: ((String) -> List<Song>)? = null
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
