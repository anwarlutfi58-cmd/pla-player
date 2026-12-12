package com.pla.player

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Bukti emulator tiga laporan Lutfi 2026-12-11 di luar aplikasi:
 *  1. Tombol Berikutnya & Sebelumnya di NOTIFIKASI harus berfungsi
 *     tanpa activity/UI hidup (PendingIntent notifikasi nyata dikirim,
 *     lagu benar-benar berganti dua arah).
 *  2. Lanjut otomatis di latar belakang menyusuri SELURUH daftar,
 *     bukan mengulang dua lagu saja.
 *  3. Mode Berdasarkan Channel memutar karya channel itu sampai habis.
 *
 * Akar lama: koordinator milik activity (lifecycleScope) mati saat
 * keluar aplikasi tetapi handler notifikasi tetap menunjuknya.
 * Sekarang koordinator singleton seumur proses; tes ini melepas UI
 * (unbindUi) lalu menggerakkan pemutaran hanya lewat notifikasi dan
 * lanjut otomatis. Aliran diganti nada lokal 2 detik lewat jahitan
 * [PlayerCoordinator.streamResolverOverride] supaya tanpa jaringan.
 */
@RunWith(AndroidJUnit4::class)
class BackgroundPlaybackTest {

    private fun song(id: String, channel: String) =
        Song(id, "Judul $id", channel, 2, "", "https://www.youtube.com/watch?v=$id")

