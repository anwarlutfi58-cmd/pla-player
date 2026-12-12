package com.pla.player

import android.app.AlertDialog
import android.content.Intent
import android.media.audiofx.AudioEffect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.view.View
import android.widget.SeekBar
import android.widget.TextView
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
 * Layar Sedang Diputar: gambar besar, geser posisi (terbaca manusiawi
 * menit:detik), Sebelumnya/Putar/Berikutnya, Playlist, mode lanjut,
 * mode ulang, timer tidur, kecepatan putar, equalizer sistem, antrean,
 * dan di bawahnya DAFTAR LAGU SERUPA (terkait judul/genre + channel
 * yang sama) yang bisa diketuk langsung untuk diputar.
 */
class NowPlayingActivity : PlaBaseActivity() {

    private lateinit var titleText: TextView
    private lateinit var channelText: TextView
    private lateinit var thumb: ImageView
    private lateinit var seek: SeekBar
    private lateinit var elapsed: TextView
    private lateinit var duration: TextView
    private lateinit var playPause: ImageButton
    private lateinit var favoriteBtn: Button
    private lateinit var modeBtn: Button
    private lateinit var repeatBtn: Button
    private lateinit var sleepBtn: Button
    private lateinit var speedBtn: Button
    private lateinit var statusText: TextView
    private lateinit var similarStatusText: TextView
    private lateinit var similarRetryBtn: Button
    private lateinit var similarAdapter: SongAdapter
    private var similarSongs: List<Song> = emptyList()
    private var similarJob: Job? = null
    private var similarForSongId: String? = null

    private lateinit var coordinator: PlayerCoordinator
    private val handler = Handler(Looper.getMainLooper())
    private var seeking = false

