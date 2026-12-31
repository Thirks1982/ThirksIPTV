package com.thirks.iptv

import android.os.SystemClock
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToLong

private val introDbImdb = Regex("""tt(?!0+$)[0-9]{7,8}""")

internal data class IntroDbKey(val imdb: String, val episode: EpisodeNumber?) {
    fun query(): String = episode?.let { "imdb_id=$imdb&season=${it.season}&episode=${it.episode}" }
        ?: "imdb_id=$imdb&is_movie=true"
}

/** An episode query must use the series IMDb identity and an exact episode coordinate. */
internal data class IntroDbTitle(val imdb: String?, val tmdb: Long?, val episode: EpisodeNumber?) {
    fun key(resolvedImdb: String? = imdb) =
        resolvedImdb?.takeIf(introDbImdb::matches)?.let { IntroDbKey(it, episode) }
}

internal fun introDbTitle(item: Channel, target: VodTarget?, series: Channel?, meta: StMeta?): IntroDbTitle? {
    val episode = when (libraryKind(item)) {
        "movie" -> null
        "series" -> (target?.number ?: libraryEpisode(item))
            ?.takeIf { it.season > 0 && it.episode > 0 } ?: return null
        else -> return null
    }
    if (episode == null && target?.number != null) return null
    val idFromLink = item.streamId.takeIf { item.type == "addon" }?.substringAfter(':')
        ?.let { if (episode == null) it else it.substringBefore(':') }
    val canonical = listOfNotNull(target?.title, series.takeIf { episode != null })
        .filter { Identity(it).type == if (episode == null) "movie" else "series" }
    val direct = canonical.mapNotNull { Identity(it).imdb } +
        listOfNotNull(idFromLink, meta?.id.takeIf { episode != null && meta?.type == "series" },
            item.imdbId.takeIf { episode == null })
    val ids = direct.filter(introDbImdb::matches).distinct()
    if (ids.size > 1) return null
    val tmdbIds = (canonical.mapNotNull { Identity(it).tmdb } +
        listOfNotNull(Identity(item).tmdb.takeIf { episode == null })).distinct()
    if (ids.isEmpty() && tmdbIds.size != 1) return null
    return IntroDbTitle(ids.singleOrNull(), tmdbIds.singleOrNull(), episode)
}

internal enum class IntroDbKind(val field: String, val label: String) {
    Intro("intro", "Skip intro"), Recap("recap", "Skip recap"),
    Credits("outro", "Skip credits"), PostCredits("post_credits", "")
}

internal data class IntroDbSegment(val kind: IntroDbKind, val start: Long, val end: Long)
internal data class IntroDbAction(val segment: IntroDbSegment, val target: Long?, val label: String, val terminal: Boolean = false)

internal fun parseIntroDb(key: IntroDbKey, body: String): List<IntroDbSegment>? {
    val root = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull() ?: return null
    fun JsonElement?.string() = this?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
    fun JsonElement?.number() = this?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble
        ?.takeIf(Double::isFinite)
    val movie = key.episode == null
    if (root.get("imdb_id").string() != key.imdb || root.get("media_type").string() != (if (movie) "movie" else "tv")) return null
    if (root.get("is_movie")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean != movie ||
        root.get("season").number() != (key.episode?.season ?: 0).toDouble() ||
        root.get("episode").number() != (key.episode?.episode ?: 0).toDouble() ||
        IntroDbKind.entries.none { root.has(it.field) }) return null
    return IntroDbKind.entries.mapNotNull { kind ->
        val segment = root.get(kind.field)?.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
        fun timestamp(bound: String): Long? {
            val ms = segment.get("${bound}_ms")
            val seconds = segment.get("${bound}_sec")
            val value = (ms?.number() ?: if (ms == null) seconds.number()?.times(1000) else null) ?: return null
            if (value < 0 || value >= Long.MAX_VALUE.toDouble()) return null
            if (seconds != null) {
                val fromSeconds = seconds.number()?.times(1000) ?: return null
                if (fromSeconds < 0 || fromSeconds >= Long.MAX_VALUE.toDouble() ||
                    kotlin.math.abs(fromSeconds - value) > 1) return null
            }
            return value.roundToLong()
        }
        val start = timestamp("start") ?: return@mapNotNull null
        val end = timestamp("end") ?: return@mapNotNull null
        IntroDbSegment(kind, start, end).takeIf { end > start }
    }
}

