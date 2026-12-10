package com.pla.player

import android.content.Context
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Perbaikan crash kelas Samsung Galaxy A10s (RAM 2 GB, 32-bit,
 * 2026-12-11): profil buffer/cache adaptif, data tersimpan rusak
 * tidak meng-crashing, cache parse Store, pemilih thumbnail
 * cukup-tajam, dan pencatat "sebelumnya terhenti" yang tampil
 * sekali sebagai status jujur.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LowRamHardeningTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun song(id: String) =
        Song(id, "Judul $id", "Channel", 185, "", "https://www.youtube.com/watch?v=$id")

    // ------------------------------------------------ profil perangkat

    @Test
    fun a10sClassDeviceGetsLowRamProfile() {
        // Galaxy A10s: RAM 2 GB.
        val p = DeviceTuning.profile(2_000_000_000L, isLowRamDevice = false)
        assertEquals(DeviceTuning.LOW_RAM, p)
        assertEquals(45_000, p.maxBufferMs)
        assertEquals(50L * 1024 * 1024, p.cacheMaxBytes)
    }

    @Test
    fun lowRamFlagOverridesTotalMemory() {
        assertEquals(
            DeviceTuning.LOW_RAM,
            DeviceTuning.profile(8_000_000_000L, isLowRamDevice = true)
        )
    }

    @Test
    fun normalDeviceKeepsOriginalTuning() {
        // HP Lutfi tidak berubah: persis konstanta lama.
        val p = DeviceTuning.profile(8_000_000_000L, isLowRamDevice = false)
        assertEquals(PlaybackTuning.MIN_BUFFER_MS, p.minBufferMs)
        assertEquals(PlaybackTuning.MAX_BUFFER_MS, p.maxBufferMs)
        assertEquals(PlaybackTuning.CACHE_MAX_BYTES, p.cacheMaxBytes)
        // Total RAM tak diketahui (0) -> normal, bukan kecil.
        assertEquals(DeviceTuning.NORMAL, DeviceTuning.profile(0L, isLowRamDevice = false))
    }

    // ------------------------------------------------ data rusak

    @Test
    fun corruptedStoredJsonDoesNotCrash() {
        val prefs = ctx.getSharedPreferences("pla_player", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("history", "bukan json{{{")
            .putString("favorites", "[{\"id\":")
            .putString("search_history", "###")
            .commit()
        assertTrue(Store.history(ctx).isEmpty())
        assertTrue(Store.favorites(ctx).isEmpty())
        assertTrue(Store.searchHistory(ctx).isEmpty())
        assertFalse(Store.isFavorite(ctx, song("x")))
    }

    @Test
    fun storeReadsReflectWritesThroughParseCache() {
        Store.addToHistory(ctx, song("a"))
        assertEquals(listOf("a"), Store.history(ctx).map { it.id })
        Store.addToHistory(ctx, song("b"))
        assertEquals(listOf("b", "a"), Store.history(ctx).map { it.id })
        assertFalse(Store.isFavorite(ctx, song("a")))
        Store.toggleFavorite(ctx, song("a"))
        assertTrue(Store.isFavorite(ctx, song("a")))
        Store.toggleFavorite(ctx, song("a"))
        assertFalse(Store.isFavorite(ctx, song("a")))
        Store.addSearchTerm(ctx, "separuh aku")
        assertEquals(listOf("separuh aku"), Store.searchHistory(ctx))
    }

    // ------------------------------------------------ thumbnail

    @Test
    fun thumbnailPicksSmallestSharpEnough() {
        // Bukan lagi 1280 untuk gambar daftar 72dp.
        assertEquals(1, ThumbnailPolicy.pickIndex(listOf(120, 320, 480, 1280)))
        assertEquals(1, ThumbnailPolicy.pickIndex(listOf(1280, 320)))
        // Semua di bawah target -> yang terbesar.
        assertEquals(1, ThumbnailPolicy.pickIndex(listOf(120, 240)))
        // Lebar tak diketahui -> elemen terakhir (perilaku lama).
        assertEquals(2, ThumbnailPolicy.pickIndex(listOf(0, 0, 0)))
        assertEquals(-1, ThumbnailPolicy.pickIndex(emptyList()))
    }

    // ------------------------------------------------ pencatat crash

    @Test
    fun crashNoteFormatSummaryAndConsumeOnce() {
        val error = RuntimeException("penyimpanan penuh")
        val note = CrashRecorder.format("main", error, 1_700_000_000_000L)
        assertTrue(note.contains("sebelumnya terhenti"))
        assertTrue(note.contains("Kesalahan: RuntimeException: penyimpanan penuh"))
        assertEquals(
            "RuntimeException: penyimpanan penuh",
            CrashRecorder.summaryOf(note)
        )

        CrashRecorder.write(ctx, Thread.currentThread(), error)
        assertTrue(File(ctx.filesDir, CrashRecorder.FILE_NAME).exists())
        val consumed = CrashRecorder.consume(ctx)
        assertTrue(consumed!!.contains("penyimpanan penuh"))
        // Sekali saja: pembukaan berikutnya tidak ada catatan lagi.
        assertNull(CrashRecorder.consume(ctx))
    }

    @Test
    fun crashNoteShownAsStatusOnNextLaunch() {
        CrashRecorder.write(
            ctx, Thread.currentThread(),
            OutOfMemoryError("Failed to allocate a 8 byte allocation")
        )
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val status = activity.findViewById<TextView>(R.id.statusText).text.toString()
        assertTrue(status.contains("sebelumnya terhenti"))
        assertTrue(status.contains("OutOfMemoryError"))
    }
}
