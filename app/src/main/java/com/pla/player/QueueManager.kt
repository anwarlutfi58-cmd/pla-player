package com.pla.player

/** Simple in-process queue: the current list (search results / history / favorites). */
object QueueManager {
    var queue: List<Song> = emptyList()
        private set
    var currentIndex: Int = -1
        private set

    /**
     * Naik setiap antrean DIGANTI (setQueue) — bukan saat ditambah lagu
     * lanjutan. Koordinator memakainya untuk mereset ingatan lagu yang
     * sudah diputar, supaya antrean baru tidak dianggap sudah habis
     * karena lagu-lagunya pernah diputar dari antrean sebelumnya.
     */
    var queueVersion: Long = 0
        private set

    val current: Song? get() = queue.getOrNull(currentIndex)
    val hasNext: Boolean get() = nextIndex() != -1
    val hasPrevious: Boolean get() = previousIndex() != -1

    fun setQueue(songs: List<Song>, startIndex: Int = -1) {
        queueVersion++
        queue = songs
        currentIndex = if (startIndex in songs.indices) startIndex else -1
    }

    fun select(index: Int): Song? {
        if (index !in queue.indices) return null
        currentIndex = index
        return queue[index]
    }

    /** Index of the next song, or -1 at the end of the queue (no wrap-around). */
    fun nextIndex(): Int =
        if (currentIndex >= 0 && currentIndex + 1 < queue.size) currentIndex + 1 else -1

    fun previousIndex(): Int =
        if (currentIndex > 0) currentIndex - 1 else -1

    fun moveNext(): Song? {
        val n = nextIndex()
        return if (n == -1) null else select(n)
    }

    fun movePrevious(): Song? {
        val p = previousIndex()
        return if (p == -1) null else select(p)
    }

    /** Keluarkan lagu dari antrean (mis. ditandai Tidak disukai). */
    fun removeById(id: String): Boolean {
        val index = queue.indexOfFirst { it.id == id }
        if (index < 0) return false
        removeAt(index)
        return true
    }

    fun clear() {
        queue = emptyList()
        currentIndex = -1
    }

    /**
     * Append songs that are not already in the queue (by id).
     * Returns the queue index of the first appended song, or -1 when
     * nothing new was added. Used by the Campur/Channel continuation
     * modes to extend the queue with related / channel songs.
     */
    fun appendSongs(newSongs: List<Song>): Int {
        val known = queue.map { it.id }.toHashSet()
        val fresh = newSongs.filter { it.id !in known }
        if (fresh.isEmpty()) return -1
        val start = queue.size
        queue = queue + fresh
        return start
    }

    /**
     * Buang lagu yang sudah jauh terlewati di depan antrean, sisakan
     * [keepBefore] lagu sebelum lagu berjalan (untuk tombol
     * Sebelumnya). Tanpa ini antrean tumbuh tanpa batas selama
     * pemutaran latar berjam-jam dan [appendSongs] menolak semua lagu
     * serupa karena id-nya sudah pernah ada di antrean — antrean
     * akhirnya habis diam-diam dan pemutaran mati sendiri sesudah
     * beberapa lagu (laporan Lutfi 2026-12-12). Mengembalikan jumlah
     * lagu yang dibuang.
     */
    fun prunePlayed(keepBefore: Int = 10): Int {
        if (currentIndex <= keepBefore) return 0
        val drop = currentIndex - keepBefore
        queue = queue.drop(drop)
        currentIndex -= drop
        return drop
    }

    /** Sisa lagu sesudah lagu berjalan di antrean. */
    fun remainingAfterCurrent(): Int =
        if (currentIndex < 0) 0 else (queue.size - 1 - currentIndex).coerceAtLeast(0)

    /**
     * "Putar Berikutnya": lagu disisipkan tepat sesudah lagu berjalan.
     * Bila lagu sudah ada di antrean, ia DIPINDAH ke posisi itu (bukan
     * diduplikasi). Mengembalikan indeks barunya.
     */
    fun playNextInsert(song: Song): Int {
        val list = queue.toMutableList()
        val existing = list.indexOfFirst { it.id == song.id }
        if (existing >= 0) {
            if (existing == currentIndex) return existing
            list.removeAt(existing)
            if (existing < currentIndex) currentIndex--
        }
        val insertAt = (currentIndex + 1).coerceIn(0, list.size)
        list.add(insertAt, song)
        queue = list
        return insertAt
    }

    /** "Tambah ke Antrean": di ujung; false bila sudah ada di antrean. */
    fun appendToQueue(song: Song): Boolean {
        if (queue.any { it.id == song.id }) return false
        queue = queue + song
        return true
    }

    /**
     * Hapus satu lagu dari antrean. Menghapus lagu yang sedang berjalan
     * tidak menghentikan suaranya; indeks berjalan digeser supaya lagu
     * berikutnya tetap benar. Mengembalikan lagu yang dihapus / null.
     */
    fun removeAt(index: Int): Song? {
        if (index !in queue.indices) return null
        val list = queue.toMutableList()
        val removed = list.removeAt(index)
        queue = list
        currentIndex = when {
            queue.isEmpty() -> -1
            index < currentIndex -> currentIndex - 1
            index == currentIndex -> (currentIndex - 1).coerceAtLeast(0)
            else -> currentIndex
        }
        return removed
    }
}
