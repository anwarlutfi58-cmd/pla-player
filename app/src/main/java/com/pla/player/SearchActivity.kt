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
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * HALAMAN PENCARIAN tersendiri seperti YouTube (permintaan Lutfi
 * 2026-12-11): kolom pencarian di atas; mengetik satu kata saja sudah
 * memunculkan banyak saran di bawahnya (riwayat lokal + saran online
 * YouTube) yang bisa diketuk langsung untuk mencari. Hasil tampil di
 * halaman ini juga — Beranda tidak terpengaruh sama sekali — dan hasil
 * tidak berhenti di ±20: menggulir ke bawah memuat halaman lanjutan
 * (continuation) dengan baris "Memuat lagi...".
 */
class SearchActivity : PlaBaseActivity() {

    private lateinit var searchInput: EditText
    private lateinit var statusText: TextView
    private lateinit var loadingBar: ProgressBar
    private lateinit var suggestionList: RecyclerView
    private lateinit var resultsList: RecyclerView
    private lateinit var clearHistoryButton: Button
    private lateinit var miniPlayer: View
    private lateinit var miniTitle: TextView
    private lateinit var miniThumb: ImageView
    private lateinit var miniPlayPause: ImageButton

    private lateinit var adapter: SongAdapter
    private lateinit var suggestionAdapter: SuggestionAdapter
    private var connection: PlayerConnection? = null
    private lateinit var coordinator: PlayerCoordinator

    /** Hasil pencarian saat ini (sebelum channel dibuka). */
    private var results: List<Song> = emptyList()
    private var channelHeader: ChannelResult? = null
    private var continuationToken: String? = null
    private var loadingMore = false
    private var showingChannelWorks = false
    private var displayedSongs: List<Song> = emptyList()

    private enum class Filter(val label: String) {
        SEMUA("Semua"), LAGU("Lagu"), CHANNEL("Channel")
    }

    private var filter: Filter = Filter.SEMUA
    private lateinit var filterButton: Button

    private var searchJob: Job? = null
    private var searchSeq = 0
    private var suggestionJob: Job? = null

