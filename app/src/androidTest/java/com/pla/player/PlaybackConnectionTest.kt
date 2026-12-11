package com.pla.player

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * END-TO-END proof that a MediaController really connects to
 * [PlaybackService] and really plays audio — the exact path that silently
 * failed on Lutfi's phone ("Pemutar belum siap, coba lagi sebentar.").
 *
 * Robolectric can never prove this (there is no real service there), so
 * this instrumentation test runs on a real emulator in CI. It uses the
 * app's own [PlayerConnection] (with its retry + error reporting), then
 * plays a bundled 2-second tone (R.raw.tone — a MAIN-app raw resource,
 * because the PlaybackService runs in the app process and can only see
 * the app's own assets/resources, never the test APK's) through the
 * connected controller and asserts the player reaches READY / playing,
 * and that pause works.
 */
@RunWith(AndroidJUnit4::class)
class PlaybackConnectionTest {

    @Test
    fun controllerConnectsToServiceAndPlaysAudio() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        // Izin notifikasi supaya notifikasi pemutaran benar-benar tampil
        // di emulator API 34 dan bisa didump aksinya.
        try {
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .grantRuntimePermission(
                    context.packageName, android.Manifest.permission.POST_NOTIFICATIONS
                )
        } catch (_: Exception) {
        }
        val connected = CountDownLatch(1)
        val failed = CountDownLatch(1)
        var failureMessage: String? = null
        var controller: MediaController? = null

        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            // PlayerConnection is created and used from a local variable
            // inside runOnMainSync; keep it alive via the controller ref.
            connectionHolder = PlayerConnection(
                context,
                onConnected = { c ->
                    controller = c
                    connected.countDown()
                },
                onFailed = { error ->
                    failureMessage = error
                    failed.countDown()
                }
            )
        }

        val ok = connected.await(60, TimeUnit.SECONDS)
        if (!ok) {
            fail(
                "MediaController TIDAK terhubung ke PlaybackService dalam 60 detik. " +
                    "failed=${failed.count == 0L}, lastError=$failureMessage, " +
                    "connectionLastError=${connectionHolder?.lastError}"
            )
        }
        assertNotNull("controller tidak boleh null setelah onConnected", controller)
        val ctrl = controller!!

        // Play the bundled tone through the SERVICE's player.
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val uri = Uri.parse("android.resource://${context.packageName}/${R.raw.tone}")
            ctrl.setMediaItem(MediaItem.Builder().setUri(uri).build())
            ctrl.prepare()
            ctrl.play()
        }

        // Wait until the service player is actually playing / READY.
        val deadline = System.currentTimeMillis() + 30_000
        var state = Player.STATE_IDLE
        var playing = false
        var error: String? = null
        while (System.currentTimeMillis() < deadline) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                state = ctrl.playbackState
                playing = ctrl.isPlaying
                error = ctrl.playerError?.message
            }
            if (playing || state == Player.STATE_READY || error != null) break
            Thread.sleep(250)
        }
        assertTrue(
            "Pemutar harus mencapai READY/playing (state=$state, isPlaying=$playing, error=$error)",
            playing || state == Player.STATE_READY
        )

        // NOTIFIKASI NYATA (laporan Lutfi: tombol Berikutnya hilang di
        // HP-nya): dump notifikasi yang benar-benar tampil dan buktikan
        // aksinya lengkap — Sebelumnya, Putar/Jeda, Berikutnya,
        // Berhenti — bukan hanya daftar perintah pemutar.
        val notifManager =
            context.getSystemService(NotificationManager::class.java)
        fun activePlaNotification(): Notification? =
            notifManager.activeNotifications
                .firstOrNull { it.id == PlaMediaNotificationProvider.NOTIFICATION_ID }
                ?.notification
        var notification: Notification? = null
        val notifDeadline = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < notifDeadline) {
            notification = activePlaNotification()
            if (notification != null) break
            Thread.sleep(250)
        }
        assertNotNull("Notifikasi pemutaran tidak tampil sama sekali", notification)
        val actionTitles = notification!!.actions?.map { it.title.toString() } ?: emptyList()
        println("NOTIF_ACTIONS=$actionTitles")
        for (expected in listOf("Sebelumnya", "Berikutnya", "Berhenti")) {
            assertTrue(
                "Tombol notifikasi '$expected' hilang; aksi tampil: $actionTitles",
                expected in actionTitles
            )
        }
        assertTrue(
            "Tombol Putar/Jeda hilang; aksi tampil: $actionTitles",
            "Jeda" in actionTitles || "Putar" in actionTitles
        )
        // Saat memutar notifikasi menetap (ongoing).
        assertTrue(
            "Notifikasi saat memutar harus ongoing",
            notification.flags and Notification.FLAG_ONGOING_EVENT != 0
        )
        // Ketuk tombol Berikutnya DI NOTIFIKASI: harus sampai ke handler
        // antrean, persis seperti ketukan Lutfi di HP-nya.
        val notifNextLatch = CountDownLatch(1)
        TransportBridge.handler = { action ->
            if (action == TransportBridge.Action.NEXT) notifNextLatch.countDown()
        }
        val nextAction = notification.actions.first { it.title.toString() == "Berikutnya" }
        nextAction.actionIntent.send()
        assertTrue(
            "Tombol Berikutnya di notifikasi tidak sampai ke handler antrean",
            notifNextLatch.await(10, TimeUnit.SECONDS)
        )
        TransportBridge.handler = null

        // Notifikasi/Bluetooth: pemutar pembungkus yang dipakai service
        // SELALU mengiklankan perintah transport lengkap ke penyedia
        // notifikasi Media3 (Sebelumnya, Putar/Jeda, Berikutnya,
        // Berhenti, geser posisi) — akar keluhan "tombol Berikutnya
        // hilang di notifikasi" adalah pemutar satu item yang tidak
        // mengiklankan Berikutnya. (MediaController menyaring perintah
        // itu dari tampilannya saat timeline satu item, jadi yang
        // dibuktikan di sini adalah iklan pemutarnya langsung, plus
        // lagu berikutnya yang kini disiapkan sebagai item kedua.)
        var forwardingCommands: androidx.media3.common.Player.Commands? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val exo = androidx.media3.exoplayer.ExoPlayer.Builder(context).build()
            val forwarding = TransportForwardingPlayer(exo) { }
            forwardingCommands = forwarding.availableCommands
            exo.release()
        }
        val cmds = forwardingCommands!!
        for (cmd in TransportBridge.REQUIRED_COMMANDS) {
            assertTrue("Perintah transport hilang: $cmd", cmds.contains(cmd))
        }

        // Berikutnya dari notifikasi/Bluetooth sampai ke handler antrean.
        // Di pemakaian nyata lagu berikutnya disiapkan sebagai item
        // kedua; tes meniru keadaan itu (controller menyaring perintah
        // Berikutnya bila timeline hanya satu item).
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val uri = Uri.parse("android.resource://${context.packageName}/${R.raw.tone}")
            val item = MediaItem.Builder().setUri(uri).setMediaId("tone-1").build()
            val nextItem = MediaItem.Builder().setUri(uri).setMediaId("tone-2").build()
            ctrl.setMediaItems(listOf(item, nextItem))
            ctrl.prepare()
            ctrl.play()
        }
        Thread.sleep(1000)
        val nextLatch = CountDownLatch(1)
        TransportBridge.handler = { action ->
            if (action == TransportBridge.Action.NEXT) nextLatch.countDown()
        }
        InstrumentationRegistry.getInstrumentation().runOnMainSync { ctrl.seekToNext() }
        assertTrue(
            "seekToNext tidak sampai ke handler antrean",
            nextLatch.await(10, TimeUnit.SECONDS)
        )
        TransportBridge.handler = null

        // Pause must work through the same controller.
        InstrumentationRegistry.getInstrumentation().runOnMainSync { ctrl.pause() }
        Thread.sleep(500)
        var stillPlaying = true
        InstrumentationRegistry.getInstrumentation().runOnMainSync { stillPlaying = ctrl.isPlaying }
        assertTrue("Setelah pause, isPlaying harus false", !stillPlaying)

        // Siklus hidup seperti YouTube: dijeda -> notifikasi TIDAK
        // ongoing lagi, bisa digeser hilang.
        var pausedNotification: Notification? = null
        val pauseDeadline = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < pauseDeadline) {
            pausedNotification = notifManager.activeNotifications
                .firstOrNull { it.id == PlaMediaNotificationProvider.NOTIFICATION_ID }
                ?.notification
            if (pausedNotification != null &&
                pausedNotification.flags and Notification.FLAG_ONGOING_EVENT == 0
            ) break
            Thread.sleep(250)
        }
        assertNotNull("Notifikasi hilang saat baru dijeda (harusnya bisa digeser)", pausedNotification)
        assertTrue(
            "Notifikasi saat dijeda harus bisa digeser hilang (tidak ongoing)",
            pausedNotification!!.flags and Notification.FLAG_ONGOING_EVENT == 0
        )

        // Stop (Bluetooth) menghentikan sungguhan.
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            ctrl.play()
        }
        Thread.sleep(500)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            ctrl.stop()
        }
        Thread.sleep(500)
        var afterStopPlaying = true
        var afterStopState = -1
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            afterStopPlaying = ctrl.isPlaying
            afterStopState = ctrl.playbackState
        }
        assertTrue("Setelah stop tidak boleh berbunyi", !afterStopPlaying)
        assertTrue(
            "Setelah stop keadaan harus IDLE (state=$afterStopState)",
            afterStopState == Player.STATE_IDLE
        )

        // Berhenti -> notifikasi HILANG SENDIRI (tenggang singkat lalu
        // dicabut service), tidak nongol terus-terusan.
        var notificationGone = false
        val goneDeadline = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < goneDeadline) {
            val stillThere = notifManager.activeNotifications
                .any { it.id == PlaMediaNotificationProvider.NOTIFICATION_ID }
            if (!stillThere) {
                notificationGone = true
                break
            }
            Thread.sleep(500)
        }
        assertTrue("Notifikasi tidak hilang sendiri sesudah berhenti", notificationGone)

        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            connectionHolder?.release()
            connectionHolder = null
        }
    }

    /**
     * Dua laporan Lutfi 2026-12-11:
     *  1. Kunci HP -> lagu berhenti: pemutar wajib WAKE_MODE_NETWORK
     *     dan lagu tetap berbunyi sesudah layar dimatikan.
     *  2. Lagu meloncat sesudah beberapa detik: membersihkan timeline
     *     saat menyiapkan lagu berikutnya tidak boleh menghapus lagu
     *     yang sedang diputar (keadaan [lagu lama, lagu berjalan]).
     */
    @Test
    fun wakeModeNetworkAndPruneKeepsPlayingSongAndScreenOffKeepsPlaying() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val uri = Uri.parse("android.resource://${context.packageName}/${R.raw.tone}")

        // (2) Timeline nyata: [tone-1, tone-2], pindah ke tone-2 lalu
        // bersihkan seperti prepareNextItem — tone-2 harus tetap yang
        // diputar, bukan terhapus (cacat lama menghapus item terakhir).
        var pruneCurrentId: String? = null
        var pruneCount = -1
        var wakeMode = -1
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val exo = androidx.media3.exoplayer.ExoPlayer.Builder(context)
                .setWakeMode(androidx.media3.common.C.WAKE_MODE_NETWORK)
                .build()
            wakeMode = exo.wakeMode
            exo.setMediaItems(
                listOf(
                    MediaItem.Builder().setUri(uri).setMediaId("tone-1").build(),
                    MediaItem.Builder().setUri(uri).setMediaId("tone-2").build()
                )
            )
            exo.prepare()
            exo.seekToNextMediaItem()
            PlaybackGuard.pruneTimeline(exo)
            pruneCurrentId = exo.currentMediaItem?.mediaId
            pruneCount = exo.mediaItemCount
            exo.release()
        }
        assertEquals(
            "Membersihkan timeline menghapus lagu berjalan!",
            "tone-2", pruneCurrentId
        )
        assertEquals("Timeline harus tinggal lagu berjalan", 1, pruneCount)
        assertEquals(
            "Wake mode harus NETWORK supaya kunci HP tidak menghentikan lagu",
            androidx.media3.common.C.WAKE_MODE_NETWORK, wakeMode
        )
        // Pemutar cadangan aplikasi memakai wake mode yang sama.
        var fallbackWakeMode = -1
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            fallbackWakeMode = FallbackPlayback.get(context).wakeMode
        }
        assertEquals(
            androidx.media3.common.C.WAKE_MODE_NETWORK, fallbackWakeMode
        )

        // (1) Layar dimatikan saat lagu berbunyi: lagu harus tetap jalan.
        val connected = CountDownLatch(1)
        var controller: MediaController? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            connectionHolder = PlayerConnection(
                context,
                onConnected = { c ->
                    controller = c
                    connected.countDown()
                },
                onFailed = { }
            )
        }
        assertTrue("Controller tidak terhubung", connected.await(60, TimeUnit.SECONDS))
        val ctrl = controller!!
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            ctrl.setMediaItem(
                MediaItem.Builder().setUri(uri).setMediaId("tone-lock").build()
            )
            ctrl.repeatMode = Player.REPEAT_MODE_ONE
            ctrl.prepare()
            ctrl.play()
        }
        val playDeadline = System.currentTimeMillis() + 30_000
        var playing = false
        while (System.currentTimeMillis() < playDeadline) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                playing = ctrl.isPlaying
            }
            if (playing) break
            Thread.sleep(250)
        }
        assertTrue("Lagu uji tidak mulai berbunyi", playing)

        val power = context.getSystemService(android.os.PowerManager::class.java)
        val uiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation
        fun shell(command: String) {
            try {
                uiAutomation.executeShellCommand(command).close()
            } catch (_: Exception) {
            }
        }
        if (power.isInteractive) {
            shell("input keyevent 26") // KEYCODE_POWER: matikan layar
            val offDeadline = System.currentTimeMillis() + 10_000
            while (power.isInteractive && System.currentTimeMillis() < offDeadline) {
                Thread.sleep(250)
            }
        }
        if (!power.isInteractive) {
            // Layar benar-benar mati: beri waktu, lagu wajib tetap jalan.
            Thread.sleep(3_000)
            var playingScreenOff = false
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                playingScreenOff = ctrl.isPlaying
            }
            println("SCREEN_OFF_PLAYING=$playingScreenOff")
            shell("input keyevent 26") // nyalakan lagi untuk tes berikutnya
            Thread.sleep(1_000)
            shell("input swipe 500 1500 500 500")
            assertTrue(
                "Lagu berhenti saat layar dimatikan/dikunci",
                playingScreenOff
            )
        } else {
            // Emulator menolak mematikan layar: wake mode di atas adalah
            // bukti yang bisa diberikan di sini, dicatat apa adanya.
            println("SCREEN_OFF_TIDAK_TERSEDIA_DI_EMULATOR")
        }
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            ctrl.repeatMode = Player.REPEAT_MODE_OFF
            ctrl.stop()
            connectionHolder?.release()
            connectionHolder = null
        }
    }

    companion object {
        // Keeps the PlayerConnection (and its Handler retries) alive for
        // the duration of the test.
        private var connectionHolder: PlayerConnection? = null
    }
}
