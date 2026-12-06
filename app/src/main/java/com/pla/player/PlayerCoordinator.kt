package com.pla.player

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Shared playback logic for MainActivity and NowPlayingActivity:
 * resolves the audio stream on a background thread, then plays it through
 * the shared MediaController. Auto-advances to the next queued song and
 * retries once with a fresh stream URL when a stream expires.
 */
class PlayerCoordinator(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val onSongStarted: (Song) -> Unit,
    private val onStatus: (String) -> Unit,
    private val onPlaybackStateChanged: () -> Unit
) : Player.Listener {

    var controller: MediaController? = null
    private var retriedSongId: String? = null

    fun attach(controller: MediaController) {
        this.controller = controller
        controller.addListener(this)
    }

    fun playIndex(index: Int) {
        val song = QueueManager.select(index) ?: return
        playSong(song)
    }

    fun playCurrent() {
        QueueManager.current?.let { playSong(it) }
    }

    private fun playSong(song: Song) {
        val ctrl = controller
        if (ctrl == null) {
            onStatus("Pemutar belum siap, coba lagi sebentar.")
            return
        }
        onStatus("Memuat lagu: ${song.title}")
        scope.launch {
            try {
                val url = withContext(Dispatchers.IO) { YoutubeRepository.resolveAudioUrl(song) }
                val item = MediaItem.Builder()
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
                ctrl.setMediaItem(item)
                ctrl.prepare()
                ctrl.play()
                Store.addToHistory(appContext, song)
                retriedSongId = null
                onSongStarted(song)
                onStatus("Memutar: ${song.title}, oleh ${song.channel}")
            } catch (e: Exception) {
                onStatus("Gagal memutar lagu. ${e.message ?: "Periksa koneksi internet."}")
            }
        }
    }

    fun togglePlayPause() {
        val ctrl = controller ?: return
        if (ctrl.isPlaying) ctrl.pause() else ctrl.play()
        onPlaybackStateChanged()
    }

    fun playNext() {
        val next = QueueManager.nextIndex()
        if (next == -1) {
            onStatus("Tidak ada lagu berikutnya.")
            return
        }
        playIndex(next)
    }

    fun playPrevious() {
        val prev = QueueManager.previousIndex()
        if (prev == -1) {
            onStatus("Tidak ada lagu sebelumnya.")
            return
        }
        playIndex(prev)
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_ENDED) {
            playNext()
        }
        onPlaybackStateChanged()
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        onPlaybackStateChanged()
    }

    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
        val song = QueueManager.current
        if (song != null && retriedSongId != song.id) {
            // Stream URLs expire; drop the cached URL and try once more.
            retriedSongId = song.id
            YoutubeRepository.clearCachedStream(song)
            onStatus("Aliran lagu terputus, mencoba memuat ulang.")
            playSong(song)
        } else {
            onStatus("Gagal memutar lagu. Aliran mungkin sudah kedaluwarsa atau koneksi bermasalah.")
        }
    }
}
