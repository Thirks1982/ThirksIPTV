package com.thirks.iptv

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.gson.Gson
import kotlinx.coroutines.*
import java.time.*
import java.time.format.DateTimeFormatter

internal const val RELEASE_STORE = "release_discovery"
internal data class HiddenRelease(val canonical: String, val label: String)

internal data class ReleaseVisibility(
    val hidden: Map<String, HiddenRelease> = emptyMap(),
    val respectHidden: Boolean = true
) {
    fun hide(item: Release): ReleaseVisibility {
        val type = if (item.movie) "Movie" else "TV show"
        val label = listOf(item.name, item.year, type).filter { it.isNotBlank() }.joinToString(" · ")
        return copy(hidden = hidden + (item.key to HiddenRelease(item.canonical, label)), respectHidden = true)
    }

    fun restore(key: String) = copy(hidden = hidden - key)
}

internal data class ReleaseOptions(
    val movies: Boolean = true, val tv: Boolean = true, val cadence: String = "Mon & Fri",
    val recent: Int = 14, val upcoming: Int = 30, val ukOnly: Boolean = false,
    val localOnly: Boolean = false, val following: Boolean = false, val subscriptions: Boolean = false,
    val visibility: ReleaseVisibility = ReleaseVisibility()
) {
    // A local dismissal must not interrupt an in-flight refresh or invalidate catalogue matches.
    fun withoutVisibility() = copy(visibility = ReleaseVisibility())
    fun enabled(feed: String) = if (feed == "movies") movies else tv
    fun due(batch: ReleaseBatch, now: Long): Long? {
        if (cadence == "Manual") return null
        if (!batch.usable(now) || !batch.covers(this)) return now
        val last = Instant.ofEpochMilli(batch.time).atZone(ukZone)
        return when (cadence) {
            "Daily" -> last.plusDays(1)
            "Weekly" -> last.plusWeeks(1)
            else -> generateSequence(last.toLocalDate()) { it.plusDays(1) }.drop(1)
                .first { it.dayOfWeek in listOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY) }
                .atTime(6, 0).atZone(ukZone)
        }.toInstant().toEpochMilli()
    }
}

private val codecRelease = Gson()
internal fun parseBatch(raw: String?): ReleaseBatch = runCatching {
    require(raw != null && raw.length <= 600_000)
    codecRelease.fromJson(raw, ReleaseBatch::class.java).also { batch ->
        require(batch.cards.size <= 200)
        batch.cards.forEach { r ->
            require(r.name.isNotBlank() && r.kind in ReleaseKind.entries && r.year.length <= 4)
            LocalDate.parse(r.day)
            require(r.poster.isBlank() || r.poster.startsWith("https://image.tmdb.org/t/p/") ||
                r.poster.startsWith("https://static.tvmaze.com/uploads/"))
            require(r.imdb.isEmpty() || r.imdb.matches(Regex("tt[0-9]{7,12}")))
            require(r.tmdb >= 0 && r.maze >= 0 && r.service.length <= 80)
            r.uk?.let { uk ->
                require(uk.region == "GB" && uk.ukOffers().size <= 26 &&
                    uk.logos.values.all { it.startsWith("https://image.tmdb.org/t/p/w92/") })
            }
        }
    }
}.getOrElse { ReleaseBatch() }

internal class ReleaseState(private val ctx: Context) {
    // Pre-3A clients reject unknown fields in the whole v1 archive. Stage locally
    // until the household upgrades or a selected Services restore supplies them.
    private val local = ctx.getSharedPreferences("release_local", 0)
    private val shared = ctx.getSharedPreferences(RELEASE_STORE, 0)
    private val prefs get() = if (shared.contains("options")) shared else local
    var sharing by mutableStateOf(false)
        private set

    fun enableSharing() {
        val edit = shared.edit().putString("options", codecRelease.toJson(options))
        for (feed in listOf("movies", "tv")) {
            local.getString(feed, null)?.let { edit.putString(feed, it) }
        }
        edit.apply()
        sharing = true
        local.edit().clear().apply()
    }

    var options by mutableStateOf(ReleaseOptions())
    var services by mutableStateOf(emptyList<String>())
    var batches by mutableStateOf<Map<String,ReleaseBatch>>(emptyMap())
    var clock by mutableLongStateOf(System.currentTimeMillis())
    var ready by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var manual by mutableStateOf("")
    var status by mutableStateOf("")
    val retry = mutableStateMapOf<String,Long>()

