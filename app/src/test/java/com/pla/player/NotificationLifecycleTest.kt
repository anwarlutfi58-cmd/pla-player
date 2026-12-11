package com.pla.player

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Laporan Lutfi 2026-12-11 sesudah v1.2: tombol Berikutnya di
 * notifikasi STILL tidak ada, dan notifikasi tidak bisa hilang seperti
 * YouTube. Perbaikan: penyedia notifikasi sendiri dengan aksi
 * eksplisit + siklus hidup per keadaan.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotificationLifecycleTest {

    @Test
    fun playingNotificationIsOngoing() {
        assertEquals(
            NotificationLifecycle.Mode.ONGOING,
            NotificationLifecycle.mode(Player.STATE_READY, playWhenReady = true, isPlaying = true)
        )
        assertEquals(
            NotificationLifecycle.Mode.ONGOING,
            NotificationLifecycle.mode(Player.STATE_BUFFERING, playWhenReady = true, isPlaying = false)
        )
    }

    @Test
    fun pausedNotificationIsDismissible() {
        assertEquals(
            NotificationLifecycle.Mode.DISMISSIBLE,
            NotificationLifecycle.mode(Player.STATE_READY, playWhenReady = false, isPlaying = false)
        )
        assertEquals(
            NotificationLifecycle.Mode.DISMISSIBLE,
            NotificationLifecycle.mode(Player.STATE_BUFFERING, playWhenReady = false, isPlaying = false)
        )
    }

    @Test
    fun stoppedOrEndedNotificationHidesItself() {
        assertEquals(
            NotificationLifecycle.Mode.HIDE,
            NotificationLifecycle.mode(Player.STATE_IDLE, playWhenReady = false, isPlaying = false)
        )
        assertEquals(
            NotificationLifecycle.Mode.HIDE,
            NotificationLifecycle.mode(Player.STATE_ENDED, playWhenReady = true, isPlaying = false)
        )
    }

    @Test
    fun customLayoutRegistersNextAndStopExplicitly() {
        val buttons = PlaMediaNotificationProvider.customLayout()
        val commands = buttons.map { it.playerCommand }
        assertTrue(
            "Berikutnya terdaftar eksplisit di custom layout sesi",
            Player.COMMAND_SEEK_TO_NEXT in commands
        )
        assertTrue(
            "Berhenti terdaftar eksplisit di custom layout sesi",
            Player.COMMAND_STOP in commands
        )
        val names = buttons.map { it.displayName.toString() }
        assertTrue("Berikutnya" in names)
        assertTrue("Berhenti" in names)
    }
}
