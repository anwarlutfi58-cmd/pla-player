package com.pla.player

/**
 * Thrown when EVERY search/audio source failed or returned nothing.
 * The message is user-facing and honest: it never pretends a failed
 * search was an empty result ("Tidak ada hasil").
 */
class SearchFailedException(val details: String) :
    Exception("Pencarian gagal dari semua sumber. Periksa internet lalu coba lagi. ($details)")

/**
 * Layered source chain. Pure logic (no Android, no network) so it can be
 * unit-tested: an empty list from one source is NOT a final answer —
 * the chain always moves on to the next source. Only when every source
 * has failed or returned empty does it throw [SearchFailedException]
 * with a short per-source detail.
 */
object SearchChain {

    fun <T> firstNonEmpty(sources: List<Pair<String, () -> List<T>>>): Pair<String, List<T>> {
        val notes = mutableListOf<String>()
        for ((name, supplier) in sources) {
            try {
                val result = supplier()
                if (result.isNotEmpty()) return name to result
                notes.add("$name: kosong")
            } catch (e: Throwable) {
                // Error (mis. OutOfMemoryError saat parsing di HP RAM
                // kecil) juga harus jadi catatan sumber gagal, BUKAN
                // crash aplikasi. Sumber berikutnya yang lebih ringan
                // masih boleh dicoba.
                if (e is ThreadDeath) throw e
                notes.add("$name: ${short(e)}")
            }
        }
        throw SearchFailedException(notes.joinToString("; "))
    }

    fun firstSuccess(sources: List<Pair<String, () -> String>>): Pair<String, String> {
        val notes = mutableListOf<String>()
        for ((name, supplier) in sources) {
            try {
                val result = supplier()
                if (result.isNotBlank()) return name to result
                notes.add("$name: kosong")
            } catch (e: Throwable) {
                if (e is ThreadDeath) throw e
                notes.add("$name: ${short(e)}")
            }
        }
        throw SearchFailedException(notes.joinToString("; "))
    }

    private fun short(e: Throwable): String =
        (e.message ?: e.javaClass.simpleName).replace('\n', ' ').take(70)
}
