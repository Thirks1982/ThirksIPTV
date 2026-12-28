package com.thirks.iptv

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.google.gson.Gson
import kotlinx.coroutines.*
import java.io.File
import java.util.Locale

internal data class VideoOptions(
    val channels: List<Subscription> = emptyList(),
    val sportsHours: Int = 6, val entertainmentHours: Int = 84,
    val protect: Boolean = true, val limit: Int = 10000,
    val removed: Set<String> = emptySet(), val labels: Map<String,String> = emptyMap()
) {
    fun ids(movies: Boolean) = channels.filter { it.enabled && (it.group == VideoGroup.Entertainment) == movies }.map { it.id }
    fun hours(movies: Boolean) = if (movies) entertainmentHours else sportsHours
    fun valid() = channels.size <= 50 && channels.distinctBy { it.id }.size == channels.size &&
        channels.all { channelIdPattern.matches(it.id) } && limit in 1..1000000 &&
        listOf(sportsHours, entertainmentHours).all { it in 0..168 }
}

internal fun videoRegion() = Locale.getDefault().country.uppercase().takeIf { it.matches(Regex("[A-Z]{2}")) } ?: "GB"

internal sealed interface VideoRequest {
    object Test : VideoRequest
    object Refresh : VideoRequest
    data class Verify(val id: String, val group: VideoGroup, val label: String, val handle: String) : VideoRequest
}

internal class YouTubeState(private val ctx: Context) {
    private val gson = Gson()
    private val choices by lazy { ctx.getSharedPreferences("youtube_choices",0) }
    private val local by lazy { ctx.getSharedPreferences("youtube_device",0) }
    private val key by lazy { LocalApiKey(ctx,"youtube_key","thirks.youtube.key.v1") }
    private val images by lazy { VideoArtwork(ctx) }
    var artwork by mutableStateOf(emptyMap<String,File>())
    var width = 320
    var available by mutableStateOf(false)
    var options by mutableStateOf(VideoOptions())
        private set
    var videos by mutableStateOf(emptyList<YouTubeVideo>())
        private set
    var enabled by mutableStateOf(false)
    var saved by mutableStateOf(false)
    var ready by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var status by mutableStateOf("")
    var used by mutableIntStateOf(0)
    var unmatched by mutableStateOf(emptySet<String>())
    var revision by mutableIntStateOf(0)
    var action by mutableStateOf<VideoRequest?>(null)
    private var checked by mutableStateOf(emptyMap<Boolean,Long>())
    var last by mutableStateOf(emptyMap<Boolean,Long>())
    var retry by mutableLongStateOf(0L)
    var playing by mutableStateOf(false)
    var stop: () -> Unit = {}
    private fun count(now: Long) = if (local.getString("day","") == quotaDay(now)) local.getInt("used",0) else 0
    suspend fun load() {
        val now = System.currentTimeMillis()
        withContext(Dispatchers.IO) {
            options = runCatching {
                gson.fromJson(choices.getString("options","{}"), VideoOptions::class.java).also { require(it.valid()) }
            }.getOrElse { VideoOptions() }
            enabled = key.enabled
            saved = key.saved
            used = count(now)
            retry = local.getLong("retry",0)
            status = local.getString("error","").orEmpty()
            checked = listOf(false,true).associateWith { local.getLong("check$it",0L) }
            last = listOf(false,true).associateWith { local.getLong("last$it",0L) }
            videos = VideoCache.read(ctx,now,options)
        }
        artwork = withContext(Dispatchers.IO) { images.files() }
        ready = true
    }

    fun save(value: VideoOptions) {
        persist(value)
        revision++
    }

    private fun persist(value: VideoOptions) {
        require(value.valid())
        val changed = listOf(false,true).filter { options.ids(it) != value.ids(it) }
        changed.forEach {
            local.edit().remove("last$it").remove("check$it").apply()
            last = last - it
            checked = checked - it
        }
        choices.edit().putString("options",gson.toJson(value)).apply()
        options = value
        unmatched = unmatched.intersect((value.pendingDefaults(false)+value.pendingDefaults(true)).map { it.id }.toSet())
        videos = currentVideos(videos,System.currentTimeMillis(),options)
    }

