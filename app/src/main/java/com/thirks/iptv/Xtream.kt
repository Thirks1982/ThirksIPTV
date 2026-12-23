package com.thirks.iptv

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.InputStream
import java.io.Reader
import java.util.concurrent.CancellationException
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Strict framing matters here. A truncated response must never look like a smaller catalogue.
internal fun <T> catalogueRows(reader: Reader, active: () -> Unit = {}, map: (JsonObject) -> T): List<T> =
    JsonReader(reader).use { json ->
        val rows = ArrayList<T>()
        json.beginArray()
        while (json.hasNext()) {
            if (Thread.currentThread().isInterrupted) throw CancellationException()
            active()
            json.beginObject()
            val row = JsonObject()
            while (json.hasNext()) {
                val key = json.nextName()
                when (json.peek()) {
                    JsonToken.STRING, JsonToken.NUMBER -> row.addProperty(key, json.nextString())
                    JsonToken.BOOLEAN -> row.addProperty(key, json.nextBoolean())
                    else -> json.skipValue()
                }
            }
            json.endObject()
            rows.add(map(row))
        }
        json.endArray()
        check(json.peek() == JsonToken.END_DOCUMENT)
        active()
        rows
    }

class XtreamClient(private val x: Xtream, private val active: () -> Unit = {}) {
    private val base = x.host.trim().trimEnd('/')
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private val auth get() = "username=${enc(x.user)}&password=${enc(x.pass)}"
    fun open(path: String): InputStream {
        HomeDiagnostics.request()
        return providerStream("$base/$path")
    }
    private fun api(action: String? = null, extra: String = ""): JsonElement =
        open("player_api.php?$auth" + (action?.let { "&action=$it" } ?: "") + extra)
            .bufferedReader().use { JsonParser.parseReader(it) }
    private fun JsonObject.s(k: String) = get(k)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString ?: ""
    private fun <T> rows(action: String, map: (JsonObject) -> T): List<T> {
        active()
        return catalogueRows(open("player_api.php?$auth&action=$action").bufferedReader(), active, map)
    }
    private fun cats(action: String) = rows(action) { o ->
        o.s("category_id") to o.s("category_name")
    }.toMap()

