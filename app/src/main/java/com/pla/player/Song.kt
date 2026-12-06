package com.pla.player

import org.json.JSONObject

/** One song/video row, announced by TalkBack as a single unit. */
data class Song(
    val id: String,
    val title: String,
    val channel: String,
    val durationSeconds: Long,
    val thumbnailUrl: String,
    val pageUrl: String
) {
    /** Single TalkBack announcement for the whole row. */
    fun announcement(): String =
        "Lagu: $title, oleh $channel, durasi ${formatDuration(durationSeconds)}. Ketuk dua kali untuk memutar."

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("channel", channel)
        put("duration", durationSeconds)
        put("thumb", thumbnailUrl)
        put("page", pageUrl)
    }

    companion object {
        fun formatDuration(totalSeconds: Long): String {
            if (totalSeconds < 0) return "0:00"
            val h = totalSeconds / 3600
            val m = (totalSeconds % 3600) / 60
            val s = totalSeconds % 60
            return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
        }

        fun fromJson(o: JSONObject): Song = Song(
            id = o.optString("id"),
            title = o.optString("title"),
            channel = o.optString("channel"),
            durationSeconds = o.optLong("duration"),
            thumbnailUrl = o.optString("thumb"),
            pageUrl = o.optString("page")
        )
    }
}
