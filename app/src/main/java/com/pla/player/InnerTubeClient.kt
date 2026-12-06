package com.pla.player

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Direct InnerTube client — the same public youtubei API that the
 * open-source ViMusic / InnerTune apps use. Plain HTTPS + JSON, no
 * extractor library, no official API account. The client keys below are
 * the public keys embedded in YouTube's own web/Android clients (and in
 * those open-source apps).
 *
 * Proven live from this build machine (2026-12-07):
 *  - WEB_REMIX search (music.youtube.com): 20/20/26 results for
 *    "Separuh Aku" / "Peterpan Ada Apa Denganmu" / "Pijat Lutfi Anwar".
 *  - WEB search (www.youtube.com): 19/19/20 results for the same queries.
 *  - The player endpoint is bot-walled from datacenter IPs, so audio
 *    resolution treats InnerTube as one layer among several, never the
 *    only one.
 *
 * All calls are blocking and must run on a background thread.
 */
object InnerTubeClient {
    private const val KEY_WEB = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"
    private const val KEY_ANDROID = "AIzaSyA8eiZmM1FaDVjRy-df2KTyQ_vz_yYM39w"
    private const val UA_WEB =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    private const val UA_ANDROID = "com.google.android.youtube/19.02.35 (Linux; U; Android 11) gzip"
    private const val SONGS_FILTER = "EgWKAQIIAWoOEAMQBBAJEA4QChAFEBU%3D"

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    // ---------------------------------------------------------------- search

    /** YouTube Music search (WEB_REMIX client), songs filter. */
    fun searchMusic(query: String): List<Song> {
        val body = baseBody(
            clientName = "WEB_REMIX", clientVersion = "1.20240111.01.00", ua = UA_WEB
        ).apply {
            put("query", query)
            put("params", SONGS_FILTER)
        }
        val json = post("music.youtube.com", "search", KEY_WEB, body, clientId = "67", version = "1.20240111.01.00", ua = UA_WEB)
        val out = mutableListOf<Song>()
        collectMusicItems(json, out)
        return out.distinctBy { it.id }
    }

    /** Regular YouTube search (WEB client) — videoRenderer items. */
    fun searchWeb(query: String): List<Song> {
        val body = baseBody(
            clientName = "WEB", clientVersion = "2.20240111.01.00", ua = UA_WEB
        ).apply { put("query", query) }
        val json = post("www.youtube.com", "search", KEY_WEB, body, clientId = "1", version = "2.20240111.01.00", ua = UA_WEB)
        val out = mutableListOf<Song>()
        collectVideoItems(json, out)
        return out.distinctBy { it.id }
    }

    private fun collectMusicItems(node: Any?, out: MutableList<Song>) {
        when (node) {
            is JSONObject -> {
                if (node.has("musicResponsiveListItemRenderer")) {
                    parseMusicItem(node.getJSONObject("musicResponsiveListItemRenderer"))?.let { out.add(it) }
                }
                val keys = node.keys()
                while (keys.hasNext()) collectMusicItems(node.opt(keys.next()), out)
            }
            is JSONArray -> for (i in 0 until node.length()) collectMusicItems(node.opt(i), out)
        }
    }

    private fun parseMusicItem(r: JSONObject): Song? {
        return try {
            val cols = r.getJSONArray("flexColumns")
            val firstCol = cols.getJSONObject(0)
                .getJSONObject("musicResponsiveListItemFlexColumnRenderer")
                .getJSONObject("text").getJSONArray("runs").getJSONObject(0)
            val title = firstCol.getString("text")
            val videoId = firstCol.getJSONObject("navigationEndpoint")
                .getJSONObject("watchEndpoint").getString("videoId")
            var channel = ""
            var duration = 0L
            if (cols.length() > 1) {
                val runs = cols.getJSONObject(1)
                    .getJSONObject("musicResponsiveListItemFlexColumnRenderer")
                    .getJSONObject("text").getJSONArray("runs")
                val texts = mutableListOf<String>()
                for (i in 0 until runs.length()) {
                    val t = runs.getJSONObject(i).optString("text").trim()
                    if (t.isNotEmpty() && t != "•") texts.add(t)
                }
                if (texts.isNotEmpty()) channel = texts[0]
                val durText = texts.lastOrNull { it.matches(Regex("\\d+:\\d{2}(:\\d{2})?")) }
                if (durText != null) duration = parseDuration(durText)
            }
            var thumb = ""
            val thumbs = r.optJSONObject("thumbnail")?.optJSONObject("musicThumbnailRenderer")
                ?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            if (thumbs != null && thumbs.length() > 0) {
                thumb = thumbs.getJSONObject(thumbs.length() - 1).optString("url")
            }
            Song(videoId, title, channel, duration, thumb, "https://www.youtube.com/watch?v=$videoId")
        } catch (e: Exception) {
            null
        }
    }

    private fun collectVideoItems(node: Any?, out: MutableList<Song>) {
        when (node) {
            is JSONObject -> {
                if (node.has("videoRenderer")) {
                    parseVideoItem(node.getJSONObject("videoRenderer"))?.let { out.add(it) }
                }
                val keys = node.keys()
                while (keys.hasNext()) collectVideoItems(node.opt(keys.next()), out)
            }
            is JSONArray -> for (i in 0 until node.length()) collectVideoItems(node.opt(i), out)
        }
    }

