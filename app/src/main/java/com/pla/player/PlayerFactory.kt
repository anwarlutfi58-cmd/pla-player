package com.pla.player

import android.app.ActivityManager
import android.content.Context
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import java.io.File

/**
 * Pembangun komponen pemutar untuk TAHAN SINYAL JELEK:
 *  - LoadControl berbuffer panjang (lihat [PlaybackTuning]) dipakai
 *    oleh PlaybackService DAN FallbackPlayback, dengan profil
 *    adaptif per RAM perangkat ([DeviceTuning], perbaikan A10s).
 *  - Cache aliran (SimpleCache, LRU) hanya dibuka oleh
 *    PlaybackService — satu-satunya pemilik instance cache, agar dua
 *    player tidak pernah membuka berkas cache yang sama bersamaan
 *    (SimpleCache mengunci direktorinya). FallbackPlayback sengaja
 *    TIDAK memakai cache; ia jalur darurat yang jarang dipakai.
 *  - Bila cache gagal dibuka (direktori terkunci/rusak/penyimpanan
 *    penuh di HP kecil), pemutar tetap jalan TANPA cache — cache
 *    adalah penolong, bukan syarat lagu berbunyi.
 */
@UnstableApi
object PlayerFactory {

    /** Profil buffer/cache perangkat ini (normal vs RAM kecil). */
    fun profile(context: Context): PlaybackProfile {
        val am = context.applicationContext
            .getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return DeviceTuning.NORMAL
        val info = ActivityManager.MemoryInfo()
        val totalMem = try {
            am.getMemoryInfo(info)
            info.totalMem
        } catch (_: Exception) {
            0L
        }
        return DeviceTuning.profile(totalMem, am.isLowRamDevice, am.memoryClass)
    }

    /** HP ini kelas RAM kecil? (Realme C30, Galaxy A10s, Android Go.) */
    fun isLowRam(context: Context): Boolean = profile(context).lowRam

    fun loadControl(context: Context): DefaultLoadControl {
        val p = profile(context)
        return DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                p.minBufferMs,
                p.maxBufferMs,
                p.bufferForPlaybackMs,
                p.bufferForPlaybackAfterRebufferMs
            )
            .setTargetBufferBytes(p.targetBufferBytes)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
    }

    @Volatile
    private var cache: SimpleCache? = null

    /** The one shared stream cache (owned by PlaybackService's player). */
    fun streamCache(context: Context): SimpleCache {
        cache?.let { return it }
        synchronized(this) {
            cache?.let { return it }
            val dir = File(context.applicationContext.cacheDir, PlaybackTuning.CACHE_DIR_NAME)
            val created = SimpleCache(
                dir,
                LeastRecentlyUsedCacheEvictor(profile(context).cacheMaxBytes),
                StandaloneDatabaseProvider(context.applicationContext)
            )
            cache = created
            return created
        }
    }

    /**
     * MediaSource factory whose HTTP reads go through the stream
     * cache. Kegagalan membuka cache TIDAK menggagalkan pemutar:
     * jatuh ke factory polos tanpa cache (dicatat di log).
     */
    fun mediaSourceFactory(context: Context): DefaultMediaSourceFactory {
        val appCtx = context.applicationContext
        return try {
            val cacheDataSource = CacheDataSource.Factory()
                .setCache(streamCache(appCtx))
                .setUpstreamDataSourceFactory(DefaultDataSource.Factory(appCtx))
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            DefaultMediaSourceFactory(appCtx).setDataSourceFactory(cacheDataSource)
        } catch (t: Throwable) {
            Log.e(
                PlayerConnection.TAG,
                "Cache aliran gagal dibuka, memutar tanpa cache: ${t.message}"
            )
            DefaultMediaSourceFactory(appCtx)
        }
    }
}
