package com.pla.player

import android.content.Context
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
 *    oleh PlaybackService DAN FallbackPlayback.
 *  - Cache aliran (SimpleCache, LRU, 150 MB) hanya dibuka oleh
 *    PlaybackService — satu-satunya pemilik instance cache, agar dua
 *    player tidak pernah membuka berkas cache yang sama bersamaan
 *    (SimpleCache mengunci direktorinya). FallbackPlayback sengaja
 *    TIDAK memakai cache; ia jalur darurat yang jarang dipakai.
 */
@UnstableApi
object PlayerFactory {

    fun loadControl(): DefaultLoadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(
            PlaybackTuning.MIN_BUFFER_MS,
            PlaybackTuning.MAX_BUFFER_MS,
            PlaybackTuning.BUFFER_FOR_PLAYBACK_MS,
            PlaybackTuning.BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS
        )
        .build()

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
                LeastRecentlyUsedCacheEvictor(PlaybackTuning.CACHE_MAX_BYTES),
                StandaloneDatabaseProvider(context.applicationContext)
            )
            cache = created
            return created
        }
    }

    /** MediaSource factory whose HTTP reads go through the stream cache. */
    fun cachingMediaSourceFactory(context: Context): DefaultMediaSourceFactory {
        val appCtx = context.applicationContext
        val cacheDataSource = CacheDataSource.Factory()
            .setCache(streamCache(appCtx))
            .setUpstreamDataSourceFactory(DefaultDataSource.Factory(appCtx))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        return DefaultMediaSourceFactory(appCtx).setDataSourceFactory(cacheDataSource)
    }
}
