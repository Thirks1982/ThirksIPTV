package com.thirks.iptv

import com.google.gson.JsonObject
import java.text.Normalizer
import java.util.Locale

internal data class Performer(val id: Int, val name: String, val role: String, val photo: String)
internal data class Extra(val key: String, val title: String, val type: String)
internal data class Suggestion(
    val id: Int, val series: Boolean, val title: String, val year: String,
    val poster: String, val overview: String, val role: String = "", val local: Channel? = null
)
internal data class Discovery(
    val cast: List<Performer> = emptyList(),
    val videos: List<Extra> = emptyList(),
    val titles: List<Suggestion> = emptyList(),
    val biography: String = "",
    val directors: List<Performer> = emptyList()
)

private val punctuation = Regex("[^\\p{L}\\p{N}]")
internal fun discoveryName(raw: String) =
    Normalizer.normalize(raw, Normalizer.Form.NFKD).lowercase(Locale.ROOT).replace(punctuation, "")

private fun JsonObject.str(key: String) = get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
private fun JsonObject.rows(section: String, field: String) =
    get(section)?.takeIf { it.isJsonObject }?.asJsonObject?.get(field)?.takeIf { it.isJsonArray }
        ?.asJsonArray?.mapNotNull { it.takeIf { v -> v.isJsonObject }?.asJsonObject }.orEmpty()
private fun JsonObject.image(field: String) = str(field).takeIf { it.startsWith("/") }
    ?.let { "https://image.tmdb.org/t/p/w342$it" }.orEmpty()

internal val youtubeKey = Regex("[a-zA-Z0-9_-]{11}")

internal fun parseDiscovery(json: JsonObject, media: String, directing:Boolean=false): Discovery {
    val person = media == "person"
    val cast = json.rows("aggregate_credits", "cast").ifEmpty { json.rows("credits", "cast") }.mapNotNull {
        val id = it.str("id").toIntOrNull() ?: return@mapNotNull null
        if (it.str("name").isBlank()) return@mapNotNull null
        val role = it.str("character").ifBlank {
            it.get("roles")?.takeIf { roles -> roles.isJsonArray }?.asJsonArray
                ?.firstOrNull { role -> role.isJsonObject }?.asJsonObject?.str("character").orEmpty()
        }
        Performer(id, it.str("name"), role, it.image("profile_path"))
    }.distinctBy { it.id }.take(32)
    val directors=(json.rows("credits","crew")+json.rows("aggregate_credits","crew")).filter { credit ->
        credit.str("job")=="Director" || credit.get("jobs")?.takeIf{it.isJsonArray}?.asJsonArray?.any {
            it.isJsonObject && it.asJsonObject.str("job")=="Director"
        }==true
    }.mapNotNull { row ->
        val id=row.str("id").toIntOrNull() ?: return@mapNotNull null
        row.str("name").takeIf{it.isNotBlank()}?.let{Performer(id,it,"Director",row.image("profile_path"))}
    }.distinctBy{it.id}.take(12)
    val videos = json.rows("videos", "results").filter {
        it.str("site") == "YouTube" && youtubeKey.matches(it.str("key"))
    }.sortedByDescending { it.str("official") == "true" }.distinctBy { it.str("key") }.map {
        val type = it.str("type").ifBlank { "Video" }
        Extra(it.str("key"), it.str("name").ifBlank { type }, type)
    }
    val rows = if (person) (if(directing) json.rows("combined_credits","crew").filter{it.str("job")=="Director"} else json.rows("combined_credits", "cast")).sortedByDescending {
        it.str("popularity").toDoubleOrNull() ?: 0.0
    } else json.rows("recommendations", "results")
    val titles = rows.mapNotNull {
        val kind = it.str("media_type").ifBlank { media }
        val id = it.str("id").toIntOrNull() ?: return@mapNotNull null
        if (kind !in listOf("movie", "tv") || it.str("adult") == "true" ||
            (kind == media && id.toString() == json.str("id"))) return@mapNotNull null
        val series = kind == "tv"
        val title = it.str(if (series) "name" else "title")
        if (title.isBlank()) return@mapNotNull null
        val year = it.str(if (series) "first_air_date" else "release_date").take(4)
        Suggestion(id, series, title, year, it.image("poster_path"), it.str("overview"), it.str("character").ifBlank{it.str("job")})
    }.distinctBy { it.series to it.id }
    return Discovery(cast, videos, titles, json.str("biography"),directors)
}

// Match only visible titles of the same media type. Never substitute a different year's remake.
internal fun matchLibrary(titles: List<Suggestion>, visible: (String) -> List<Channel>): List<Suggestion> {
    val matches = mutableMapOf<Pair<Boolean, Int>, Channel>()
    for ((series, group) in titles.groupBy { it.series }) {
        val wanted = group.groupBy { discoveryName(it.title) }
        for (item in visible(if (series) "series" else "movie")) {
            val (name, year) = Ratings.clean(item.name)
            val candidates = wanted[discoveryName(name)] ?: continue
            val hit = if (year == null) candidates.singleOrNull() else candidates.firstOrNull { it.year == year }
            if (hit != null && name.isNotBlank()) {
                val key = series to hit.id
                if (year != null || key !in matches) matches[key] = item
            }
        }
    }
    return titles.map { it.copy(local = matches[it.series to it.id]) }
}

internal object Discover {
    // Cache metadata only. Profile visibility is rechecked on every visit.
    private val cache = object : LinkedHashMap<String, Discovery>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Discovery>?) = size > 16
    }

    internal fun cachedRecommendations(history:List<Channel>):List<Suggestion> = synchronized(cache) {
        history.flatMap { item ->
            val media=if(isHomeMovie(item)) "movie" else "tv"
            cache["$media:${item.name}:false"]?.titles.orEmpty()
        }.distinctBy { it.series to it.id }
    }

    internal fun cachedPeople():List<Performer> = synchronized(cache) {
        cache.values.flatMap { it.directors+it.cast }.distinctBy { it.id }
    }

    fun load(channel: Channel, key: String, actor: Performer? = null): Discovery {
        val series = channel.type == "series"
        val media = if (actor != null) "person" else if (series) "tv" else "movie"
        val directing=actor?.role=="Director"
        val ref = media + ":" + (actor?.id ?: channel.name)+":$directing"
        val data = synchronized(cache) { cache[ref] } ?: run {
            val (title, year) = Ratings.clean(channel.name)
            val id = actor?.id ?: Ratings.exactId(title, year, series, key) ?: return Discovery()
            val append = when {
                actor != null -> "combined_credits"
                series -> "aggregate_credits,videos,recommendations"
                else -> "credits,videos,recommendations"
            }
            parseDiscovery(Ratings.tmdbDetails("$media/$id", append, key), media,directing).also {
                synchronized(cache) { cache[ref] = it }
            }
        }
        return data.copy(titles = matchLibrary(data.titles, Store::visible))
    }

    fun moreInGroup(channel: Channel): List<Suggestion> {
        if (channel.group.isBlank()) return emptyList()
        val current = discoveryName(Ratings.clean(channel.name).first)
        return Store.visible(channel.type).asSequence().filter { it.group == channel.group }
            .map {
                val (name, year) = Ratings.clean(it.name)
                Suggestion(0, channel.type == "series", name, year.orEmpty(), it.logo, it.plot, local = it)
            }.filter { it.title.isNotBlank() && discoveryName(it.title) != current }
            .distinctBy { discoveryName(it.title) }.take(12).toList()
    }
}
