package com.pla.player

import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Background playback: Media3 MediaSessionService + notifikasi media.
 *
 * Perbaikan notifikasi/Bluetooth 2026-12-11 (laporan Lutfi: tombol
 * Berikutnya hilang, Sebelumnya ada): pemutar dibungkus
 * [TransportForwardingPlayer] yang SELALU mengiklankan perintah
 * Sebelumnya/Putar-Jeda/Berikutnya/Berhenti/Geser, dan sesi diberi
 * preferensi tombol media eksplisit (Sebelumnya, Putar/Jeda,
 * Berikutnya) untuk tampilan ringkas notifikasi. Perintah
 * Berikutnya/Sebelumnya diteruskan ke [TransportBridge] (koordinator
 * UI yang tahu antrean); bila UI tidak hidup, service sendiri memajukan
 * antrean dari [QueueManager] supaya headset Bluetooth tetap bekerja.
 *
 * Audio focus ditangani ExoPlayer (handleAudioFocus: mengecil/jeda saat
 * telepon & aplikasi lain), dan cabut headset / Bluetooth putus =
 * jeda otomatis (handleAudioBecomingNoisy).
 */
@androidx.media3.common.util.UnstableApi
class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private var exoPlayer: ExoPlayer? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate() {
        super.onCreate()
        try {
            val player = ExoPlayer.Builder(this)
                .setLoadControl(PlayerFactory.loadControl(this))
                .setMediaSourceFactory(PlayerFactory.mediaSourceFactory(this))
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .setUsage(C.USAGE_MEDIA)
                        .build(),
                    /* handleAudioFocus = */ true
                )
                .setHandleAudioBecomingNoisy(true)
                .build()
            exoPlayer = player
            TransportBridge.audioSessionId = player.audioSessionId
            val forwarding = TransportForwardingPlayer(player) { action ->
                onTransportAction(action)
            }
            mediaSession = MediaSession.Builder(this, forwarding)
                .setMediaButtonPreferences(
                    listOf(
                        CommandButton.Builder(CommandButton.ICON_PREVIOUS)
                            .setPlayerCommand(Player.COMMAND_SEEK_TO_PREVIOUS)
                            .setDisplayName("Lagu sebelumnya")
                            .build(),
                        CommandButton.Builder(CommandButton.ICON_PLAY)
                            .setPlayerCommand(Player.COMMAND_PLAY_PAUSE)
                            .setDisplayName("Putar atau jeda")
                            .build(),
                        CommandButton.Builder(CommandButton.ICON_NEXT)
                            .setPlayerCommand(Player.COMMAND_SEEK_TO_NEXT)
                            .setDisplayName("Lagu berikutnya")
                            .build()
                    )
                )
                .setCallback(object : MediaSession.Callback {
                    override fun onConnect(
                        session: MediaSession,
                        controller: MediaSession.ControllerInfo
                    ): MediaSession.ConnectionResult {
                        Log.i(PlayerConnection.TAG, "Controller terhubung: ${controller.packageName}")
                        val result = super.onConnect(session, controller)
                        // Semua controller (termasuk sistem/Bluetooth)
                        // menerima perintah transport lengkap.
                        val commands = result.availablePlayerCommands.buildUpon()
                            .addAll(*TransportBridge.REQUIRED_COMMANDS)
                            .build()
                        return MediaSession.ConnectionResult.accept(
                            result.availableSessionCommands, commands
                        )
                    }

                    override fun onDisconnected(
                        session: MediaSession,
                        controller: MediaSession.ControllerInfo
                    ) {
                        Log.i(PlayerConnection.TAG, "Controller terputus: ${controller.packageName}")
                        super.onDisconnected(session, controller)
                    }
                })
                .build()
            Log.i(PlayerConnection.TAG, "PlaybackService siap (player + session dibuat).")
        } catch (t: Throwable) {
            // Throwable, bukan hanya Exception: di HP RAM kecil
            // OutOfMemoryError saat membuat player tidak boleh jadi
            // crash berulang — service berhenti bersih dan jalur
            // pemutar lokal mengambil alih dengan pesan jujur.
            Log.e(PlayerConnection.TAG, "GAGAL membuat player/session di PlaybackService", t)
            mediaSession = null
            stopSelf()
        }
    }

    /**
     * Berikutnya/Sebelumnya/Berhenti dari notifikasi atau Bluetooth.
     * Koordinator UI yang hidup menangani antrean+mode; tanpa UI,
     * service memajukan antrean sendiri dari QueueManager.
     */
    private fun onTransportAction(action: TransportBridge.Action) {
        val handler = TransportBridge.handler
        if (handler != null) {
            handler(action)
            return
        }
        val player = exoPlayer ?: return
        when (action) {
            TransportBridge.Action.STOP -> player.stop()
            TransportBridge.Action.NEXT -> {
                if (player.mediaItemCount > 1 &&
                    player.currentMediaItemIndex + 1 < player.mediaItemCount
                ) {
                    player.seekToNextMediaItem()
                    player.play()
                } else {
                    serviceAdvance(next = true)
                }
            }
            TransportBridge.Action.PREVIOUS -> {
                val prev = QueueManager.previousIndex()
                if (prev != -1) servicePlayIndex(prev) else player.seekTo(0)
            }
        }
    }

    private fun serviceAdvance(next: Boolean) {
        val idx = if (next) QueueManager.nextIndex() else QueueManager.previousIndex()
        if (idx != -1) servicePlayIndex(idx)
    }

    private fun servicePlayIndex(index: Int) {
        val song = QueueManager.select(index) ?: return
        val player = exoPlayer ?: return
        serviceScope.launch {
            try {
                val url = withContext(Dispatchers.IO) {
                    YoutubeRepository.streamingQuality = Store.streamingQuality(this@PlaybackService)
                    YoutubeRepository.resolveAudioUrl(song)
                }
                player.setMediaItem(
                    MediaItem.Builder()
                        .setUri(Uri.parse(url))
                        .setMediaId(song.id)
                        .setMediaMetadata(
                            MediaMetadata.Builder()
                                .setTitle(song.title)
                                .setArtist(song.channel)
                                .setArtworkUri(
                                    if (song.thumbnailUrl.isBlank()) null
                                    else Uri.parse(song.thumbnailUrl)
                                )
                                .build()
                        )
                        .build()
                )
                player.prepare()
                player.play()
                Store.addToHistory(this@PlaybackService, song)
            } catch (e: Exception) {
                Log.e(PlayerConnection.TAG, "Service gagal memajukan lagu: ${e.message}")
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        mediaSession?.run {
            release()
        }
        exoPlayer?.release()
        exoPlayer = null
        mediaSession = null
        super.onDestroy()
    }
}

/**
 * Pembungkus pemutar yang selalu mengiklankan perintah transport
 * lengkap ke notifikasi & Bluetooth (AVRCP), dan meneruskan
 * Berikutnya/Sebelumnya/Berhenti ke logika antrean aplikasi —
 * bukan ke timeline ExoPlayer yang mungkin hanya berisi satu item.
 */
@androidx.media3.common.util.UnstableApi
class TransportForwardingPlayer(
    player: Player,
    private val onAction: (TransportBridge.Action) -> Unit
) : ForwardingPlayer(player) {

    override fun getAvailableCommands(): Player.Commands =
        super.getAvailableCommands().buildUpon()
            .addAll(*TransportBridge.REQUIRED_COMMANDS)
            .build()

    override fun seekToNext() {
        onAction(TransportBridge.Action.NEXT)
    }

    override fun seekToNextMediaItem() {
        // Item siap di timeline: lompat langsung (cepat). Tanpa item
        // siap, serahkan ke logika antrean.
        if (mediaItemCount > 1 && currentMediaItemIndex + 1 < mediaItemCount) {
            super.seekToNextMediaItem()
        } else {
            onAction(TransportBridge.Action.NEXT)
        }
    }

    override fun seekToPrevious() {
        onAction(TransportBridge.Action.PREVIOUS)
    }

    override fun seekToPreviousMediaItem() {
        onAction(TransportBridge.Action.PREVIOUS)
    }

    override fun stop() {
        // Berhenti sungguhan di pemutar. Tidak diteruskan ke handler:
        // koordinator sendiri memanggil stop() lewat controller, dan
        // meneruskannya lagi akan berputar tanpa akhir. UI menerima
        // perubahan keadaan lewat listener pemutar.
        super.stop()
    }
}
