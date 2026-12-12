package com.pla.player

import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import java.util.concurrent.TimeUnit

/** OkHttp-backed downloader required by NewPipeExtractor. */
class DownloaderImpl : Downloader() {
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    /**
     * Baca badan balasan dengan batas keras. Halaman tonton YouTube
     * bisa beberapa MB; membacanya utuh tanpa batas di HP RAM kecil
     * (C30) adalah lonjakan heap yang bisa menghabiskan memori.
     * Melewati batas = gagal jujur, rantai jatuh ke sumber ringan.
     */
    private fun readLimited(resp: okhttp3.Response): String? {
        val body = resp.body ?: return null
        val stream = body.byteStream()
        val buffer = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = stream.read(chunk)
            if (read < 0) break
            total += read
            if (total > MAX_BODY_BYTES) {
                throw java.io.IOException(
                    "Balasan terlalu besar untuk HP ini (>${MAX_BODY_BYTES / 1024} KB)"
                )
            }
            buffer.write(chunk, 0, read)
        }
        val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
        return buffer.toString(charset.name())
    }

    companion object {
        const val MAX_BODY_BYTES = 6 * 1024 * 1024
    }

    override fun execute(request: Request): Response {
        val builder = okhttp3.Request.Builder().url(request.url())
        request.headers().forEach { (name, values) ->
            values.forEach { builder.addHeader(name, it) }
        }
        val data = request.dataToSend()
        when (request.httpMethod().uppercase()) {
            "GET" -> builder.get()
            "HEAD" -> builder.head()
            "POST" -> builder.post((data ?: ByteArray(0)).toRequestBody("application/x-www-form-urlencoded".toMediaTypeOrNull()))
            "PUT" -> builder.put((data ?: ByteArray(0)).toRequestBody(null))
            "DELETE" -> if (data != null) builder.delete(data.toRequestBody(null)) else builder.delete()
            else -> builder.method(request.httpMethod(), data?.toRequestBody(null))
        }
        client.newCall(builder.build()).execute().use { resp ->
            return Response(
                resp.code,
                resp.message,
                resp.headers.toMultimap(),
                readLimited(resp),
                resp.request.url.toString()
            )
        }
    }
}
