package com.pla.player

/**
 * Daftar "lagu serupa" di bawah pemutar besar: gabungan lagu terkait
 * (judul/genre yang sama — dangdut ketemu dangdut) dan karya lain dari
 * channel yang sama, diselang-seling supaya dua-duanya tampil di atas.
 * Lagu yang sedang diputar dikeluarkan, tanpa duplikat. Murni, dites unit.
 */
object SimilarSongs {
    const val MAX = 30

    fun merge(current: Song, related: List<Song>, sameChannel: List<Song>): List<Song> {
        val seen = hashSetOf(current.id)
        val out = mutableListOf<Song>()
        val a = related.iterator()
        val b = sameChannel.iterator()
        while ((a.hasNext() || b.hasNext()) && out.size < MAX) {
            if (a.hasNext()) {
                val s = a.next()
                if (seen.add(s.id)) out.add(s)
            }
            if (out.size >= MAX) break
            if (b.hasNext()) {
                val s = b.next()
                if (seen.add(s.id)) out.add(s)
            }
        }
        return out
    }
}