    private fun waitUntil(what: String, timeoutMs: Long, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(200)
        }
        fail("Menunggu $what kehabisan waktu; lagu sekarang=${QueueManager.current?.id}")
    }

    @Test
    fun notificationNextPreviousAndBackgroundWalkWithoutUi() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        try {
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .grantRuntimePermission(
                    context.packageName, android.Manifest.permission.POST_NOTIFICATIONS
                )
        } catch (_: Exception) {
        }
        val toneUri = "android.resource://${context.packageName}/${R.raw.tone}"
        PlayerCoordinator.streamResolverOverride = { toneUri }
        try {
            Store.setNextMode(context, NextMode.CHANNEL)
            Store.setRepeatMode(context, RepeatMode.OFF)
            val coordinator = PlayerCoordinator.get(context)
            // Pura-pura activity terdepan, lalu activity itu HANCUR
            // (pengguna keluar aplikasi): callback UI dilepas.
            val fakeUi = Any()
            coordinator.bindUi(fakeUi, {}, {}, {})

            val queue = listOf(
                song("a1", "Channel A"), song("b1", "Channel B"),
                song("a2", "Channel A"), song("b2", "Channel B"),
                song("a3", "Channel A"), song("a4", "Channel A"),
                song("a5", "Channel A")
            )
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                QueueManager.setQueue(queue, 0)
                coordinator.playIndex(0)
            }
            waitUntil("lagu berbunyi", 30_000) { coordinator.isPlaying() }
            // Nada uji hanya 2 detik: a1 bisa saja sudah lanjut otomatis
            // ke a2 sebelum asersi — dua-duanya bukti pemutaran jalan.
            assertTrue(
                "lagu awal harus a1/a2, sekarang=${QueueManager.current?.id}",
                QueueManager.current?.id in setOf("a1", "a2")
            )

            // Keluar aplikasi: UI mati, yang tersisa service + notifikasi.
            coordinator.unbindUi(fakeUi)

            val notifManager = context.getSystemService(NotificationManager::class.java)
            fun plaNotification(): Notification? =
                notifManager.activeNotifications
                    .firstOrNull { it.id == PlaMediaNotificationProvider.NOTIFICATION_ID }
                    ?.notification
            waitUntil("notifikasi tampil", 20_000) { plaNotification() != null }
            assertNotNull(plaNotification())

            // 1) Berikutnya DARI NOTIFIKASI tanpa UI: indeks antrean
            //    harus MAJU (mode Channel: karya channel sama berikutnya).
            val indexBeforeNext = QueueManager.currentIndex
            val nextAction = plaNotification()!!.actions
                .first { it.title.toString() == "Berikutnya" }
            nextAction.actionIntent.send()
            waitUntil("Berikutnya notifikasi memajukan antrean", 15_000) {
                QueueManager.currentIndex > indexBeforeNext
            }
            println(
                "BACKGROUND_NEXT $indexBeforeNext->${QueueManager.currentIndex} " +
                    "lagu=${QueueManager.current?.id}"
            )

            // 1b) Sebelumnya DARI NOTIFIKASI tanpa UI: indeks harus MUNDUR.
            val indexBeforePrev = QueueManager.currentIndex
            waitUntil("notifikasi diperbarui", 10_000) { plaNotification() != null }
            val prevAction = plaNotification()!!.actions
                .first { it.title.toString() == "Sebelumnya" }
            prevAction.actionIntent.send()
            waitUntil("Sebelumnya notifikasi memundurkan antrean", 15_000) {
                QueueManager.currentIndex < indexBeforePrev
            }
            println(
                "BACKGROUND_PREV $indexBeforePrev->${QueueManager.currentIndex} " +
                    "lagu=${QueueManager.current?.id}"
            )

            // 2)+3) Antrean baru, tanpa UI sama sekali: lanjut otomatis
            // menyusuri karya Channel A sampai habis (a1..a5), bukan
            // berputar di dua lagu. Nada 2 detik per lagu.
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                QueueManager.setQueue(queue, 0)
                coordinator.playIndex(0)
            }
            val visited = linkedSetOf<String>()
            val deadline = System.currentTimeMillis() + 90_000
            while (System.currentTimeMillis() < deadline) {
                QueueManager.current?.id?.let { visited.add(it) }
                if ("a5" in visited) break
                Thread.sleep(200)
            }
            println("BACKGROUND_VISITED=$visited")
            assertTrue(
                "Lanjut otomatis latar harus mencapai a5 (channel sampai habis), visited=$visited",
                "a5" in visited
            )
            assertTrue(
                "Harus melewati lebih dari dua lagu, visited=$visited",
                visited.size >= 4
            )
            // Selama mode Channel belum habis, lagu channel lain tidak
            // boleh menyela di antara karya Channel A.
            val channelAWalk = visited.filter { it.startsWith("a") }
            assertEquals(listOf("a1", "a2", "a3", "a4", "a5"), channelAWalk)
        } finally {
            PlayerCoordinator.streamResolverOverride = null
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                PlayerCoordinator.get(context).stopPlayback()
            }
        }
    }

    /**
     * Laporan Lutfi 2026-12-12: aplikasi dihapus dari daftar aplikasi
     * terakhir, lagu tetap berputar beberapa lagu lalu mati sendiri
     * dan notifikasi ikut hilang. Bukti: sesudah task dihapus,
     * pemutaran menyusuri beberapa lagu di latar DAN notifikasi
     * pemutar tetap aktif selama lagu berputar.
     */
    @Test
    fun taskRemovedKeepsPlayingAndNotificationAlive() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        try {
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .grantRuntimePermission(
                    context.packageName, android.Manifest.permission.POST_NOTIFICATIONS
                )
        } catch (_: Exception) {
        }
        val toneUri = "android.resource://${context.packageName}/${R.raw.tone}"
        PlayerCoordinator.streamResolverOverride = { toneUri }
        try {
            Store.setNextMode(context, NextMode.MIX)
            Store.setRepeatMode(context, RepeatMode.OFF)
            // Buka aplikasi dulu supaya ada task nyata di recents
            // yang bisa dihapus seperti yang dilakukan Lutfi.
            val launch = android.content.Intent(context, MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launch)
            Thread.sleep(2_000)
            val coordinator = PlayerCoordinator.get(context)
            val queue = (1..8).map { song("t$it", "Channel T") }
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                QueueManager.setQueue(queue, 0)
                coordinator.playIndex(0)
            }
            waitUntil("lagu berbunyi", 30_000) { coordinator.isPlaying() }

            // Hapus aplikasi dari daftar aplikasi terakhir (recents),
            // persis yang dilakukan Lutfi. Ini memicu onTaskRemoved.
            val am = context.getSystemService(android.app.ActivityManager::class.java)
            val taskId = am.appTasks.firstOrNull()?.taskInfo?.taskId
            println("TASK_REMOVED taskId=$taskId lagu=${QueueManager.current?.id}")
            if (taskId != null) {
                InstrumentationRegistry.getInstrumentation().uiAutomation
                    .executeShellCommand("am task remove $taskId")
                    .close()
            }

            val notifManager = context.getSystemService(NotificationManager::class.java)
            fun plaNotification(): Notification? =
                notifManager.activeNotifications
                    .firstOrNull { it.id == PlaMediaNotificationProvider.NOTIFICATION_ID }
                    ?.notification

            // Beberapa lagu harus berjalan sesudah task dihapus, dan
            // notifikasi tidak boleh hilang selama lagu berputar.
            val visited = linkedSetOf<String>()
            val deadline = System.currentTimeMillis() + 60_000
            var notificationSeenWhilePlaying = false
            while (System.currentTimeMillis() < deadline) {
                QueueManager.current?.id?.let { visited.add(it) }
                if (coordinator.isPlaying() && plaNotification() != null) {
                    notificationSeenWhilePlaying = true
                }
                if (visited.size >= 4) break
                Thread.sleep(200)
            }
            println("TASK_REMOVED_VISITED=$visited notif=$notificationSeenWhilePlaying")
            assertTrue(
                "Sesudah task dihapus lagu harus lanjut beberapa lagu, visited=$visited",
                visited.size >= 4
            )
            assertTrue(
                "Notifikasi pemutar harus tetap aktif selama lagu berputar di latar",
                notificationSeenWhilePlaying
            )
            // Di antara dua lagu ada jeda memuat sesaat; yang dibuktikan
            // adalah pemutaran HIDUP lagi, bukan isPlaying pada satu
            // milidetik tertentu.
            waitUntil("lagu masih berputar sesudah task dihapus", 15_000) {
                coordinator.isPlaying()
            }
        } finally {
            PlayerCoordinator.streamResolverOverride = null
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                PlayerCoordinator.get(context).stopPlayback()
            }
        }
    }
}