    private val pendingDownloads = mutableMapOf<Long, String>()
    private val downloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            val title = pendingDownloads.remove(id) ?: return
            var success = false
            var localUri = ""
            try {
                val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                val cursor: Cursor = dm.query(DownloadManager.Query().setFilterById(id))
                cursor.use {
                    if (it.moveToFirst()) {
                        val idx = it.getColumnIndex(DownloadManager.COLUMN_STATUS)
                        success = idx >= 0 && it.getInt(idx) == DownloadManager.STATUS_SUCCESSFUL
                        val uriIdx = it.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)
                        if (uriIdx >= 0) localUri = it.getString(uriIdx) ?: ""
                    }
                }
            } catch (_: Exception) {
            }
            if (success) Store.markDownloadDone(this@SearchActivity, id, localUri)
            statusText.text = if (success) {
                "Unduhan selesai: $title. Tersimpan di folder Unduhan."
            } else {
                "Unduhan gagal: $title"
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_search)

        searchInput = findViewById(R.id.searchInput)
        statusText = findViewById(R.id.searchStatus)
        loadingBar = findViewById(R.id.searchLoading)
        suggestionList = findViewById(R.id.suggestionList)
        resultsList = findViewById(R.id.searchResults)
        clearHistoryButton = findViewById(R.id.clearHistoryButton)
        miniPlayer = findViewById(R.id.miniPlayer)
        miniTitle = findViewById(R.id.miniTitle)
        miniThumb = findViewById(R.id.miniThumb)
        miniPlayPause = findViewById(R.id.miniPlayPause)
        filterButton = findViewById(R.id.filterButton)
        refreshFilterButton()
        filterButton.setOnClickListener { showFilterChooser() }

        adapter = SongAdapter(
            items = emptyList(),
            onSongClick = { song -> onSongClicked(song) },
            onChannelClick = { channel -> openChannel(channel) },
            onMoreClick = { song -> showSongMenu(song) },
            onFavoriteClick = { song -> onFavoriteClicked(song) },
            isFavorite = { song -> Store.isInActivePlaylist(this, song) }
        )
        val layoutManager = LinearLayoutManager(this)
        resultsList.layoutManager = layoutManager
        resultsList.adapter = adapter
        // Muat hasil lanjutan saat gulir mendekati ujung daftar.
        resultsList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0) return
                maybeLoadMore(layoutManager.findLastVisibleItemPosition())
            }
        })

        suggestionAdapter = SuggestionAdapter(
            items = emptyList(),
            onClick = { term -> onSuggestionClicked(term) },
            onDelete = { term -> onSuggestionDeleted(term) }
        )
        suggestionList.layoutManager = LinearLayoutManager(this)
        suggestionList.adapter = suggestionAdapter
        clearHistoryButton.setOnClickListener {
            Store.clearSearchHistory(this)
            statusText.text = "Semua riwayat pencarian dihapus."
            refreshSuggestions()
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
            if (hasFocus) refreshSuggestions()
        }
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (searchInput.hasFocus()) refreshSuggestions()
            }
        })

        miniPlayPause.setOnClickListener { coordinator.togglePlayPause() }
        findViewById<ImageButton>(R.id.miniNext).setOnClickListener { coordinator.playNext() }
        miniPlayer.setOnClickListener {
            if (QueueManager.current != null) {
                startActivity(Intent(this, NowPlayingActivity::class.java))
            }
        }
        QueueManager.current?.let { showMiniPlayer(it) }

        // Kembali: dari karya channel ke hasil pencarian; selain itu
        // keluar halaman pencarian menuju Beranda seperti semula.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (showingChannelWorks) {
                    showResults()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        // Halaman pencarian dibuka -> kolom langsung fokus, riwayat
        // pencarian tampil sebagai saran awal (pola YouTube).
        searchInput.requestFocus()
        refreshSuggestions()
    }

    override fun onResume() {
        super.onResume()
        QueueManager.current?.let { showMiniPlayer(it) }
        refreshPlayPauseIcon()
    }

    // ---------------------------------------------------------- suggestions

    /**
     * Saran tampil SEKETIKA dari riwayat lokal, lalu saran online
     * menyusul setelah jeda ketik ±300 ms (debounce; permintaan lama
     * dibatalkan). Online gagal = saran lokal tetap tampil, tanpa error.
     */
    private fun refreshSuggestions() {
        val typing = searchInput.text.toString()
        val local = SearchHistory.filter(Store.searchHistory(this), typing)
        showSuggestions(SuggestionMerger.merge(local, emptyList()))
        suggestionJob?.cancel()
        if (typing.isBlank()) return
        suggestionJob = lifecycleScope.launch {
            delay(SUGGESTION_DEBOUNCE_MS)
            val online = withContext(Dispatchers.IO) {
                suggestionFetcherOverride?.invoke(typing)
                    ?: YoutubeRepository.suggestions(typing)
            }
            // Ketikan sudah berubah / pencarian sudah jalan: abaikan.
            if (searchInput.text.toString() != typing) return@launch
            if (!searchInput.hasFocus()) return@launch
            val localNow = SearchHistory.filter(Store.searchHistory(this@SearchActivity), typing)
            showSuggestions(SuggestionMerger.merge(localNow, online))
        }
    }

    private fun showSuggestions(items: List<SuggestionItem>) {
        if (items.isEmpty()) {
            suggestionList.visibility = View.GONE
            clearHistoryButton.visibility = View.GONE
            resultsList.visibility = View.VISIBLE
            return
        }
        suggestionAdapter.submit(items)
        suggestionList.visibility = View.VISIBLE
        resultsList.visibility = View.GONE
        clearHistoryButton.visibility =
            if (items.any { it.fromHistory }) View.VISIBLE else View.GONE
    }

    private fun hideSuggestions() {
        suggestionJob?.cancel()
        suggestionList.visibility = View.GONE
        clearHistoryButton.visibility = View.GONE
        resultsList.visibility = View.VISIBLE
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

    // --------------------------------------------------------------- search

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(searchInput.windowToken, 0)
        searchInput.clearFocus()
    }

    private fun doSearch() {
        val query = searchInput.text.toString().trim()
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
        searchJob?.cancel()
        loadingMore = false
        val mySeq = ++searchSeq
        searchJob = lifecycleScope.launch {
            try {
                val page = withContext(Dispatchers.IO) {
                    searchFetcherOverride?.invoke(query)
                        ?: YoutubeRepository.searchFirstPage(query)
                }
                if (mySeq != searchSeq) return@launch
                results = page.songs
                channelHeader = page.header
                continuationToken = page.continuationToken
                showResults()
                statusText.text = when {
                    page.header != null ->
                        "Ditemukan ${results.size} lagu. Hasil pertama adalah channel ${page.header.name}. " +
                            "Gulir ke bawah untuk hasil lainnya. Pilih satu lagu untuk memutar, atau buka channel-nya."
                    results.isEmpty() ->
                        "Pencarian gagal dari semua sumber. Periksa internet lalu coba lagi."
                    continuationToken != null ->
                        "Ditemukan ${results.size} lagu. Gulir ke bawah untuk hasil lainnya. Pilih satu untuk memutar."
                    else ->
                        "Ditemukan ${results.size} lagu. Pilih satu untuk memutar."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SearchFailedException) {
                if (mySeq == searchSeq) statusText.text = e.message
            } catch (e: Exception) {
                if (mySeq == searchSeq) {
                    statusText.text =
                        "Pencarian gagal dari semua sumber. Periksa internet lalu coba lagi. (${e.message ?: "kesalahan tidak diketahui"})"
                }
            } finally {
                if (mySeq == searchSeq) loadingBar.visibility = View.GONE
            }
        }
    }

    private fun rowsFor(songs: List<Song>, header: ChannelResult?, loading: Boolean): List<RowItem> {
        val rows = mutableListOf<RowItem>()
        if (header != null && filter != Filter.LAGU) rows.add(RowItem.ChannelRow(header))
        if (filter != Filter.CHANNEL) {
            songs.forEach { rows.add(RowItem.SongRow(it)) }
            if (loading) rows.add(RowItem.LoadingRow)
        }
        return rows
    }

    private fun refreshFilterButton() {
        filterButton.text = "Filter: ${filter.label}"
        filterButton.contentDescription =
            "Filter hasil pencarian. Sekarang: ${filter.label}. Ketuk dua kali untuk mengganti filter."
    }

    /** Filter Semua / Lagu / Channel (daftar vertikal satu per baris). */
    private fun showFilterChooser() {
        val filters = Filter.values()
        AlertDialog.Builder(this)
            .setTitle("Filter Hasil Pencarian")
            .setSingleChoiceItems(
                filters.map { it.label }.toTypedArray(), filters.indexOf(filter)
            ) { dialog, which ->
                filter = filters[which]
                dialog.dismiss()
                refreshFilterButton()
                if (!showingChannelWorks) showResults()
                statusText.text = when {
                    filter == Filter.CHANNEL && channelHeader == null ->
                        "Filter Channel: tidak ada channel yang cocok dengan pencarian ini. Ganti filter ke Semua untuk melihat lagu."
                    filter == Filter.CHANNEL ->
                        "Filter Channel: menampilkan channel ${channelHeader!!.name}. Ketuk untuk melihat karyanya."
                    filter == Filter.LAGU ->
                        "Filter Lagu: menampilkan ${results.size} lagu."
                    else -> "Filter Semua: menampilkan channel dan ${results.size} lagu."
                }
            }
            .show()
    }

    private fun showResults() {
        showingChannelWorks = false
        displayedSongs = results
        adapter.submit(rowsFor(results, channelHeader, loadingMore))
    }

    /** Gulir dekat ujung -> muat halaman hasil berikutnya (sekali jalan). */
    private fun maybeLoadMore(lastVisibleIndex: Int) {
        if (showingChannelWorks) return
        val token = continuationToken ?: return
        if (!SearchPaging.shouldLoadMore(true, loadingMore, lastVisibleIndex, adapter.itemCount)) {
            return
        }
        loadingMore = true
        adapter.submit(rowsFor(results, channelHeader, loading = true))
        statusText.text = "Memuat lagi hasil pencarian..."
        val mySeq = searchSeq
        lifecycleScope.launch {
            try {
                val (more, nextToken) = withContext(Dispatchers.IO) {
                    nextPageFetcherOverride?.invoke(token)
                        ?: YoutubeRepository.searchNextPage(token)
                }
                if (mySeq != searchSeq) return@launch
                val before = results.size
                results = SearchPaging.appendUnique(results, more)
                continuationToken = nextToken
                loadingMore = false
                showResults()
                statusText.text = when {
                    results.size > before && continuationToken != null ->
                        "Hasil pencarian sekarang ${results.size} lagu. Gulir ke bawah untuk hasil lainnya."
                    results.size > before ->
                        "Hasil pencarian sekarang ${results.size} lagu. Sudah sampai hasil terakhir."
                    else ->
                        "Tidak ada hasil tambahan. Total ${results.size} lagu."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (mySeq == searchSeq) {
                    loadingMore = false
                    // Token dipertahankan supaya gulir berikutnya mencoba lagi.
                    showResults()
                    statusText.text =
                        "Gagal memuat hasil lanjutan. Periksa internet lalu gulir lagi. (${e.message ?: "kesalahan tidak diketahui"})"
                }
            }
        }
    }

    // -------------------------------------------------------------- channel

    private fun openChannel(channel: ChannelResult) {
        statusText.text = "Membuka karya dari channel ${channel.name}..."
        loadingBar.visibility = View.VISIBLE
        searchJob?.cancel()
        val mySeq = ++searchSeq
        searchJob = lifecycleScope.launch {
            try {
                val works = withContext(Dispatchers.IO) { YoutubeRepository.channelSongs(channel) }
                if (mySeq != searchSeq) return@launch
                showingChannelWorks = true
                displayedSongs = works
                adapter.submit(rowsFor(works, null, loading = false))
                statusText.text =
                    "Karya dari channel ${channel.name}: ${works.size} lagu. Tekan tombol Kembali untuk hasil pencarian."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (mySeq == searchSeq) {
                    statusText.text =
                        "Gagal membuka channel ${channel.name}. ${e.message ?: "Periksa koneksi internet lalu coba lagi."}"
                }
            } finally {
                if (mySeq == searchSeq) loadingBar.visibility = View.GONE
            }
        }
    }

    // ----------------------------------------------------------- row actions

    private fun onSongClicked(song: Song) {
        val index = displayedSongs.indexOfFirst { it.id == song.id }
        if (index < 0) return
        if (QueueManager.queue.map { it.id } != displayedSongs.map { it.id }) {
            QueueManager.setQueue(displayedSongs)
        }
        coordinator.playIndex(index)
    }

    private fun onFavoriteClicked(song: Song) {
        val nowFavorite = Store.toggleActivePlaylist(this, song)
        val playlistName = Store.activePlaylist(this).name
        statusText.text =
            if (nowFavorite) "Ditambahkan ke Playlist $playlistName: ${song.title}"
            else "Dihapus dari Playlist $playlistName: ${song.title}"
        adapter.refreshSong(song)
    }

    private fun showSongMenu(song: Song) {
        SongMenu.show(
            activity = this,
            song = song,
            coordinator = coordinator,
            onStatus = { statusText.text = it },
            onDownload = { downloadSong(it) },
            onPlaylistChanged = { adapter.refreshSong(song) }
        )
    }

    private fun downloadSong(song: Song) {
        statusText.text = "Menyiapkan unduhan audio: ${song.title}"
        lifecycleScope.launch {
            try {
                val stream = withContext(Dispatchers.IO) { YoutubeRepository.resolveAudioStream(song) }
                val plan = AudioDownloader.plan(song, stream, Store.downloadFolder(this@SearchActivity))
                val id = AudioDownloader.enqueue(this@SearchActivity, plan)
                pendingDownloads[id] = song.title
                Store.recordDownload(this@SearchActivity, song, plan.fileName, id)
                statusText.text =
                    "Mengunduh audio: ${song.title}. Berkas ${plan.fileName} akan tersimpan di folder Unduhan."
            } catch (e: Exception) {
                statusText.text =
                    "Unduhan gagal: ${song.title}. ${e.message ?: "Periksa koneksi internet lalu coba lagi."}"
            }
        }
    }

    // ------------------------------------------------------------ mini player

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
        try {
            unregisterReceiver(downloadReceiver)
        } catch (_: Exception) {
        }
        connection?.release()
        connection = null
        super.onDestroy()
    }

    companion object {
        private const val SUGGESTION_DEBOUNCE_MS = 300L

        /** Pengait tes (Robolectric tanpa jaringan). Null di produksi. */
        var suggestionFetcherOverride: ((String) -> List<String>)? = null
        var searchFetcherOverride: ((String) -> SearchPage)? = null
        var nextPageFetcherOverride: ((String) -> Pair<List<Song>, String?>)? = null
    }
}
