package com.pla.player

import android.app.PendingIntent
import android.content.Context
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.core.graphics.drawable.IconCompat
import androidx.core.app.NotificationCompat
import androidx.media.app.NotificationCompat as MediaNotificationCompat
import android.support.v4.media.session.MediaSessionCompat
import androidx.media3.common.Player
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import com.google.common.collect.ImmutableList

/**
 * Siklus hidup notifikasi pemutaran seperti YouTube (laporan Lutfi
 * 2026-12-11: "notifikasinya nggak bisa otomatis menghilang kayak
 * YouTube, masa nongol terus-terusan kalau nggak sedang diputar").
 *
 *  - MEMUTAR (atau memuat untuk memutar): notifikasi MENETAP
 *    (ongoing, tidak bisa digeser hilang).
 *  - DIJEDA: notifikasi TIDAK ongoing — bisa digeser hilang, dan
 *    menggesernya menghentikan service dengan bersih (deleteIntent).
 *  - BERHENTI / SELESAI / antrean habis: notifikasi HILANG SENDIRI
 *    (service mencabutnya, lihat PlaybackService).
 *
 * Logika murni, dites unit.
 */
object NotificationLifecycle {
    enum class Mode { ONGOING, DISMISSIBLE, HIDE }

    fun mode(playbackState: Int, playWhenReady: Boolean, isPlaying: Boolean): Mode =
        when {
            playbackState == Player.STATE_IDLE ||
                playbackState == Player.STATE_ENDED -> Mode.HIDE
            isPlaying || (playbackState == Player.STATE_BUFFERING && playWhenReady) ->
                Mode.ONGOING
            else -> Mode.DISMISSIBLE
        }
}

/**
 * Penyedia notifikasi SENDIRI (perbaikan 2026-12-11).
 *
 * Kenapa tidak cukup penyedia bawaan Media3 1.4.1: di HP Lutfi tombol
 * Berikutnya STILL tidak ada di notifikasi, padahal pemutar pembungkus
 * sudah mengiklankan COMMAND_SEEK_TO_NEXT — iklan perintah ternyata
 * tidak menjadi tombol nyata (penyedia bawaan + panel media sistem
 * menyaringnya saat timeline hanya satu item). Di sini aksi notifikasi
 * ditulis EKSPLISIT dan selalu lengkap:
 *   Sebelumnya | Putar/Jeda | Berikutnya | Berhenti
 * dengan tiga pertama tampil di tampilan ringkas (compact view).
 * Tombol yang sama juga didaftarkan sebagai custom layout sesi supaya
 * panel media sistem (Quick Settings) menampilkannya.
 */
