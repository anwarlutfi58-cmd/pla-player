package com.pla.player

import android.app.NotificationManager
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.net.Uri
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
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
 * Sebelumnya/Putar-Jeda/Berikutnya/Berhenti/Geser — penyedia
 * notifikasi Media3 menampilkan tombol dari perintah yang
 * diiklankan pemutar, jadi ketiganya kini selalu tampil. Perintah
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
    private val mainHandler = Handler(Looper.getMainLooper())
    /** Notifikasi pernah tampil untuk pemutaran ini (untuk siklus hidup). */
    private var notificationShown = false
    private var hidePostponements = 0
    private val hideNotificationRunnable: Runnable = object : Runnable {
        override fun run() {
        // Periksa ulang sebelum membunuh: bila lagu baru/pemulihan
        // aliran sudah jalan lagi dalam tenggang, jangan sentuh.
        val player = exoPlayer
        val stillPlaying = player != null && player.playWhenReady &&
            (player.playbackState == Player.STATE_READY ||
                player.playbackState == Player.STATE_BUFFERING)
        if (stillPlaying) return
        // Pengguna masih ingin lagu berbunyi dan koordinator sedang
        // mencari lagu lanjutan di latar: TUNDA pencabutan. Inilah
        // jalur mati-sendiri laporan Lutfi 2026-12-12 — lagu terakhir
        // antrean selesai, pencarian serupa butuh >8 detik, tenggang
        // membunuh service + notifikasi padahal daftar belum habis.
        if (TransportBridge.playbackWanted &&
            TransportBridge.continuationPending &&
            hidePostponements < MAX_HIDE_POSTPONEMENTS
        ) {
            hidePostponements++
            Log.i(
                PlayerConnection.TAG,
                "Pencabutan notifikasi ditunda: lagu lanjutan masih dicari " +
                    "($hidePostponements/$MAX_HIDE_POSTPONEMENTS)"
            )
            mainHandler.postDelayed(this, HIDE_GRACE_MS)
            return
        }
        shutdownPlayback("selesai/berhenti")
        }
    }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate() {
        super.onCreate()
        try {
            val player = ExoPlayer.Builder(this)
                .setRenderersFactory(
                    androidx.media3.exoplayer.DefaultRenderersFactory(this)
                        .setExtensionRendererMode(
                            androidx.media3.exoplayer.DefaultRenderersFactory
                                .EXTENSION_RENDERER_MODE_OFF
                        )
                )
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
                // Kunci HP -> lagu berhenti (laporan Lutfi 2026-12-11):
                // tanpa wake mode, CPU/Wi-Fi tidur saat layar mati dan
                // aliran streaming mati begitu buffer habis. WAKE_MODE_
                // NETWORK membuat ExoPlayer memegang wake lock + Wi-Fi
                // lock selama memutar/memuat (izin WAKE_LOCK sudah ada
                // di manifest), seperti aplikasi musik profesional.
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .build()
            exoPlayer = player
            TransportBridge.audioSessionId = player.audioSessionId
            val forwarding = TransportForwardingPlayer(player) { action ->
                onTransportAction(action)
            }
            // Notifikasi SENDIRI dengan aksi eksplisit
            // Sebelumnya/Putar-Jeda/Berikutnya/Berhenti: penyedia bawaan
            // Media3 1.4.1 di HP Lutfi tidak menampilkan tombol
            // Berikutnya walau perintahnya sudah diiklankan.
            setMediaNotificationProvider(PlaMediaNotificationProvider(this))
            player.addListener(notificationLifecycleListener)
            mediaSession = MediaSession.Builder(this, forwarding)
                .setCustomLayout(PlaMediaNotificationProvider.customLayout())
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
            // Proses sempat dibunuh sistem/HP (mis. sesudah aplikasi
            // dihapus dari aplikasi terakhir) lalu service hidup lagi:
            // lanjutkan antrean tersimpan bila pengguna memang sedang
            // memutar. Membuka aplikasi biasa tidak memutar sendiri
            // karena niat tersimpan mati sesudah Berhenti/jeda/selesai.
            PlayerCoordinator.get(this).resumePersistedIfWanted()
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
        try {
            onTransportActionGuarded(action)
        } catch (t: Throwable) {
            Log.e(PlayerConnection.TAG, "Perintah transport gagal: ${t.message}", t)
        }
    }

    private fun onTransportActionGuarded(action: TransportBridge.Action) {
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

    private fun servicePlayIndex(index: Int, attempts: Int = 0) {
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
            } catch (e: Throwable) {
                // Satu lagu gagal dimuat tidak boleh mematikan latar:
                // coba lagu berikutnya di antrean, dibatasi supaya
                // kegagalan total tidak berputar menghabiskan antrean.
                // Throwable: OOM di HP RAM kecil bukan crash.
                Log.e(PlayerConnection.TAG, "Service gagal memajukan lagu: ${e.message}")
                val next = QueueManager.nextIndex()
                if (next != -1 && attempts < 5) servicePlayIndex(next, attempts + 1)
            }
        }
    }

    /**
     * Siklus hidup notifikasi seperti YouTube:
     * memutar = menetap (provider ongoing), dijeda = bisa digeser
     * hilang (provider tidak ongoing + deleteIntent), berhenti /
     * selesai / antrean habis = hilang sendiri.
     * Keadaan selesai diberi tenggang singkat: koordinator biasanya
     * langsung memulai lagu berikutnya (sudah disiapkan); bila dalam
     * tenggang itu tidak ada lagu baru yang jalan, notifikasi dicabut
     * dan service berhenti bersih.
     */
    private val notificationLifecycleListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_READY, Player.STATE_BUFFERING -> {
                    notificationShown = true
                    hidePostponements = 0
                    mainHandler.removeCallbacks(hideNotificationRunnable)
                }
                Player.STATE_ENDED, Player.STATE_IDLE -> {
                    // IDLE dengan playWhenReady = sedang memuat/memulihkan
                    // aliran, BUKAN berhenti: tenggang pencabutan tidak
                    // boleh membunuh pemutaran yang sah (mis. pemulihan
                    // URL segar yang butuh >8 detik saat layar terkunci).
                    val recovering = playbackState == Player.STATE_IDLE &&
                        exoPlayer?.playWhenReady == true
                    if (notificationShown && !recovering) {
                        mainHandler.removeCallbacks(hideNotificationRunnable)
                        mainHandler.postDelayed(
                            hideNotificationRunnable, HIDE_GRACE_MS
                        )
                    }
                }
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (playWhenReady) {
                mainHandler.removeCallbacks(hideNotificationRunnable)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            PlaMediaNotificationProvider.ACTION_DISMISS -> {
                // Beri tahu koordinator: niat memutar mati, jangan
                // hidupkan lagi lagu saat controller tersambung ulang.
                TransportBridge.handler?.invoke(TransportBridge.Action.STOP)
                shutdownPlayback("notifikasi digeser hilang")
            }
            PlaMediaNotificationProvider.ACTION_STOP -> {
                TransportBridge.handler?.invoke(TransportBridge.Action.STOP)
                shutdownPlayback("tombol Berhenti di notifikasi")
            }
            else -> return super.onStartCommand(intent, flags, startId)
        }
        return START_NOT_STICKY
    }

    /** Berhenti bersih: lagu stop, notifikasi dicabut, service mati. */
    private fun shutdownPlayback(reason: String) {
        Log.i(PlayerConnection.TAG, "Pemutaran dihentikan & notifikasi dicabut: $reason")
        mainHandler.removeCallbacks(hideNotificationRunnable)
        notificationShown = false
        try {
            exoPlayer?.stop()
        } catch (_: Throwable) {
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        val manager = getSystemService(NotificationManager::class.java)
        manager?.cancel(PlaMediaNotificationProvider.NOTIFICATION_ID)
        stopSelf()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Menghapus aplikasi dari daftar aplikasi terakhir BUKAN
        // perintah berhenti (pertanyaan Lutfi 2026-12-12): selama
        // lagu berputar/memuat, service foreground + notifikasi tetap
        // hidup dan pemutaran menyusuri antrean di latar, seperti
        // YouTube. Berhenti hanya lewat tombol Berhenti, menggeser
        // notifikasi saat jeda, atau antrean+serupa benar-benar habis.
        val player = mediaSession?.player
        val playing = player != null && player.playWhenReady &&
            player.mediaItemCount > 0
        Log.i(
            PlayerConnection.TAG,
            "Aplikasi dihapus dari aplikasi terakhir; pemutaran " +
                if (playing) "LANJUT di latar." else "tidak berjalan, service berhenti."
        )
        if (playing) {
            // Pastikan logika antrean hidup seumur proses, tidak
            // bergantung activity yang baru saja dihapus.
            PlayerCoordinator.get(this)
            return
        }
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    companion object {
        /** Tenggang sebelum notifikasi hilang sendiri sesudah lagu selesai. */
        const val HIDE_GRACE_MS = 8_000L

        /** Penundaan tenggang selagi lagu lanjutan dicari (maks ±48 dtk). */
        const val MAX_HIDE_POSTPONEMENTS = 6
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(hideNotificationRunnable)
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
