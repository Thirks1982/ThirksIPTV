package com.thirks.iptv

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.Reader
import java.time.LocalDate
import java.time.ZoneId

internal val ukZone = ZoneId.of("Europe/London")
internal enum class ReleaseKind { Movie, New, Returning, Episode }

internal fun premiere(season: Int, episode: Int, firstYear: Int?): ReleaseKind {
    if (episode != 1) return ReleaseKind.Episode
    return when {
        season == 1 || season >= 1900 && season == firstYear -> ReleaseKind.New
        season >= 1900 && (firstYear == null || firstYear > season) -> ReleaseKind.Episode
        else -> ReleaseKind.Returning
    }
}

internal data class Release(
    val name: String, val day: String, val year: String, val kind: ReleaseKind,
    val imdb: String = "", val tmdb: Int = 0, val maze: Int = 0, val tvdb: Int = 0,
    val poster: String = "", val season: Int = 0, val episode: Int = 0,
    val count: Int = 1, val service: String = "", val rank: Int = 0,
    val uk: WhereToWatch.Availability? = null, val checked: Long = 0
) {
    val movie get() = kind == ReleaseKind.Movie
    val key get() = if (movie) "movie/$tmdb" else "series/$maze"
    val canonical get() = if (movie) key else when {
        imdb.isNotBlank() -> "series/$imdb"
        tmdb > 0 -> "series/tmdb/$tmdb"
        tvdb > 0 -> "series/tvdb/$tvdb"
        else -> key
    }
    fun channel() = Channel(name, "", if (movie) "movie" else "series", poster,
        type = "stremio", streamId = imdb.ifBlank { if (movie) "tmdb:$tmdb" else "tvmaze:$maze" },
        imdbId = imdb.ifBlank { null }, tmdbId = tmdb.takeIf { it > 0 }?.toString(),
        releaseYear = year.ifBlank { null })
}

internal fun JsonObject.number(key: String) = field(key).toIntOrNull() ?: 0
internal fun JsonObject.obj(key: String) = get(key)?.takeIf { it.isJsonObject }?.asJsonObject
internal fun JsonObject.imdbCode(key: String) = field(key).takeIf { it.matches(Regex("tt[0-9]{7,12}")) }.orEmpty()
internal fun JsonObject.posterUrl() = field("poster_path").takeIf { it.matches(Regex("/[a-zA-Z0-9._-]+")) }
    ?.let { "https://image.tmdb.org/t/p/w342$it" }.orEmpty()

// Both schedules can contain the same episode. Accumulate only one summary per
// show/season/date, with the first regular episode determining the card type.
internal class Schedule(private val from: String, private val until: String) {
    private val seen = HashSet<String>()
    private val drops = linkedMapOf<String, Release>()
    fun cards() = drops.values.toList()

    fun read(input: Reader, active: () -> Unit = {}) {
        JsonReader(input).use { reader ->
            reader.beginArray()
            while (reader.hasNext()) {
                active()
                // Stream one episode at a time, skipping descriptions, links and images
                // for out-of-window dates without building the full response tree.
                var day = ""
                var season = 0
                var episode = 0
                var regular = false
                var show: JsonObject? = null
                reader.beginObject()
                while (reader.hasNext()) {
                    val key = reader.nextName()
                    if (reader.peek() == JsonToken.NULL) reader.nextNull()
                    else when (key) {
                        "airdate" -> day = reader.nextString()
                        "season" -> season = reader.nextInt()
                        "number" -> episode = reader.nextInt()
                        "type" -> regular = reader.nextString() == "regular"
                        "_embedded", "show" -> if (day.isNotEmpty() && day !in from..until) reader.skipValue()
                        else {
                            val data = JsonParser.parseReader(reader).asJsonObject
                            show = if (key == "show") data else data.obj("show")
                        }
                        else -> reader.skipValue()
                    }
                }
                reader.endObject()
                if (regular && season > 0 && episode > 0 && day in from..until)
                    add(requireNotNull(show), LocalDate.parse(day).toString(), season, episode)
            }
            reader.endArray()
            check(reader.peek() == JsonToken.END_DOCUMENT)
        }
    }

