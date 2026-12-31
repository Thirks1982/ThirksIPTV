package com.thirks.iptv

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import coil.request.ImageRequest
import coil.size.Precision
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

internal fun recentHomeSamples(previous:String,elapsed:Long):List<Long> =
    (previous.split(",").mapNotNull { it.toLongOrNull()?.takeIf { n -> n>=0 } } + elapsed).takeLast(5)

internal object HomeDiagnostics {
    private val tracking = ThreadLocal<Boolean>()
    private val requests = AtomicInteger()
    private val hits = AtomicInteger()
    @Volatile private var contentMs: Long? = null
    @Volatile private var heapMiB = 0L

    @Volatile private var lastInput:Long?=null
    private var firstFrameMs:Long?=null
    @Volatile private var catalogueMs:Long?=null
    var previousStage:String?=null
    private var startupPeak=0L
    private val services=java.util.concurrent.ConcurrentHashMap<String,AtomicInteger>()
    private var window=true
    fun routed(host:String) {
        if(!window) return
        val service=when {
            host.endsWith(".espn.com") -> "ESPN"
            host.endsWith(".themoviedb.org") -> "TMDB"
            host.endsWith(".dropboxapi.com") -> "Dropbox"
            host.endsWith(".api-sports.io") -> "API Sports"
            host.contains("thesportsdb") -> "SportsDB"
            else -> "Other"
        }
        services.getOrPut(service) { AtomicInteger() }.incrementAndGet()
    }
    suspend fun monitorStartup(recovery:StartupRecovery) {
        val start=activityStart
        var settled=false
        while(activityStart==start) {
            val elapsed=SystemClock.elapsedRealtime()-start
            startupPeak=maxOf(startupPeak,DeviceMemory.sample()/1048576)
            if(!settled && catalogueMs!=null) {
                recovery.stage("Catalogue loaded · preparing rows")
                settled=true
            }
            if(settled && elapsed >= (catalogueMs ?: elapsed)+1500) {
                recovery.complete()
                CrashDiagnostics.event("Catalogue settled")
                Terminations.completed(Stage.Settled)
                break
            }
            if(elapsed>=60000) break
            delay(300)
        }
        while(activityStart==start && SystemClock.elapsedRealtime()-start<20000) {
            startupPeak=maxOf(startupPeak,DeviceMemory.sample()/1048576)
            delay(500)
        }
        if(activityStart==start) window=false
    }
    private var resumeMs:Long?=null
    private var firstScreen="Home"
    private var recorded=false
    @Volatile private var history=""
    @Volatile private var activityStart=0L
    fun sportsReady()=catalogueMs!=null && SystemClock.elapsedRealtime()-activityStart >= (catalogueMs ?: 0L)+3000 && !navigating()
    fun aiQuiet()=SystemClock.elapsedRealtime()-(lastInput ?: activityStart)>60000
    fun interacted() { WorkloadCoordinator.touch(); lastInput=SystemClock.elapsedRealtime() }
    fun navigating()=lastInput?.let { SystemClock.elapsedRealtime()-it < 1000 } == true
    private var hitsBefore=0
    private var requestsBefore=0
    fun begin(start:Long,settings:Boolean) {
        WorkloadCoordinator.ready=settings
        startupPeak=DeviceMemory.sample()/1048576
        services.clear()
        window=true
        hitsBefore=hits.get()
        requestsBefore=requests.get()
        contentMs=null
        heapMiB=0
        activityStart=start
        recorded=settings
        history=""
        firstScreen=if(settings) "Settings" else "Home"
        firstFrameMs=null
        catalogueMs=null
        resumeMs=null
    }
    fun firstFrame() { Terminations.completed(Stage.FirstFrame); firstFrameMs=SystemClock.elapsedRealtime()-activityStart }
    fun resumed(start:Long) { resumeMs=SystemClock.elapsedRealtime()-start }
    fun catalogueReady(start:Long) { Terminations.completed(Stage.Catalogue); catalogueMs=SystemClock.elapsedRealtime()-start }

