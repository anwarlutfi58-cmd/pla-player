package com.pla.player

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Invidious layer (public instances, JSON GET API, no key):
 *  - Pencarian: GET /api/v1/search?q=...&type=video
 *  - Aliran audio: GET /api/v1/videos/{id} -> adaptiveFormats audio saja,
 *    dipilih bitrate tertinggi, URL dibawa lewat proxy instance itu
 *    sendiri (URL googlevideo terikat ke IP pembuatnya).
 *
 * DAFTAR INSTANCE DINAMIS (perbaikan 2026-12-07): daftar tidak lagi
 * hanya 4 instance hardcoded — dari 4 instance lama, 3 terbukti mati /
 * memblokir saat direproduksi (inv.nadeko.net 403, invidious.nerdvpn.de
 * 401, invidious.f5.si 530; hanya yt.chocolatemoo53.com yang hidup).
 * Sekarang daftar diambil dari https://api.invidious.io/instances.json
 * (hanya yang type=https dan api=true), di-cache 30 menit di memori,
 * dan daftar hardcoded dipakai hanya sebagai cadangan terakhir.
 *
 * Terverifikasi live 2026-12-07: pencarian "Separuh Aku" -> 20 hasil;
 * audio hasil pertama (NOAH - Separuh Aku) -> HTTP 206, audio/webm.
 */
object InvidiousFallback {
    private const val INSTANCES_API = "https://api.invidious.io/instances.json"
    private const val CACHE_MS = 30 * 60 * 1000L

    private val hardcoded = listOf(
        "https://yt.chocolatemoo53.com",
        "https://inv.nadeko.net",
        "https://invidious.nerdvpn.de",
        "https://invidious.f5.si"
    )

    @Volatile private var cachedInstances: List<String> = emptyList()
    @Volatile private var cachedAtMs: Long = 0

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    /** Dynamic healthy instances first, hardcoded last-resort appended, de-duplicated. */
    fun instances(): List<String> {
        val now = System.currentTimeMillis()
        val cached = cachedInstances
        if (cached.isNotEmpty() && now - cachedAtMs < CACHE_MS) {
            return (cached + hardcoded).distinct()
        }
        return try {
            val dynamic = fetchDynamicInstances()
            if (dynamic.isNotEmpty()) {
                cachedInstances = dynamic
                cachedAtMs = now
                (dynamic + hardcoded).distinct()
            } else {
                hardcoded
            }
        } catch (e: Exception) {
            hardcoded
        }
    }

    private fun fetchDynamicInstances(): List<String> {
        val req = Request.Builder().url(INSTANCES_API)
            .header("User-Agent", "PLA Player")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code} dari $INSTANCES_API")
            val body = resp.body?.string() ?: throw IllegalStateException("Balasan kosong dari $INSTANCES_API")
            val arr = JSONArray(body)
            val out = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val entry = arr.optJSONArray(i) ?: continue
                val info = entry.optJSONObject(1) ?: continue
                if (info.optString("type") != "https") continue
                if (!info.optBoolean("api", false)) continue
                val uri = info.optString("uri").trimEnd('/')
                if (uri.isNotBlank()) out.add(uri)
            }
            return out
        }
    }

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

    private fun getJsonArray(url: String): JSONArray {
        val req = Request.Builder().url(url)
            .header("User-Agent", "PLA Player")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code} dari $url")
            val body = resp.body?.string() ?: throw IllegalStateException("Balasan kosong dari $url")
            return JSONArray(body)
        }
    }

    fun search(query: String): List<Song> {
        var lastError: Exception? = null
        for (base in instances()) {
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
                    if (thumbs != null && thumbs.length() > 0) {
                        val widths = (0 until thumbs.length()).map {
                            thumbs.optJSONObject(it)?.optInt("width", 0) ?: 0
                        }
                        val idx = ThumbnailPolicy.pickIndex(widths)
                        if (idx >= 0) thumb = thumbs.optJSONObject(idx)?.optString("url") ?: ""
                    }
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
        throw IllegalStateException("Pencarian Invidious gagal: ${lastError?.message}")
    }

    /** Streaming URL: format dipilih menurut Kualitas Streaming pengguna. */
    fun resolveAudioUrl(videoId: String, quality: StreamingQuality): String {
        var lastError: Exception? = null
        for (base in instances()) {
            try {
                val json = getJson("$base/api/v1/videos/$videoId?fields=adaptiveFormats")
                val formats = json.optJSONArray("adaptiveFormats") ?: continue
                data class Fmt(val url: String, val mime: String, val bitrate: Long)
                val all = mutableListOf<Fmt>()
                for (i in 0 until formats.length()) {
                    val f = formats.getJSONObject(i)
                    val type = f.optString("type")
                    if (!type.startsWith("audio")) continue
                    val u = f.optString("url")
                    if (u.isNotBlank()) all.add(Fmt(u, type.substringBefore(";"), f.optLong("bitrate", 0)))
                }
                val picked = AudioQualityPolicy.pick(all, quality, { it.bitrate }, { true })
                if (picked != null) {
                    val u = java.net.URL(picked.url)
                    return java.net.URL("https", java.net.URL(base).host, u.path + "?" + u.query).toString()
                }
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw IllegalStateException("Aliran audio Invidious tidak ditemukan: ${lastError?.message}")
    }

    /** Stream info for downloads: prefer m4a (audio/mp4) when offered. */
    fun resolveAudioStream(videoId: String): AudioStreamInfo {
        var lastError: Exception? = null
        for (base in instances()) {
            try {
                val json = getJson("$base/api/v1/videos/$videoId?fields=adaptiveFormats")
                val formats = json.optJSONArray("adaptiveFormats") ?: continue
                data class Fmt(val url: String, val mime: String, val bitrate: Long)
                val all = mutableListOf<Fmt>()
                for (i in 0 until formats.length()) {
                    val f = formats.getJSONObject(i)
                    val type = f.optString("type")
                    if (!type.startsWith("audio")) continue
                    val u = f.optString("url")
                    if (u.isNotBlank()) all.add(Fmt(u, type.substringBefore(";"), f.optLong("bitrate", 0)))
                }
                val best = all.filter { it.mime.contains("mp4") }.maxByOrNull { it.bitrate }
                    ?: all.maxByOrNull { it.bitrate }
                if (best != null) {
                    // URL googlevideo terikat ke IP instance yang membuatnya;
                    // bawa lewat proxy instance itu sendiri (host ditukar,
                    // path+query sama) agar bisa dipakai dari IP mana pun.
                    // Terverifikasi live: HTTP 206, content-type audio/webm.
                    val u = java.net.URL(best.url)
                    val proxied = java.net.URL("https", java.net.URL(base).host, u.path + "?" + u.query).toString()
                    return AudioStreamInfo(proxied, best.mime, AudioDownloader.extensionForMime(best.mime))
                }
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw IllegalStateException("Aliran audio Invidious tidak ditemukan: ${lastError?.message}")
    }
}
