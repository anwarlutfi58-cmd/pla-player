package com.pla.player

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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

        InstrumentationRegistry.getInstrumentation().runOnMainSync {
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
