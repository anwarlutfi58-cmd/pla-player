package com.pla.player

import android.content.Context

/**
 * Lagu "Tidak disukai" (permintaan Lutfi 2026-12-12): yang tidak
 * disukai TIDAK TAMPIL LAGI selamanya — tersimpan permanen di Store,
 * tersaring dari pencarian, mood/kategori, Beranda Cerdas, lagu
 * serupa, karya channel, dan antrean lanjut otomatis (semua jalur
 * itu melewati YoutubeRepository yang memakai saringan ini).
 * Jalan membatalkan ada di Pengaturan: daftar Lagu Tidak Disukai.
 */
object DislikedSongs {

    @Volatile
    private var ids: Set<String> = emptySet()

    @Volatile
    private var loaded = false

    @Synchronized
    fun load(ctx: Context) {
        ids = Store.dislikedSongs(ctx).map { it.id }.toSet()
        loaded = true
    }

    private fun ensureLoaded(ctx: Context) {
        if (!loaded) load(ctx)
    }

    fun isDisliked(song: Song): Boolean = song.id in ids

    /** Buang lagu tidak disukai; urutan lain dipertahankan. */
    fun filter(songs: List<Song>): List<Song> =
        if (ids.isEmpty()) songs else songs.filterNot { it.id in ids }

    @Synchronized
    fun mark(ctx: Context, song: Song) {
        ensureLoaded(ctx)
        Store.addDisliked(ctx, song)
        ids = ids + song.id
    }

    @Synchronized
    fun unmark(ctx: Context, song: Song) {
        ensureLoaded(ctx)
        Store.removeDisliked(ctx, song)
        ids = ids - song.id
    }

    fun all(ctx: Context): List<Song> {
        ensureLoaded(ctx)
        return Store.dislikedSongs(ctx)
    }
}