    fun request() { if (tracking.get() == true) requests.incrementAndGet() }
    fun hit() { hits.incrementAndGet() }
    fun trackedHit() { if (tracking.get() == true) hit() }
    fun <T> track(block: () -> T): T {
        val previous = tracking.get()
        tracking.set(true)
        return try { block() } finally { tracking.set(previous) }
    }
    fun marker(name:String,ms:Long) { android.util.Log.i("ThirksPerf","$name=$ms") }
    fun interactive(cached:Boolean) {
        WorkloadCoordinator.touch(); WorkloadCoordinator.ready=true
        if(recorded || activityStart==0L) return
        val elapsed=SystemClock.elapsedRealtime()-activityStart
        if(cached) marker("cached_home_usable",elapsed)
        marker("home_interactive",elapsed)
        marker("startup_complete",elapsed)
    }
    fun rendered(start: Long,ctx:Context) {
        Terminations.homeRendered()
        contentMs = SystemClock.elapsedRealtime() - start
        heapMiB = DeviceMemory.sample() / 1048576
        if(recorded || activityStart==0L) return
        recorded=true
        val elapsed=SystemClock.elapsedRealtime()-activityStart
        val hitsAtLoad=hits.get()-hitsBefore
        val requestsAtLoad=requests.get()-requestsBefore
        val application=ctx.applicationContext
        val launch=activityStart
        // One sample per Activity launch, excluding recovery to Settings.
        Thread {
            runCatching {
                val prefs=application.getSharedPreferences("home_timings",0)
                val version=installedVersion(application)
                val previous=if(prefs.getString("version",null)==version) prefs.getString("ms","").orEmpty() else ""
                val values=recentHomeSamples(previous,elapsed)
                prefs.edit().putString("version",version).putString("ms",values.joinToString(",")).apply()
                val sorted=values.sorted()
                val median=(sorted[(sorted.size-1)/2]+sorted[sorted.size/2])/2
                if(activityStart==launch) history="Launch to Home $elapsed ms · median $median ms (${values.size} launches) · cache hits $hitsAtLoad · requests $requestsAtLoad\n"
            }
        }.start()
    }
    fun describe(): String =
        (previousStage?.let { "Previous launch unfinished · $it\n" } ?: "") +
        "Startup sampled Java peak $startupPeak MiB · routed calls " +
        services.entries.sortedBy { it.key }.joinToString { "${it.key} ${it.value.get()}" }.ifBlank { "0" } + "\n" +
        history + "Activity to $firstScreen frame ${firstFrameMs ?: "pending"} ms · full catalogue ${catalogueMs ?: "pending"} ms · resume ${resumeMs ?: "—"} ms\n" +
        "Home content ${contentMs?.let { "$it ms" } ?: "pending"} · Java heap at load $heapMiB MiB\n" +
            "Home this process · cache hits ${hits.get()} · metadata requests ${requests.get()}"
}

private object HomeArtworkCache {
    data class Entry(val updated: Long, val art: Ratings.CinematicArt, val failedAt: Long = 0) {
        fun fresh(now: Long) = !stale(updated, now, 24 * 60 * 60_000L) ||
            !stale(failedAt, now, 5 * 60_000L)
    }

    private val gson = Gson()
    private val refresh = Array(8) { Mutex() }
    private val memory = object : LinkedHashMap<String, Entry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > 48
    }
    @Synchronized fun trim() { memory.clear() }
    @Synchronized fun peek(key: String) = memory[key]
    @Synchronized private fun keep(key: String, entry: Entry): Entry =
        memory[key]?.takeIf { maxOf(it.updated, it.failedAt) > maxOf(entry.updated, entry.failedAt) }
            ?: entry.also { memory[key] = it }

    private fun prefs(context: Context) = context.getSharedPreferences("home_artwork", Context.MODE_PRIVATE)

    fun read(context: Context, key: String): Entry? = peek(key) ?: homeRow<Entry?>(Refresh.Artwork, null) {
        prefs(context).getString(key, null)?.let { gson.fromJson(it, Entry::class.java) }
    }?.let { keep(key, it) }

    suspend fun refresh(context: Context, key: String, fetch: () -> Ratings.CinematicArt): Entry? =
        refresh[key.hashCode() and 7].withLock {
            val old = read(context, key)
            if (old?.fresh(System.currentTimeMillis()) == true) return@withLock old
            val artwork = refreshing(Refresh.Artwork) { HomeDiagnostics.track(fetch) }
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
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
        delay(600)
        while(Store.loadingCatalogue || HomeDiagnostics.navigating()) delay(350)
        val refreshed = homeRow(Refresh.Artwork, cached) {
            WorkloadCoordinator.deferred { withContext(Dispatchers.IO) { HomeArtworkCache.refresh(context, cacheKey, fetch) } }
        }
        if (refreshed != null) artwork = refreshed.art
    }
    return artwork
}

