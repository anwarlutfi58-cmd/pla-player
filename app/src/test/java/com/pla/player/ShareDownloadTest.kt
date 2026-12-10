package com.pla.player

import android.content.Context
import android.content.Intent
import android.os.Environment
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Pure/share/download logic for the row ⋮ menu (Bagikan / Unduh Audio):
 * the share intent must carry title + watch URL; the download plan must
 * produce a safe file name in the public Downloads folder with the
 * extension of the real stream container.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShareDownloadTest {

    private fun song(id: String, title: String) =
        Song(id, title, "Channel $id", 185, "", "https://www.youtube.com/watch?v=$id")

    @Test
    fun shareIntentCarriesTitleAndWatchUrl() {
        val intent = ShareHelper.shareIntent(song("abc123", "Separuh Aku"))
        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals("text/plain", intent.type)
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: ""
        assertTrue(text.contains("Separuh Aku"))
        assertTrue(text.contains("https://www.youtube.com/watch?v=abc123"))
        assertEquals("Separuh Aku", intent.getStringExtra(Intent.EXTRA_SUBJECT))
    }

    @Test
    fun safeFileNameStripsIllegalCharsAndKeepsTitle() {
        assertEquals(
            "A B C D E.m4a",
            AudioDownloader.safeFileName("A/B: C? D* E|", "m4a")
        )
        assertEquals("lagu.webm", AudioDownloader.safeFileName("///", "webm"))
        val long = AudioDownloader.safeFileName("x".repeat(200), "opus")
        assertTrue(long.length <= 85 && long.endsWith(".opus"))
    }

    @Test
    fun extensionFollowsContainerAndPlanTargetsDownloads() {
        assertEquals("m4a", AudioDownloader.extensionForMime("audio/mp4"))
        assertEquals("webm", AudioDownloader.extensionForMime("audio/webm; codecs=\"opus\""))
        assertEquals("mp3", AudioDownloader.extensionForMime("audio/mpeg"))

        val plan = AudioDownloader.plan(
            song("v1", "Judul: Lagu?"),
            AudioStreamInfo("https://example.com/a.webm", "audio/webm", "webm")
        )
        assertEquals(Environment.DIRECTORY_DOWNLOADS, plan.directory)
        assertEquals("Judul Lagu.webm", plan.fileName)
        assertEquals("https://example.com/a.webm", plan.streamUrl)

        // The DownloadManager request built from the plan is well-formed.
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val request = AudioDownloader.buildRequest(ctx, plan)
        assertTrue(request != null)
        assertTrue(ctx.packageName.isNotBlank())
    }

    @Test
    fun planHonorsChosenDownloadFolder() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val stream = AudioStreamInfo("https://example.com/a.m4a", "audio/mp4", "m4a")
        val s = song("v2", "Judul")

        val music = AudioDownloader.plan(s, stream, DownloadFolder.MUSIC)
        assertEquals(Environment.DIRECTORY_MUSIC, music.directory)
        assertEquals(DownloadFolder.MUSIC, music.folder)
        assertTrue(AudioDownloader.buildRequest(ctx, music) != null)

        val app = AudioDownloader.plan(s, stream, DownloadFolder.APP)
        assertEquals(DownloadFolder.APP, app.folder)
        // Folder Aplikasi dibangun dengan konteks (external files dir).
        assertTrue(AudioDownloader.buildRequest(ctx, app) != null)

        val downloads = AudioDownloader.plan(s, stream, DownloadFolder.DOWNLOADS)
        assertEquals(Environment.DIRECTORY_DOWNLOADS, downloads.directory)
    }
}