    fun save(value: ReleaseOptions) {
        options = value
        prefs.edit().putString("options", codecRelease.toJson(value)).apply()
    }

    fun hide(item: Release) = save(options.copy(visibility = options.visibility.hide(item)))

    fun saveServices(value: List<String>) {
        services = value
        WhereToWatchPrefs.saveServices(ctx, value)
    }

    suspend fun load() {
        val (settings, saved, preferred) = withContext(Dispatchers.IO) {
            val settings = runCatching {
                codecRelease.fromJson(prefs.getString("options", "{}"), ReleaseOptions::class.java)
                    .also { require(it.recent in 1..30 && it.upcoming in 1..60 && it.cadence.isNotBlank()) }
            }.getOrElse { ReleaseOptions() }
            Triple(settings, listOf("movies","tv").associateWith { parseBatch(prefs.getString(it, null)) },
                WhereToWatchPrefs.services(ctx))
        }
        sharing = prefs === shared
        options = settings
        batches = saved
        services = preferred
        ready = true
    }

    suspend fun refresh() {
        val request = manual
        val settings = options.withoutVisibility()
        val now = System.currentTimeMillis()
        val due = batches.filter { (feed, old) ->
            settings.enabled(feed) && if (request.isNotEmpty()) request == feed || request == "both"
            else (settings.due(old, now) ?: Long.MAX_VALUE) <= now && (retry[feed] ?: 0) <= now
        }
        if (due.isEmpty()) return
        busy = true
        val messages = mutableListOf<String>()
        try {
            for ((feed, old) in due) {
                val movie = feed == "movies"
                val label = if (movie) "Movies" else "TV"
                status = "Refreshing $label…"
                if (movie && Ratings.tmdbKey.isBlank()) {
                    messages.add("Movies need a TMDB key in API settings")
                    retry[feed] = now + 15 * 60000L
                    continue
                }
                try {
                    val (batch, partial, raw) = withContext(Dispatchers.IO) {
                        val source = ReleaseFeeds(ctx, settings, services, LocalDate.now(ukZone),
                            Library.watch() + Library.recent() + Library.progress().map { it.item })
                        val fresh = if (movie) source.movies(old) else source.tv(old)
                        val encoded = codecRelease.toJson(fresh)
                        check(encoded.length <= 600_000)
                        Triple(fresh, source.incomplete, encoded)
                    }
                    while (HomeDiagnostics.navigating()) delay(300)
                    if (options.withoutVisibility() != settings || batches[feed] != old) return
                    prefs.edit().putString(feed, raw).apply()
                    batches = batches + (feed to batch)
                    retry.remove(feed)
                    messages.add(if (partial) "$label updated with limited provider data" else "$label updated")
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) {
                    retry[feed] = System.currentTimeMillis() + 30 * 60000L
                    messages.add("$label refresh failed · kept previous results")
                }
            }
        } finally {
            status = messages.joinToString(" · ")
            busy = false
            manual = ""
        }
    }
}

@Composable
internal fun rememberReleases(allowed: Boolean, settingsOpen: Boolean): ReleaseState {
    val ctx = LocalContext.current.applicationContext
    val state = remember { ReleaseState(ctx) }
    LaunchedEffect(CloudSync.applied, settingsOpen) { state.load() }
    LaunchedEffect(state.ready, allowed, state.options.withoutVisibility(), state.manual, CloudSync.applied) {
        if (!state.ready || !allowed) return@LaunchedEffect
        if (state.manual.isEmpty()) {
            delay(7000)
            while (CloudSync.checkingServices() || HomeDiagnostics.navigating()) delay(500)
        }
        while (isActive) {
            state.clock = System.currentTimeMillis()
            if(state.manual.isEmpty()) WorkloadCoordinator.deferred { refreshing(Refresh.Releases) { state.refresh() } }
            else refreshing(Refresh.Releases) { state.refresh() }
            delay(60000)
        }
    }
    return state
}