internal fun introDbActions(segments: List<IntroDbSegment>, position: Long, duration: Long): List<IntroDbAction> {
    if (duration <= 0 || position !in 0 until duration) return emptyList()
    val scenes = segments.filter { it.kind == IntroDbKind.PostCredits }.sortedBy { it.start }
    return segments.filter { it.kind != IntroDbKind.PostCredits && position in it.start until it.end && it.end <= duration }
        .map { segment ->
            val scene = scenes.firstOrNull { it.end > position && it.start <= segment.end }
            when {
                scene != null && (scene.start <= position || scene.start >= duration) ->
                    IntroDbAction(segment, null, "${segment.kind.label} unavailable · protects post-credit scene")
                scene != null -> IntroDbAction(segment, scene.start, "Skip to post-credit scene")
                segment.end == duration && segment.kind == IntroDbKind.Credits && scenes.none { it.end > duration } ->
                    IntroDbAction(segment, duration, segment.kind.label, terminal = true)
                segment.end == duration -> IntroDbAction(segment, null, "${segment.kind.label} unavailable · reaches the end")
                else -> IntroDbAction(segment, segment.end, segment.kind.label)
            }
        }
}

/** Ephemeral device cache. Entries and rate state are never included in backups or sync. */
internal object IntroDb {
    private const val DAY = 86_400_000L
    private val lock = Mutex()
    private data class Cached(val expires: Long, val data: List<IntroDbSegment>)
    private val cache = LinkedHashMap<IntroDbKey, Cached>(32, .75f, true)
    private val identityCache = LinkedHashMap<Pair<Long, Boolean>, Pair<Long, String?>>(32, .75f, true)
    private var retryAt = 0L

    suspend fun load(title: IntroDbTitle): List<IntroDbSegment> = lock.withLock {
        val now = SystemClock.elapsedRealtime()
        val key = title.key() ?: title.tmdb?.let { tmdb ->
            val identity = tmdb to (title.episode != null)
            val cached = identityCache[identity]?.takeIf { it.first > now || Ratings.tmdbKey.isBlank() }
            val id = if (cached != null) cached.second else {
                if (Ratings.tmdbKey.isBlank() || now < retryAt) return@withLock emptyList()
                val resolved = runInterruptible(Dispatchers.IO) { Ratings.externalImdb(tmdb, identity.second) }
                identityCache[identity] = (now + if (resolved != null) 7 * DAY else 60_000L) to resolved
                if (identityCache.size > 128) identityCache.remove(identityCache.keys.first())
                resolved
            }
            title.key(id)
        } ?: return@withLock emptyList()
        cache[key]?.takeIf { it.expires > now }?.let { return@withLock it.data }
        if (now < retryAt) return@withLock emptyList()
        val response = runInterruptible(Dispatchers.IO) {
            try {
                MetadataRoutes.open(URL("https://api.introdb.app/segments?${key.query()}")).use { exchange ->
                    exchange.redirects = false
                    exchange.connectTimeout = 4_000
                    exchange.readTimeout = 5_000
                    exchange.header("Accept", "application/json")
                    if (exchange.status != 200) {
                        if (exchange.status == 429) {
                            val value = exchange.responseHeader("Retry-After")
                            val wait = retryDelay(value)
                            return@runInterruptible null to wait
                        }
                        return@runInterruptible null to 60_000L
                    }
                    val buffer = ByteArray(16_385)
                    exchange.inputStream.use { input ->
                        var length = 0
                        while (length < buffer.size) {
                            val read = input.read(buffer, length, buffer.size - length)
                            if (read < 0) break
                            length += read
                        }
                        val data = if (length < buffer.size) parseIntroDb(key, String(buffer, 0, length, Charsets.UTF_8)) else null
                        data to 60_000L
                    }
                }
            } catch (_: java.io.IOException) {
                null to 60_000L
            }
        }
        val received = SystemClock.elapsedRealtime()
        val data = response.first ?: run {
            retryAt = received + response.second
            return@withLock emptyList()
        }
        cache[key] = Cached(received + if (data.isEmpty()) DAY else 7 * DAY, data)
        if (cache.size > 128) cache.remove(cache.keys.first())
        data
    }

    private fun retryDelay(header: String?): Long {
        val seconds = header?.toLongOrNull()
        if (seconds != null) return seconds.coerceIn(60, 86_400) * 1000
        val date = header?.let {
            runCatching {
                SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("GMT")
                    isLenient = false
                }.parse(it)?.time
            }.getOrNull()
        }
        return ((date ?: return 60_000L) - System.currentTimeMillis()).coerceIn(60_000L, DAY)
    }
}