internal fun homeMovieBackdrop(channel: Channel, source: Xtream?): String =
    homeRow(Refresh.Artwork, "") {
        source?.takeIf { it.host.isNotBlank() }?.let { XtreamClient(it).movieInfo(channel.streamId)["backdrop"] }.orEmpty()
    }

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

internal class HomeStartup {
    var firstFrame by mutableStateOf(false)
    var loadingCatalogue by mutableStateOf(Store.loadingCatalogue)
}

@Composable
internal fun rememberHomeStartup(invalidate:()->Unit):HomeStartup {
    val ctx=LocalContext.current
    val createdAt=remember { (ctx as? MainActivity)?.createdAt ?: SystemClock.elapsedRealtime() }
    val startup=remember { HomeStartup() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        startup.firstFrame=true
        HomeDiagnostics.firstFrame()
        CloudSync.start(ctx.applicationContext)
        if(startup.loadingCatalogue) {
            try {
                withContext(Dispatchers.IO) {
                    refreshing(Refresh.Catalogue) { Store.finishCatalogue() }
                    // Prime the existing visibility cache off the UI thread.
                    for(type in listOf("live","movie","series")) Store.visible(type)
                }
                startup.loadingCatalogue=false
                HomeDiagnostics.catalogueReady(createdAt)
                invalidate()
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) {
                startup.loadingCatalogue=false
                Store.status="Could not load the full catalogue. Restart to retry."
                CrashDiagnostics.record("Catalogue startup",e)
            }
        } else HomeDiagnostics.catalogueReady(createdAt)
    }
    return startup
}

@Composable
internal fun RefreshAfterStartup(startup:HomeStartup,catalogueIndex:CatalogueIndex,tab:String,
                                 playing:Boolean,invalidate:()->Unit) {
    val context=LocalContext.current.applicationContext
    LaunchedEffect(catalogueIndex) {
        try { catalogueIndex.restoreHome(context) }
        catch(e:CancellationException) { throw e }
        catch(e:Exception) { CrashDiagnostics.record("Home add-on cache",e) }
    }
    val refreshAllowed=startup.firstFrame && !startup.loadingCatalogue && MovieProbe.foreground.value && !playing
    var handledRequest by remember { mutableIntStateOf(0) }
    LaunchedEffect(catalogueIndex.request,refreshAllowed) {
        if(!refreshAllowed) return@LaunchedEffect
        val request=catalogueIndex.request
        if(request==handledRequest) {
            delay(1800)
            while(HomeDiagnostics.navigating()) delay(400)
        }
        if(request!=handledRequest) catalogueIndex.refresh(true) else WorkloadCoordinator.deferred { catalogueIndex.refresh(false) }
        handledRequest=request
        while(true) { delay(30*60_000L); WorkloadCoordinator.deferred { catalogueIndex.refresh(false) } }
    }
    LaunchedEffect(catalogueIndex.revision,CloudSync.applied,playing) {
        if(!playing && (catalogueIndex.revision>0 || CloudSync.applied>0)) {
            while(HomeDiagnostics.navigating()) delay(250)
            invalidate()
        }
    }
    LaunchedEffect(tab) {
        if(refreshAllowed && tab in listOf("Movies","Series") && !catalogueIndex.running) catalogueIndex.refresh(false)
    }
}

internal fun cachedResumeBackdrop(context: Context, item: Channel, parent: Channel?): String {
    val key = "backdrop:" + homeArtKey(item) + (parent?.let { ":" + it.name } ?: "")
    return HomeArtworkCache.read(context, streamKey(key))?.art?.backdrop.orEmpty()
}
