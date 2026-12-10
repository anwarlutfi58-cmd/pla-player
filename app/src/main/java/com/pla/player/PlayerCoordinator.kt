package com.pla.player

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Shared playback logic for MainActivity and NowPlayingActivity.
 *
 * Playback paths, in order:
 *  1. The shared MediaController connected to [PlaybackService]
 *     (background playback + media notification) — the primary path.
 *  2. A local ExoPlayer ([FallbackPlayback]) used only when the service
 *     connection has failed completely after all retries, so a tapped
 *     song still produces sound instead of a dead-end message.
 *
 * When the controller is not connected yet, a tap is QUEUED
 * ([pendingSong]) and executed automatically as soon as the connection
 * arrives; the activity is asked to reconnect via [onNeedReconnect].
 */
@androidx.media3.common.util.UnstableApi
class PlayerCoordinator(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val onSongStarted: (Song) -> Unit,
    private val onStatus: (String) -> Unit,
    private val onPlaybackStateChanged: () -> Unit,
    private val onNeedReconnect: () -> Unit = {}
) : Player.Listener {

    var controller: MediaController? = null
        private set

    private var retriedSongId: String? = null

    /** Song tapped while the controller was still connecting. */
    private var pendingSong: Song? = null

    /** True once the service connection has given up after all retries. */
    private var serviceFailed = false
    private var serviceError: String? = null

    private var fallbackListenerAttached = false

    /** Song most recently started (for saving its last position). */
    private var lastPlayedSong: Song? = null

    init {
        // Kualitas Streaming pilihan pengguna ditanam ke pemilih format.
        YoutubeRepository.streamingQuality = Store.streamingQuality(appContext)
    }

    /** Simpan posisi lagu yang sedang berjalan sebelum pindah lagu / jeda. */
    private fun saveCurrentPosition() {
        val song = lastPlayedSong ?: return
        val pos = activePlayer()?.currentPosition ?: return
        if (pos > 0) Store.saveLastPosition(appContext, song.id, pos)
    }

    fun attach(controller: MediaController) {
        this.controller = controller
        controller.addListener(this)
        val pending = pendingSong
        if (pending != null) {
            pendingSong = null
            playSong(pending)
        }
    }

    /**
     * Called by PlayerConnection when every connection attempt failed.
     * A queued tap is rerouted to the local fallback player; future taps
     * go straight to the fallback instead of dead-ending.
     */
    fun onServiceConnectionFailed(error: String) {
        serviceFailed = true
        serviceError = error
        Log.e(PlayerConnection.TAG, "Mengalihkan ke pemutar lokal. Sebab: $error")
        val pending = pendingSong
        if (pending != null) {
            pendingSong = null
            onStatus("Pemutar latar tidak terhubung ($error). Memutar langsung di aplikasi.")
            playViaFallback(pending)
        }
    }

    fun playIndex(index: Int) {
        val song = QueueManager.select(index) ?: return
        playSong(song)
    }

    fun playCurrent() {
        QueueManager.current?.let { playSong(it) }
    }

    private fun playSong(song: Song) {
        if (lastPlayedSong != null && lastPlayedSong!!.id != song.id) saveCurrentPosition()
        when {
            controller != null -> playViaController(song)
            serviceFailed -> playViaFallback(song)
            else -> {
                // Still connecting: queue the tap, nudge a reconnect, and
                // tell the user honestly what is happening.
                pendingSong = song
                onStatus("Menghubungkan ke pemutar...")
                onNeedReconnect()
            }
        }
    }

    private fun mediaItemFor(song: Song, url: String): MediaItem =
        MediaItem.Builder()
            .setUri(Uri.parse(url))
            .setMediaId(song.id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(song.title)
                    .setArtist(song.channel)
                    .setArtworkUri(if (song.thumbnailUrl.isBlank()) null else Uri.parse(song.thumbnailUrl))
                    .build()
            )
            .build()

    private fun playViaController(song: Song) {
        val ctrl = controller ?: return
        onStatus("Memuat lagu: ${song.title}")
        scope.launch {
            try {
                val url = withContext(Dispatchers.IO) { YoutubeRepository.resolveAudioUrl(song) }
                ctrl.setMediaItem(mediaItemFor(song, url))
                ctrl.prepare()
                resumePosition(song)?.let { ctrl.seekTo(it) }
                ctrl.play()
                onPlayed(song)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onStatus("Gagal memutar lagu. ${e.message ?: "Periksa koneksi internet."}")
            }
        }
    }

    private fun playViaFallback(song: Song) {
        onStatus("Memuat lagu: ${song.title}")
        scope.launch {
            try {
                val url = withContext(Dispatchers.IO) { YoutubeRepository.resolveAudioUrl(song) }
                val player = FallbackPlayback.get(appContext)
                attachFallbackListener(player)
                player.setMediaItem(mediaItemFor(song, url))
                player.prepare()
                resumePosition(song)?.let { player.seekTo(it) }
                player.play()
                onPlayed(song)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onStatus("Gagal memutar lagu. ${e.message ?: "Periksa koneksi internet."}")
            }
        }
    }

    /** Posisi lanjut bila saklar "Ingat posisi terakhir lagu" hidup & posisi tersimpan cukup berarti. */
    private fun resumePosition(song: Song): Long? {
        val pos = Store.lastPosition(appContext, song.id)
        return if (pos > 5_000L) pos else null
    }

    /**
     * Pra-muat lagu berikutnya (resolusi URL masuk cache resolusi)
     * menurut antrean / mode lanjut aktif, supaya perpindahan lagu
     * tidak menunggu dari nol — bagian dari paket tahan sinyal jelek.
     */
    private fun prefetchNext() {
        val queue = QueueManager.queue
        val curIdx = QueueManager.currentIndex
        if (queue.isEmpty() || curIdx < 0) return
        val nextIdx = when (Store.nextMode(appContext)) {
            NextMode.CHANNEL -> NextPlanner.channelNext(queue, curIdx, playedIds)
            NextMode.SHUFFLE -> -1 // acak tidak bisa dipra-muat dengan pasti
            NextMode.MIX -> NextPlanner.sequentialNext(queue.size, curIdx)
        }
        val next = queue.getOrNull(nextIdx) ?: return
        scope.launch {
            withContext(Dispatchers.IO) { YoutubeRepository.prefetch(next) }
        }
    }

    private fun onPlayed(song: Song) {
        lastPlayedSong = song
        playedIds.add(song.id)
        Store.addToHistory(appContext, song)
        prefetchNext()
        retriedSongId = null
        onSongStarted(song)
        onStatus("Memutar: ${song.title}, oleh ${song.channel}")
    }

    private fun attachFallbackListener(player: Player) {
        if (fallbackListenerAttached) return
        fallbackListenerAttached = true
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    QueueManager.current?.let { Store.clearLastPosition(appContext, it.id) }
                    playNext()
                }
                this@PlayerCoordinator.onPlaybackStateChanged()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                this@PlayerCoordinator.onPlaybackStateChanged()
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                handleStreamError()
            }
        })
    }

    // --- Transport controls: controller first, fallback player second. ---

    private fun activePlayer(): Player? = controller ?: FallbackPlayback.peek()

    fun isPlaying(): Boolean = activePlayer()?.isPlaying == true

    fun currentPositionMs(): Long = activePlayer()?.currentPosition ?: 0L

    fun durationMs(): Long = activePlayer()?.duration ?: 0L

    fun seekTo(positionMs: Long) {
        activePlayer()?.seekTo(positionMs)
    }

    fun togglePlayPause() {
        val player = activePlayer() ?: run {
            // Nothing connected yet: re-try connecting a queued/current song.
            QueueManager.current?.let { playSong(it) }
            return
        }
        if (player.isPlaying) {
            saveCurrentPosition()
            player.pause()
        } else player.play()
        onPlaybackStateChanged()
    }

    fun playNext() {
        advance()
    }

    /** Ids already played from the current queue (repeat avoidance). */
    private val playedIds = mutableSetOf<String>()
    private var fetchingMore = false

    /**
     * Advance according to the persisted continuation mode
     * (Campur / Berdasarkan Channel / Acak). Used BOTH by the Next
     * button and by STATE_ENDED auto-advance, so they always agree.
     */
    private fun advance() {
        val queue = QueueManager.queue
        val curIdx = QueueManager.currentIndex
        val cur = QueueManager.current
        if (queue.isEmpty() || cur == null) {
            onStatus("Tidak ada lagu berikutnya.")
            return
        }
        when (Store.nextMode(appContext)) {
            NextMode.SHUFFLE -> {
                // New round once everything has been played.
                if (queue.all { it.id in playedIds }) playedIds.clear()
                val idx = NextPlanner.shuffleNext(queue, curIdx, playedIds)
                if (idx == -1) onStatus("Tidak ada lagu berikutnya.")
                else playIndex(idx)
            }
            NextMode.CHANNEL -> {
                val idx = NextPlanner.channelNext(queue, curIdx, playedIds)
                if (idx != -1) playIndex(idx) else fetchMoreFromChannel(cur)
            }
            NextMode.MIX -> {
                val idx = NextPlanner.sequentialNext(queue.size, curIdx)
                if (idx != -1) playIndex(idx) else fetchRelated(cur)
            }
        }
    }

    /** CHANNEL mode, queue has no more of this channel: fetch more. */
    private fun fetchMoreFromChannel(cur: Song) {
        if (fetchingMore) return
        fetchingMore = true
        onStatus("Mencari lagu lain dari channel ${cur.channel}...")
        scope.launch {
            try {
                val more = withContext(Dispatchers.IO) {
                    YoutubeRepository.channelSongs(ChannelResult("", cur.channel, ""))
                }
                val start = QueueManager.appendSongs(more)
                if (start != -1) {
                    playIndex(start)
                } else {
                    // Honest fallback to Campur — never a silent stop.
                    onStatus("Tidak ada lagi lagu dari channel ${cur.channel}. Beralih ke mode Campur.")
                    val idx = NextPlanner.sequentialNext(QueueManager.queue.size, QueueManager.currentIndex)
                    if (idx != -1) playIndex(idx) else fetchRelated(cur)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onStatus("Gagal mencari lagu dari channel ${cur.channel}. ${e.message ?: ""}")
            } finally {
                fetchingMore = false
            }
        }
    }

    /** MIX mode at the end of the queue: fetch related songs and go on. */
    private fun fetchRelated(cur: Song) {
        if (fetchingMore) return
        fetchingMore = true
        onStatus("Antrean habis, mencari lagu terkait...")
        scope.launch {
            try {
                val related = withContext(Dispatchers.IO) { YoutubeRepository.relatedSongs(cur) }
                val start = QueueManager.appendSongs(related)
                if (start != -1) {
                    playIndex(start)
                } else {
                    onStatus("Tidak ada lagu terkait lagi.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onStatus("Gagal mencari lagu terkait. ${e.message ?: "Periksa koneksi internet."}")
            } finally {
                fetchingMore = false
            }
        }
    }

    fun playPrevious() {
        val prev = QueueManager.previousIndex()
        if (prev == -1) {
            onStatus("Tidak ada lagu sebelumnya.")
            return
        }
        playIndex(prev)
    }

    // --- MediaController listener (service path). ---

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_ENDED) {
            // Lagu selesai penuh: posisi tersimpan dibersihkan agar
            // putar berikutnya mulai dari awal.
            QueueManager.current?.let { Store.clearLastPosition(appContext, it.id) }
            playNext()
        }
        if (playbackState == Player.STATE_BUFFERING) watchForLongBuffering()
        onPlaybackStateChanged()
    }

    /**
     * Kejujuran sinyal: bila buffering berlangsung lama (>15 detik),
     * status menyebut menunggu jaringan — aplikasi TIDAK mengklaim
     * anti-buffering; streaming memang tetap butuh internet.
     */
    private var bufferingWatchSongId: String? = null
    private fun watchForLongBuffering() {
        val song = QueueManager.current ?: return
        if (bufferingWatchSongId == song.id) return
        bufferingWatchSongId = song.id
        scope.launch {
            kotlinx.coroutines.delay(15_000)
            val player = activePlayer()
            if (player != null && player.playbackState == Player.STATE_BUFFERING &&
                QueueManager.current?.id == song.id
            ) {
                onStatus("Menunggu jaringan... sinyal lemah, lagu akan lanjut begitu jaringan kembali.")
            }
            bufferingWatchSongId = null
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        onPlaybackStateChanged()
    }

    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
        handleStreamError()
    }

    private fun handleStreamError() {
        val song = QueueManager.current
        if (song != null && retriedSongId != song.id) {
            // Stream URLs expire; drop the cached URL and try once more.
            retriedSongId = song.id
            YoutubeRepository.clearCachedStream(song)
            onStatus("Aliran lagu terputus, mencoba memuat ulang.")
            if (controller != null) playViaController(song) else playViaFallback(song)
        } else {
            onStatus("Gagal memutar lagu. Aliran mungkin sudah kedaluwarsa atau koneksi bermasalah.")
        }
    }
}
