package com.pla.player

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment

/** A resolved direct audio stream: URL + container info. */
data class AudioStreamInfo(
    val url: String,
    val mimeType: String,
    val extension: String
)

/** Everything needed to enqueue one audio download (pure, testable). */
data class DownloadPlan(
    val song: Song,
    val streamUrl: String,
    val fileName: String,
    val directory: String,
    val mimeType: String,
    val folder: DownloadFolder = DownloadFolder.DOWNLOADS
)

/**
 * "Unduh Audio" from the row menu: resolves the best audio stream and
 * downloads it with the system DownloadManager into the public
 * Downloads folder — visible to any file manager, no storage permission
 * needed on modern Android (scoped storage), and the download runs in
 * the background without blocking playback.
 *
 * Naming/format logic is pure and unit-tested: the file name is made
 * safe from the song title, and the extension follows the real stream
 * container (m4a preferred when a source offers it).
 */
object AudioDownloader {

    fun extensionForMime(mimeType: String): String = when {
        mimeType.contains("mp4") || mimeType.contains("m4a") -> "m4a"
        mimeType.contains("webm") -> "webm"
        mimeType.contains("opus") -> "opus"
        mimeType.contains("mpeg") -> "mp3"
        mimeType.contains("ogg") -> "ogg"
        else -> "m4a"
    }

    /** Filesystem-safe file name from a song title. */
    fun safeFileName(title: String, extension: String): String {
        var name = title
            .replace(Regex("[\\\\/:*?\"<>|]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trimEnd('.')
        if (name.isBlank()) name = "lagu"
        if (name.length > 80) name = name.substring(0, 80).trim()
        val ext = extension.ifBlank { "m4a" }.lowercase()
        return "$name.$ext"
    }

    fun plan(song: Song, stream: AudioStreamInfo): DownloadPlan =
        plan(song, stream, DownloadFolder.DOWNLOADS)

    /**
     * Plan honoring the user's download-folder setting:
     *  - DOWNLOADS -> folder Unduhan publik (bawaan),
     *  - MUSIC     -> folder Musik publik,
     *  - APP       -> folder berkas aplikasi di penyimpanan eksternal
     *    (Android/data/<paket>/files/Music) — tanpa izin tambahan
     *    dalam scoped storage; [DownloadPlan.directory] mencatat
     *    subfolder Musik-nya, tujuannya dibangun di [buildRequest]
     *    dengan konteks.
     */
    fun plan(song: Song, stream: AudioStreamInfo, folder: DownloadFolder): DownloadPlan =
        DownloadPlan(
            song = song,
            streamUrl = stream.url,
            fileName = safeFileName(song.title, stream.extension),
            directory = when (folder) {
                DownloadFolder.DOWNLOADS -> Environment.DIRECTORY_DOWNLOADS
                DownloadFolder.MUSIC -> Environment.DIRECTORY_MUSIC
                DownloadFolder.APP -> Environment.DIRECTORY_MUSIC
            },
            mimeType = stream.mimeType,
            folder = folder
        )

    fun buildRequest(context: Context, plan: DownloadPlan): DownloadManager.Request =
        DownloadManager.Request(Uri.parse(plan.streamUrl)).apply {
            setTitle(plan.fileName)
            setDescription("Audio: ${plan.song.title}")
            setMimeType(plan.mimeType)
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            when (plan.folder) {
                DownloadFolder.DOWNLOADS, DownloadFolder.MUSIC ->
                    setDestinationInExternalPublicDir(plan.directory, plan.fileName)
                DownloadFolder.APP ->
                    setDestinationInExternalFilesDir(context, plan.directory, plan.fileName)
            }
            setAllowedOverMetered(true)
            setAllowedOverRoaming(true)
        }

    /** Enqueue with the system DownloadManager; returns the download id. */
    fun enqueue(context: Context, plan: DownloadPlan): Long {
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        return dm.enqueue(buildRequest(context, plan))
    }
}

/** Builds the Android share intent for a song (pure, unit-testable). */
object ShareHelper {
    fun shareText(song: Song): String =
        "${song.title}\nhttps://www.youtube.com/watch?v=${song.id}"

    fun shareIntent(song: Song): android.content.Intent =
        android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(android.content.Intent.EXTRA_SUBJECT, song.title)
            putExtra(android.content.Intent.EXTRA_TEXT, shareText(song))
        }
}