@androidx.media3.common.util.UnstableApi
class PlaMediaNotificationProvider(
    private val context: Context
) : MediaNotification.Provider {

    override fun createNotification(
        mediaSession: MediaSession,
        customLayout: ImmutableList<CommandButton>,
        actionFactory: MediaNotification.ActionFactory,
        onNotificationChangedCallback: MediaNotification.Provider.Callback
    ): MediaNotification {
        return try {
            createNotificationGuarded(mediaSession, actionFactory)
        } catch (t: Throwable) {
            // Notifikasi gagal dibuat tidak boleh meng-crashing service
            // tepat saat lagu mulai (foreground service wajib tampil).
            android.util.Log.e(
                PlayerConnection.TAG, "Notifikasi pemutar gagal, pakai cadangan: ${t.message}", t
            )
            val fallback = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_play)
                .setContentTitle("PLA Player")
                .setContentText("Sedang memutar lagu")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build()
            MediaNotification(NOTIFICATION_ID, fallback)
        }
    }

    private fun createNotificationGuarded(
        mediaSession: MediaSession,
        actionFactory: MediaNotification.ActionFactory
    ): MediaNotification {
        val player = mediaSession.player
        val metadata = player.mediaMetadata
        val title = metadata.title?.toString()?.takeIf { it.isNotBlank() }
            ?: player.currentMediaItem?.mediaMetadata?.title?.toString()
            ?: "PLA Player"
        val artist = metadata.artist?.toString()?.takeIf { it.isNotBlank() }
            ?: player.currentMediaItem?.mediaMetadata?.artist?.toString()
            ?: ""
        val playing = player.isPlaying ||
            (player.playbackState == Player.STATE_BUFFERING && player.playWhenReady)
        val mode = NotificationLifecycle.mode(
            player.playbackState, player.playWhenReady, player.isPlaying
        )

        val contentIntent = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_play)
            .setContentTitle(title)
            .setContentText(artist)
            .setContentIntent(contentIntent)
            .setDeleteIntent(serviceIntent(ACTION_DISMISS, REQUEST_DISMISS))
            .setOngoing(mode == NotificationLifecycle.Mode.ONGOING)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            // Aksi EKSPLISIT, selalu lengkap — inilah perbaikan tombol
            // Berikutnya yang hilang.
            .addAction(
                actionFactory.createMediaAction(
                    mediaSession, icon(R.drawable.ic_prev),
                    "Sebelumnya", Player.COMMAND_SEEK_TO_PREVIOUS
                )
            )
            .addAction(
                actionFactory.createMediaAction(
                    mediaSession,
                    icon(if (playing) R.drawable.ic_pause else R.drawable.ic_play),
                    if (playing) "Jeda" else "Putar", Player.COMMAND_PLAY_PAUSE
                )
            )
            .addAction(
                actionFactory.createMediaAction(
                    mediaSession, icon(R.drawable.ic_next),
                    "Berikutnya", Player.COMMAND_SEEK_TO_NEXT
                )
            )
            .addAction(
                NotificationCompat.Action(
                    R.drawable.ic_stop, "Berhenti",
                    serviceIntent(ACTION_STOP, REQUEST_STOP)
                )
            )
            .setStyle(
                MediaNotificationCompat.MediaStyle()
                    .setMediaSession(MediaSessionCompat.Token.fromToken(mediaSession.platformToken))
                    .setShowActionsInCompactView(0, 1, 2)
            )

        return MediaNotification(NOTIFICATION_ID, builder.build())
    }

    override fun handleCustomCommand(
        mediaSession: MediaSession, customAction: String, extras: Bundle
    ): Boolean = false

    private fun icon(resId: Int): IconCompat =
        IconCompat.createWithResource(context, resId)

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (manager?.getNotificationChannel(CHANNEL_ID) == null) {
                manager?.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        context.getString(R.string.notification_channel_name),
                        NotificationManager.IMPORTANCE_LOW
                    )
                )
            }
        }
    }

    private fun serviceIntent(action: String, requestCode: Int): PendingIntent =
        PendingIntent.getService(
            context, requestCode,
            Intent(context, PlaybackService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    companion object {
        const val CHANNEL_ID = "pla_player_playback"
        const val NOTIFICATION_ID = 1001
        const val ACTION_DISMISS = "com.pla.player.action.DISMISS_NOTIFICATION"
        const val ACTION_STOP = "com.pla.player.action.STOP_PLAYBACK"
        private const val REQUEST_DISMISS = 3001
        private const val REQUEST_STOP = 3002

        /**
         * Tombol custom layout sesi (panel media sistem): Berikutnya dan
         * Berhenti didaftarkan eksplisit supaya panel tidak menyaringnya
         * saat timeline hanya berisi satu item.
         */
        fun customLayout(): ImmutableList<CommandButton> = ImmutableList.of(
            CommandButton.Builder()
                .setPlayerCommand(Player.COMMAND_SEEK_TO_NEXT)
                .setDisplayName("Berikutnya")
                .setIconResId(R.drawable.ic_next)
                .setEnabled(true)
                .build(),
            CommandButton.Builder()
                .setPlayerCommand(Player.COMMAND_STOP)
                .setDisplayName("Berhenti")
                .setIconResId(R.drawable.ic_stop)
                .setEnabled(true)
                .build()
        )
    }
}