    private val ticker = object : Runnable {
        override fun run() {
            updateProgress()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_now_playing)

        titleText = findViewById(R.id.npTitle)
        channelText = findViewById(R.id.npChannel)
        thumb = findViewById(R.id.npThumb)
        seek = findViewById(R.id.npSeek)
        elapsed = findViewById(R.id.npElapsed)
        duration = findViewById(R.id.npDuration)
        playPause = findViewById(R.id.npPlayPause)
        playPause.backgroundTintList =
            android.content.res.ColorStateList.valueOf(Store.accentColor(this).colorInt)
        favoriteBtn = findViewById(R.id.npFavorite)
        modeBtn = findViewById(R.id.npMode)
        repeatBtn = findViewById(R.id.npRepeat)
        sleepBtn = findViewById(R.id.npSleep)
        speedBtn = findViewById(R.id.npSpeed)
        statusText = findViewById(R.id.npStatus)
        similarStatusText = findViewById(R.id.npSimilarStatus)
        similarRetryBtn = findViewById(R.id.npSimilarRetry)
        similarRetryBtn.setOnClickListener {
            val song = QueueManager.current
            if (song != null) loadSimilar(song, force = true)
        }
        refreshModeButton()
        refreshRepeatButton()
        refreshSleepButton()
        refreshSpeedButton()
        modeBtn.setOnClickListener {
            val next = NextMode.next(Store.nextMode(this))
            Store.setNextMode(this, next)
            refreshModeButton()
            coordinator.refreshPreparedNext()
            statusText.text = "Mode lanjut diganti: ${next.label}."
        }
        repeatBtn.setOnClickListener {
            val next = RepeatMode.next(Store.repeatMode(this))
            coordinator.setRepeatMode(next)
            refreshRepeatButton()
            statusText.text = "Mode ulang: ${next.label}."
        }
        sleepBtn.setOnClickListener { showSleepChooser() }
        speedBtn.setOnClickListener { showSpeedChooser() }
        findViewById<Button>(R.id.npQueue).setOnClickListener {
            startActivity(Intent(this, QueueActivity::class.java))
        }
        findViewById<Button>(R.id.npEqualizer).setOnClickListener { openEqualizer() }

        similarAdapter = SongAdapter(
            items = emptyList(),
            onSongClick = { song -> playSimilar(song) },
            onChannelClick = {},
            onMoreClick = { song ->
                SongMenu.show(
                    activity = this,
                    song = song,
                    coordinator = coordinator,
                    onStatus = { statusText.text = it },
                    onDownload = { downloadSong(it) },
                    onPlaylistChanged = { similarAdapter.refreshSong(song) }
                )
            },
            onFavoriteClick = { song -> onSimilarFavorite(song) },
            isFavorite = { song -> Store.isInActivePlaylist(this, song) }
        )
        val similarList = findViewById<RecyclerView>(R.id.npSimilarList)
        similarList.layoutManager = LinearLayoutManager(this)
        similarList.adapter = similarAdapter

        coordinator = PlayerCoordinator.get(this)
        bindCoordinatorUi()
        bindSong()
        refreshPlayPauseIcon()

        playPause.setOnClickListener { coordinator.togglePlayPause() }
        findViewById<ImageButton>(R.id.npNext).setOnClickListener { coordinator.playNext() }
        findViewById<ImageButton>(R.id.npPrev).setOnClickListener { coordinator.playPrevious() }
        findViewById<Button>(R.id.npLike).setOnClickListener {
            val song = QueueManager.current ?: return@setOnClickListener
            val nowLiked = Store.toggleActivePlaylist(this, song)
            val name = Store.activePlaylist(this).name
            statusText.text =
                if (nowLiked) "Disukai dan disimpan ke Playlist $name: ${song.title}"
                else "Sukai dibatalkan, dihapus dari Playlist $name: ${song.title}"
            refreshFavoriteButton()
        }
        findViewById<Button>(R.id.npDislike).setOnClickListener {
            val song = QueueManager.current ?: return@setOnClickListener
            coordinator.dislikeSong(song)
            statusText.text =
                "Tidak disukai: ${song.title}. Lagu ini tidak akan tampil lagi."
        }
        favoriteBtn.setOnClickListener {
            val song = QueueManager.current ?: return@setOnClickListener
            val nowFavorite = Store.toggleActivePlaylist(this, song)
            val name = Store.activePlaylist(this).name
            statusText.text =
                if (nowFavorite) "Ditambahkan ke Playlist $name: ${song.title}"
                else "Dihapus dari Playlist $name: ${song.title}"
            refreshFavoriteButton()
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    elapsed.text = Song.formatDuration(progress / 1000L)
                    updateSeekDescription(progress.toLong(), seek.max.toLong())
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) { seeking = true }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                seeking = false
                coordinator.seekTo((sb?.progress ?: 0).toLong())
                statusText.text =
                    "Posisi dipindah ke ${humanTime((sb?.progress ?: 0).toLong())}."
            }
        })

        bindSong()
    }

    private var boundSongId: String? = null

    private fun bindIfChanged() {
        val id = QueueManager.current?.id
        if (id != boundSongId) bindSong()
    }

    private fun bindSong() {
        val song = QueueManager.current
        if (song == null) {
            titleText.text = "Belum ada lagu yang diputar"
            channelText.text = ""
            boundSongId = null
            similarSongs = emptyList()
            similarForSongId = null
            similarAdapter.submit(emptyList())
            similarRetryBtn.visibility = View.GONE
            similarStatusText.text =
                "Belum ada lagu yang diputar, jadi belum ada lagu serupa."
            statusText.text = "Belum ada lagu. Kembali ke Beranda, cari lagu, lalu putar."
            return
        }
        boundSongId = song.id
        titleText.text = song.title
        channelText.text = song.channel
        if (song.thumbnailUrl.isNotBlank()) thumb.load(song.thumbnailUrl) { crossfade(false); size(480, 360) }
        duration.text = Song.formatDuration(song.durationSeconds)
        seek.max = (song.durationSeconds * 1000).toInt().coerceAtLeast(0)
        updateSeekDescription(coordinator.currentPositionMs(), seek.max.toLong())
        refreshFavoriteButton()
        refreshPlayPauseIcon()
        loadSimilar(song)
    }

    // --------------------------------------------------------- lagu serupa

    /**
     * Muat lagu serupa di latar; lagu berjalan tidak terganggu.
     *
     * Perbaikan 2026-12-11 (tangkapan layar Lutfi: di bawah Mode Lanjut
     * kosong hitam): keadaan lagu serupa kini punya STATUS SENDIRI
     * ([similarStatusText]) yang tidak tertimpa status "Memutar: ..."
     * dari coordinator — sebelumnya status memuat/gagal ditulis ke
     * statusText yang sama lalu langsung ditimpa, jadi kegagalan tidak
     * pernah terbaca. Gagal/kosong -> status jujur + tombol coba lagi,
     * tidak ada lagi ruang kosong yang diam.
     */
    private fun loadSimilar(song: Song, force: Boolean = false) {
        if (!force && similarForSongId == song.id) {
            // Sudah terisi, atau sedang dimuat untuk lagu yang sama:
            // jangan mulai ulang (bindSong bisa terpanggil lagi saat
            // koneksi pemutar tersambung).
            if (similarSongs.isNotEmpty() || similarJob?.isActive == true) return
        }
        similarForSongId = song.id
        similarSongs = emptyList()
        similarAdapter.submit(emptyList())
        similarRetryBtn.visibility = View.GONE
        similarStatusText.text = "Memuat lagu serupa..."
        similarJob?.cancel()
        similarJob = lifecycleScope.launch {
            try {
                val similar = withContext(Dispatchers.IO) {
                    similarFetcherOverride?.invoke(song)
                        ?: YoutubeRepository.similarSongs(song)
                }
                if (QueueManager.current?.id != song.id) return@launch
                similarSongs = similar
                similarAdapter.submit(similar.map { RowItem.SongRow(it) })
                if (similar.isEmpty()) {
                    similarStatusText.text =
                        "Belum ada lagu serupa untuk lagu ini. " +
                            "Mode lanjut tetap mencari lagu berikutnya saat lagu habis."
                    similarRetryBtn.visibility = View.VISIBLE
                } else {
                    similarStatusText.text =
                        "Ada ${similar.size} lagu serupa di bawah ini. " +
                            "Ketuk satu lagu untuk langsung memutarnya."
                    similarRetryBtn.visibility = View.GONE
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (QueueManager.current?.id == song.id) {
                    similarSongs = emptyList()
                    similarAdapter.submit(emptyList())
                    similarStatusText.text =
                        "Gagal memuat lagu serupa. Periksa internet lalu coba lagi; " +
                            "lagu yang sedang diputar tidak terganggu."
                    similarRetryBtn.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun playSimilar(song: Song) {
        val index = similarSongs.indexOfFirst { it.id == song.id }
        if (index < 0) return
        // Antrean mengikuti daftar lagu serupa ini.
        QueueManager.setQueue(similarSongs)
        coordinator.playIndex(index)
    }

    private fun onSimilarFavorite(song: Song) {
        val now = Store.toggleActivePlaylist(this, song)
        val name = Store.activePlaylist(this).name
        statusText.text =
            if (now) "Ditambahkan ke Playlist $name: ${song.title}"
            else "Dihapus dari Playlist $name: ${song.title}"
        similarAdapter.refreshSong(song)
    }

    private fun downloadSong(song: Song) {
        statusText.text = "Menyiapkan unduhan audio: ${song.title}"
        lifecycleScope.launch {
            try {
                val stream = withContext(Dispatchers.IO) { YoutubeRepository.resolveAudioStream(song) }
                val plan = AudioDownloader.plan(song, stream, Store.downloadFolder(this@NowPlayingActivity))
                val id = AudioDownloader.enqueue(this@NowPlayingActivity, plan)
                Store.recordDownload(this@NowPlayingActivity, song, plan.fileName, id)
                statusText.text =
                    "Mengunduh audio: ${song.title}. Berkas ${plan.fileName} tersimpan di halaman Unduhan."
            } catch (e: Throwable) {
                statusText.text =
                    "Unduhan gagal: ${song.title}. ${e.message ?: "Periksa koneksi internet lalu coba lagi."}"
            }
        }
    }

    // ------------------------------------------- ulang / timer / kecepatan

    private fun refreshModeButton() {
        val mode = Store.nextMode(this)
        modeBtn.text = "Mode lanjut: ${mode.label}"
        modeBtn.contentDescription =
            "Mode lanjut saat ini: ${mode.label}. Ketuk dua kali untuk mengganti mode lanjut."
    }

    private fun refreshRepeatButton() {
        val mode = Store.repeatMode(this)
        repeatBtn.text = "Ulang: ${mode.label}"
        repeatBtn.contentDescription =
            "Mode ulang saat ini: ${mode.label}. Ketuk dua kali untuk mengganti: Mati, Ulang Semua, Ulang Satu Lagu."
    }

    private fun refreshSleepButton() {
        sleepBtn.text = if (SleepTimer.isActive()) "Timer: Hidup" else "Timer Tidur"
        sleepBtn.contentDescription = "${SleepTimer.label()}. Ketuk dua kali untuk memilih lama timer tidur."
    }

    private fun showSleepChooser() {
        val labels = listOf("Mati") + SleepTimer.OPTIONS_MINUTES.map { "$it menit" }
        AlertDialog.Builder(this)
            .setTitle("Timer Tidur")
            .setItems(labels.toTypedArray()) { _, which ->
                val minutes = if (which == 0) 0 else SleepTimer.OPTIONS_MINUTES[which - 1]
                coordinator.setSleepTimer(minutes)
                refreshSleepButton()
            }
            .show()
    }

    private fun speedLabel(speed: Float): String =
        if (speed == 1.0f) "1x" else "${speed.toString().replace('.', ',')}x"

    private fun refreshSpeedButton() {
        val speed = Store.playbackSpeed(this)
        speedBtn.text = "Kecepatan: ${speedLabel(speed)}"
        speedBtn.contentDescription =
            "Kecepatan putar saat ini: ${speedLabel(speed)}. Ketuk dua kali untuk memilih kecepatan."
    }

    private fun showSpeedChooser() {
        val speeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
        val current = Store.playbackSpeed(this)
        AlertDialog.Builder(this)
            .setTitle("Kecepatan Putar")
            .setSingleChoiceItems(
                speeds.map { speedLabel(it) }.toTypedArray(),
                speeds.indexOfFirst { it == current }.coerceAtLeast(0)
            ) { dialog, which ->
                coordinator.setPlaybackSpeed(speeds[which])
                dialog.dismiss()
                refreshSpeedButton()
                statusText.text = "Kecepatan putar diganti: ${speedLabel(speeds[which])}."
            }
            .show()
    }

    /** Equalizer sistem Android; jujur bila perangkat tidak menyediakannya. */
    private fun openEqualizer() {
        val sessionId = TransportBridge.audioSessionId
        val intent = Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).apply {
            putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
            putExtra(AudioEffect.EXTRA_PACKAGE_NAME, packageName)
            putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
        }
        if (sessionId == 0 || intent.resolveActivity(packageManager) == null) {
            statusText.text =
                "Perangkat ini tidak menyediakan equalizer sistem untuk aplikasi ini. " +
                    "Pengaturan suara bisa dicoba dari Pengaturan suara HP."
            return
        }
        try {
            startActivityForResult(intent, REQUEST_EQUALIZER)
            statusText.text = "Membuka equalizer sistem."
        } catch (e: Throwable) {
            statusText.text = "Equalizer sistem tidak bisa dibuka di perangkat ini."
        }
    }

    // --------------------------------------------------------------- tampilan

    private fun refreshFavoriteButton() {
        val song = QueueManager.current
        val fav = song != null && Store.isInActivePlaylist(this, song)
        val label = if (fav) getString(R.string.favorite_remove) else getString(R.string.favorite_add)
        favoriteBtn.text = label
        favoriteBtn.contentDescription = label
        val likeBtn = findViewById<Button>(R.id.npLike)
        likeBtn.text = if (fav) "Sukai, terpilih" else "Sukai"
        likeBtn.contentDescription =
            if (fav) "Sukai, terpilih. Ketuk dua kali untuk membatalkan."
            else "Sukai. Ketuk dua kali untuk menyimpan ke Playlist."
        likeBtn.isSelected = fav
    }

    private fun refreshPlayPauseIcon() {
        val playing = coordinator.isPlaying()
        playPause.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        playPause.contentDescription = if (playing) getString(R.string.pause) else getString(R.string.play)
    }

    /** "3 menit 25 detik" — terbaca manusiawi oleh pembaca layar. */
    private fun humanTime(ms: Long): String {
        val totalSeconds = (ms / 1000).coerceAtLeast(0)
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return if (minutes > 0) "$minutes menit $seconds detik" else "$seconds detik"
    }

    private fun updateSeekDescription(positionMs: Long, durationMs: Long) {
        seek.contentDescription =
            "Posisi lagu: ${humanTime(positionMs)} dari ${humanTime(durationMs)}. " +
                "Geser untuk memindah posisi."
    }

    private fun updateProgress() {
        if (!seeking) {
            val pos = coordinator.currentPositionMs()
            val dur = coordinator.durationMs()
            if (pos >= 0) {
                if (seek.max <= 0 || dur > 0) seek.max = dur.toInt()
                seek.progress = pos.toInt().coerceIn(0, seek.max.coerceAtLeast(0))
                elapsed.text = Song.formatDuration(pos / 1000)
                updateSeekDescription(pos, seek.max.toLong())
            }
            if (dur > 0) duration.text = Song.formatDuration(dur / 1000)
        }
        refreshPlayPauseIcon()
        refreshSleepButton()
    }

    override fun onStart() {
        super.onStart()
        handler.post(ticker)
    }

    override fun onStop() {
        handler.removeCallbacks(ticker)
        super.onStop()
    }


    /** Pasang callback tampilan ke koordinator singleton (seumur proses). */
    private fun bindCoordinatorUi() {
        coordinator.bindUi(
            owner = this,
            onSongStarted = { bindSong() },
            onStatus = { msg -> statusText.text = msg },
            onPlaybackStateChanged = { refreshPlayPauseIcon(); bindIfChanged() }
        )
    }

    override fun onResume() {
        super.onResume()
        if (::coordinator.isInitialized) bindCoordinatorUi()
    }

    override fun onDestroy() {
        // Koordinator singleton TIDAK dimatikan: antrean & tombol
        // notifikasi harus tetap bekerja di luar aplikasi.
        coordinator.unbindUi(this)
        super.onDestroy()
    }

    companion object {
        private const val REQUEST_EQUALIZER = 2001

        /** Pengait tes lagu serupa (Robolectric tanpa jaringan). */
        var similarFetcherOverride: ((Song) -> List<Song>)? = null
    }
}