@Composable
internal fun ReleaseSettings(state: ReleaseState) {
    if (!state.ready) return
    val context = LocalContext.current
    val o = state.options
    HiddenReleases(o.visibility) { state.save(o.copy(visibility = it)) }
    SettingsCheckRow("Discover UK digital movies", o.movies) { state.save(o.copy(movies = it)) }
    SettingsCheckRow("Discover TV shows and episodes", o.tv) { state.save(o.copy(tv = it)) }
    @Composable fun choices(title: String, values: List<String>, current: String, change: (String) -> Unit) {
        Text(title)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            values.forEach { v -> SettingsChip(v == current, { change(v) }) { Text(v) } }
        }
    }
    choices("Refresh while open and idle", listOf("Mon & Fri","Daily","Weekly","Manual"), o.cadence) {
        state.save(o.copy(cadence = it))
    }
    choices("Recent days", listOf("7","14","30"), o.recent.toString()) { state.save(o.copy(recent = it.toInt())) }
    choices("Upcoming days", listOf("14","30","60"), o.upcoming.toString()) { state.save(o.copy(upcoming = it.toInt())) }
    fun time(ms: Long) = if (ms <= 0) "Never" else Instant.ofEpochMilli(ms).atZone(ukZone)
        .format(DateTimeFormatter.ofPattern("d MMM HH:mm"))
    for ((feed, batch) in state.batches) {
        if (!o.enabled(feed)) continue
        val due = o.due(batch, state.clock)?.let { maxOf(it, state.retry[feed] ?: 0) }
        val next = when {
            due == null -> "Manual"
            due <= state.clock -> "When idle"
            else -> time(due)
        }
        Text("${feed.uppercase()} · Last success ${time(batch.time)} · Next $next (UK)")
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (feed in listOf("movies","tv","both")) {
            if (if (feed == "both") o.movies && o.tv else o.enabled(feed))
                SettingsButton({ state.manual = feed }, enabled = !state.busy && state.manual.isEmpty()) {
                    Text("Refresh ${feed.uppercase()}")
                }
        }
    }
    Text(if (state.manual.isNotEmpty() && !state.busy) "Waiting for idle playback" else state.status)
    SettingsCheckRow("Only titles with UK offers", o.ukOnly) { state.save(o.copy(ukOnly = it)) }
    SettingsCheckRow("Only UK subscriptions", o.subscriptions) { state.save(o.copy(subscriptions = it)) }
    SettingsCheckRow("Only in my catalogue", o.localOnly) { state.save(o.copy(localOnly = it)) }
    SettingsCheckRow("New Episodes only for my watchlist and history", o.following) { state.save(o.copy(following = it)) }
    if (state.sharing) Text("Release data follows Dropbox → Streaming services.")
    else {
        Text("Upgrade all devices to 0.23.66 or later first. Older builds cannot read backups or sync files with release data.")
        SettingsButton({ state.enableSharing() }, enabled = !state.busy) {
            Text("Include releases in Dropbox Streaming services")
        }
    }
    Text("Preferred services · shared with Where to Watch")
    WhereToWatch.services.forEach { service ->
        SettingsCheckRow(service.label, service.label in state.services) {
            state.saveServices(if (it) state.services + service.label else state.services - service.label)
        }
    }
    Text("TV dates from TVmaze (CC BY-SA). Show offers do not confirm a UK episode date. UK providers by JustWatch via TMDB. This product uses the TMDB API but is not endorsed or certified by TMDB.")
    SettingsButton({
        val link = android.net.Uri.parse("https://www.tvmaze.com/")
        runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, link)) }
    }) { Text("TVmaze.com") }
}

@Composable
private fun HiddenReleases(visibility: ReleaseVisibility, save: (ReleaseVisibility) -> Unit) {
    var manage by remember { mutableStateOf(false) }
    val hidden = visibility.hidden
    Text("Hold OK or long-press a release card and choose Not interested to hide a movie or an entire TV show.")
    if (hidden.isEmpty()) return
    SettingsCheckRow("Respect Not interested", visibility.respectHidden) {
        save(visibility.copy(respectHidden = it))
    }
    SettingsButton({ manage = true }) { Text("Manage hidden titles (${hidden.size})") }
    if (manage) AlertDialog(
        onDismissRequest = { manage = false },
        title = { Text("Hidden from release rows") },
        text = {
            LazyColumn(Modifier.heightIn(max = 340.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(hidden.entries.sortedBy { it.value.label.lowercase() }, key = { it.key }) { entry ->
                    SettingsButton({
                        if (hidden.size == 1) manage = false
                        save(visibility.restore(entry.key))
                    }) { Text("Restore · ${entry.value.label}") }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = { manage = false; save(ReleaseVisibility()) }) { Text("Restore all") }
        },
        confirmButton = { TextButton(onClick = { manage = false }) { Text("Done") } }
    )
}
