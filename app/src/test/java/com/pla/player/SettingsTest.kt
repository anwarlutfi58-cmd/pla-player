package com.pla.player

import android.content.Context
import android.view.View
import android.widget.RadioButton
import android.widget.Switch
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Pengaturan: saklar ingatan benar-benar mengubah perilaku pencatatan,
 * pilihan folder/warna/teks/kualitas tersimpan & terbaca kembali,
 * ukuran teks diterapkan lewat fontScale, warna aksen diterapkan ke
 * tombol, dan halaman Pengaturan bisa dioperasikan dari navigasi bawah.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun song(id: String) =
        Song(id, "Judul $id", "Channel", 185, "", "https://www.youtube.com/watch?v=$id")

    @Test
    fun rememberHistorySwitchGatesHistoryRecording() {
        Store.addToHistory(ctx, song("a"))
        assertEquals(1, Store.history(ctx).size)
        Store.setRememberHistory(ctx, false)
        Store.addToHistory(ctx, song("b"))
        assertEquals(1, Store.history(ctx).size)
        Store.setRememberHistory(ctx, true)
        Store.addToHistory(ctx, song("c"))
        assertEquals(2, Store.history(ctx).size)
    }

    @Test
    fun rememberSearchSwitchGatesSearchRecording() {
        Store.addSearchTerm(ctx, "satu")
        assertEquals(listOf("satu"), Store.searchHistory(ctx))
        Store.setRememberSearch(ctx, false)
        Store.addSearchTerm(ctx, "dua")
        assertEquals(listOf("satu"), Store.searchHistory(ctx))
    }

    @Test
    fun rememberPositionSwitchGatesPositionMemory() {
        Store.saveLastPosition(ctx, "s1", 42_000L)
        assertEquals(42_000L, Store.lastPosition(ctx, "s1"))
        Store.setRememberPosition(ctx, false)
        assertEquals(0L, Store.lastPosition(ctx, "s1"))
        Store.saveLastPosition(ctx, "s2", 10_000L)
        Store.setRememberPosition(ctx, true)
        assertEquals(0L, Store.lastPosition(ctx, "s2"))
        assertEquals(42_000L, Store.lastPosition(ctx, "s1"))
    }

    @Test
    fun folderColorTextAndQualityRoundTrip() {
        assertEquals(DownloadFolder.DOWNLOADS, Store.downloadFolder(ctx))
        Store.setDownloadFolder(ctx, DownloadFolder.MUSIC)
        assertEquals(DownloadFolder.MUSIC, Store.downloadFolder(ctx))

        assertEquals(AccentColor.MERAH, Store.accentColor(ctx))
        Store.setAccentColor(ctx, AccentColor.BIRU)
        assertEquals(AccentColor.BIRU, Store.accentColor(ctx))
        assertEquals(android.graphics.Color.parseColor("#1E88E5"), Store.accentColor(ctx).colorInt)

        assertEquals(TextSize.SEDANG, Store.textSize(ctx))
        Store.setTextSize(ctx, TextSize.BESAR)
        assertEquals(TextSize.BESAR, Store.textSize(ctx))

        assertEquals(StreamingQuality.MENENGAH, Store.streamingQuality(ctx))
        Store.setStreamingQuality(ctx, StreamingQuality.RENDAH)
        assertEquals(StreamingQuality.RENDAH, Store.streamingQuality(ctx))
        assertEquals(StreamingQuality.RENDAH, YoutubeRepository.streamingQuality)
    }

    @Test
    fun textSizeWrapAppliesFontScale() {
        Store.setTextSize(ctx, TextSize.SANGAT_BESAR)
        val wrapped = TextSizeApplier.wrap(ctx)
        assertEquals(1.3f, wrapped.resources.configuration.fontScale, 0.001f)
        Store.setTextSize(ctx, TextSize.KECIL)
        assertEquals(0.85f, TextSizeApplier.wrap(ctx).resources.configuration.fontScale, 0.001f)
    }

    @Test
    fun settingsPageControlsPersistChoices() {
        val controller = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        val activity = controller.get()
        val status = activity.findViewById<TextView>(R.id.settingsStatus)

        // Navigasi bawah: Pengaturan ada & terpilih.
        val navSettings = activity.findViewById<View>(R.id.setNavSettings)
        assertEquals("Pengaturan", navSettings.contentDescription.toString())
        assertTrue(navSettings.isSelected)

        // Saklar ingatan posisi: matikan -> Store berubah.
        val switchPosition = activity.findViewById<Switch>(R.id.switchPosition)
        assertTrue(switchPosition.isChecked)
        switchPosition.isChecked = false
        assertFalse(Store.rememberPosition(activity.applicationContext))

        // Kualitas Streaming: pilih Rendah -> tersimpan + diterapkan.
        activity.findViewById<RadioButton>(R.id.qualityLow).performClick()
        assertEquals(StreamingQuality.RENDAH, Store.streamingQuality(activity.applicationContext))
        assertTrue(status.text.toString().contains("Kualitas streaming diganti: Rendah"))

        // Folder unduhan: pilih Folder Musik -> tersimpan.
        activity.findViewById<RadioButton>(R.id.folderMusic).performClick()
        assertEquals(DownloadFolder.MUSIC, Store.downloadFolder(activity.applicationContext))

        // Warna: pilih Biru -> tersimpan.
        activity.findViewById<RadioButton>(R.id.colorBlue).performClick()
        assertEquals(AccentColor.BIRU, Store.accentColor(activity.applicationContext))

        controller.pause().stop().destroy()
    }

    @Test
    fun mainActivityHasSettingsNavItem() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val navSettings = activity.findViewById<View>(R.id.navSettings)
        assertEquals("Pengaturan", navSettings.contentDescription.toString())
        assertEquals("Pengaturan", activity.findViewById<TextView>(R.id.navSettingsLabel).text.toString())
        controller.pause().stop().destroy()
    }
}