    private fun add(show: JsonObject, day: String, season: Int, episode: Int) {
        val id = show.number("id")
        if (id <= 0 || show.field("name").isBlank() || !seen.add("$id/$season/$episode")) return
        val key = "$id/$season/$day"
        val old = drops[key]
        if (old != null && old.episode < episode) {
            drops[key] = old.copy(count = old.count + 1)
            return
        }
        val year = show.field("premiered").take(4)
        val external = show.obj("externals")
        val service = show.obj("webChannel") ?: show.obj("network")
        val rank = (if (service?.obj("country")?.field("code") == "GB") 300 else 0) +
            (if (show.field("language") == "English") 100 else 0) + show.number("weight")
        val image = show.obj("image")?.field("medium").orEmpty()
        drops[key] = Release(show.field("name").take(160), day, year, premiere(season, episode, year.toIntOrNull()),
            external?.imdbCode("imdb").orEmpty(), maze = id, tvdb = external?.number("thetvdb") ?: 0,
            poster = image.takeIf { it.startsWith("https://static.tvmaze.com/uploads/") }.orEmpty(),
            season = season, episode = episode, count = (old?.count ?: 0) + 1,
            service = service?.field("name").orEmpty().take(80), rank = rank)
    }
}

// The discover result's primary release date may be theatrical or foreign.
internal fun ukDigitalDate(detail: JsonObject): String? = detail.obj("release_dates")?.rows("results")
    ?.filter { it.field("iso_3166_1") == "GB" }
    ?.flatMap { it.rows("release_dates") }?.filter { it.number("type") == 4 }
    ?.map { LocalDate.parse(it.field("release_date").take(10)).toString() }?.minOrNull()

internal fun WhereToWatch.Availability.ukOffers(): List<Pair<String,String>> {
    if (region != "GB") return emptyList()
    return subscription.map { "Sub" to it } + free.map { "Free" to it } +
        rent.map { "Rent" to it } + buy.map { "Buy" to it }
}

internal fun Release.preferred(services: List<String>) =
    uk?.ukOffers()?.any { WhereToWatch.isMine(it.second, services) } == true ||
        !movie && WhereToWatch.isMine(service, services)

// Index only requested identities, then scan the already prepared visible catalogue once.
internal class ReleaseMatches(releases: List<Release>) {
    private val targets = releases.distinctBy { it.key }.associateWith { Identity(it.channel()) }
    private val byImdb = targets.keys.filter { it.imdb.isNotBlank() }.groupBy { it.imdb }
    private val byTmdb = targets.keys.filter { it.tmdb > 0 }.groupBy { it.tmdb.toLong() }
    private val byTitle = targets.keys.groupBy { targets.getValue(it).fallback }
    private val hits = mutableMapOf<String,Pair<Int,TitleGroup?>>()
    val personal = mutableSetOf<String>()

    private fun match(i: Identity, record: (Release,Int) -> Unit) {
        fun consider(r: Release, score: Int) {
            val t = targets.getValue(r)
            if (i.type != t.type || i.imdb != null && t.imdb != null && i.imdb != t.imdb ||
                i.tmdb != null && t.tmdb != null && i.tmdb != t.tmdb) return
            record(r, score)
        }
        i.imdb?.let { byImdb[it]?.forEach { r -> consider(r, 3) } }
        i.tmdb?.let { byTmdb[it]?.forEach { r -> consider(r, 2) } }
        if (i.region == null) i.fallback?.let { byTitle[it]?.singleOrNull()?.let { r -> consider(r, 1) } }
    }

    fun history(channel: Channel) {
        val parent = if (channel.type == "addon") {
            val key = watchTitleKey(channel).removePrefix("stremio:")
            channel.copy(type = "stremio", group = key.substringBefore(':'), streamId = key.substringAfter(':'))
        } else channel
        match(Identity(parent)) { r, _ -> personal.add(r.key) }
        if (channel.type == "stremio" && channel.streamId.startsWith("tvmaze:"))
            personal.add("series/" + channel.streamId.substringAfter(':'))
    }

    fun catalogue(group: TitleGroup) {
        for (listing in group.listings) match(listing.identity) { r, score ->
            val t = targets.getValue(r)
            if (group.listings.any { row ->
                val i = row.identity
                t.imdb != null && i.imdb != null && t.imdb != i.imdb ||
                    t.tmdb != null && i.tmdb != null && t.tmdb != i.tmdb
            }) return@match
            val previous = hits[r.key]
            if (previous == null || score > previous.first) hits[r.key] = score to group
            else if (score == previous.first && group !== previous.second) hits[r.key] = score to null
        }
    }
    fun group(r: Release) = hits[r.key]?.second
}
