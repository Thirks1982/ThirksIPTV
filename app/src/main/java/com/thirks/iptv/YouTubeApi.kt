package com.thirks.iptv

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.net.URL
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

internal enum class VideoGroup { Football, Combat, Entertainment }

internal data class Subscription(val id: String, val group: VideoGroup, val enabled: Boolean = true)
internal val channelIdPattern = Regex("UC[A-Za-z0-9_-]{22}")
internal val handlePattern = Regex("@[a-zA-Z0-9._-]{3,30}")
private val videoIdPattern = Regex("[A-Za-z0-9_-]{11}")
private val shorts = Regex("""(?i)(?:#(?:youtube)?shorts?\b|/shorts/|\[shorts?])""")

internal data class VideoArt(val url: String, val width: Int, val height: Int)
internal data class YouTubeVideo(
    val id: String, val channel: String, val publisher: String, val title: String,
    val published: Long, val seconds: Long, val quality: String, val embed: Boolean,
    val art: List<VideoArt>, val fetched: Long, val region: String
) {
    fun thumbnail(width: Int, height: Int, lowRam: Boolean): VideoArt? {
        val sorted = art.sortedBy { it.width }
        val suitable = if (lowRam) sorted.filter { it.width <= 480 } else sorted
        return suitable.firstOrNull { it.width >= width && it.height >= height } ?: suitable.lastOrNull()
    }
    fun current(now: Long) = now - fetched in 0 until 28 * DAY_MS
}

internal fun parseVideo(item: JsonObject, region: String, now: Long): YouTubeVideo? {
    val id = item.field("id")
    val snippet = item.child("snippet")
    val status = item.child("status")
    val details = item.child("contentDetails")
    if (details.has("regionRestriction") && details.obj("regionRestriction") == null) return null
    val rules = details.child("regionRestriction")
    for (name in listOf("allowed","blocked")) {
        val list = rules.get(name) ?: continue
        if (!list.isJsonArray || list.asJsonArray.any { !it.isJsonPrimitive || !it.asJsonPrimitive.isString }) return null
        val listed = list.asJsonArray.any { it.asString == region }
        if (listed != (name == "allowed")) return null
    }
    if (!videoIdPattern.matches(id) || status.field("privacyStatus") != "public" ||
        status.field("uploadStatus") != "processed") return null
    val title = snippet.field("title")
    val publisher = snippet.field("channelTitle")
    val channel = snippet.field("channelId")
    if (title.isBlank() || publisher.isBlank() || !channelIdPattern.matches(channel) ||
        shorts.containsMatchIn(title) || shorts.containsMatchIn(snippet.field("description"))) return null
    val published = runCatching { Instant.parse(snippet.field("publishedAt")).toEpochMilli() }.getOrNull() ?: return null
    val duration = runCatching { Duration.parse(details.field("duration")).seconds }.getOrNull() ?: return null
    if (duration <= 0) return null
    val art = snippet.child("thumbnails").entrySet().mapNotNull { (_, value) ->
        val t = value.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
        val url = t.field("url")
        if (!url.startsWith("https://i.ytimg.com/vi/$id/") && !url.startsWith("https://i.ytimg.com/vi_webp/$id/")) return@mapNotNull null
        VideoArt(url, t.number("width"), t.number("height")).takeIf { it.width > 0 && it.height > 0 }
    }
    val quality = details.field("definition").takeIf { it == "hd" || it == "sd" }.orEmpty().uppercase()
    return YouTubeVideo(id, channel, publisher, title, published, duration, quality,
        status.field("embeddable") == "true", art, now, region)
}

internal class VideoFailure(val safeMessage: String) : Exception(safeMessage)
private val quotaZone = ZoneId.of("America/Los_Angeles")
internal fun quotaDay(now: Long) = Instant.ofEpochMilli(now).atZone(quotaZone).toLocalDate().toString()
internal fun quotaReset(now: Long) = Instant.ofEpochMilli(now).atZone(quotaZone).toLocalDate()
    .plusDays(1).atStartOfDay(quotaZone).toInstant().toEpochMilli()

internal fun nextVideoRefresh(due: Long, retry: Long, used: Int, limit: Int, now: Long): Long =
    maxOf(due, retry, if (used * 100L >= limit * 95L) quotaReset(now) else 0L)

internal fun quotaStatus(used: Int, limit: Int) = when {
    used >= limit -> "Daily quota exhausted"
    used * 100L >= limit * 95L -> "Automatic requests paused at 95%"
    used * 100L >= limit * 80L -> "Quota warning · 80% or more"
    else -> ""
}

internal class YouTubeApi(private val get: suspend (String, Map<String,String>) -> JsonObject) {
    private suspend fun list(endpoint: String, part: String, fields: String, filter: Pair<String,String>): List<JsonObject> {
        val params = mutableMapOf("part" to part, "fields" to "items($fields)", filter)
        if (endpoint != "videos") params["maxResults"] = "50"
        val root = get(endpoint, params)
        if (root.get("items")?.isJsonArray != true) throw VideoFailure("Incomplete YouTube response")
        return root.rows("items")
    }