    /** Account info for the editor: status, expiry, connections. */
    fun account(): Map<String, String> {
        val u = api().asJsonObject.getAsJsonObject("user_info") ?: error("Login failed")
        if (u.s("auth") == "0") error("Wrong username or password")
        val exp = u.s("exp_date").toLongOrNull()?.let { SimpleDateFormat("d MMM yyyy", Locale.UK).format(Date(it * 1000)) } ?: "Never"
        return mapOf("status" to u.s("status"), "expires" to exp, "maxConnections" to u.s("max_connections"),
            "activeConnections" to u.s("active_cons"), "trial" to u.s("is_trial"))
    }
    fun live(): List<Channel> { val c = cats("get_live_categories")
        return rows("get_live_streams") { o ->
            require(o.s("stream_id").isNotBlank())
            val id = o.s("stream_id")
            Channel(o.s("name"), StreamUrl.build(x, "live", id, "ts"), c[o.s("category_id")] ?: "", o.s("stream_icon"),
                o.s("epg_channel_id"), "", "live", id, if (o.s("tv_archive") == "1") (o.s("tv_archive_duration").toIntOrNull() ?: 0) else 0) } }
    fun movies(): List<Channel> { val c = cats("get_vod_categories")
        return rows("get_vod_streams") { o ->
            require(o.s("stream_id").isNotBlank())
            val ext = o.s("container_extension").ifEmpty { "mp4" }
            Channel(o.s("name"), StreamUrl.build(x, "movie", o.s("stream_id"), ext), c[o.s("category_id")] ?: "",
                o.s("stream_icon"), type = "movie", streamId = o.s("stream_id"), rating = o.s("rating"), addedAt = o.s("added").toLongOrNull() ?: 0L,
                imdbId=o.s("imdb_id").ifBlank { o.s("imdb") }, tmdbId=o.s("tmdb_id").ifBlank { o.s("tmdb") },
                releaseYear=o.s("year").ifBlank { o.s("releaseDate") }.ifBlank { o.s("release_date") }.take(4)) } }
    fun series(): List<Channel> { val c = cats("get_series_categories")
        return rows("get_series") { o ->
            require(o.s("series_id").isNotBlank())
            Channel(o.s("name"), "", c[o.s("category_id")] ?: "", o.s("cover"), type = "series",
                plot = o.s("plot"), rating = o.s("rating"), seriesId = o.s("series_id"), addedAt = o.s("added").toLongOrNull() ?: 0L,
                imdbId=o.s("imdb_id").ifBlank { o.s("imdb") }, tmdbId=o.s("tmdb_id").ifBlank { o.s("tmdb") },
                releaseYear=o.s("year").ifBlank { o.s("releaseDate") }.ifBlank { o.s("release_date") }.take(4)) } }
    fun movieInfo(id: String, includeQuality:Boolean=false): Map<String,String> {
        val root = api("get_vod_info", "&vod_id=${enc(id)}").asJsonObject
        val info = root.get("info")?.takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject()
        val quality=if(includeQuality) {
            val (lines,tags)=MovieQuality.provider(info)
            mapOf("qualityBitrate" to info.s("bitrate"),"qualityLines" to lines.toString(),"qualityTags" to tags.joinToString("|"))
        } else emptyMap()
        return quality + listOf("plot", "description", "cast", "actors", "director", "genre", "duration", "releasedate", "rating", "movie_image", "youtube_trailer").associateWith { info.s(it) } + ("backdrop" to (info.get("backdrop_path")?.takeIf { it.isJsonArray }?.asJsonArray?.firstOrNull()?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()))
    }
    /** Series synopsis, cast, genre, rating and cover. Mirrors movieInfo but for the series as a whole. */
    private fun show(seriesId:String)=api("get_series_info", "&series_id="+enc(seriesId)).asJsonObject
    fun seriesInfo(seriesId:String)=seriesInfo(show(seriesId))
    fun seriesDetails(seriesId:String):Pair<Map<String,String>,List<Channel>> {
        val root=show(seriesId)
        return seriesInfo(root) to parseEpisodes(root,seriesId)
    }
    private fun seriesInfo(root:JsonObject): Map<String,String> {
        val info = root.get("info")?.takeIf { it.isJsonObject }?.asJsonObject ?: return emptyMap()
        return listOf("plot", "cast", "genre", "director", "releaseDate", "rating", "cover", "youtube_trailer").associateWith { info.s(it) } + ("backdrop" to (info.get("backdrop_path")?.takeIf { it.isJsonArray }?.asJsonArray?.firstOrNull()?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()))
    }
    fun episodes(seriesId:String)=parseEpisodes(show(seriesId),seriesId)
    internal fun parseEpisodes(root:JsonObject,seriesId:String):List<Channel> {
        val eps=root.get("episodes") ?: return emptyList()
        val seasons=when {
            eps.isJsonObject -> eps.asJsonObject.entrySet().map { it.key.toIntOrNull() to it.value }
            eps.isJsonArray -> listOf(null to eps)
            else -> return emptyList()
        }
        return seasons.flatMap { (key,arr) ->
            if(!arr.isJsonArray) return@flatMap emptyList()
            arr.asJsonArray.mapNotNull { raw ->
                val o=raw.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                val id=o.s("id").ifBlank { o.s("stream_id") }.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val parsed=episodeNumber(o.s("title"))
                val season=o.s("season").toIntOrNull() ?: key ?: parsed?.season ?: return@mapNotNull null
                val n=o.s("episode_num").toIntOrNull() ?: o.s("episode").toIntOrNull() ?: parsed?.episode ?: return@mapNotNull null
                if(season<0 || n<0) return@mapNotNull null
                val info=o.get("info")?.takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject()
                val ext=o.s("container_extension").ifBlank { "mkv" }
                val link=try { StreamUrl.build(x,"series",id,ext) } catch(_:IllegalArgumentException) { return@mapNotNull null }
                Channel(EpisodeNumber(season,n).label()+"  "+o.s("title"),link,
                    logo=info.s("movie_image"),plot=info.s("plot"),rating=info.s("rating"),type="episode",streamId=id,seriesId=seriesId,episodeRuntime=info.s("duration").takeIf{it.isNotBlank()})
            }
        }.sortedBy { episodeNumber(it.name) }
    }
    /** Catch-up (timeshift). Provider-local time; adjust if your provider is in another timezone. */
    fun catchupUrl(streamId: String, startMs: Long, minutes: Long): String {
        val f = SimpleDateFormat("yyyy-MM-dd:HH-mm", Locale.US).format(Date(startMs))
        return "$base/timeshift/${StreamUrl.segment(x.user)}/${StreamUrl.segment(x.pass)}/$minutes/$f/$streamId.ts"
    }
    fun epgStream() = open("xmltv.php?$auth")
}

private const val PLAYLIST_LIMIT=32*1024*1024

internal fun playlistText(url:String,max:Int=PLAYLIST_LIMIT):String = try {
    String(providerStream(url,max).limited(max),Charsets.UTF_8)
} catch(e:Exception) {
    throw java.io.IOException("Could not read playlist. Check the address and size.")
}

internal fun providerStream(address:String,max:Int?=null,
                            connect:(URL)->HttpExchange={ HttpExchange(it) }):InputStream {
    val c=try {
        val url=URL(address)
        require(url.protocol in listOf("http","https") && url.host.isNotBlank())
        connect(url)
    } catch(e:Exception) { throw java.io.IOException("Invalid provider address or connection unavailable") }
    try {
        c.connectTimeout=15000
        c.readTimeout=60000
        c.header("User-Agent","ThirksIPTV/0.2")
        val code=c.status
        if(code !in 200..299) throw java.io.IOException()
        if(max!=null) require((c.responseHeader("Content-Length")?.toLongOrNull() ?: -1)<=max)
        return object:java.io.FilterInputStream(c.inputStream) {
            private inline fun <T> safe(block:()->T):T = try { block() }
                catch(e:java.io.IOException) { throw java.io.IOException("Provider stream unavailable") }
            override fun read():Int=safe { super.read() }
            override fun read(b:ByteArray,off:Int,len:Int):Int=safe { super.read(b,off,len) }
            override fun close() {
                try { safe { super.close() } } finally { c.close() }
            }
        }
    } catch(e:Exception) {
        c.close()
        throw java.io.IOException("Provider request failed")
    }
}
