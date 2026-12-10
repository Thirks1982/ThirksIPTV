package com.thirks.iptv

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class Rating(val imdb: String = "", val imdbVotes: String = "", val tmdb: String = "", val tmdbVotes: Int = 0, val overview: String = "", val trailer: String = "")

/** IMDb scores come from OMDb and TMDB scores from TMDB. Both need a free key you add in Settings. Keys stay on this device. */
object Ratings {
    private lateinit var p: SharedPreferences
    private val gson = Gson()
    fun init(ctx: Context) { p = ctx.getSharedPreferences("ratings", 0) }
    var tmdbKey: String
        get() = if (::p.isInitialized) p.getString("tmdb", "").orEmpty() else ""
        set(v) { if (::p.isInitialized) p.edit().putString("tmdb", v).apply() }
    var omdbKey: String
        get() = if (::p.isInitialized) p.getString("omdb", "").orEmpty() else ""
        set(v) { if (::p.isInitialized) p.edit().putString("omdb", v).apply() }
    var watchmodeKey: String
        get() = if (::p.isInitialized) p.getString("watchmode", "").orEmpty() else ""
        set(v) { if (::p.isInitialized) p.edit().putString("watchmode", v).apply() }
    val enabled: Boolean get() = tmdbKey.isNotBlank() || omdbKey.isNotBlank()

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun get(url: String): JsonObject {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 15000
        try {
            check(c.responseCode == 200) { "HTTP ${c.responseCode}" }   // message never includes the link, so keys are not exposed
            return JsonParser.parseString(c.inputStream.bufferedReader().use { it.readText() }).asJsonObject
        } finally { c.disconnect() }
    }
    private fun JsonObject.s(k: String) = get(k)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()

    /** "EN - Movie Name (2023) 4K" -> "Movie Name" and "2023". */
    fun clean(raw: String): Pair<String, String?> {
        var t = raw
        // Strip one or more leading tags such as "VIP:", "UK|", "4K:", "EN -" before the real title.
        repeat(3) { t = t.replace(Regex("^\\s*[A-Z0-9]{1,6}\\s*[:|\\-]\\s*"), "") }
        val year = Regex("\\(((?:19|20)\\d{2})\\)").find(t)?.groupValues?.get(1) ?: Regex("(?:^|\\s)((?:19|20)\\d{2})\\s*$").find(t)?.groupValues?.get(1)
        t = t.replace(Regex("\\[[^\\]]*]|\\([^)]*\\)"), "").replace(Regex("\\b(4K|UHD|FHD|HD|SD|1080p|720p|MULTI|HDR|RAW|VIP)\\b", RegexOption.IGNORE_CASE), "")
        if (year != null) t = t.replace(Regex("\\s*[-|]?\\s*$year\\s*$"), "")
        return t.replace(Regex("\\s+"), " ").trim() to year
    }

    fun lookup(name: String, series: Boolean): Rating? {
        if (!enabled || !::p.isInitialized) return null
        val (title, year) = clean(name); if (title.isBlank()) return null
        val ck = "r2:" + (if (series) "s" else "m") + ":" + title.lowercase() + ":" + year.orEmpty()
        p.getString(ck, null)?.let { s -> runCatching { gson.fromJson(s, Rating::class.java) }.getOrNull()?.let { return it } }
        var r = Rating(); var imdbId = ""
        val tk = tmdbKey; val ok = omdbKey
        if (tk.isNotBlank()) {
            val kind = if (series) "tv" else "movie"
            fun search(withYear: Boolean): JsonObject? {
                val q = "https://api.themoviedb.org/3/search/$kind?api_key=${enc(tk)}&query=${enc(title)}&include_adult=false" +
                    (if (withYear) year?.let { if (series) "&first_air_date_year=$it" else "&year=$it" } ?: "" else "")
                return get(q).get("results")?.takeIf { it.isJsonArray }?.asJsonArray?.firstOrNull { it.isJsonObject }?.asJsonObject
            }
            val hit = (year?.let { search(true) }) ?: search(false)
            if (hit != null) {
                r = r.copy(tmdb = "%.1f".format(hit.get("vote_average")?.asDouble ?: 0.0), tmdbVotes = hit.get("vote_count")?.asInt ?: 0, overview = hit.s("overview"))
                runCatching {
                    val vids = get("https://api.themoviedb.org/3/$kind/${hit.get("id").asInt}/videos?api_key=${enc(tk)}").get("results")?.takeIf { it.isJsonArray }?.asJsonArray?.filter { it.isJsonObject }?.map { it.asJsonObject }.orEmpty()
                        .filter { it.s("site") == "YouTube" }
                    val best = vids.firstOrNull { it.s("type") == "Trailer" && it.get("official")?.asBoolean == true } ?: vids.firstOrNull { it.s("type") == "Trailer" } ?: vids.firstOrNull { it.s("type") == "Teaser" }
                    if (best != null) r = r.copy(trailer = best.s("key"))
                }
                if (ok.isNotBlank()) imdbId = get("https://api.themoviedb.org/3/$kind/${hit.get("id").asInt}/external_ids?api_key=${enc(tk)}").s("imdb_id")
            }
        }
        if (ok.isNotBlank()) {
            val q = if (imdbId.isNotBlank()) "i=${enc(imdbId)}" else ("t=${enc(title)}" + (year?.let { "&y=$it" } ?: "") + "&type=" + (if (series) "series" else "movie"))
            val o = get("https://www.omdbapi.com/?apikey=${enc(ok)}&$q")
            if (o.s("Response") == "True") r = r.copy(imdb = o.s("imdbRating").takeIf { it != "N/A" }.orEmpty(), imdbVotes = o.s("imdbVotes").takeIf { it != "N/A" }.orEmpty())
        }
        if (r == Rating()) return null
        p.edit().putString(ck, gson.toJson(r)).apply()
        return r
    }
}
