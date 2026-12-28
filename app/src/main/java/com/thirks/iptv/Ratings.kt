package com.thirks.iptv

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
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
    // Share only immutable response text, for the exact URL (including API key) and route.
    private val pending=java.util.concurrent.ConcurrentHashMap<Pair<String,okhttp3.OkHttpClient>,java.util.concurrent.FutureTask<String>>()
    private fun get(url: String): JsonObject = MetadataRoutes.open(URL(url)).use { c ->
        c.readTimeout=15000
        val key=url to c.routeKey()
        val request=java.util.concurrent.FutureTask {
            check(c.status==200) { "HTTP ${c.status}" }
            c.inputStream.bufferedReader().use { it.readText() }
        }
        val owner=pending.putIfAbsent(key,request)
        try {
            if(owner==null) request.run()
            JsonParser.parseString((owner ?: request).get()).asJsonObject
        } catch(e:java.util.concurrent.ExecutionException) {
            throw e.cause ?: e
        } finally {
            if(owner==null) pending.remove(key,request)
        }
    }
    private fun JsonObject.s(k: String) = get(k)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()

    private val tag = Regex("^\\s*[A-Z0-9]{1,6}\\s*[:|\\-]\\s*")
    private val parenthesizedYear = Regex("\\(((?:19|20)\\d{2})\\)")
    private val endingYear = Regex("(?:^|\\s)((?:19|20)\\d{2})\\s*$")
    private val brackets = Regex("\\[[^\\]]*]|\\([^)]*\\)")
    private val quality = Regex("\\b(4K|UHD|FHD|HD|SD|1080p|720p|MULTI|HDR|RAW|VIP)\\b", RegexOption.IGNORE_CASE)
    private val spaces = Regex("\\s+")

    /** "EN - Movie Name (2023) 4K" -> "Movie Name" and "2023". */
    fun clean(raw: String): Pair<String, String?> {
        var t = raw
        // Strip one or more leading tags such as "VIP:", "UK|", "4K:", "EN -" before the real title.
        for (i in 0..2) {
            val prefix = tag.find(t) ?: break
            t = t.substring(prefix.range.last + 1)
        }
        val year = parenthesizedYear.find(t)?.groupValues?.get(1) ?: endingYear.find(t)?.groupValues?.get(1)
        t = t.replace(brackets, "").replace(quality, "")
        if (year != null && t.trimEnd().endsWith(year)) t = t.replace(Regex("\\s*[-|]?\\s*$year\\s*$"), "")
        return t.replace(spaces, " ").trim() to year
    }

    data class TrendingTitle(val title:String,val year:String,val backdrop:String,val id:Int)
    private fun parseTrending(json: String): List<TrendingTitle> = runCatching { gson.fromJson(json, Array<TrendingTitle>::class.java).toList() }.getOrDefault(emptyList())
    private fun trendingCache(series: Boolean) = if (series) "trending_week_tv" else "trending_week_movie"
    internal fun cachedTrending(series: Boolean): List<TrendingTitle> {
        if (tmdbKey.isBlank()) return emptyList()
        return p.getString(trendingCache(series), null)?.let {
            HomeDiagnostics.hit()
            parseTrending(it)
        }.orEmpty()
    }
    private val trendingAttempts = LongArray(2)
    @Synchronized fun trending(series:Boolean): List<TrendingTitle> {
        val key=tmdbKey
        if(key.isBlank()) return emptyList()
        val kind=if(series) "tv" else "movie"
        val cache=trendingCache(series)
        val old=parseTrending(p.getString(cache,"[]").orEmpty())
        val now = System.currentTimeMillis()
        val slot = if (series) 1 else 0
        if (!stale(p.getLong(cache+"_time", 0L), now, 12 * 60 * 60_000L) ||
            !stale(trendingAttempts[slot], now, 5 * 60_000L)) return old
        return runCatching {
            val fresh=(1..2).flatMap { page ->
                get("https://api.themoviedb.org/3/trending/$kind/week?api_key=${enc(key)}&language=en-GB&page=$page")
                    .getAsJsonArray("results").mapNotNull { item ->
                        val o=item.asJsonObject
                        val title=o.s(if(series) "name" else "title")
                        if(title.isBlank() || o.s("adult")=="true") null else TrendingTitle(title,o.s(if(series) "first_air_date" else "release_date").take(4),imageUrl(o.s("backdrop_path")),o.get("id").asInt)
                    }
            }.distinctBy { it.id }
            p.edit().putString(cache,gson.toJson(fresh)).putLong(cache+"_time",System.currentTimeMillis()).apply()
            fresh
        }.getOrElse {
            trendingAttempts[slot] = System.currentTimeMillis()
            old
        }
    }
    private fun imageUrl(path:String):String = if(path.startsWith("/")) "https://image.tmdb.org/t/p/w780$path" else ""
    private fun normalized(title:String):String = java.text.Normalizer.normalize(title,java.text.Normalizer.Form.NFKD).lowercase(java.util.Locale.ROOT).replace(Regex("[^a-z0-9]"),"")
    fun matchTrending(items:List<Channel>, hits:List<TrendingTitle>):List<Pair<Channel,TrendingTitle>> {
        if(hits.isEmpty() || items.isEmpty()) return emptyList()
        val wanted=hits.map { normalized(it.title) }.toHashSet()
        val index=items.asSequence().map { it to normalized(clean(it.name).first) }.filter { it.second in wanted }.groupBy({it.second},{it.first})
        return hits.mapNotNull { hit ->
            val candidates=index[normalized(hit.title)].orEmpty()
            val exact=candidates.filter { clean(it.name).second==hit.year && hit.year.isNotBlank() }
            val unknown=candidates.filter { clean(it.name).second==null }
            val chosen=(exact.ifEmpty { if(candidates.mapNotNull { clean(it.name).second }.distinct().isEmpty()) unknown else emptyList() }).maxByOrNull { if(it.name.contains("4K",true)||it.name.contains("UHD",true)) 2 else if(it.logo.isNotBlank()) 1 else 0 }
            chosen?.let { it to hit }
        }.distinctBy { it.second.id }
    }
    internal fun exactId(title: String, year: String?, series: Boolean, key: String): Int? {
        if (title.isBlank()) return null
        val kind = if (series) "tv" else "movie"
        val yearPart = year?.let { if (series) "&first_air_date_year=$it" else "&year=$it" }.orEmpty()
        val results = get("https://api.themoviedb.org/3/search/$kind?api_key=${enc(key)}&query=${enc(title)}&include_adult=false$yearPart")
        val target = discoveryName(title)
        return results.getAsJsonArray("results").map { it.asJsonObject }.firstOrNull {
            it.s("adult") != "true" && target.isNotEmpty() &&
                discoveryName(it.s(if (series) "name" else "title")) == target &&
                (year == null || it.s(if (series) "first_air_date" else "release_date").startsWith(year))
        }?.s("id")?.toIntOrNull()
    }

    internal fun releaseQuery(path: String, query: String, key: String): JsonObject =
        get("https://api.themoviedb.org/3/$path?api_key=${enc(key)}&language=en-GB&$query")

    internal fun tmdbDetails(path: String, append: String, key: String): JsonObject =
        get("https://api.themoviedb.org/3/$path?api_key=${enc(key)}&language=en-GB&append_to_response=$append")

    data class CinematicArt(val backdrop:String="",val logo:String="",val overview:String="",val alternatives:List<String> = emptyList()) {
        fun backgroundFor(tile:String):String {
            val tileFile=tile.substringBefore('?').substringAfterLast('/')
            return alternatives.firstOrNull { it.substringAfterLast('/')!=tileFile } ?: backdrop
        }
    }
    private data class ArtEntry(val art:CinematicArt,val time:Long)
    internal fun trimArtwork()=synchronized(cinematicCache){ cinematicCache.clear() }
    private val cinematicCache=object:LinkedHashMap<String,ArtEntry>(32,0.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<String,ArtEntry>?)=size>64
    }
    /** Called on IO, only for the selected featured title. Cache successful and missing artwork. */
    fun cinematic(name:String,series:Boolean=false,knownId:Int?=null):CinematicArt {
        val key=tmdbKey
        if(key.isBlank()) return CinematicArt()
        val (title,year)=clean(name)
        if(title.isBlank() && knownId==null) return CinematicArt()
        val kind=if(series) "tv" else "movie"
        val cacheKey="cinematic_v1:$kind:"+ (knownId?.toString() ?: (normalized(title)+":"+year.orEmpty()))
        synchronized(cinematicCache) {
            cinematicCache[cacheKey]?.takeIf { System.currentTimeMillis()-it.time<1800000L }?.let{return it.art}
        }
        val art=runCatching {
            val id=knownId ?: exactId(title, year, series, key)
            if(id==null) CinematicArt() else {
                val detail=get("https://api.themoviedb.org/3/$kind/$id?api_key=${enc(key)}&language=en-GB&append_to_response=images&include_image_language=en,null")
                val logos=detail.get("images")?.takeIf{it.isJsonObject}?.asJsonObject?.get("logos")?.takeIf{it.isJsonArray}?.asJsonArray?.mapNotNull{it.takeIf{v->v.isJsonObject}?.asJsonObject}.orEmpty()
                val logo=logos.filter{it.s("file_path").endsWith(".png",true) && it.s("file_path").startsWith("/")}.sortedWith(compareByDescending<JsonObject>{it.s("iso_639_1")=="en"}.thenByDescending{it.s("vote_count").toIntOrNull()?:0}).firstOrNull()?.s("file_path").orEmpty()
                val bg=detail.s("backdrop_path").takeIf{it.startsWith("/")}.orEmpty()
                val alternatives=detail.getAsJsonObject("images")?.getAsJsonArray("backdrops")
                    ?.mapNotNull { it.takeIf { v -> v.isJsonObject }?.asJsonObject }
                    ?.filter { it.s("iso_639_1").isBlank() && (it.s("width").toIntOrNull() ?: 0)>=1280 }
                    ?.map { it.s("file_path") }?.filter { it.startsWith("/") && it!=bg }
                    ?.take(3)?.map { "https://image.tmdb.org/t/p/w1280$it" }.orEmpty()
                CinematicArt(if(bg.isBlank()) "" else "https://image.tmdb.org/t/p/w1280$bg",if(logo.isBlank()) "" else "https://image.tmdb.org/t/p/w500$logo",detail.s("overview"),alternatives)
            }
        }.getOrDefault(CinematicArt())
        if(art.backdrop.isNotBlank() || art.alternatives.isNotEmpty()) synchronized(cinematicCache){cinematicCache[cacheKey]=ArtEntry(art,System.currentTimeMillis())}
        return art
    }
    fun backdrop(name:String,series:Boolean=false):String {
        val key=tmdbKey
        if(key.isBlank()) return ""
        val (title,year)=clean(name)
        val kind=if(series) "tv" else "movie"
        val cache="backdrop:$kind:${normalized(title)}:$year"
        p.getString(cache,null)?.let { return it }
        return runCatching {
            val yearPart=year?.let { if(series) "&first_air_date_year=$it" else "&year=$it" }.orEmpty()
            val hit=get("https://api.themoviedb.org/3/search/$kind?api_key=${enc(key)}&query=${enc(title)}&include_adult=false$yearPart").getAsJsonArray("results").map { it.asJsonObject }.firstOrNull { normalized(it.s(if(series) "name" else "title"))==normalized(title) && (year==null || it.s(if(series) "first_air_date" else "release_date").startsWith(year)) }
            val url=hit?.let { imageUrl(it.s("backdrop_path")) }.orEmpty()
            if(url.isNotBlank()) p.edit().putString(cache,url).apply()
            url
        }.getOrDefault("")
    }
    internal fun externalImdb(id:Long,series:Boolean):String? {
        val key=tmdbKey
        if(key.isBlank() || id<=0) return null
        val kind=if(series) "tv" else "movie"
        return runCatching { get("https://api.themoviedb.org/3/$kind/$id/external_ids?api_key=${enc(key)}").s("imdb_id") }
            .getOrNull()?.takeIf { it.matches(Regex("tt[0-9]{7,}")) }
    }

    internal fun omdbSample(): String {
        if (omdbKey.isBlank()) return "Add an OMDb key to test."
        val item = get("https://www.omdbapi.com/?apikey=${enc(omdbKey)}&i=tt0133093")
        if (item.s("Response")!="True") return "No title data returned. Check key and quota."
        return "${item.s("Title")} (${item.s("Year")}) · IMDb ${item.s("imdbRating")}"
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
