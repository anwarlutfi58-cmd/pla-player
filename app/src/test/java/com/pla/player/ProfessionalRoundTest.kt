package com.pla.player

import android.content.Context
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Ronde 2026-12-11: halaman pencarian + saran online, hasil lanjutan,
 * lagu serupa, dan audit profesional (ulang, antrean, timer tidur,
 * playlist bernama + migrasi, unduhan, perintah notifikasi/Bluetooth).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProfessionalRoundTest {

    private fun song(id: String, channel: String = "Channel $id") =
        Song(id, "Judul $id", channel, 185, "", "https://www.youtube.com/watch?v=$id")

    // ---------------------------------------------------------- saran

    @Test
    fun suggestionParserReadsJsonpAndSurvivesGarbage() {
        val raw = """window.google.ac.h(["dangdut",[["dangdut koplo",0,[512]],["dangdut lawas",0,[512]]],{"k":1}])"""
        assertEquals(listOf("dangdut koplo", "dangdut lawas"), SuggestionParser.parse(raw))
        assertEquals(emptyList<String>(), SuggestionParser.parse("bukan json"))
        assertEquals(emptyList<String>(), SuggestionParser.parse(""))
    }

    @Test
    fun suggestionMergerHistoryFirstOnlineAfterNoDuplicates() {
        val merged = SuggestionMerger.merge(
            listOf("Dangdut Koplo"),
            listOf("dangdut koplo", "dangdut lawas", "dangdut terbaru")
        )
        assertEquals(3, merged.size)
        assertTrue(merged[0].fromHistory)
        assertEquals("Dangdut Koplo", merged[0].term)
        assertFalse(merged[1].fromHistory)
        assertEquals("dangdut lawas", merged[1].term)
        assertTrue(merged[1].announcement().startsWith("Saran pencarian: dangdut lawas"))
    }

    // ------------------------------------------------------- pagination

    @Test
    fun pagingAppendsWithoutDuplicatesAndGatesLoading() {
        val first = listOf(song("a"), song("b"))
        val more = listOf(song("b"), song("c"), song("d"))
        assertEquals(listOf("a", "b", "c", "d"), SearchPaging.appendUnique(first, more).map { it.id })
        assertFalse(SearchPaging.shouldLoadMore(hasToken = false, loading = false, 19, 20))
        assertFalse(SearchPaging.shouldLoadMore(hasToken = true, loading = true, 19, 20))
        assertFalse(SearchPaging.shouldLoadMore(hasToken = true, loading = false, 3, 20))
        assertTrue(SearchPaging.shouldLoadMore(hasToken = true, loading = false, 16, 20))
    }

    // ------------------------------------------------------- lagu serupa

    @Test
    fun similarMergeInterleavesExcludesCurrentNoDuplicates() {
        val current = song("cur", "Dangdut Channel")
        val related = listOf(song("r1"), song("cur"), song("r2"))
        val sameChannel = listOf(song("c1", "Dangdut Channel"), song("r1"))
        val merged = SimilarSongs.merge(current, related, sameChannel)
        assertEquals(listOf("r1", "c1", "r2"), merged.map { it.id })
    }

    // ------------------------------------------------------------- ulang

    @Test
    fun repeatCycleAndPlanner() {
        assertEquals(RepeatMode.ALL, RepeatMode.next(RepeatMode.OFF))
        assertEquals(RepeatMode.ONE, RepeatMode.next(RepeatMode.ALL))
        assertEquals(RepeatMode.OFF, RepeatMode.next(RepeatMode.ONE))
        assertEquals(0, RepeatPlanner.wrapIndex(5, 4, RepeatMode.ALL))
        assertEquals(-1, RepeatPlanner.wrapIndex(5, 3, RepeatMode.ALL))
        assertEquals(-1, RepeatPlanner.wrapIndex(5, 4, RepeatMode.OFF))
        assertTrue(RepeatPlanner.shouldRepeatOne(RepeatMode.ONE, manualNext = false))
        assertFalse(RepeatPlanner.shouldRepeatOne(RepeatMode.ONE, manualNext = true))
    }

    // ------------------------------------------------------------ antrean

    @Test
    fun queuePlayNextAppendAndRemove() {
        QueueManager.setQueue(listOf(song("a"), song("b"), song("c")), startIndex = 0)
        // Putar Berikutnya menyisipkan tepat sesudah yang berjalan.
        QueueManager.playNextInsert(song("x"))
        assertEquals(listOf("a", "x", "b", "c"), QueueManager.queue.map { it.id })
        // Lagu yang sudah ada dipindah, bukan diduplikasi.
        QueueManager.playNextInsert(song("c"))
        assertEquals(listOf("a", "c", "x", "b"), QueueManager.queue.map { it.id })
        assertEquals(0, QueueManager.currentIndex)
        // Tambah ke Antrean menolak duplikat.
        assertFalse(QueueManager.appendToQueue(song("b")))
        assertTrue(QueueManager.appendToQueue(song("y")))
        // Hapus sebelum indeks berjalan menggeser indeks dengan benar.
        QueueManager.select(2)
        val removed = QueueManager.removeAt(0)
        assertEquals("a", removed?.id)
        assertEquals("x", QueueManager.current?.id)
        QueueManager.clear()
    }

    // --------------------------------------------------------- timer tidur

    @Test
    fun sleepTimerLabelAndRemaining() {
        val now = 1_000_000L
        SleepTimer.start(15, now)
        assertTrue(SleepTimer.isActive(now + 60_000))
        assertEquals(14 * 60_000L, SleepTimer.remainingMillis(now + 60_000))
        assertTrue(SleepTimer.label(now).contains("15 menit"))
        SleepTimer.cancel()
        assertFalse(SleepTimer.isActive(now))
        assertEquals("Timer tidur: mati", SleepTimer.label(now))
    }

    // ------------------------------------------- playlist bernama + migrasi

    @Test
    fun oldPlaylistMigratesAndNamedPlaylistsWork() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        // Keadaan lama: hanya kunci favorites (playlist tunggal).
        ctx.getSharedPreferences("pla_player", Context.MODE_PRIVATE).edit()
            .remove("playlists_v2").remove("active_playlist_id").commit()
        Store.toggleFavorite(ctx, song("lama1")).let {
            if (!it) Store.toggleFavorite(ctx, song("lama1"))
        }
        val lists = Store.playlists(ctx)
        assertEquals("Playlist Saya", lists.first().name)
        assertTrue(lists.first().songs.any { it.id == "lama1" })

        val dangdut = Store.createPlaylist(ctx, "Dangdut")
        assertEquals(dangdut.id, Store.activePlaylistId(ctx))
        assertTrue(Store.addToPlaylist(ctx, dangdut.id, song("d1")))
        assertFalse(Store.addToPlaylist(ctx, dangdut.id, song("d1")))
        assertTrue(Store.isInActivePlaylist(ctx, song("d1")))
        // Hati di playlist aktif non-utama tidak menyentuh playlist utama.
        assertTrue(Store.toggleActivePlaylist(ctx, song("d2")))
        assertFalse(Store.favorites(ctx).any { it.id == "d2" })
        assertTrue(Store.renamePlaylist(ctx, dangdut.id, "Dangdut Koplo"))
        assertEquals("Dangdut Koplo", Store.activePlaylist(ctx).name)
        assertTrue(Store.deletePlaylist(ctx, dangdut.id))
        assertFalse(Store.deletePlaylist(ctx, Store.playlists(ctx).first().id))
        // Kembali bersih untuk tes lain.
        Store.setActivePlaylist(ctx, Store.playlists(ctx).first().id)
        Store.toggleFavorite(ctx, song("lama1"))
    }

    // ------------------------------------------------------------ unduhan

    @Test
    fun downloadRecordsLifecycle() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        Store.recordDownload(ctx, song("u1"), "Judul u1.m4a", 42L)
        var list = Store.downloads(ctx)
        assertEquals(1, list.count { it.song.id == "u1" })
        assertFalse(list.first { it.song.id == "u1" }.done)
        Store.markDownloadDone(ctx, 42L, "file:///storage/emulated/0/Download/Judul u1.m4a")
        list = Store.downloads(ctx)
        val done = list.first { it.song.id == "u1" }
        assertTrue(done.done)
        assertTrue(done.localUri.endsWith(".m4a"))
        val removed = Store.removeDownload(ctx, "u1")
        assertEquals("u1", removed?.song?.id)
        assertTrue(Store.downloads(ctx).none { it.song.id == "u1" })
    }

    // --------------------------------------- perintah notifikasi/Bluetooth

    @Test
    fun requiredTransportCommandsCoverNotificationAndBluetooth() {
        val commands = TransportBridge.REQUIRED_COMMANDS.toSet()
        assertTrue(Player.COMMAND_PLAY_PAUSE in commands)
        assertTrue(Player.COMMAND_STOP in commands)
        assertTrue(Player.COMMAND_SEEK_TO_NEXT in commands)
        assertTrue(Player.COMMAND_SEEK_TO_PREVIOUS in commands)
        assertTrue(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM in commands)
    }

    @Test
    fun repeatAndSpeedPersist() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        Store.setRepeatMode(ctx, RepeatMode.ALL)
        assertEquals(RepeatMode.ALL, Store.repeatMode(ctx))
        Store.setRepeatMode(ctx, RepeatMode.OFF)
        Store.setPlaybackSpeed(ctx, 1.5f)
        assertEquals(1.5f, Store.playbackSpeed(ctx), 0.001f)
        Store.setPlaybackSpeed(ctx, 1.0f)
    }
}
