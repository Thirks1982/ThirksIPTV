package com.thirks.iptv

import android.content.Context
import androidx.media3.exoplayer.DefaultLoadControl

/**
 * ExoPlayer keeps its media buffer on the Java heap, not in native memory. Left uncapped, a high-bitrate 4K file can fill
 * a Fire Stick's heap and cause OutOfMemoryError. This sizes the buffer from the heap limit this device actually gives the app.
 */
object PlayerMemory {
    private var disk: androidx.media3.datasource.cache.SimpleCache? = null
    @Synchronized fun cachedFactory(ctx: Context, upstream: androidx.media3.datasource.DataSource.Factory): androidx.media3.datasource.DataSource.Factory {
        return try {
            val cache = disk ?: androidx.media3.datasource.cache.SimpleCache(
                java.io.File(ctx.cacheDir,"video_cache"),
                androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor(1024L*1024*1024),
                androidx.media3.database.StandaloneDatabaseProvider(ctx.applicationContext)
            ).also { disk=it }
            androidx.media3.datasource.cache.CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(upstream).setFlags(androidx.media3.datasource.cache.CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        } catch (_: Exception) { upstream }
    }

    /** Buffer cap in bytes: a fifth of the app's heap limit, kept between 24 MB and 80 MB. */
    fun targetBytes(): Int {
        val heapMb = (Runtime.getRuntime().maxMemory() / (1024 * 1024)).toInt()
        return (heapMb / 5).coerceIn(24, 80) * 1024 * 1024
    }

    @Suppress("UNUSED_PARAMETER")
    fun loadControl(ctx: Context): DefaultLoadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(15000, 30000, 2500, 5000)
        .setTargetBufferBytes(targetBytes())
        .setPrioritizeTimeOverSizeThresholds(false)   // stop loading at the byte cap even if the time target is not reached
        .build()

    fun describe(): String = "Heap limit ${Runtime.getRuntime().maxMemory() / (1024 * 1024)} MB, player buffer cap ${targetBytes() / (1024 * 1024)} MB"
}
