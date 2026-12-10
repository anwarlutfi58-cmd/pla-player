package com.pla.player

import android.content.Intent
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * Background playback: a Media3 MediaSessionService. Media3 automatically
 * runs it as a foreground service with a media notification (play/pause/
 * next/previous) while playing, so audio continues with the screen off
 * or the app in the background.
 *
 * Creation of the player/session is guarded: any failure is logged with
 * tag `PLA-Playback` (and the service stops cleanly) instead of crashing
 * silently and leaving every MediaController connection to fail with no
 * diagnosable cause.
 */
@androidx.media3.common.util.UnstableApi
class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null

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
            mediaSession = MediaSession.Builder(this, player)
                .setCallback(object : MediaSession.Callback {
                    override fun onConnect(
                        session: MediaSession,
                        controller: MediaSession.ControllerInfo
                    ): MediaSession.ConnectionResult {
                        Log.i(PlayerConnection.TAG, "Controller terhubung: ${controller.packageName}")
                        return super.onConnect(session, controller)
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
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }
}
