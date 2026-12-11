package com.pla.player

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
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


    /**
     * URL thumbnail terkecil yang masih cukup tajam (lihat
     * [ThumbnailPolicy]) — bukan lagi yang terbesar untuk gambar
     * daftar 72x54dp di HP RAM kecil.
     */
    private fun pickThumbUrl(thumbs: JSONArray?): String {
        if (thumbs == null || thumbs.length() == 0) return ""
        val widths = (0 until thumbs.length()).map {
            thumbs.optJSONObject(it)?.optInt("width", 0) ?: 0
        }
        val idx = ThumbnailPolicy.pickIndex(widths)
        return if (idx >= 0) thumbs.optJSONObject(idx)?.optString("url") ?: "" else ""
    }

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
                thumb = pickThumbUrl(thumbs)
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
        // Shorts jangan masuk (Lutfi): penanda eksplisit di data mentah.
        if (ShortsFilter.hasExplicitShortsMarker(vr.toString())) return null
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
                thumb = pickThumbUrl(thumbs)
            }
            Song(id, title, channel, duration, thumb, "https://www.youtube.com/watch?v=$id")
        } catch (e: Exception) {
            null
        }
    }


    // ------------------------------------------------------------ suggestions

    /**
     * Saran pencarian online YouTube (endpoint suggestqueries yang sama
     * dengan kolom cari youtube.com). Ketik satu kata -> banyak saran.
     * Blocking; panggil dari thread latar. Gagal -> exception, pemanggil
     * tetap menampilkan saran riwayat lokal.
     */
    fun suggestions(query: String): List<String> {
        val q = URLEncoder.encode(query, "UTF-8")
        val url = "https://suggestqueries-clients6.youtube.com/complete/search" +
            "?client=youtube&hl=id&gl=ID&q=$q"
        val req = Request.Builder().url(url).header("User-Agent", UA_WEB).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code} dari saran pencarian")
            }
            val text = resp.body?.string()
                ?: throw IllegalStateException("Balasan kosong dari saran pencarian")
            return SuggestionParser.parse(text)
        }
    }

    // ------------------------------------------------- search with continuation

    /**
     * Halaman pertama pencarian WEB + token lanjutan (continuation),
     * supaya hasil tidak berhenti di ±20: token dari
     * continuationItemRenderer dipakai [searchWebContinuation] saat
     * daftar digulir ke bawah. Terbukti live 2026-12-11 untuk
     * "Simpati musik": 18 -> +19 -> +20 -> +19 hasil baru.
     */
    fun searchWebPage(query: String): Pair<List<Song>, String?> {
        val body = baseBody(
            clientName = "WEB", clientVersion = "2.20240111.01.00", ua = UA_WEB
        ).apply {
            put("query", query)
            put("context", bodyContextWithLocale())
        }
        val json = post("www.youtube.com", "search", KEY_WEB, body, clientId = "1", version = "2.20240111.01.00", ua = UA_WEB)
        return parseSearchPage(json)
    }

    /** Halaman lanjutan pencarian dari token halaman sebelumnya. */
    fun searchWebContinuation(token: String): Pair<List<Song>, String?> {
        val body = baseBody(
            clientName = "WEB", clientVersion = "2.20240111.01.00", ua = UA_WEB
        ).apply {
            put("continuation", token)
            put("context", bodyContextWithLocale())
        }
        val json = post("www.youtube.com", "search", KEY_WEB, body, clientId = "1", version = "2.20240111.01.00", ua = UA_WEB)
        return parseSearchPage(json)
    }

    private fun bodyContextWithLocale(): JSONObject = JSONObject().apply {
        put("client", JSONObject().apply {
            put("clientName", "WEB")
            put("clientVersion", "2.20240111.01.00")
            put("hl", "id")
            put("gl", "ID")
            put("userAgent", UA_WEB)
        })
        put("user", JSONObject().put("lockedSafetyMode", false))
        put("request", JSONObject().put("useSsl", true))
    }

    private fun parseSearchPage(json: JSONObject): Pair<List<Song>, String?> {
        val out = mutableListOf<Song>()
        collectVideoItems(json, out)
        val token = findContinuationToken(json)
        return out.distinctBy { it.id } to token
    }

    /**
     * Token lanjutan HANYA dari continuationItemRenderer (penanda
     * "muat lagi" di ujung daftar). Token continuationCommand lain di
     * halaman (chip filter dsb.) BUKAN token halaman berikutnya —
     * terbukti live: mengambil token yang salah menghasilkan 0 hasil.
     */
    private fun findContinuationToken(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                val item = node.optJSONObject("continuationItemRenderer")
                if (item != null) {
                    val token = item.optJSONObject("continuationEndpoint")
                        ?.optJSONObject("continuationCommand")?.optString("token")
                    if (!token.isNullOrBlank()) return token
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    findContinuationToken(node.opt(keys.next()))?.let { return it }
                }
            }
            is JSONArray -> for (i in 0 until node.length()) {
                findContinuationToken(node.opt(i))?.let { return it }
            }
        }
        return null
    }

    // -------------------------------------------------------------- channels

    /** Channels matching [query] (WEB search, channelRenderer items). */
    fun searchChannels(query: String): List<ChannelResult> {
        val body = baseBody(
            clientName = "WEB", clientVersion = "2.20240111.01.00", ua = UA_WEB
        ).apply { put("query", query) }
        val json = post("www.youtube.com", "search", KEY_WEB, body, clientId = "1", version = "2.20240111.01.00", ua = UA_WEB)
        val out = mutableListOf<ChannelResult>()
        collectChannels(json, out)
        return out.distinctBy { it.id }
    }

    private fun collectChannels(node: Any?, out: MutableList<ChannelResult>) {
        when (node) {
            is JSONObject -> {
                if (node.has("channelRenderer")) {
                    parseChannel(node.getJSONObject("channelRenderer"))?.let { out.add(it) }
                }
                val keys = node.keys()
                while (keys.hasNext()) collectChannels(node.opt(keys.next()), out)
            }
            is JSONArray -> for (i in 0 until node.length()) collectChannels(node.opt(i), out)
        }
    }

    private fun parseChannel(r: JSONObject): ChannelResult? {
        return try {
            val id = r.getString("channelId")
            val titleObj = r.getJSONObject("title")
            val name = titleObj.optString("simpleText").ifBlank {
                titleObj.optJSONArray("runs")?.optJSONObject(0)?.optString("text") ?: ""
            }
            if (name.isBlank()) return null
            var thumb = ""
            val thumbs = r.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            if (thumbs != null && thumbs.length() > 0) {
                thumb = pickThumbUrl(thumbs)
                if (thumb.startsWith("//")) thumb = "https:$thumb"
            }
            ChannelResult(id, name, thumb)
        } catch (e: Exception) {
            null
        }
    }

    /** Videos of a channel, via the InnerTube browse endpoint. */
    fun channelVideos(browseId: String): List<Song> {
        val body = baseBody(
            clientName = "WEB", clientVersion = "2.20240111.01.00", ua = UA_WEB
        ).apply { put("browseId", browseId) }
        val json = post("www.youtube.com", "browse", KEY_WEB, body, clientId = "1", version = "2.20240111.01.00", ua = UA_WEB)
        val out = mutableListOf<Song>()
        collectVideoItems(json, out)
        collectLockupItems(json, out)
        return out.distinctBy { it.id }
    }

    /** Newer channel pages render videos as lockupViewModel items. */
    private fun collectLockupItems(node: Any?, out: MutableList<Song>) {
        when (node) {
            is JSONObject -> {
                if (node.has("lockupViewModel")) {
                    parseLockup(node.getJSONObject("lockupViewModel"))?.let { out.add(it) }
                }
                val keys = node.keys()
                while (keys.hasNext()) collectLockupItems(node.opt(keys.next()), out)
            }
            is JSONArray -> for (i in 0 until node.length()) collectLockupItems(node.opt(i), out)
        }
    }

    private fun parseLockup(r: JSONObject): Song? {
        return try {
            // LOCKUP_CONTENT_TYPE_SHORTS dan kawan-kawannya ditolak di sini.
            if (r.optString("contentType") != "LOCKUP_CONTENT_TYPE_VIDEO") return null
            if (ShortsFilter.hasExplicitShortsMarker(r.toString())) return null
            val id = r.getString("contentId")
            val meta = r.getJSONObject("metadata").getJSONObject("lockupMetadataViewModel")
            val title = meta.getJSONObject("title").optString("content")
            if (title.isBlank()) return null
            var channel = ""
            var thumb = ""
            val image = r.optJSONObject("contentImage")?.optJSONObject("thumbnailViewModel")
                ?.optJSONObject("image")?.optJSONArray("sources")
            if (image != null && image.length() > 0) {
                thumb = pickThumbUrl(image)
            }
            // Channel name (when present) sits in the metadata rows.
            val rows = meta.optJSONObject("metadata")?.optJSONObject("contentMetadataViewModel")
                ?.optJSONArray("metadataRows")
            if (rows != null && rows.length() > 0) {
                channel = rows.getJSONObject(0).optJSONArray("parts")
                    ?.optJSONObject(0)?.optJSONObject("text")?.optString("content") ?: ""
            }
            Song(id, title, channel, 0, thumb, "https://www.youtube.com/watch?v=$id")
        } catch (e: Exception) {
            null
        }
    }

    // --------------------------------------------------------------- related

    /** Related / mix songs for [videoId], via the InnerTube next endpoint. */
    fun related(videoId: String): List<Song> {
        val body = baseBody(
            clientName = "WEB", clientVersion = "2.20240111.01.00", ua = UA_WEB
        ).apply { put("videoId", videoId) }
        val json = post("www.youtube.com", "next", KEY_WEB, body, clientId = "1", version = "2.20240111.01.00", ua = UA_WEB)
        val out = mutableListOf<Song>()
        collectVideoItems(json, out)
        collectCompactItems(json, out)
        collectPanelItems(json, out)
        return out.filter { it.id != videoId }.distinctBy { it.id }
    }

    private fun collectCompactItems(node: Any?, out: MutableList<Song>) {
        when (node) {
            is JSONObject -> {
                if (node.has("compactVideoRenderer")) {
                    parseCompact(node.getJSONObject("compactVideoRenderer"))?.let { out.add(it) }
                }
                val keys = node.keys()
                while (keys.hasNext()) collectCompactItems(node.opt(keys.next()), out)
            }
            is JSONArray -> for (i in 0 until node.length()) collectCompactItems(node.opt(i), out)
        }
    }

    private fun parseCompact(r: JSONObject): Song? {
        if (ShortsFilter.hasExplicitShortsMarker(r.toString())) return null
        return try {
            val id = r.getString("videoId")
            val title = r.getJSONObject("title").optString("simpleText")
            val channel = r.optJSONObject("longBylineText")?.optJSONArray("runs")
                ?.optJSONObject(0)?.optString("text") ?: ""
            val duration = r.optJSONObject("lengthText")?.optString("simpleText")
                ?.let { parseDuration(it) } ?: 0L
            var thumb = ""
            val thumbs = r.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            if (thumbs != null && thumbs.length() > 0) {
                thumb = pickThumbUrl(thumbs)
            }
            Song(id, title, channel, duration, thumb, "https://www.youtube.com/watch?v=$id")
        } catch (e: Exception) {
            null
        }
    }

    private fun collectPanelItems(node: Any?, out: MutableList<Song>) {
        when (node) {
            is JSONObject -> {
                if (node.has("playlistPanelVideoRenderer")) {
                    parsePanel(node.getJSONObject("playlistPanelVideoRenderer"))?.let { out.add(it) }
                }
                val keys = node.keys()
                while (keys.hasNext()) collectPanelItems(node.opt(keys.next()), out)
            }
            is JSONArray -> for (i in 0 until node.length()) collectPanelItems(node.opt(i), out)
        }
    }

    private fun parsePanel(r: JSONObject): Song? {
        return try {
            val id = r.getJSONObject("navigationEndpoint")
                .getJSONObject("watchEndpoint").getString("videoId")
            val title = r.getJSONObject("title").optString("simpleText")
            val channel = r.optJSONObject("longBylineText")?.optJSONArray("runs")
                ?.optJSONObject(0)?.optString("text") ?: ""
            val duration = r.optJSONObject("lengthText")?.optString("simpleText")
                ?.let { parseDuration(it) } ?: 0L
            var thumb = ""
            val thumbs = r.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            if (thumbs != null && thumbs.length() > 0) {
                thumb = pickThumbUrl(thumbs)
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
    /** Streaming URL: format dipilih menurut Kualitas Streaming pengguna. */
    fun resolveAudioUrl(videoId: String, quality: StreamingQuality): String {
        val formats = fetchAudioFormats(videoId)
        val picked = AudioQualityPolicy.pick(formats, quality, { it.third }, { true })
            ?: throw IllegalStateException("Format audio tidak ditemukan.")
        return picked.first
    }

    /** Audio stream info for downloads: prefer m4a (audio/mp4) when present. */
    fun resolveAudioStream(videoId: String): AudioStreamInfo {
        val formats = fetchAudioFormats(videoId)
        val m4a = formats.filter { it.second.contains("mp4") }.maxByOrNull { it.third }
        val best = m4a ?: formats.maxByOrNull { it.third }!!
        return AudioStreamInfo(best.first, best.second, AudioDownloader.extensionForMime(best.second))
    }

    /** (url, mimeType, bitrate) for every audio format of [videoId]. */
    private fun fetchAudioFormats(videoId: String): List<Triple<String, String, Long>> {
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
                val out = mutableListOf<Triple<String, String, Long>>()
                for (i in 0 until formats.length()) {
                    val f = formats.getJSONObject(i)
                    val mime = f.optString("mimeType")
                    if (!mime.startsWith("audio")) continue
                    val u = f.optString("url")
                    if (u.isNotBlank()) out.add(Triple(u, mime.substringBefore(";"), f.optLong("bitrate", 0)))
                }
                if (out.isNotEmpty()) return out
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