    // Regional handles have no reliable archived ID. Require an explicit publisher check as well.
    suspend fun verifyRegional(publisher: VideoPublisher): String {
        require(publisher.id.isEmpty() && handlePattern.matches(publisher.handle))
        val row = list("channels","id,snippet,contentDetails",
            "id,snippet(title,customUrl),contentDetails/relatedPlaylists/uploads",
            "forHandle" to publisher.handle).singleOrNull()
        if (row == null || !publisher.matches(row)) throw VideoFailure("Regional channel unconfirmed · left off")
        return row.field("id")
    }

    suspend fun verifyDefaults(publishers: List<VideoPublisher>): List<VideoPublisher> {
        if (publishers.isEmpty()) return emptyList()
        require(publishers.size <= 50 && publishers.all { channelIdPattern.matches(it.id) })
        val rows = list("channels","id,snippet,contentDetails",
            "id,snippet(title,customUrl,description),contentDetails/relatedPlaylists/uploads",
            "id" to publishers.joinToString(",") { it.id }).groupBy { it.field("id") }
        return publishers.filter { p -> rows[p.id]?.singleOrNull()?.let(p::matches) == true }
    }

    private suspend fun channels(filter: Pair<String,String>) =
        list("channels","id,contentDetails","id,contentDetails/relatedPlaylists/uploads",filter)
            .associate { it.field("id") to it.child("contentDetails").child("relatedPlaylists").field("uploads") }

    // The same channel resource must supply both the identity and its uploads playlist.
    suspend fun verify(handle: String, expectedId: String): String {
        require(expectedId.isEmpty() || channelIdPattern.matches(expectedId))
        if (handle.isEmpty()) {
            uploads(listOf(expectedId))
            return expectedId
        }
        require(handlePattern.matches(handle))
        val match = channels("forHandle" to handle).entries.singleOrNull()
        if (match == null || !channelIdPattern.matches(match.key) || match.value.isBlank())
            throw VideoFailure("Check the channel handle and public uploads")
        if (expectedId.isNotEmpty() && expectedId != match.key)
            throw VideoFailure("Publisher handle and ID differ")
        return match.key
    }

    suspend fun uploads(ids: List<String>): Map<String,String> {
        require(ids.size in 1..50 && ids.all(channelIdPattern::matches))
        val playlists = channels("id" to ids.joinToString(","))
        if (ids.any { playlists[it].isNullOrBlank() }) throw VideoFailure("Check channel IDs and public uploads")
        return playlists
    }

    suspend fun refresh(ids: List<String>, old: List<YouTubeVideo>, region: String, now: Long): List<YouTubeVideo> {
        if (ids.isEmpty()) return emptyList()
        val playlists = uploads(ids)
        val owners = linkedMapOf<String,String>()
        for (channel in ids) {
            list("playlistItems","contentDetails","contentDetails/videoId","playlistId" to playlists.getValue(channel))
                .take(50).map { it.child("contentDetails").field("videoId") }
                .filter(videoIdPattern::matches).forEach { owners[it] = channel }
        }
        val retained = old.filter { owners[it.id] == it.channel && it.region == region && now - it.fetched in 0 until DAY_MS }
            .associateByTo(linkedMapOf()) { it.id }
        for (batch in (owners.keys - retained.keys).chunked(50)) {
            val results = list("videos","snippet,contentDetails,status",
                "id,snippet(channelId,channelTitle,title,publishedAt,description,thumbnails),"+
                    "contentDetails(duration,definition,regionRestriction),status(privacyStatus,uploadStatus,embeddable)",
                "id" to batch.joinToString(","))
            for (item in results) {
                val video = parseVideo(item, region, now) ?: continue
                if (video.id in batch && owners[video.id] == video.channel) retained[video.id] = video
            }
        }
        return retained.values.sortedByDescending { it.published }
    }
}

internal suspend fun youtubeRequest(key: String, endpoint: String, params: Map<String,String>,
                                    onLimit: (Boolean, Long) -> Unit): JsonObject {
    currentCoroutineContext().ensureActive()
    require(endpoint in setOf("channels", "playlistItems", "videos"))
    val query = params.entries.joinToString("&") { (name,value) -> name+"="+URLEncoder.encode(value,"UTF-8") }
    val connection = MetadataRoutes.open(URL("https://www.googleapis.com/youtube/v3/$endpoint?$query"))
    try {
        connection.redirects = false
        connection.connectTimeout = 10000
        connection.readTimeout = 20000
        connection.header("X-Goog-Api-Key", key)
        val code = connection.status
        if (code != 200) {
            val error = connection.errorStream?.limited(65536)?.toString(Charsets.UTF_8).orEmpty()
            val exhausted = "quotaExceeded" in error || "dailyLimitExceeded" in error
            val limited = code == 429 || "rateLimitExceeded" in error
            if (exhausted || limited) onLimit(exhausted, connection.responseHeader("Retry-After")?.toLongOrNull() ?: 1800)
            throw VideoFailure(when {
                exhausted -> "YouTube quota exhausted until Pacific midnight"
                limited -> "YouTube rate limit reached · retry later"
                code in listOf(400,401,403) -> "Check the key, API access and channel settings"
                else -> "YouTube unavailable · kept cached videos"
            })
        }
        return JsonParser.parseString(connection.inputStream.limited(3_000_000).toString(Charsets.UTF_8)).asJsonObject
    } finally { connection.close() }
}
