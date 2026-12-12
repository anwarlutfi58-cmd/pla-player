package com.pla.player

import android.app.AlertDialog
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.Cursor
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Beranda (pola YouTube): kolom cari di atas yang membuka HALAMAN
 * PENCARIAN tersendiri ([SearchActivity] — saran saat mengetik, hasil
 * lanjutan, Beranda tidak terpengaruh), Beranda Cerdas (lagu lain dari
 * channel yang pernah didengarkan), mini player, dan navigasi bawah
 * Beranda / Riwayat / Playlist / Unduhan / Pengaturan.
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

    private lateinit var adapter: SongAdapter
    private lateinit var coordinator: PlayerCoordinator
    private var mode: Mode = Mode.RESULTS

    private var displayedSongs: List<Song> = emptyList()
    private var homeFeedSongs: List<Song>? = null
    private var selectedCategory: MoodCategories.Category? = null
    private var categorySongs: List<Song> = emptyList()
    private var homeFeedChannels: List<String> = emptyList()

    private lateinit var playlistBar: View
    private lateinit var playlistSortButton: Button
    private lateinit var playlistChooseButton: Button

    private val pendingDownloads = mutableMapOf<Long, String>()
    private var crashNote: String? = null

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
            } catch (_: Throwable) {
            }
            if (success) Store.markDownloadDone(this@MainActivity, id, localUri)
            statusText.text = if (success) {
                "Unduhan selesai: $title. Bisa diputar offline di halaman Unduhan."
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
        playlistBar = findViewById(R.id.playlistBar)
        playlistSortButton = findViewById(R.id.playlistSort)
        playlistChooseButton = findViewById(R.id.playlistChoose)
        findViewById<Button>(R.id.playlistPlayAll).setOnClickListener { playAllPlaylist() }
        playlistSortButton.setOnClickListener { showSortChooser() }
        playlistChooseButton.setOnClickListener { showPlaylistChooser() }

        adapter = SongAdapter(
            items = emptyList(),
            onSongClick = { song -> onSongClicked(song) },
            onChannelClick = {},
            onMoreClick = { song -> showSongMenu(song) },
            onFavoriteClick = { song -> onFavoriteClicked(song) },
            isFavorite = { song -> Store.isInActivePlaylist(this, song) }
        )
        val list = findViewById<RecyclerView>(R.id.songList)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter

        coordinator = PlayerCoordinator.get(this)
        bindCoordinatorUi()
        QueueManager.current?.let { showMiniPlayer(it) }
        refreshPlayPauseIcon()
        requestNotificationPermissionIfNeeded()

        ContextCompat.registerReceiver(
            this,
            downloadReceiver,
            IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
            ContextCompat.RECEIVER_EXPORTED
        )

        // Kolom cari Beranda membuka halaman pencarian tersendiri,
        // seperti YouTube. Beranda sendiri tidak berubah oleh pencarian.
        val openSearch = View.OnClickListener {
            startActivity(Intent(this, SearchActivity::class.java))
        }
        searchInput.isFocusable = false
        searchInput.isCursorVisible = false
        searchInput.setOnClickListener(openSearch)
        searchInput.contentDescription =
            "Kolom pencarian lagu. Ketuk dua kali untuk membuka halaman pencarian."
        findViewById<Button>(R.id.searchButton).setOnClickListener(openSearch)
        findViewById<Button>(R.id.moodButton).setOnClickListener { showMoodChooser() }

        findViewById<View>(R.id.navHome).setOnClickListener { showMode(Mode.RESULTS) }
        findViewById<View>(R.id.navHistory).setOnClickListener { showMode(Mode.HISTORY) }
        findViewById<View>(R.id.navFavorites).setOnClickListener { showMode(Mode.PLAYLIST) }
        findViewById<View>(R.id.navDownloads).setOnClickListener {
            startActivity(Intent(this, DownloadsActivity::class.java))
        }
        findViewById<View>(R.id.navSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        updateNavSelection()
        applyAccentToButtons()
        handleModeExtra(intent)
        loadHomeFeed()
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
    }

    override fun onResume() {
        super.onResume()
        if (::coordinator.isInitialized) bindCoordinatorUi()
        if (mode != Mode.RESULTS) showMode(mode)
        QueueManager.current?.let { showMiniPlayer(it) }
        refreshPlayPauseIcon()
    }

    // ------------------------------------------------------------ pages

    private fun updateNavSelection() {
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

    private fun rowsFor(songs: List<Song>): List<RowItem> =
        songs.map { RowItem.SongRow(it) }

    private fun showMode(newMode: Mode) {
        mode = newMode
        updateNavSelection()
        playlistBar.visibility = if (newMode == Mode.PLAYLIST) View.VISIBLE else View.GONE
        when (newMode) {
            Mode.RESULTS -> {
                val category = selectedCategory
                if (category != null && categorySongs.isNotEmpty()) {
                    displayedSongs = categorySongs
                    adapter.submit(rowsFor(categorySongs))
                    statusText.text =
                        "${category.label}: ${categorySongs.size} lagu berkumpul di Beranda. " +
                            "Ketuk lagu untuk memutar, antrean mengikuti daftar ini."
                    return
                }
                val feed = homeFeedSongs
                if (!feed.isNullOrEmpty()) {
                    displayHomeFeed(feed)
                } else {
                    displayedSongs = emptyList()
                    adapter.submit(emptyList())
                    statusText.text = crashNote ?: if (homeFeedChannels.isEmpty()) {
                        HOME_HINT
                    } else {
                        "Beranda: belum ada lagu baru dari channel yang pernah Anda dengarkan: ${homeFeedChannels.joinToString(", ")}."
                    }
                }
            }
            Mode.HISTORY -> {
                val songs = Store.history(this)
                displayedSongs = songs
                adapter.submit(rowsFor(songs))
                statusText.text =
                    if (songs.isEmpty()) {
                        "Riwayat putar masih kosong. Putar lagu dulu, nanti riwayatnya muncul di sini."
                    } else {
                        "Riwayat putar: ${songs.size} lagu."
                    }
            }
            Mode.PLAYLIST -> showPlaylistPage()
        }
    }

    // --------------------------------------------------------- playlist

    private fun showPlaylistPage() {
        val order = Store.playlistOrder(this)
        val active = Store.activePlaylist(this)
        val songs = Store.activePlaylistSorted(this)
        displayedSongs = songs
        adapter.submit(rowsFor(songs))
        playlistChooseButton.text = "Playlist: ${active.name}"
        playlistChooseButton.contentDescription =
            "Playlist yang dibuka: ${active.name}. Ketuk dua kali untuk memilih, membuat, mengganti nama, atau menghapus playlist."
        playlistSortButton.text = "Urutkan: ${order.label}"
        playlistSortButton.contentDescription = "Pilih urutan Playlist. Urutan sekarang: ${order.label}"
        statusText.text = if (songs.isEmpty()) {
            "Playlist ${active.name} masih kosong. Simpan lagu dengan tombol hati di baris lagu, " +
                "atau menu titik tiga lalu Simpan ke Playlist."
        } else {
            "Playlist ${active.name}: ${songs.size} lagu. Urutan: ${order.label}. " +
                "Tekan Putar Semua untuk memutar dari lagu pertama."
        }
    }

    /** Pilih / buat / ganti nama / hapus playlist (daftar vertikal). */
    private fun showPlaylistChooser() {
        val lists = Store.playlists(this)
        val activeId = Store.activePlaylistId(this)
        val labels = lists.map {
            if (it.id == activeId) "${it.name} (dibuka, ${it.songs.size} lagu)"
            else "${it.name} (${it.songs.size} lagu)"
        } + listOf("Buat Playlist Baru...", "Ganti Nama Playlist Ini...", "Hapus Playlist Ini")
        AlertDialog.Builder(this)
            .setTitle("Playlist Saya")
            .setItems(labels.toTypedArray()) { _, which ->
                when {
                    which < lists.size -> {
                        Store.setActivePlaylist(this, lists[which].id)
                        showPlaylistPage()
                    }
                    which == lists.size -> SongMenu.promptNewPlaylist(this) { name ->
                        val created = Store.createPlaylist(this, name)
                        statusText.text = "Playlist baru dibuat: ${created.name}."
                        showPlaylistPage()
                    }
                    which == lists.size + 1 -> {
                        val input = EditText(this).apply {
                            setText(Store.activePlaylist(this@MainActivity).name)
                            contentDescription = "Kolom nama baru playlist"
                        }
                        AlertDialog.Builder(this)
                            .setTitle("Ganti Nama Playlist")
                            .setView(input)
                            .setPositiveButton("Simpan") { _, _ ->
                                val name = input.text.toString().trim()
                                if (name.isNotBlank() &&
                                    Store.renamePlaylist(this, activeId, name)
                                ) {
                                    statusText.text = "Nama playlist diganti: $name."
                                    showPlaylistPage()
                                }
                            }
                            .setNegativeButton("Batal", null)
                            .show()
                    }
                    else -> {
                        val active = Store.activePlaylist(this)
                        if (Store.deletePlaylist(this, active.id)) {
                            statusText.text = "Playlist dihapus: ${active.name}."
                            showPlaylistPage()
                        } else {
                            statusText.text =
                                "Playlist terakhir tidak bisa dihapus. Buat playlist lain dulu bila ingin menghapus yang ini."
                        }
                    }
                }
            }
            .show()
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
        val songs = Store.activePlaylistSorted(this)
        if (songs.isEmpty()) {
            statusText.text = "Playlist masih kosong, belum ada yang bisa diputar."
            return
        }
        displayedSongs = songs
        QueueManager.setQueue(songs)
        statusText.text = "Memutar semua Playlist dari lagu pertama: ${songs.first().title}"
        coordinator.playIndex(0)
    }

    // ------------------------------------------------- mood & kategori

    /**
     * Pilihan mood/kategori dekat kolom pencarian (Lutfi 2026-12-12):
     * daftar VERTIKAL satu pilihan per baris. Ketuk mood/kategori ->
     * isinya berkumpul di daftar Beranda; pilihan pertama jalan
     * kembali ke Saran Beranda Cerdas biasa.
     */
    private fun showMoodChooser() {
        val labels = MoodCategories.dialogLabels()
        AlertDialog.Builder(this)
            .setTitle("Pilihan Mood dan Kategori")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == 0) {
                    selectedCategory = null
                    categorySongs = emptyList()
                    showMode(Mode.RESULTS)
                    if (homeFeedSongs.isNullOrEmpty()) loadHomeFeed()
                } else {
                    loadCategory(MoodCategories.categories[which - 1])
                }
            }
            .show()
    }

    private fun loadCategory(category: MoodCategories.Category) {
        mode = Mode.RESULTS
        updateNavSelection()
        playlistBar.visibility = View.GONE
        loadingBar.visibility = View.VISIBLE
        statusText.text = "Mengumpulkan ${category.label}..."
        lifecycleScope.launch {
            val songs = try {
                withContext(Dispatchers.IO) {
                    categoryFetcherOverride?.invoke(category)
                        ?: YoutubeRepository.search(category.query)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                emptyList()
            }
            loadingBar.visibility = View.GONE
            if (songs.isEmpty()) {
                statusText.text =
                    "${category.label} belum bisa dimuat. Periksa koneksi internet, lalu coba lagi."
                return@launch
            }
            selectedCategory = category
            categorySongs = songs
            displayedSongs = songs
            adapter.submit(rowsFor(songs))
            statusText.text =
                "${category.label}: ${songs.size} lagu berkumpul di Beranda. " +
                    "Ketuk lagu untuk memutar, antrean mengikuti daftar ini."
        }
    }

    // -------------------------------------------------------- home feed

    private fun displayHomeFeed(feed: List<Song>) {
        displayedSongs = feed
        adapter.submit(rowsFor(feed))
        statusText.text = crashNote
            ?: "Beranda: lagu-lagu lain dari channel yang pernah Anda dengarkan: ${homeFeedChannels.joinToString(", ")}."
    }

    /**
     * Beranda Cerdas: channel dari riwayat/Playlist/kata pencarian,
     * lalu lagu LAIN dari channel itu (yang sudah diputar dikeluarkan).
     * Cache ditampilkan seketika; basi/kosong diperbarui di latar; satu
     * channel gagal tidak mengosongkan yang lain.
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
            if (mode == Mode.RESULTS) statusText.text = HOME_HINT
            return
        }
        val playedIds = Store.history(this).map { it.id }.toHashSet()
        val cached = DislikedSongs.filter(ShortsFilter.filter(Store.homeFeed(this)))
            .filter { it.id !in playedIds }
        val cacheFresh = System.currentTimeMillis() - Store.homeFeedSavedAt(this) < HOME_FEED_TTL_MS
        if (cached.isNotEmpty()) {
            homeFeedSongs = cached
            if (mode == Mode.RESULTS) displayHomeFeed(cached)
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
                } catch (e: Throwable) {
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
            if (mode == Mode.RESULTS) {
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

    // ------------------------------------------------------- row actions

    private fun onSongClicked(song: Song) {
        crashNote = null
        val index = displayedSongs.indexOfFirst { it.id == song.id }
        if (index < 0) return
        if (QueueManager.queue.map { it.id } != displayedSongs.map { it.id }) {
            QueueManager.setQueue(displayedSongs)
        }
        coordinator.playIndex(index)
    }

    private fun onFavoriteClicked(song: Song) {
        val nowFavorite = Store.toggleActivePlaylist(this, song)
        val name = Store.activePlaylist(this).name
        statusText.text =
            if (nowFavorite) "Ditambahkan ke Playlist $name: ${song.title}"
            else "Dihapus dari Playlist $name: ${song.title}"
        if (mode == Mode.PLAYLIST) showMode(Mode.PLAYLIST) else adapter.refreshSong(song)
    }

    private fun showSongMenu(song: Song) {
        SongMenu.show(
            activity = this,
            song = song,
            coordinator = coordinator,
            onStatus = { statusText.text = it },
            onDownload = { downloadSong(it) },
            onPlaylistChanged = {
                if (mode == Mode.PLAYLIST) showPlaylistPage() else adapter.refreshSong(song)
            },
            onDisliked = { disliked ->
                // Lagu tidak disukai langsung hilang dari daftar tampil.
                displayedSongs = displayedSongs.filter { it.id != disliked.id }
                categorySongs = categorySongs.filter { it.id != disliked.id }
                homeFeedSongs = homeFeedSongs?.filter { it.id != disliked.id }
                adapter.submit(rowsFor(displayedSongs))
            }
        )
    }

    private fun downloadSong(song: Song) {
        statusText.text = "Menyiapkan unduhan audio: ${song.title}"
        lifecycleScope.launch {
            try {
                val stream = withContext(Dispatchers.IO) { YoutubeRepository.resolveAudioStream(song) }
                val plan = AudioDownloader.plan(song, stream, Store.downloadFolder(this@MainActivity))
                val id = AudioDownloader.enqueue(this@MainActivity, plan)
                pendingDownloads[id] = song.title
                Store.recordDownload(this@MainActivity, song, plan.fileName, id)
                statusText.text =
                    "Mengunduh audio: ${song.title}. Berkas ${plan.fileName} akan tersimpan di halaman Unduhan."
            } catch (e: Throwable) {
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
        if (song.thumbnailUrl.isNotBlank()) miniThumb.load(song.thumbnailUrl) { crossfade(false); size(160, 120) }
        refreshPlayPauseIcon()
    }

    private fun refreshPlayPauseIcon() {
        val playing = coordinator.isPlaying()
        miniPlayPause.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        miniPlayPause.contentDescription = if (playing) getString(R.string.pause) else getString(R.string.play)
    }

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

        /** Pengait tes Beranda Cerdas (Robolectric tanpa jaringan). */
        var homeFeedFetcherOverride: ((String) -> List<Song>)? = null

        /** Pengait tes mood/kategori (Robolectric tanpa jaringan). */
        var categoryFetcherOverride: ((MoodCategories.Category) -> List<Song>)? = null
    }


    /** Pasang callback tampilan ke koordinator singleton (seumur proses). */
    private fun bindCoordinatorUi() {
        coordinator.bindUi(
            owner = this,
            onSongStarted = { song -> showMiniPlayer(song) },
            onStatus = { msg -> statusText.text = msg },
            onPlaybackStateChanged = { refreshPlayPauseIcon() }
        )
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(downloadReceiver)
        } catch (_: Throwable) {
        }
        // Koordinator singleton TIDAK dimatikan: antrean & tombol
        // notifikasi harus tetap bekerja di luar aplikasi.
        coordinator.unbindUi(this)
        super.onDestroy()
    }
}
