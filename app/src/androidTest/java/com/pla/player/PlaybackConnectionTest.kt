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
 * plays a bundled 3-second tone (asset:///tone.wav) through the connected
 * controller and asserts the player reaches READY / playing, and that
 * pause works.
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
            ctrl.setMediaItem(MediaItem.Builder().setUri(Uri.parse("asset:///tone.wav")).build())
            ctrl.prepare()
            ctrl.play()
        }

        // Wait until the service player is actually playing / READY.
        val deadline = System.currentTimeMillis() + 30_000
        var state = Player.STATE_IDLE
        var playing = false
        while (System.currentTimeMillis() < deadline) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                state = ctrl.playbackState
                playing = ctrl.isPlaying
            }
            if (playing || state == Player.STATE_READY) break
            Thread.sleep(250)
        }
        assertTrue(
            "Pemutar harus mencapai READY/playing (state=$state, isPlaying=$playing)",
            playing || state == Player.STATE_READY
        )

        // Pause must work through the same controller.
        InstrumentationRegistry.getInstrumentation().runOnMainSync { ctrl.pause() }
        Thread.sleep(500)
        var stillPlaying = true
        InstrumentationRegistry.getInstrumentation().runOnMainSync { stillPlaying = ctrl.isPlaying }
        assertTrue("Setelah pause, isPlaying harus false", !stillPlaying)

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
