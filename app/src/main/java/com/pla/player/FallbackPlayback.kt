package com.pla.player

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer

/**
 * Last-resort in-app player, used ONLY when the connection to
 * [PlaybackService] has failed completely after all retries. It keeps the
 * promise that tapping a song always produces sound (or an honest error) —
 * never silence with no explanation.
 *
 * The service remains the primary path (background playback, media
 * notification). This singleton lives for the process lifetime so
 * MainActivity and NowPlayingActivity share one instance.
 */
@androidx.media3.common.util.UnstableApi
object FallbackPlayback {
    private var player: ExoPlayer? = null

    fun get(context: Context): ExoPlayer {
        player?.let { return it }
        // Buffer panjang yang sama dengan service utama; cache aliran
        // sengaja TIDAK dipakai di sini (satu pemilik cache saja:
        // PlaybackService) agar tidak bentrok kunci berkas cache.
        val created = ExoPlayer.Builder(context.applicationContext)
            .setRenderersFactory(
                androidx.media3.exoplayer.DefaultRenderersFactory(context.applicationContext)
                    .setExtensionRendererMode(
                        androidx.media3.exoplayer.DefaultRenderersFactory
                            .EXTENSION_RENDERER_MODE_OFF
                    )
            )
            .setLoadControl(PlayerFactory.loadControl(context))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                /* handleAudioFocus = */ true
            )
            .setHandleAudioBecomingNoisy(true)
            // Sama seperti service utama: layar dikunci tidak boleh
            // menghentikan lagu (wake lock + Wi-Fi lock saat memutar).
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player = created
        return created
    }

    fun peek(): ExoPlayer? = player
}
