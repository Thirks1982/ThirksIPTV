package com.thirks.iptv

import android.content.Context
import kotlinx.coroutines.*
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate

internal const val DAY_MS = 86_400_000L
internal data class ReleaseBatch(
    val time: Long = 0, val cards: List<Release> = emptyList(),
    val recent: Int = 0, val upcoming: Int = 0, val full: Long = 0
)

internal fun ReleaseBatch.usable(now: Long) = !stale(time, now, 14 * DAY_MS)
internal fun ReleaseBatch.covers(options: ReleaseOptions) =
    recent >= options.recent && upcoming >= options.upcoming

internal fun mazeCooldown(status: Int, retryAfter: String?): Long =
    if (status == 429) (retryAfter?.toLongOrNull() ?: 60L).coerceIn(60, 86400) * 1000 else 0L

private object Maze {
    private var after = 0L
    suspend fun read(path: String, schedule: Schedule) {
        val job = currentCoroutineContext()
        val wait = after - System.currentTimeMillis()
        check(wait <= 1000)
        delay(wait.coerceAtLeast(0))
        after = System.currentTimeMillis() + 600 // below 20 calls per ten seconds
        val connection = MetadataRoutes.open(URL("https://api.tvmaze.com/schedule/$path"))
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10000
            connection.readTimeout = 30000
            connection.setRequestProperty("User-Agent", "ThirksIPTV (https://github.com/Thirks1982/ThirksIPTV)")
            val status = connection.responseCode
            if (status == 429) {
                after = System.currentTimeMillis() + mazeCooldown(status, connection.getHeaderField("Retry-After"))
            }
            check(status == 200)
            schedule.read(connection.inputStream.bufferedReader()) { job.ensureActive() }
        } finally { connection.disconnect() }
    }
}

private suspend fun tvIdentity(r: Release, key: String): Release {
    val found = when {
        r.imdb.isNotBlank() -> Ratings.releaseQuery("find/${r.imdb}", "external_source=imdb_id", key).rows("tv_results")
        r.tvdb > 0 -> Ratings.releaseQuery("find/${r.tvdb}", "external_source=tvdb_id", key).rows("tv_results")
        r.year.toIntOrNull() != null -> {
            val name = URLEncoder.encode(r.name, "UTF-8")
            Ratings.releaseQuery("search/tv", "query=$name&first_air_date_year=${r.year}&include_adult=false", key)
                .rows("results").filter { it.field("name").equals(r.name, true) && it.field("first_air_date").take(4) == r.year }
        }
        else -> emptyList()
    }.singleOrNull() ?: return r
    if (found.field("adult") == "true") return r
    return r.copy(tmdb = found.number("id"), poster = found.posterUrl().ifBlank { r.poster })
}