    suspend fun credential(input: String?, remove: Boolean = false) {
        busy = true
        try {
            withContext(Dispatchers.IO) {
                when {
                    remove -> { key.remove(); clear() }
                    input != null -> key.save(input)
                    else -> key.enable(!enabled)
                }
                local.edit().remove("error").apply()
            }
            status = ""
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { status = "Could not update the device key" }
        finally { enabled = key.enabled; saved = key.saved; busy = false }
    }

    suspend fun deleteCache() {
        busy = true
        try {
            withContext(Dispatchers.IO) { clear() }
            status = "Cache cleared"
        } finally { busy = false }
    }

    private fun clear() {
        VideoCache.clear(ctx)
        images.clear()
        artwork = emptyMap()
        videos = emptyList()
        last = emptyMap()
        local.edit().remove("lasttrue").remove("lastfalse").apply()
    }

    fun next(movies: Boolean): Long? {
        val hours = options.hours(movies)
        if (!enabled || hours == 0 || (options.ids(movies).isEmpty() && options.pendingDefaults(movies).isEmpty())) return null
        val due = maxOf(last[movies] ?: 0L,checked[movies] ?: 0L).takeIf { it > 0 }?.plus(hours * 3600000L) ?: 0L
        return nextVideoRefresh(due,retry,used,options.limit,System.currentTimeMillis())
    }

    private fun reserve(manual: Boolean, now: Long) {
        used = count(now)
        if (used >= options.limit || !manual && used * 100 >= options.limit * 95)
            throw VideoFailure(quotaStatus(used,options.limit))
        used++
        check(local.edit().putString("day",quotaDay(now)).putInt("used",used).commit())
    }

    private fun pause(until: Long) {
        retry = until
        local.edit().putLong("retry",until).apply()
    }

    suspend fun update() {
        val now = System.currentTimeMillis()
        val request = action
        val manual = request != null
        var selected = options
        used = count(now)
        val retained = currentVideos(videos,now,selected)
        if (retained.size != videos.size) {
            videos = retained
            try { withContext(Dispatchers.IO) { VideoCache.write(ctx,retained) } }
            catch (_: java.io.IOException) { VideoCache.clear(ctx) }
        }
        val due = listOf(false,true).filter {
            (selected.ids(it).isNotEmpty() || selected.pendingDefaults(it).isNotEmpty()) && (request == VideoRequest.Refresh || !manual && (next(it) ?: Long.MAX_VALUE) <= now)
        }
        if (due.isEmpty() && !manual) return
        busy = true
        try {
            if (now < retry && local.getBoolean("limited",false)) throw VideoFailure("YouTube limit active · retry later")
            val secret = withContext(Dispatchers.IO) { key.read() }
            val api = YouTubeApi { endpoint, params ->
                currentCoroutineContext().ensureActive()
                if (!enabled || options != selected || playing) throw CancellationException()
                reserve(manual,System.currentTimeMillis())
                youtubeRequest(secret,endpoint,params) { exhausted, seconds ->
                    local.edit().putBoolean("limited",true).apply()
                    pause(if (exhausted) quotaReset(System.currentTimeMillis())
                        else System.currentTimeMillis() + seconds.coerceIn(60,86400)*1000)
                }
            }
            val pending = due.flatMap { selected.pendingDefaults(it) }.take(50-selected.channels.size)
            if (pending.isNotEmpty()) {
                status = "Checking ${pending.size} publishers with YouTube…"
                val matched = withContext(Dispatchers.IO) { api.verifyDefaults(pending) }
                if (options != selected) return
                unmatched = (unmatched + pending.map { it.id }) - matched.map { it.id }.toSet()
                if (matched.isNotEmpty()) {
                    selected = selected.addDefaults(matched)
                    persist(selected)
                }
            }
            when {
                request == VideoRequest.Test -> {
                    withContext(Dispatchers.IO) { api.verify("@YouTube","") }
                    status = "Connected to YouTube"
                }
                request is VideoRequest.Verify -> {
                    val regional = videoPublishers[request.group]?.firstOrNull {
                        it.id.isEmpty() && it.name==request.label && it.handle==request.handle
                    }
                    val id = withContext(Dispatchers.IO) {
                        if (regional != null) api.verifyRegional(regional) else api.verify(request.handle,request.id)
                    }
                    val group = request.group
                    val label = request.label.ifBlank { id }
                    if (selected.channels.any { it.id == id }) throw VideoFailure("Channel already added")
                    unmatched = unmatched - id
                    save(selected.copy(channels = selected.channels + Subscription(id,group),
                        labels = selected.labels + (id to label)))
                    status = "Channel ID checked · added"
                }
                due.isEmpty() -> status = "Enable a channel first"
                else -> for (movies in due) {
                    val ids = selected.ids(movies)
                    if (ids.isEmpty()) {
                        // No verified defaults. Retry at the next scheduled interval, never every minute.
                        local.edit().putLong("check$movies",now).apply()
                        checked = checked + (movies to now)
                        status = "No matching channels · check publisher links"
                        continue
                    }
                    val old = videos
                    val result = withContext(Dispatchers.IO) {
                        val fresh = api.refresh(ids,old,videoRegion(),now)
                        ensureActive()
                        val merged = old.filterNot { it.channel in ids } + fresh
                        YouTubeExpiryJob.schedule(ctx)
                        VideoCache.write(ctx,merged)
                        merged
                    }
                    while (HomeDiagnostics.navigating()) delay(300)
                    videos = result
                    last = last + (movies to now)
                    local.edit().putLong("last$movies",now).apply()
                    status = "Updated · ${result.size} cached videos"
                }
            }
            if (due.isNotEmpty()) {
                if (unmatched.isNotEmpty()) status += " · ${unmatched.size} publisher checks failed"
                val current = videos
                artwork = withContext(Dispatchers.IO) {
                    images.refresh(current,width,selected)
                    images.files()
                }
            }
            pause(0)
            local.edit().remove("limited").remove("error").apply()
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            status = (e as? VideoFailure)?.safeMessage ?: "Refresh failed · check network and saved key"
            if (retry <= now) {
                local.edit().remove("limited").apply()
                pause(now + 1800000)
            }
            local.edit().putString("error",status).apply()
        } finally { busy = false; action = null }
    }
}

internal val LocalYouTube = staticCompositionLocalOf<YouTubeState?> { null }

@Composable
internal fun rememberYouTube(allowed: Boolean): YouTubeState {
    val context = LocalContext.current.applicationContext
    val state = remember { YouTubeState(context) }
    val width = with(androidx.compose.ui.platform.LocalDensity.current) {
        (if (isTelevision(context)) homeTvLandscapeWidth else androidx.compose.ui.unit.Dp(202f)).roundToPx()
    }
    SideEffect { state.width = width; state.available = allowed && !state.playing }
    LaunchedEffect(CloudSync.applied) { state.ready = false; state.load() }
    LaunchedEffect(state.ready,allowed,state.enabled,state.revision,state.action,state.playing) {
        if (!state.ready || !allowed || !state.enabled || state.playing) return@LaunchedEffect
        if (state.action == null) delay(15000)
        while (isActive) {
            while (CloudSync.checkingServices() || HomeDiagnostics.navigating()) delay(500)
            if(state.action==null) WorkloadCoordinator.deferred { refreshing(Refresh.YouTube) { state.update() } }
            else refreshing(Refresh.YouTube) { state.update() }
            delay(60000)
        }
    }
    return state
}