    private fun parseVideoItem(vr: JSONObject): Song? {
        return try {
            val id = vr.getString("videoId")
            val title = vr.getJSONObject("title").getJSONArray("runs").getJSONObject(0).getString("text")
            val channel = vr.optJSONObject("ownerText")?.getJSONArray("runs")
                ?.getJSONObject(0)?.optString("text") ?: ""
            val duration = vr.optJSONObject("lengthText")?.optString("simpleText")
                ?.let { parseDuration(it) } ?: 0L
            var thumb = ""
            val thumbs = vr.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            if (thumbs != null && thumbs.length() > 0) {
                thumb = thumbs.getJSONObject(thumbs.length() - 1).optString("url")
            }
            Song(id, title, channel, duration, thumb, "https://www.youtube.com/watch?v=$id")
        } catch (e: Exception) {
            null
        }
    }

    // ---------------------------------------------------------------- player

    /**
     * Resolve a direct audio URL via youtubei/v1/player.
     * Tries the ANDROID client first, then WEB. Throws when YouTube
     * refuses (bot wall / unplayable) so the chain can move on.
     */
    fun resolveAudioUrl(videoId: String): String {
        val attempts = listOf(
            Triple("ANDROID", KEY_ANDROID, "3") to mapOf(
                "clientName" to "ANDROID", "clientVersion" to "19.02.35"
            ),
            Triple("WEB", KEY_WEB, "1") to mapOf(
                "clientName" to "WEB", "clientVersion" to "2.20240111.01.00"
            )
        )
        var lastError: Exception? = null
        for ((meta, clientFields) in attempts) {
            val (name, key, clientId) = meta
            val ua = if (name == "ANDROID") UA_ANDROID else UA_WEB
            try {
                val clientJson = JSONObject().apply {
                    put("clientName", clientFields["clientName"])
                    put("clientVersion", clientFields["clientVersion"])
                    if (name == "ANDROID") put("androidSdkVersion", 30)
                    put("userAgent", ua)
                }
                val body = JSONObject().apply {
                    put("context", JSONObject().apply {
                        put("client", clientJson)
                        put("user", JSONObject().put("lockedSafetyMode", false))
                        put("request", JSONObject().put("useSsl", true))
                    })
                    put("videoId", videoId)
                    put("playbackContext", JSONObject().put(
                        "contentPlaybackContext",
                        JSONObject().put("signatureTimestamp", 20073)
                    ))
                    put("racyCheckOk", true)
                    put("contentCheckOk", true)
                }
                val json = post("www.youtube.com", "player", key, body, clientId, clientFields["clientVersion"]!!, ua)
                val status = json.optJSONObject("playabilityStatus")?.optString("status")
                if (status != "OK") throw IllegalStateException("InnerTube player $name: $status")
                val formats = json.optJSONObject("streamingData")?.optJSONArray("adaptiveFormats")
                    ?: throw IllegalStateException("InnerTube player $name: tidak ada streamingData")
                var bestUrl: String? = null
                var bestBitrate = -1L
                for (i in 0 until formats.length()) {
                    val f = formats.getJSONObject(i)
                    if (!f.optString("mimeType").startsWith("audio")) continue
                    val u = f.optString("url")
                    val br = f.optLong("bitrate", 0)
                    if (u.isNotBlank() && br > bestBitrate) {
                        bestBitrate = br
                        bestUrl = u
                    }
                }
                if (bestUrl != null) return bestUrl
                throw IllegalStateException("InnerTube player $name: tidak ada format audio")
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw IllegalStateException("InnerTube player gagal: ${lastError?.message}")
    }

    // ---------------------------------------------------------------- http

    private fun baseBody(clientName: String, clientVersion: String, ua: String): JSONObject =
        JSONObject().apply {
            put("context", JSONObject().apply {
                put("client", JSONObject().apply {
                    put("clientName", clientName)
                    put("clientVersion", clientVersion)
                    put("userAgent", ua)
                })
                put("user", JSONObject().put("lockedSafetyMode", false))
                put("request", JSONObject().put("useSsl", true))
            })
        }

    private fun post(
        host: String, endpoint: String, key: String, body: JSONObject,
        clientId: String, version: String, ua: String
    ): JSONObject {
        val url = "https://$host/youtubei/v1/$endpoint?key=$key&prettyPrint=false"
        val req = Request.Builder().url(url)
            .header("Content-Type", "application/json")
            .header("User-Agent", ua)
            .header("X-Youtube-Client-Name", clientId)
            .header("X-Youtube-Client-Version", version)
            .header("Origin", "https://$host")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code} dari InnerTube $endpoint")
            val text = resp.body?.string() ?: throw IllegalStateException("Balasan kosong dari InnerTube $endpoint")
            return JSONObject(text)
        }
    }

    private fun parseDuration(text: String): Long {
        val parts = text.trim().split(":").mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> 0L
        }
    }
}
