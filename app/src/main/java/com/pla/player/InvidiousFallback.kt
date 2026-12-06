package com.pla.player

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Fallback jalur kedua bila NewPipeExtractor gagal (mis. YouTube membalas
 * "Sign in to confirm that you're not a bot" untuk sebagian jaringan):
 * memakai instance Invidious publik (API GET JSON, tanpa kunci).
 *
 * - Pencarian: GET /api/v1/search?q=...&type=video
 * - Aliran audio: GET /api/v1/videos/{id} -> adaptiveFormats audio saja,
 *   dipilih bitrate tertinggi.
 *
 * Terverifikasi live 2026-12-06: instance yt.chocolatemoo53.com memberi
 * 5 format audio untuk video uji dan URL audionya menjawab HTTP 206
 * dengan content-type audio/webm.
 */
object InvidiousFallback {
    private val instances = listOf(
        "https://yt.chocolatemoo53.com",
        "https://inv.nadeko.net",
        "https://invidious.nerdvpn.de",
        "https://invidious.f5.si"
    )

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private fun getJson(url: String): JSONObject {
        val req = Request.Builder().url(url)
            .header("User-Agent", "PLA Player")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code} dari $url")
            val body = resp.body?.string() ?: throw IllegalStateException("Balasan kosong dari $url")
            return JSONObject(body)
        }
    }

    private fun getJsonArray(url: String): org.json.JSONArray {
        val req = Request.Builder().url(url)
            .header("User-Agent", "PLA Player")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code} dari $url")
            val body = resp.body?.string() ?: throw IllegalStateException("Balasan kosong dari $url")
            return org.json.JSONArray(body)
        }
    }

    fun search(query: String): List<Song> {
        var lastError: Exception? = null
        for (base in instances) {
            try {
                val url = "$base/api/v1/search?q=${java.net.URLEncoder.encode(query, "UTF-8")}&type=video"
                val arr = getJsonArray(url)
                val out = mutableListOf<Song>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    if (o.optString("type") != "video") continue
                    val id = o.optString("videoId")
                    if (id.isBlank()) continue
                    val thumbs = o.optJSONArray("videoThumbnails")
                    var thumb = ""
                    if (thumbs != null && thumbs.length() > 0) thumb = thumbs.getJSONObject(0).optString("url")
                    if (thumb.startsWith("/")) thumb = base + thumb
                    out.add(
                        Song(
                            id = id,
                            title = o.optString("title", "(tanpa judul)"),
                            channel = o.optString("author", ""),
                            durationSeconds = o.optLong("lengthSeconds", 0),
                            thumbnailUrl = thumb,
                            pageUrl = "https://www.youtube.com/watch?v=$id"
                        )
                    )
                }
                if (out.isNotEmpty()) return out
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw IllegalStateException("Pencarian cadangan gagal: ${lastError?.message}")
    }

    fun resolveAudioUrl(videoId: String): String {
        var lastError: Exception? = null
        for (base in instances) {
            try {
                val json = getJson("$base/api/v1/videos/$videoId?fields=adaptiveFormats")
                val formats = json.optJSONArray("adaptiveFormats") ?: continue
                var bestUrl: String? = null
                var bestBitrate = -1L
                for (i in 0 until formats.length()) {
                    val f = formats.getJSONObject(i)
                    if (!f.optString("type").startsWith("audio")) continue
                    val bitrate = f.optLong("bitrate", 0)
                    val u = f.optString("url")
                    if (u.isNotBlank() && bitrate > bestBitrate) {
                        bestBitrate = bitrate
                        bestUrl = u
                    }
                }
                if (bestUrl != null) {
                    // URL googlevideo terikat ke IP instance yang membuatnya;
                    // bawa lewat proxy instance itu sendiri (host ditukar,
                    // path+query sama) agar bisa diputar dari IP mana pun.
                    // Terverifikasi live: HTTP 206, content-type audio/webm.
                    val u = java.net.URL(bestUrl)
                    return java.net.URL("https", java.net.URL(base).host, u.path + "?" + u.query).toString()
                }
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw IllegalStateException("Aliran audio cadangan tidak ditemukan: ${lastError?.message}")
    }
}