internal class ReleaseFeeds(
    private val ctx: Context, private val options: ReleaseOptions, private val services: List<String>,
    private val today: LocalDate, private val personal: List<Channel>
) {
    private val from = today.minusDays(options.recent.toLong() - 1)
    private val until = today.plusDays(options.upcoming.toLong())
    private val key = Ratings.tmdbKey
    private val now = System.currentTimeMillis()
    var incomplete = false
        private set

    private suspend fun offers(r: Release): Release {
        delay(120)
        val uk = ukAvailability(ctx, r, key)
        // Keep only the names and logo references needed on Home.
        return r.copy(checked = now, uk = uk.copy(subscription = uk.subscription.take(8),
            free = uk.free.take(6), rent = uk.rent.take(6), buy = uk.buy.take(6), tmdbLink = null,
            logos = uk.logos.filterValues { it.startsWith("https://image.tmdb.org/t/p/w92/") }
                .entries.take(16).associate { it.toPair() }))
    }

    suspend fun movies(old: ReleaseBatch): ReleaseBatch {
        check(key.isNotBlank())
        val result = linkedMapOf<Int,Release>()
        var providersAvailable = true
        for ((start, end) in listOf(from to today, today.plusDays(1) to until)) {
            delay(120)
            val query = "region=GB&with_release_type=4&include_adult=false&sort_by=popularity.desc" +
                "&release_date.gte=$start&release_date.lte=$end"
            val page = Ratings.releaseQuery("discover/movie", query, key)
            for (item in page.getAsJsonArray("results")) {
                val id = item.asJsonObject.number("id")
                if (id <= 0 || id in result) continue
                val cached = old.cards.firstOrNull { it.tmdb == id && !stale(it.checked, now, DAY_MS) }
                if (cached != null) {
                    result[id] = cached
                    continue
                }
                delay(120)
                val detail = Ratings.tmdbDetails("movie/$id", "release_dates", key)
                val day = ukDigitalDate(detail) ?: continue
                if (day !in start.toString()..end.toString() || detail.field("adult") == "true") continue
                val name = detail.field("title").take(160)
                if (name.isBlank()) continue
                val movie = Release(name, day, detail.field("release_date").take(4),
                    ReleaseKind.Movie, detail.imdbCode("imdb_id"), id, poster = detail.posterUrl())
                result[id] = if (!providersAvailable) movie else try {
                    offers(movie)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) {
                    providersAvailable = false
                    incomplete = true
                    movie
                }
            }
        }
        return ReleaseBatch(now, result.values.toList(), options.recent, options.upcoming)
    }

    suspend fun tv(old: ReleaseBatch): ReleaseBatch {
        val schedule = Schedule(from.toString(), until.toString())
        val reuse = old.usable(now) && old.covers(options)
        val last = if (reuse) java.time.Instant.ofEpochMilli(old.time).atZone(ukZone).toLocalDate() else from
        val first = maxOf(from, last.minusDays(1))
        var date = first
        while (date <= today.plusDays(1)) {
            Maze.read("web?date=$date", schedule)
            date = date.plusDays(1)
        }
        val full = !reuse || stale(old.full, now, DAY_MS)
        if (full) Maze.read("full", schedule)
        // A broadcast in yesterday's full feed may never appear in the web feed.
        val previous = old.cards.filter { old.usable(now) && it.day >= from.toString() &&
            (it.day <= today.toString() || !full) }
        val candidates = (schedule.cards() + previous)
            .distinctBy { Triple(it.maze, it.season, it.episode) }
            .distinctBy { Triple(it.maze, it.season, it.day) }
        check(candidates.isNotEmpty())
        val matches = ReleaseMatches(candidates)
        personal.forEach(matches::history)
        val preferred = candidates.filter { it.preferred(services) }.mapTo(hashSetOf()) { it.key }
        val distances = candidates.map { it.day }.distinct().associateWith {
            kotlin.math.abs(LocalDate.parse(it).toEpochDay() - today.toEpochDay())
        }
        val ranked = candidates.sortedWith(compareByDescending<Release> { it.key in matches.personal }
            .thenByDescending { it.key in preferred }.thenByDescending { it.rank }
            .thenBy { distances[it.day] })
        val selected = ranked.groupBy { it.kind to (it.day > today.toString()) }.values
            .flatMap { group -> group.distinctBy { it.canonical }.take(32) }.toSet()
        val enriched = mutableMapOf<String,Release>()
        var budget = 40
        val cards = ranked.filter { it in selected }.map { r ->
            val prior = old.cards.firstOrNull { it.key == r.key && it.imdb == r.imdb && it.tvdb == r.tvdb }
            val cached = enriched[r.key] ?: prior?.takeUnless { stale(it.checked, now, DAY_MS) }
            val fallback = prior?.takeUnless { stale(it.checked, now, 7 * DAY_MS) }
            if (cached != null) r.copy(tmdb = cached.tmdb, poster = cached.poster.ifBlank { r.poster },
                uk = cached.uk, checked = cached.checked)
            else if (key.isBlank() || incomplete || budget-- <= 0)
                r.copy(uk = fallback?.uk, checked = fallback?.checked ?: 0)
            else try {
                delay(120)
                val title = tvIdentity(r, key)
                val resolved = if (title.tmdb > 0) offers(title) else title.copy(checked = now)
                enriched[r.key] = resolved
                resolved
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                incomplete = true
                r.copy(uk = fallback?.uk, checked = fallback?.checked ?: 0)
            }
        }
        return ReleaseBatch(now, cards, options.recent, options.upcoming, if (full) now else old.full)
    }
}
