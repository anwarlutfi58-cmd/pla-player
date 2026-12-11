package com.pla.player

import kotlin.random.Random

/**
 * Cara pemutaran berlanjut saat lagu habis / Berikutnya ditekan.
 * ATURAN RESMI (pelurusan Lutfi 2026-12-11): mode dipilih pengguna
 * sendiri dan TIDAK PERNAH berganti otomatis. MIX (Campur) = antrean
 * berjalan dulu lalu musik SERUPA segenre; CHANNEL = hanya channel itu
 * sampai habis lalu musik serupa, label tetap Channel; SHUFFLE (Acak)
 * = acak di dalam antrean saja tanpa pengulangan sampai habis.
 */
enum class NextMode(val label: String) {
    MIX("Campur"),
    CHANNEL("Berdasarkan Channel"),
    SHUFFLE("Acak");

    companion object {
        fun fromName(name: String?): NextMode =
            values().firstOrNull { it.name == name } ?: MIX

        /** Cycle order for the mode button: Campur -> Channel -> Acak. */
        fun next(mode: NextMode): NextMode = when (mode) {
            MIX -> CHANNEL
            CHANNEL -> SHUFFLE
            SHUFFLE -> MIX
        }
    }
}

/**
 * Pure next-song planner for the three continuation modes. No Android,
 * no network — fully unit-testable. Fetching more songs (channel works /
 * related mix) is the coordinator's job; this planner only decides from
 * the queue that already exists.
 *
 * [playedIds] holds the ids of songs already played in this session of
 * the queue, used to avoid repeats in CHANNEL and SHUFFLE modes.
 */
object NextPlanner {

    /** MIX: strictly sequential; -1 at the end of the queue. */
    fun sequentialNext(queueSize: Int, currentIndex: Int): Int =
        if (currentIndex >= 0 && currentIndex + 1 < queueSize) currentIndex + 1 else -1

    /**
     * SHUFFLE: a random index whose song has not been played yet and is
     * not the current one. When everything has been played, a fresh
     * round starts (any song except the current one may repeat).
     * Returns -1 only for an empty/single-song queue with nothing else.
     */
    fun shuffleNext(
        queue: List<Song>,
        currentIndex: Int,
        playedIds: Set<String>,
        random: Random = Random.Default
    ): Int {
        if (queue.size <= 1) return -1
        val unplayed = queue.indices.filter { i ->
            i != currentIndex && queue[i].id !in playedIds
        }
        if (unplayed.isNotEmpty()) return unplayed.random(random)
        val anyoneElse = queue.indices.filter { it != currentIndex }
        return if (anyoneElse.isEmpty()) -1 else anyoneElse.random(random)
    }

    /**
     * CHANNEL: the next song by the same channel (normalized name) as the
     * current song, preferring the nearest one AFTER the current index,
     * then the earliest unplayed one anywhere in the queue. Songs already
     * played are avoided while alternatives exist. -1 when the queue has
     * no (other) song from that channel.
     */
    fun channelNext(
        queue: List<Song>,
        currentIndex: Int,
        playedIds: Set<String>
    ): Int {
        val current = queue.getOrNull(currentIndex) ?: return -1
        val channelKey = SearchRanker.normalize(current.channel)
        if (channelKey.isBlank()) return -1
        val sameChannel = queue.indices.filter { i ->
            i != currentIndex && SearchRanker.normalize(queue[i].channel) == channelKey
        }
        if (sameChannel.isEmpty()) return -1
        val after = sameChannel.filter { it > currentIndex }
        val unplayedAfter = after.filter { queue[it].id !in playedIds }
        if (unplayedAfter.isNotEmpty()) return unplayedAfter.first()
        val unplayedAny = sameChannel.filter { queue[it].id !in playedIds }
        if (unplayedAny.isNotEmpty()) return unplayedAny.first()
        // Semua karya channel ini di antrean SUDAH diputar: channel
        // HABIS. Kembalikan -1 supaya koordinator mencari karya channel
        // lain; bila tidak ada lagi, lanjutannya musik SERUPA dengan
        // label mode tetap Channel (mode tidak pernah berganti otomatis,
        // pelurusan Lutfi 2026-12-11). Kode lama
        // mengembalikan lagu channel yang sudah diputar, sehingga bila
        // hanya ada dua lagu channel itu di daftar, pemutaran berputar
        // ping-pong di dua lagu itu saja (laporan Lutfi 2026-12-11).
        return -1
    }
}
