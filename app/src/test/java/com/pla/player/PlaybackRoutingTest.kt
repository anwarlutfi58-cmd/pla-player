package com.pla.player

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Proves the fix for "Pemutar belum siap, coba lagi sebentar.":
 * a tap while the controller is not connected must be QUEUED (status
 * "Menghubungkan ke pemutar..." + a reconnect request), never a dead end;
 * and when the service connection fails completely, the queued tap must
 * be rerouted to the local fallback player with an honest explanation.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaybackRoutingTest {

    private fun song(id: String) =
        Song(id, "Judul $id", "Channel $id", 185, "", "https://www.youtube.com/watch?v=$id")

    @Test
    fun tapWhileConnectingIsQueuedAndTriggersReconnect() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val statuses = mutableListOf<String>()
        var reconnectRequests = 0
        val coordinator = PlayerCoordinator(
            appContext = ctx,
            scope = CoroutineScope(Dispatchers.Default),
            onSongStarted = {},
            onStatus = { statuses.add(it) },
            onPlaybackStateChanged = {},
            onNeedReconnect = { reconnectRequests++ }
        )
        QueueManager.setQueue(listOf(song("a")))
        coordinator.playIndex(0)

        assertEquals("Menghubungkan ke pemutar...", statuses.first())
        assertEquals(1, reconnectRequests)
    }

    @Test
    fun totalServiceFailureReroutesQueuedTapToFallbackWithHonestMessage() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val statuses = mutableListOf<String>()
        val coordinator = PlayerCoordinator(
            appContext = ctx,
            scope = CoroutineScope(Dispatchers.Default),
            onSongStarted = {},
            onStatus = { statuses.add(it) },
            onPlaybackStateChanged = {},
            onNeedReconnect = {}
        )
        QueueManager.setQueue(listOf(song("b")))
        coordinator.playIndex(0) // queued while "connecting"
        coordinator.onServiceConnectionFailed("SessionRejected: uji")

        assertTrue(
            "status harus menjelaskan pengalihan ke pemutar lokal, status=$statuses",
            statuses.any { it.contains("Pemutar latar tidak terhubung") && it.contains("Memutar langsung di aplikasi") }
        )
        // And a later tap must NOT dead-end at the connecting message:
        // with serviceFailed set it goes straight to loading via fallback.
        statuses.clear()
        coordinator.playIndex(0)
        assertTrue(
            "ketukan berikutnya harus langsung memuat lagu (fallback), status=$statuses",
            statuses.any { it.startsWith("Memuat lagu:") }
        )
    }
}
