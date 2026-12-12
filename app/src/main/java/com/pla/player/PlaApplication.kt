package com.pla.player

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache

/**
 * Kelas Application PLA Player (baru 2026-12-11, perbaikan A10s).
 *
 * Dua tugas, keduanya soal HP RAM kecil:
 *  1. Memasang [CrashRecorder] agar "tiba-tiba terhenti" berikutnya
 *     membawa bukti teks kesalahan, bukan tebakan.
 *  2. Membatasi cache gambar Coil. Bawaan Coil memakai 25% kelas
 *     memori aplikasi untuk cache bitmap — di HP RAM 2 GB itu porsi
 *     besar yang berebut dengan pemutar dan parsing pencarian.
 *     Di sini dibatasi 12% dan cache disk 32 MB; thumbnail daftar
 *     hanya 72x54dp, jadi cache besar tidak memberi manfaat apa pun.
 *     Crossfade dimatikan (animasi bitmap ganda per baris).
 */
class PlaApplication : Application(), ImageLoaderFactory {

    override fun onCreate() {
        super.onCreate()
        CrashRecorder.install(this)
        YoutubeRepository.lowRamMode = PlayerFactory.isLowRam(this)
        DislikedSongs.load(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Sistem memberi sinyal memori menipis (sering di HP Go):
        // lepaskan cache gambar sebelum heap habis dan lagu crash.
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            try {
                coil.Coil.imageLoader(this).memoryCache?.clear()
            } catch (_: Throwable) {
            }
        }
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(
                        if (PlayerFactory.isLowRam(this)) {
                            LOW_RAM_MEMORY_CACHE_PERCENT
                        } else {
                            MEMORY_CACHE_PERCENT
                        }
                    )
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(DISK_CACHE_BYTES)
                    .build()
            }
            .crossfade(false)
            .build()

    companion object {
        const val MEMORY_CACHE_PERCENT = 0.12
        const val LOW_RAM_MEMORY_CACHE_PERCENT = 0.07
        const val DISK_CACHE_BYTES = 32L * 1024 * 1024
    }
}
