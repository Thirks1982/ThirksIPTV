package com.thirks.iptv

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import coil.request.ImageRequest
import coil.size.Precision
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

internal object HomeDiagnostics {
    private val tracking = ThreadLocal<Boolean>()
    private val requests = AtomicInteger()
    private val hits = AtomicInteger()
    @Volatile private var contentMs: Long? = null
    @Volatile private var heapMiB = 0L

    fun request() { if (tracking.get() == true) requests.incrementAndGet() }
    fun hit() { hits.incrementAndGet() }
    fun trackedHit() { if (tracking.get() == true) hit() }
    fun <T> track(block: () -> T): T {
        val previous = tracking.get()
        tracking.set(true)
        return try { block() } finally { tracking.set(previous) }
    }
    fun rendered(start: Long) {
        contentMs = SystemClock.elapsedRealtime() - start
        heapMiB = DeviceMemory.sample() / 1048576
    }
    fun describe(): String =
        "Home content ${contentMs?.let { "$it ms" } ?: "pending"} · Java heap at load $heapMiB MiB\n" +
            "Home this process · cache hits ${hits.get()} · metadata requests ${requests.get()}"
}

private object HomeArtworkCache {
    data class Entry(val updated: Long, val art: Ratings.CinematicArt, val failedAt: Long = 0) {
        fun fresh(now: Long) = !stale(updated, now, 24 * 60 * 60_000L) ||
            !stale(failedAt, now, 5 * 60_000L)
    }

    private val gson = Gson()
    private val refresh = Mutex()
    private val memory = object : LinkedHashMap<String, Entry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > 48
    }
    @Synchronized fun trim() { memory.clear() }
    @Synchronized fun peek(key: String) = memory[key]
    @Synchronized private fun keep(key: String, entry: Entry): Entry =
        memory[key]?.takeIf { maxOf(it.updated, it.failedAt) > maxOf(entry.updated, entry.failedAt) }
            ?: entry.also { memory[key] = it }

    private fun prefs(context: Context) = context.getSharedPreferences("home_artwork", Context.MODE_PRIVATE)

    fun read(context: Context, key: String): Entry? = peek(key) ?: runCatching {
        prefs(context).getString(key, null)?.let { gson.fromJson(it, Entry::class.java) }
    }.getOrNull()?.let { keep(key, it) }

    suspend fun refresh(context: Context, key: String, fetch: () -> Ratings.CinematicArt): Entry? =
        refresh.withLock {
            val old = read(context, key)
            if (old?.fresh(System.currentTimeMillis()) == true) return@withLock old
            val artwork = HomeDiagnostics.track(fetch)
            val now = System.currentTimeMillis()
            val entry = if (artwork == Ratings.CinematicArt()) Entry(old?.updated ?: 0, old?.art ?: artwork, now)
                else Entry(now, artwork)
            keep(key, entry)
            // Keep successful URLs in private storage. Empty results only suppress short-term retries.
            if (artwork != Ratings.CinematicArt()) {
                val prefs = prefs(context)
                val serialized = gson.toJson(entry)
                if (serialized.length <= 8192) {
                    val all = prefs.all
                    val edit = prefs.edit()
                    if (key !in all && all.size >= 128) {
                        all.minByOrNull { (_, value) ->
                            (value as? String)?.substringAfter("\"updated\":", "")?.substringBefore(',')?.toLongOrNull() ?: 0L
                        }?.let { edit.remove(it.key) }
                    }
                    edit.putString(key, serialized).apply()
                }
            }
            entry
        }
}

internal fun trimHomeArtwork() = HomeArtworkCache.trim()

@Composable
internal fun rememberHomeArt(key: String?, active: Boolean, fetch: () -> Ratings.CinematicArt): Ratings.CinematicArt {
    val context = LocalContext.current.applicationContext
    val cacheKey = remember(key) { key?.let(::streamKey) }
    var artwork by remember(cacheKey) {
        mutableStateOf(cacheKey?.let { HomeArtworkCache.peek(it)?.art } ?: Ratings.CinematicArt())
    }
    LaunchedEffect(cacheKey, active) {
        if (cacheKey == null || !active) return@LaunchedEffect
        val cached = withContext(Dispatchers.IO) { HomeArtworkCache.read(context, cacheKey) }
        cached?.let {
            HomeDiagnostics.hit()
            artwork = it.art
        }
        if (cached?.fresh(System.currentTimeMillis()) == true) return@LaunchedEffect
        delay(160)
        val refreshed = withContext(Dispatchers.IO) { HomeArtworkCache.refresh(context, cacheKey, fetch) }
        if (refreshed != null) artwork = refreshed.art
    }
    return artwork
}

internal fun homeMovieBackdrop(channel: Channel, source: Xtream?): String =
    runCatching {
        source?.takeIf { it.host.isNotBlank() }?.let { XtreamClient(it).movieInfo(channel.streamId)["backdrop"] }.orEmpty()
    }.getOrDefault("")

internal fun homeArtKey(channel: Channel): String =
    "${Store.state.xtream}:${Ratings.tmdbKey}:${Library.id(channel)}:${channel.name}"

internal fun homeImageRequest(context: Context, url: String, fade: Int = 0, backdropWidth: Int? = null): ImageRequest.Builder {
    val data = url.takeIf { it.startsWith("http") }?.let {
        val prefix = "https://image.tmdb.org/t/p/"
        if (backdropWidth != null && it.startsWith(prefix) &&
            it.removePrefix(prefix).substringBefore('/') in setOf("w780", "w1280")) {
            "${prefix}w$backdropWidth/${it.removePrefix(prefix).substringAfter('/')}"
        } else it
    }
    return ImageRequest.Builder(context).data(data).precision(Precision.INEXACT).crossfade(fade)
}
