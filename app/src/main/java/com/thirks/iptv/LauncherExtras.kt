package com.thirks.iptv

import android.content.Context
import android.database.MatrixCursor
import com.google.gson.Gson
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

internal fun todayEvents(events: List<SportEvent>, now: Long, zone: ZoneId): List<SportEvent> {
    val day = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return events.filter {
        it.startTimeKnown != false && it.start > 0 && it.id.isNotBlank() &&
            Instant.ofEpochMilli(it.start).atZone(zone).toLocalDate() == day &&
            !Sports.finished(it, now) && now < Sports.end(it) &&
            !it.liveStatus.contains(Regex("postpon|cancel|abandon", RegexOption.IGNORE_CASE))
    }.distinctBy { it.id }.sortedBy { it.start }.take(16)
}

internal fun resumeRows(rows: List<WatchProgress>, watched: Set<String>) =
    rows.mapNotNull { it.sequential() }.filter {
        it.pos > 0 && it.pos < it.dur && it.showOnHome() && it.item.type != "live" &&
            it.item.url.isNotBlank() && !hideWatchedHomeMovie(it.item, watched)
    }.sortedByDescending { it.ts }.distinctBy { watchTitleKey(it.item) }.take(10)

internal object LauncherExtras {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("launcher_discovery", 0)
    fun progressEnabled(ctx: Context) = prefs(ctx).getBoolean("progress_enabled", false)
    fun shareProgress(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean("progress_enabled", enabled).apply()
        ctx.contentResolver.notifyChange(LauncherDiscovery.uri(ctx), null)
    }

    // Resolve an opaque token against current records even after process death.
    @Synchronized private fun token(ctx: Context, identity: String): String {
        val settings = prefs(ctx)
        val salt = settings.getString("token_salt", null) ?: UUID.randomUUID().toString().also {
            settings.edit().putString("token_salt", it).apply()
        }
        return UUID.nameUUIDFromBytes((salt + identity).toByteArray()).toString()
    }

    private fun progress(ctx: Context): Map<String, WatchProgress> {
        if (!LauncherDiscovery.enabled(ctx) || !progressEnabled(ctx) ||
            !ctx.getSharedPreferences("favourites", 0).getBoolean("showContinue", true)) return emptyMap()
        val storage = ctx.getSharedPreferences("library", 0)
        val saved = runCatching {
            Gson().fromJson(storage.getString("progress", "[]"), Array<WatchProgress>::class.java)
                .filterNotNull().take(30)
        }.getOrDefault(emptyList())
        return resumeRows(saved, storage.getStringSet("watchedMovies", null).orEmpty())
            .associateBy { token(ctx, "resume:" + Library.id(it.item) + ":" + it.item.url) }
    }

    private fun fixtures(ctx: Context, now: Long): Map<String, SportEvent> {
        if (!LauncherDiscovery.enabled(ctx)) return emptyMap()
        return todayEvents(Sports.cachedCentre(ctx), now, ZoneId.systemDefault())
            .associateBy { token(ctx, "sport:" + it.id + ":" + it.start) }
    }

    fun resume(ctx: Context, id: String) = progress(ctx)[id]
    fun match(ctx: Context, id: String) = fixtures(ctx, System.currentTimeMillis())[id]

    fun rows(ctx: Context): MatrixCursor {
        val result = MatrixCursor(arrayOf("kind", "token", "label", "subtitle", "position", "duration", "start", "end"))
        val now = System.currentTimeMillis()
        for ((id, p) in progress(ctx)) {
            result.addRow(arrayOf("resume", id, p.item.name.take(150), libraryEpisode(p.item)?.label().orEmpty(), p.pos, p.dur, 0L, 0L))
        }
        for ((id, event) in fixtures(ctx, now)) {
            val label = if (event.home.isNotBlank() && event.away.isNotBlank())
                event.home + " v " + event.away else event.title
            if (label.isBlank()) continue
            result.addRow(arrayOf("sport", id, label.take(150), event.league.take(80),
                0L, 0L, event.start, Sports.end(event)))
        }
        return result
    }
}

internal fun resumeImageKeys(backdrop: String, logo: String, parentLogo: String): List<String> =
    listOf(backdrop, logo, parentLogo).filter { it.startsWith("https://") || it.startsWith("http://") }
        .flatMap { url ->
            if (url.startsWith("https://image.tmdb.org/t/p/"))
                listOf(url.replace("/w1280/", "/w780/"), url, url.replace("/w780/", "/w1280/"))
            else listOf(url)
        }.distinct()
