package com.pla.player

import androidx.media3.common.Player

/**
 * Jembatan perintah transport dari notifikasi / Bluetooth (AVRCP) /
 * tombol media ke logika antrean aplikasi.
 *
 * Akar masalah "tombol Berikutnya hilang di notifikasi": pemutar hanya
 * memegang SATU media item, jadi Media3 menganggap tidak ada lagu
 * berikutnya dan menyembunyikan tombolnya. Sekarang:
 *  - [PlaybackService] membungkus ExoPlayer dengan ForwardingPlayer yang
 *    selalu mengiklankan perintah di [REQUIRED_COMMANDS] (Sebelumnya,
 *    Putar/Jeda, Berikutnya, Berhenti, geser posisi), dan
 *  - perintah Berikutnya/Sebelumnya diteruskan ke handler yang didaftarkan
 *    [PlayerCoordinator] (yang tahu antrean + mode lanjut); bila tidak ada
 *    handler hidup (aplikasi ditutup tapi lagu jalan), service sendiri
 *    yang memajukan antrean dari [QueueManager].
 */
object TransportBridge {
    enum class Action { NEXT, PREVIOUS, STOP }

    @Volatile
    var handler: ((Action) -> Unit)? = null

    /** Sesi audio pemutar service, untuk membuka equalizer sistem. */
    @Volatile
    var audioSessionId: Int = 0

    /** Perintah yang WAJIB diiklankan ke notifikasi & Bluetooth. */
    val REQUIRED_COMMANDS: IntArray = intArrayOf(
        Player.COMMAND_PLAY_PAUSE,
        Player.COMMAND_STOP,
        Player.COMMAND_SEEK_TO_NEXT,
        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_PREVIOUS,
        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
        Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
        Player.COMMAND_GET_TIMELINE,
        Player.COMMAND_GET_METADATA
    )
}
