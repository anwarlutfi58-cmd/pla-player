package com.pla.player

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import coil.load

/** Full Now Playing screen: big artwork, seek bar, prev/play/next, favorite. */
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
    private lateinit var statusText: TextView

    private var connection: PlayerConnection? = null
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
        // Tombol putar mengikuti warna keseluruhan pilihan pengguna.
        playPause.backgroundTintList =
            android.content.res.ColorStateList.valueOf(Store.accentColor(this).colorInt)
        favoriteBtn = findViewById(R.id.npFavorite)
        modeBtn = findViewById(R.id.npMode)
        statusText = findViewById(R.id.npStatus)
        refreshModeButton()
        modeBtn.setOnClickListener {
            val next = NextMode.next(Store.nextMode(this))
            Store.setNextMode(this, next)
            refreshModeButton()
            statusText.text = "Mode lanjut diganti: ${next.label}."
        }

        coordinator = PlayerCoordinator(
            appContext = applicationContext,
            scope = lifecycleScope,
            onSongStarted = { bindSong() },
            onStatus = { msg -> statusText.text = msg },
            onPlaybackStateChanged = { refreshPlayPauseIcon(); bindIfChanged() },
            onNeedReconnect = { connection?.reconnect() }
        )
        connection = PlayerConnection(
            this,
            onConnected = { controller ->
                coordinator.attach(controller)
                bindSong()
                refreshPlayPauseIcon()
            },
            onFailed = { error -> coordinator.onServiceConnectionFailed(error) }
        )

        playPause.setOnClickListener { coordinator.togglePlayPause() }
        findViewById<ImageButton>(R.id.npNext).setOnClickListener { coordinator.playNext() }
        findViewById<ImageButton>(R.id.npPrev).setOnClickListener { coordinator.playPrevious() }
        favoriteBtn.setOnClickListener {
            val song = QueueManager.current ?: return@setOnClickListener
            val nowFavorite = Store.toggleFavorite(this, song)
            statusText.text = if (nowFavorite) "Ditambahkan ke Playlist: ${song.title}" else "Dihapus dari Playlist: ${song.title}"
            refreshFavoriteButton()
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) elapsed.text = Song.formatDuration(progress / 1000L)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) { seeking = true }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                seeking = false
                coordinator.seekTo((sb?.progress ?: 0).toLong())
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
            return
        }
        boundSongId = song.id
        titleText.text = song.title
        channelText.text = song.channel
        if (song.thumbnailUrl.isNotBlank()) thumb.load(song.thumbnailUrl)
        duration.text = Song.formatDuration(song.durationSeconds)
        seek.max = (song.durationSeconds * 1000).toInt().coerceAtLeast(0)
        refreshFavoriteButton()
        refreshPlayPauseIcon()
    }

    private fun refreshModeButton() {
        val mode = Store.nextMode(this)
        modeBtn.text = "Mode lanjut: ${mode.label}"
        modeBtn.contentDescription =
            "Mode lanjut saat ini: ${mode.label}. Ketuk dua kali untuk mengganti mode lanjut."
    }

    private fun refreshFavoriteButton() {
        val song = QueueManager.current
        val fav = song != null && Store.isFavorite(this, song)
        val label = if (fav) getString(R.string.favorite_remove) else getString(R.string.favorite_add)
        favoriteBtn.text = label
        favoriteBtn.contentDescription = label
    }

    private fun refreshPlayPauseIcon() {
        val playing = coordinator.isPlaying()
        playPause.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        playPause.contentDescription = if (playing) getString(R.string.pause) else getString(R.string.play)
    }

    private fun updateProgress() {
        if (!seeking) {
            val pos = coordinator.currentPositionMs()
            val dur = coordinator.durationMs()
            if (pos >= 0) {
                if (seek.max <= 0 || dur > 0) seek.max = dur.toInt()
                seek.progress = pos.toInt().coerceIn(0, seek.max.coerceAtLeast(0))
                elapsed.text = Song.formatDuration(pos / 1000)
            }
            if (dur > 0) duration.text = Song.formatDuration(dur / 1000)
        }
        refreshPlayPauseIcon()
    }

    override fun onStart() {
        super.onStart()
        handler.post(ticker)
    }

    override fun onStop() {
        handler.removeCallbacks(ticker)
        super.onStop()
    }

    override fun onDestroy() {
        connection?.release()
        connection = null
        super.onDestroy()
    }
}
