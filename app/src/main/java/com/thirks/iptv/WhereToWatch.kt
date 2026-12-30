package com.thirks.iptv

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.net.URL
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * "Where to watch": a Settings probe (v0.16.3) and a button on movie pages (v0.16.4). Uses the person's own TMDB key (availability data is JustWatch's, via TMDB)
 * and, optionally, their own Watchmode key for service links. Keys are never logged, stored or put in reports.
 */
object WhereToWatch {
    class ApiResult<T>(val data: T?, val error: String?)
    data class TitleHit(val id: Int, val media: String, val label: String)
    data class Availability(val region: String, val subscription: List<String>, val free: List<String>, val rent: List<String>, val buy: List<String>, val tmdbLink: String?, val logos: Map<String,String> = emptyMap())
    data class WmSource(val name: String, val type: String, val webUrl: String?, val androidUrl: String?, val tvUrl: String?)
    class MyService(val label: String, val matches: (String) -> Boolean)

    /** Matching is by the provider names TMDB and Watchmode use. Rent/buy shops (Amazon Video, Apple TV Store) are deliberately not matched. */
    val services = listOf(
        MyService("Netflix") { it.contains("netflix", ignoreCase = true) },
        MyService("Prime Video") { it.contains("prime video", ignoreCase = true) || it.contains("amazon prime", ignoreCase = true) },
        MyService("NOW") { it.equals("NOW", ignoreCase = true) || it.startsWith("Now TV", ignoreCase = true) || it.startsWith("NOW ", ignoreCase = true) },
        MyService("Disney+") { it.contains("disney plus", ignoreCase = true) || it.contains("disney+", ignoreCase = true) },
        MyService("Apple TV+") { it.contains("apple tv plus", ignoreCase = true) || it.contains("apple tv+", ignoreCase = true) },
        MyService("HBO Max") { it.contains("hbo max", ignoreCase = true) || it.equals("Max", ignoreCase = true) },
        MyService("Paramount+") { it.contains("paramount plus", ignoreCase = true) || it.contains("paramount+", ignoreCase = true) },
        MyService("BBC iPlayer") { it.contains("iplayer", ignoreCase = true) },
        MyService("ITVX") { it.contains("itvx", ignoreCase = true) || it.contains("itv hub", ignoreCase = true) },
        MyService("Channel 4") { it.contains("channel 4", ignoreCase = true) || it.equals("All 4", ignoreCase = true) },
        MyService("Apple TV+ via Prime") { false },
        MyService("HBO Max via Prime") { false },
        MyService("Paramount+ via Prime") { false }
    )

    /** Names ending in " Channel" are add-on channels sold through another service (for example "... Amazon Channel"), so they are not counted. */
    fun isMine(providerName: String, selected: List<String>): Boolean =
        serviceLabel(providerName)?.let { it in selected } == true

    fun serviceLabel(name: String): String? {
        val n = name.trim()
        if(n.contains("amazon",true) || n.contains("prime video",true) || n.contains("via prime",true)) {
            if(n.contains("paramount",true)) return "Paramount+ via Prime"
            if(n.contains("apple tv",true)) return "Apple TV+ via Prime"
            if(n.contains("hbo",true) || n.startsWith("Max ",true)) return "HBO Max via Prime"
        }
        if (n.endsWith(" channel", true) || n.contains("via amazon", true) || n.contains("amazon channel", true) || n.contains("prime video channel", true)) return null
        return services.firstOrNull { it.matches(n) }?.label
    }

    private fun <T> fail(message: String): ApiResult<T> = ApiResult(null, message)

    private fun httpGet(url: String): Pair<Int, String> {
        val c = MetadataRoutes.open(URL(url))
        try {
            c.connectTimeout = 10000; c.readTimeout = 15000
            c.header("Accept", "application/json")
            val code = c.status
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            return code to body
        } finally { c.close() }
    }

    /** Never put the URL in an error message: it contains the key. */
    private fun networkError(e: Exception): String = "Network or data error (${e.javaClass.simpleName})"

    suspend fun search(key: String, query: String): ApiResult<List<TitleHit>> = withContext(Dispatchers.IO) {
        try {
            val (code, body) = httpGet("https://api.themoviedb.org/3/search/multi?api_key=${Uri.encode(key.trim())}&language=en-GB&include_adult=false&query=${Uri.encode(query.trim())}")
            if (code == 401) fail<List<TitleHit>>("TMDB rejected the key (HTTP 401). Check it above.")
            else if (code !in 200..299) fail<List<TitleHit>>("TMDB error (HTTP $code)")
            else {
                val arr = JSONObject(body).optJSONArray("results") ?: JSONArray()
                val hits = ArrayList<TitleHit>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val media = o.optString("media_type")
                    if (media != "movie" && media != "tv") continue
                    val name = o.optString(if (media == "movie") "title" else "name")
                    val date = o.optString(if (media == "movie") "release_date" else "first_air_date")
                    val year = if (date.length >= 4) date.substring(0, 4) else "?"
                    hits.add(TitleHit(o.getInt("id"), media, "$name ($year) · ${if (media == "movie") "movie" else "series"}"))
                    if (hits.size == 6) break
                }
                ApiResult<List<TitleHit>>(hits, null)
            }
        } catch (e: Exception) { fail<List<TitleHit>>(networkError(e)) }
    }

    suspend fun availability(key: String, hit: TitleHit, region: String): ApiResult<Availability> = withContext(Dispatchers.IO) {
        try {
            val (code, body) = httpGet("https://api.themoviedb.org/3/${hit.media}/${hit.id}/watch/providers?api_key=${Uri.encode(key.trim())}")
            if (code == 401) fail<Availability>("TMDB rejected the key (HTTP 401). Check it above.")
            else if (code !in 200..299) fail<Availability>("TMDB error (HTTP $code)")
            else {
                val res = JSONObject(body).optJSONObject("results")?.optJSONObject(region)
                fun names(k: String): List<String> {
                    val a = res?.optJSONArray(k) ?: return emptyList()
                    return (0 until a.length()).map { a.getJSONObject(it).optString("provider_name") }
                }
                val logos=mutableMapOf<String,String>()
                for(kind in listOf("flatrate","ads","free","rent","buy")) {
                    val entries=res?.optJSONArray(kind) ?: continue
                    for(i in 0 until entries.length()) {
                        val o=entries.optJSONObject(i) ?: continue
                        val label=serviceLabel(o.optString("provider_name")) ?: o.optString("provider_name")
                        val path=o.optString("logo_path")
                        if(path.startsWith("/")) logos[label]="https://image.tmdb.org/t/p/w92$path"
                    }
                }
                val link = res?.optString("link").orEmpty()
                ApiResult<Availability>(Availability(region, names("flatrate"), names("ads") + names("free"), names("rent"), names("buy"), link.takeIf { it.startsWith("http") },logos), null)
            }
        } catch (e: Exception) { fail<Availability>(networkError(e)) }
    }

    /** Finds a movie by cleaned playlist title (and year when known). */
    suspend fun findMovie(key: String, title: String, year: String?, media: String = "movie", imdb: String = ""): ApiResult<TitleHit> = withContext(Dispatchers.IO) {
        try {
            var result: ApiResult<TitleHit>? = null
            if (Regex("tt[0-9]+").matches(imdb)) {
                val (code, body) = httpGet("https://api.themoviedb.org/3/find/$imdb?api_key=${Uri.encode(key.trim())}&external_source=imdb_id")
                if (code in 200..299) {
                    val o = JSONObject(body).optJSONArray(if (media == "tv") "tv_results" else "movie_results")?.optJSONObject(0)
                    if (o != null) return@withContext ApiResult(TitleHit(o.getInt("id"), media, o.optString(if (media == "tv") "name" else "title")), null)
                }
            }
            for (withYear in if (year != null) listOf(true, false) else listOf(false)) {
                if (result != null) break
                val yearPart = if (withYear) (if (media == "tv") "&first_air_date_year=$year" else "&year=$year") else ""
                val (code, body) = httpGet("https://api.themoviedb.org/3/search/$media?api_key=${Uri.encode(key.trim())}&language=en-GB&include_adult=false&query=${Uri.encode(title.trim())}$yearPart")
                if (code == 401) { result = fail<TitleHit>("TMDB rejected the key (HTTP 401). Check it in Settings."); break }
                if (code !in 200..299) { result = fail<TitleHit>("TMDB error (HTTP $code)"); break }
                val o = JSONObject(body).optJSONArray("results")?.optJSONObject(0)
                if (o != null) {
                    val date = o.optString(if (media == "tv") "first_air_date" else "release_date")
                    val y = if (date.length >= 4) date.substring(0, 4) else "?"
                    result = ApiResult<TitleHit>(TitleHit(o.getInt("id"), media, "${o.optString(if (media == "tv") "name" else "title")} ($y)"), null)
                }
            }
            result ?: fail<TitleHit>("Couldn't find this title on TMDB.")
        } catch (e: Exception) { fail<TitleHit>(networkError(e)) }
    }

    private const val CACHE_MS = 24L * 60L * 60L * 1000L

    private fun encodeSources(list: List<WmSource>): String {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("n", it.name).put("t", it.type).put("w", it.webUrl).put("a", it.androidUrl).put("v", it.tvUrl)) }
        return JSONObject().put("t", System.currentTimeMillis()).put("s", arr).toString()
    }

    private fun decodeSources(json: String): List<WmSource>? = try {
        val o = JSONObject(json)
        if (System.currentTimeMillis() - o.getLong("t") > CACHE_MS) null
        else {
            val arr = o.getJSONArray("s")
            (0 until arr.length()).map {
                val x = arr.getJSONObject(it)
                WmSource(x.optString("n"), x.optString("t"), x.optString("w").takeIf { u -> u.contains("://") }, x.optString("a").takeIf { u -> u.contains("://") }, x.optString("v").takeIf { u -> u.contains("://") })
            }
        }
    } catch (e: Exception) { null }

    internal fun savedLinks(ctx:Context,media:String,id:String,region:String):List<WmSource> {
        val raw=ctx.getSharedPreferences("where_to_watch",Context.MODE_PRIVATE)
            .getString("wm:$media:$id:$region",null) ?: return emptyList()
        return decodeSources(raw).orEmpty()
    }

    /** Watchmode sources with a 24-hour cache per title and region, so each title costs the free quota at most once a day. */
    suspend fun watchmodeCached(ctx: Context, key: String, hit: TitleHit, region: String, refresh: Boolean = false): ApiResult<List<WmSource>> {
        val prefs = ctx.applicationContext.getSharedPreferences("where_to_watch", Context.MODE_PRIVATE)
        val cacheKey = "wm:${hit.media}:${hit.id}:$region"
        if (!refresh) prefs.getString(cacheKey, null)?.let { saved -> decodeSources(saved)?.let { return ApiResult<List<WmSource>>(it, null) } }
        val fresh = watchmode(key, hit, region)
        val data = fresh.data
        if (fresh.error == null && data != null) {
            try { prefs.edit().putString(cacheKey, encodeSources(data)).apply() } catch (e: Exception) { }
        }
        return fresh
    }

    private fun linkOrNull(o: JSONObject, field: String): String? = o.optString(field).takeIf { it.contains("://") && Uri.parse(it).scheme?.lowercase(Locale.ROOT) !in listOf("file", "content", "javascript", "intent", "data") }

    suspend fun episodeSources(key: String, hit: TitleHit, region: String, season: Int, episode: Int): ApiResult<List<WmSource>> = withContext(Dispatchers.IO) {
        try {
            val (code, body) = httpGet("https://api.watchmode.com/v1/title/tv-${hit.id}/episodes/?apiKey=${Uri.encode(key.trim())}&regions=${Uri.encode(region)}&season=$season&episode=$episode")
            if (code !in 200..299) return@withContext fail<List<WmSource>>("Episode data unavailable (HTTP $code). Your plan may not include it.")
            val arr = JSONArray(body)
            val row = (0 until arr.length()).map { arr.getJSONObject(it) }.firstOrNull { it.optInt("season_number", -1) == season && it.optInt("episode_number", -1) == episode }
                ?: return@withContext fail<List<WmSource>>("No matching episode data.")
            val src = row.optJSONArray("sources") ?: return@withContext fail<List<WmSource>>("No episode source data.")
            ApiResult((0 until src.length()).map { src.getJSONObject(it) }.filter { it.optString("region") == region }.map {
                WmSource(it.optString("name"), it.optString("type"), linkOrNull(it, "web_url"), linkOrNull(it, "android_url"), linkOrNull(it, "android_tv_url"))
            }.distinct(), null)
        } catch (e: Exception) { fail<List<WmSource>>(networkError(e)) }
    }

    suspend fun watchmode(key: String, hit: TitleHit, region: String): ApiResult<List<WmSource>> = withContext(Dispatchers.IO) {
        try {
            val k = Uri.encode(key.trim())
            val field = if (hit.media == "movie") "tmdb_movie_id" else "tmdb_tv_id"
            val (c1, b1) = httpGet("https://api.watchmode.com/v1/search/?apiKey=$k&search_field=$field&search_value=${hit.id}")
            if (c1 == 401 || c1 == 403) fail<List<WmSource>>("Watchmode rejected the key (HTTP $c1)")
            else if (c1 == 429) fail<List<WmSource>>("Watchmode limit reached (HTTP 429)")
            else if (c1 !in 200..299) fail<List<WmSource>>("Watchmode error (HTTP $c1)")
            else {
                val first = JSONObject(b1).optJSONArray("title_results")?.optJSONObject(0)
                if (first == null) ApiResult<List<WmSource>>(emptyList(), null)
                else {
                    val (c2, b2) = httpGet("https://api.watchmode.com/v1/title/${first.getLong("id")}/sources/?apiKey=$k&regions=${Uri.encode(region)}")
                    if (c2 == 429) fail<List<WmSource>>("Watchmode limit reached (HTTP 429)")
                    else if (c2 !in 200..299) fail<List<WmSource>>("Watchmode error (HTTP $c2)")
                    else {
                        val arr = JSONArray(b2)
                        val out = ArrayList<WmSource>()
                        for (i in 0 until arr.length()) {
                            val o = arr.getJSONObject(i)
                            out.add(WmSource(o.optString("name"), o.optString("type"), linkOrNull(o, "web_url"), linkOrNull(o, "android_url"), linkOrNull(o, "android_tv_url")))
                        }
                        ApiResult<List<WmSource>>(out.distinct(), null)
                    }
                }
            }
        } catch (e: Exception) { fail<List<WmSource>>(networkError(e)) }
    }
}

/** One attempt to open a link. `seen` is filled in by the person when they come back to the app. */
class WtwAttempt(val text: String, val sent: Boolean) {
    var seen by mutableStateOf("")
    fun line(): String = if (seen.isEmpty()) text else "$text  → saw: $seen"
}

private val wtwAccent: Color get() = Theme.accent
private val wtwMuted = Color(0xFF9FB4CA)

private fun names(list: List<String>, mine: List<String>): String =
    if (list.isEmpty()) "none" else list.joinToString(", ") { if (WhereToWatch.isMine(it, mine)) "★ $it" else it }

@Composable
fun WhereToWatchSection(tmdbKey: String, savedWmKey: String = "") {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var region by remember { mutableStateOf(Locale.getDefault().country.ifBlank { "GB" }.uppercase(Locale.ROOT)) }
    var auto by remember { mutableStateOf(WhereToWatchPrefs.auto(ctx)) }
    val mine = remember { mutableStateListOf<String>().apply { addAll(WhereToWatchPrefs.services(ctx)) } }
    var status by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<WhereToWatch.TitleHit>>(emptyList()) }
    var chosen by remember { mutableStateOf<WhereToWatch.TitleHit?>(null) }
    var avail by remember { mutableStateOf<WhereToWatch.Availability?>(null) }
    var wmKey by remember(savedWmKey) { mutableStateOf(savedWmKey) }
    var sources by remember { mutableStateOf<List<WhereToWatch.WmSource>>(emptyList()) }
    var wmDone by remember { mutableStateOf(false) }
    val attempts = remember { mutableStateListOf<WtwAttempt>() }
    fun open(label: String, service: String, url: String) {
        val result = NativeStreaming.open(ctx, service, url)
        attempts.add(WtwAttempt("${LinkTester.stamp()}  $label: $result", result.startsWith("Sent")))
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Where to watch", color = wtwAccent)
        TextButton(onClick = { auto = !auto; WhereToWatchPrefs.setAuto(ctx, auto) }) { Text("Automatic checks: ${if (auto) "On" else "Off"}") }
        Text("Finds where a title streams using your TMDB key above. Availability data is from JustWatch, via TMDB. ★ marks the services you tick, and your ticks are also used on movie pages.", color = wtwMuted)
        ProviderField(query, { query = it }, "Movie or series title")
        ProviderField(region, { region = it.uppercase(Locale.ROOT).take(2) }, "Country code (for example GB)")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WhereToWatch.services.forEach { s ->
                val on = s.label in mine
                TextButton(onClick = { if (on) mine.remove(s.label) else mine.add(s.label); WhereToWatchPrefs.saveServices(ctx, mine) }) { Text(if (on) "✓ ${s.label}" else s.label) }
            }
        }
        Button(enabled = query.isNotBlank(), onClick = {
            if (tmdbKey.isBlank()) { status = "Enter your TMDB key above first." }
            else scope.launch {
                status = "Searching…"; hits = emptyList(); chosen = null; avail = null; sources = emptyList(); wmDone = false
                val r = WhereToWatch.search(tmdbKey, query)
                hits = r.data ?: emptyList()
                status = r.error ?: if (hits.isEmpty()) "No results." else "Pick a title:"
            }
        }) { Text("Search") }
        if (status.isNotEmpty()) Text(status, color = wtwMuted)
        hits.forEach { h ->
            Button(onClick = {
                chosen = h; avail = null; sources = emptyList(); wmDone = false
                scope.launch {
                    status = "Checking $region…"
                    val r = WhereToWatch.availability(tmdbKey, h, region)
                    avail = r.data
                    status = r.error ?: ""
                }
            }) { Text(h.label) }
        }
        avail?.let { a ->
            val none = a.subscription.isEmpty() && a.free.isEmpty() && a.rent.isEmpty() && a.buy.isEmpty()
            if (none) Text("No availability data for ${a.region}.", color = wtwMuted)
            else Text("Subscription: ${names(a.subscription, mine)}\nFree or with ads: ${names(a.free, mine)}\nRent: ${names(a.rent, mine)}\nBuy: ${names(a.buy, mine)}", color = wtwMuted)
        }
        if (chosen != null) {
            ProviderField(wmKey, { wmKey = it }, "Watchmode API key (filled from the saved key above)", password = true)
            Button(enabled = wmKey.isNotBlank(), onClick = {
                val h = chosen
                if (h != null) scope.launch {
                    status = "Asking Watchmode…"
                    val r = WhereToWatch.watchmode(wmKey, h, region)
                    sources = r.data ?: emptyList(); wmDone = r.error == null
                    status = r.error ?: ""
                }
            }) { Text("Look up links on Watchmode") }
        }
        if (wmDone && sources.isEmpty()) Text("Watchmode has no sources for this title in $region.", color = wtwMuted)
        sources.sortedByDescending { WhereToWatch.isMine(it.name, mine) }.take(12).forEach { s ->
            val star = if (WhereToWatch.isMine(s.name, mine)) "★ " else ""
            Text("$star${s.name} · ${s.type} · web ${if (s.webUrl != null) "✓" else "✗"} · app ${if (s.androidUrl != null) "✓" else "✗"} · TV ${if (s.tvUrl != null) "✓" else "✗"}", color = wtwMuted)
            s.webUrl?.let { u -> WhereToWatch.serviceLabel(s.name)?.takeIf{NativeStreaming.available(ctx,it)}?.let{label-> Button(onClick = { open("${s.name} web link", label,u) }) { Text("Test ${s.name} (web link in native app)") } } }
            s.androidUrl?.let { u -> WhereToWatch.serviceLabel(s.name)?.takeIf{NativeStreaming.available(ctx,it)}?.let{label-> Button(onClick = { open("${s.name} app link", label,u) }) { Text("Test ${s.name} (app link in native app)") } } }
            s.tvUrl?.let { u -> WhereToWatch.serviceLabel(s.name)?.takeIf{NativeStreaming.available(ctx,it)}?.let{label-> Button(onClick = { open("${s.name} TV link", label,u) }) { Text("Test ${s.name} (TV link in native app)") } } }
        }
        attempts.forEach { a ->
            Column(Modifier.fillMaxWidth()) {
                Text(a.line(), color = wtwMuted)
                if (a.sent && a.seen.isEmpty()) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Title page", "Search results", "App home only", "Nothing happened").forEach { seen ->
                            TextButton(onClick = { a.seen = seen }) { Text(seen) }
                        }
                    }
                }
            }
        }
        if (chosen != null) {
            TextButton(onClick = {
                val a = avail
                val report = StringBuilder("ThirksIPTV where-to-watch probe\n")
                report.append("Device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n")
                report.append("Title: ${chosen?.label}   Region: $region   My services: ${mine.joinToString(", ")}\n")
                if (a != null) report.append("TMDB: subscription ${names(a.subscription, mine)}; free ${names(a.free, mine)}; rent ${names(a.rent, mine)}; buy ${names(a.buy, mine)}\n")
                if (wmDone) {
                    report.append("Watchmode: ${sources.size} sources\n")
                    sources.forEach { report.append("  ${it.name} · ${it.type} · web ${if (it.webUrl != null) "yes" else "no"} · app ${if (it.androidUrl != null) "yes" else "no"} · TV ${if (it.tvUrl != null) "yes" else "no"}\n") }
                }
                attempts.forEach { report.append(it.line()).append("\n") }
                val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Where to watch results", report.toString()))
            }) { Text("Copy results") }
        }
    }
}

/** The services the person owns. Saved on this device; used by the Settings probe and the movie-page button. */
object WhereToWatchPrefs {
    private val defaults = WhereToWatch.services.map { it.label }.filterNot { it.endsWith(" via Prime") }
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("where_to_watch", Context.MODE_PRIVATE)
    fun auto(ctx: Context) = prefs(ctx).getBoolean("auto", true)
    fun setAuto(ctx: Context, enabled: Boolean) { prefs(ctx).edit().putBoolean("auto", enabled).apply() }
    fun services(ctx: Context): List<String> {
        val saved = prefs(ctx).getString("services2", null) ?: return defaults
        return saved.split(",").filter { it.isNotBlank() }
    }
    fun saveServices(ctx: Context, list: List<String>) {
        prefs(ctx).edit().putString("services2", list.joinToString(",")).apply()
    }
}


private data class WtwCached(val time: Long, val hit: WhereToWatch.TitleHit, val availability: WhereToWatch.Availability)
private val wtwCache = object : LinkedHashMap<String, WtwCached>(64, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, WtwCached>?): Boolean = size > 100
}
private fun readAvailability(ctx: Context, key: String): WtwCached? = try {
    val raw = ctx.getSharedPreferences("wtw_availability", Context.MODE_PRIVATE).getString(key, null)
    val o = JSONObject(raw ?: "{}")
    val time = o.getLong("time")
    if (System.currentTimeMillis() - time !in 0 until 86400000L) null else {
        fun names(k: String): List<String> {
            val arr = o.getJSONArray(k)
            return (0 until arr.length()).map { arr.getString(it) }
        }
        WtwCached(time, WhereToWatch.TitleHit(o.getInt("id"), o.getString("media"), o.getString("label")),
            WhereToWatch.Availability(o.getString("region"), names("sub"), names("free"), names("rent"), names("buy"), o.optString("link").takeIf { it.startsWith("https://") },o.optJSONObject("logos")?.let { logos -> logos.keys().asSequence().associateWith { logos.optString(it) } }.orEmpty()))
    }
} catch (_: Exception) { null }

private fun saveAvailability(ctx: Context, key: String, value: WtwCached) {
    val a = value.availability
    val o = JSONObject().put("time", value.time).put("id", value.hit.id).put("media", value.hit.media)
        .put("label", value.hit.label).put("region", a.region).put("sub", JSONArray(a.subscription))
        .put("free", JSONArray(a.free)).put("rent", JSONArray(a.rent)).put("buy", JSONArray(a.buy)).put("link", a.tmdbLink).put("logos",JSONObject(a.logos))
    val prefs = ctx.getSharedPreferences("wtw_availability", Context.MODE_PRIVATE)
    val edit = prefs.edit()
    val entries = prefs.all
    if (entries.size >= 100) entries.keys.take(entries.size - 99).forEach { edit.remove(it) }
    edit.putString(key, o.toString()).apply()
}

internal suspend fun ukAvailability(ctx: Context, release: Release, key: String): WhereToWatch.Availability {
    val media = if (release.movie) "movie" else "tv"
    val cacheKey = listOf(release.name, (!release.movie).toString(), release.imdb, release.year, "GB").joinToString("|")
    val cached = readAvailability(ctx, cacheKey)
    if (cached?.hit?.id == release.tmdb && cached.hit.media == media) return cached.availability
    val hit = WhereToWatch.TitleHit(release.tmdb, media, release.name)
    val result = WhereToWatch.availability(key, hit, "GB").data ?: error("Provider lookup failed")
    saveAvailability(ctx, cacheKey, WtwCached(System.currentTimeMillis(), hit, result))
    return result
}

private fun serviceHome(label: String): String? = when (label) {
    "NOW" -> "https://www.nowtv.com/"
    "Netflix" -> "https://www.netflix.com/"
    "Prime Video" -> "https://www.primevideo.com/"
    "Disney+" -> "https://www.disneyplus.com/"
    "Apple TV+" -> "https://tv.apple.com/"
    "HBO Max" -> "https://www.hbomax.com/"
    "Paramount+" -> "https://www.paramountplus.com/"
    "BBC iPlayer" -> "https://www.bbc.co.uk/iplayer"
    "ITVX" -> "https://www.itv.com/"
    "Channel 4" -> "https://www.channel4.com/"
    else -> null
}

@Composable
fun WhereToWatchCard(movieName: String, series: Boolean = false, imdb: String = "", yearHint: String = "", initiallyExpanded: Boolean = false) {
    val ctx = LocalContext.current
    val identity = listOf(movieName, series.toString(), imdb, yearHint).joinToString("|")
    var expanded by remember(identity) { mutableStateOf(initiallyExpanded || WhereToWatchPrefs.auto(ctx)) }
    var details by remember(identity) { mutableStateOf(false) }
    var selectedProvider by remember(identity) { mutableStateOf<String?>(null) }
    var attempt by remember(identity) { mutableStateOf(0) }
    var loading by remember(identity) { mutableStateOf(false) }
    var loaded by remember(identity) { mutableStateOf(false) }
    var message by remember(identity) { mutableStateOf("") }
    var launchMessage by remember(identity) { mutableStateOf("") }
    var avail by remember(identity) { mutableStateOf<WhereToWatch.Availability?>(null) }
    var sources by remember(identity) { mutableStateOf<List<WhereToWatch.WmSource>>(emptyList()) }
    val mine = remember(identity, expanded) { WhereToWatchPrefs.services(ctx) }
    val region = Locale.getDefault().country.ifBlank { "GB" }.uppercase(Locale.ROOT)
    val tv = (ctx.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK) == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION || ctx.packageManager.hasSystemFeature("amazon.hardware.fire_tv")
    LaunchedEffect(expanded, attempt, identity) {
        if (!expanded || loaded) return@LaunchedEffect
        loading = true; message = ""; launchMessage = ""; avail = null; sources = emptyList()
        try {
            val tmdbKey = Ratings.tmdbKey
            if (tmdbKey.isBlank()) { message = "Add your TMDB key in Settings first."; return@LaunchedEffect }
            val (title, year) = Ratings.clean(movieName)
            val cacheKey = "$identity:$region"
            val cached = if (attempt == 0) (wtwCache[cacheKey]?.takeIf { System.currentTimeMillis() - it.time in 0 until 86400000L } ?: readAvailability(ctx, cacheKey)) else null
            val hit = if (cached != null) cached.hit else {
                val found = WhereToWatch.findMovie(tmdbKey, title, year ?: yearHint.take(4).takeIf { it.matches(Regex("[0-9]{4}")) }, if (series) "tv" else "movie", imdb)
                found.data ?: run { message = found.error ?: "Title not found."; return@LaunchedEffect }
            }
            if (cached != null) avail = cached.availability else {
                val a = WhereToWatch.availability(tmdbKey, hit, region)
                avail = a.data
                a.error?.let { message = it }
                a.data?.let { val entry = WtwCached(System.currentTimeMillis(), hit, it); wtwCache[cacheKey] = entry; saveAvailability(ctx, cacheKey, entry) }
            }
            val wmKey = Ratings.watchmodeKey
            if (wmKey.isNotBlank()) {
                val r = WhereToWatch.watchmodeCached(ctx, wmKey, hit, region, attempt > 0)
                sources = r.data.orEmpty()
                r.error?.let { message = listOf(message, it).filter { x -> x.isNotBlank() }.joinToString("; ") }
            }
            loaded = true
        } finally { loading = false }
    }
    val included = sources.filter { it.type.lowercase(Locale.ROOT) in listOf("sub", "free", "ads") }
    val a = avail
    val providers = ((a?.subscription.orEmpty() + a?.free.orEmpty()).mapNotNull { WhereToWatch.serviceLabel(it) } + included.mapNotNull { WhereToWatch.serviceLabel(it.name) }).distinct().filter { it in mine && NativeStreaming.available(ctx,it) }
    val firstService = remember { FocusRequester() }
    val serviceEntry = if (tv && expanded && providers.isNotEmpty()) Modifier.focusProperties {
        down = firstService
    } else Modifier
    fun linksFor(label: String): List<String> {
        val matching = included.filter { WhereToWatch.serviceLabel(it.name) == label }
        return (if (tv) matching.map { it.tvUrl } + matching.map { it.androidUrl } + matching.map { it.webUrl }
            else matching.map { it.webUrl } + matching.map { it.androidUrl }).filterNotNull().filter { it.isNotBlank() }.distinct()
    }
    fun activate(label: String) {
        launchMessage = ""
        if (tv) {
            val links = linksFor(label)
            val result = if (links.isEmpty()) NativeStreaming.home(ctx, label)
                else NativeStreaming.open(ctx, label, links.first())
            if (result.startsWith("Sent")) return
            launchMessage = result
        }
        selectedProvider = label
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if(!initiallyExpanded) OutlinedButton(modifier = serviceEntry, onClick = { expanded = !expanded }) { Text(if (expanded) "Hide where to watch" else "Where to watch") }
        if (expanded) {
            Text(if (series) "Series availability ($region) — individual episodes may differ" else "Also available on your services ($region)", color = wtwAccent)
            if (loading) Text("Checking where it streams…", color = wtwMuted)
            if (message.isNotBlank()) Text(message, color = wtwMuted)
            if (launchMessage.isNotBlank()) Text(launchMessage, color = wtwMuted)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                providers.forEachIndexed { index, label ->
                    var focused by remember(label){mutableStateOf(false)}
                    val button = if (index == 0) Modifier.focusRequester(firstService) else Modifier
                    OutlinedButton(onClick = { activate(label) }, modifier = button.onFocusChanged { focused = it.hasFocus }
                        .onPreviewKeyEvent { event ->
                            val key = event.nativeKeyEvent
                            if (tv && key.keyCode in listOf(android.view.KeyEvent.KEYCODE_DPAD_CENTER,
                                    android.view.KeyEvent.KEYCODE_ENTER, android.view.KeyEvent.KEYCODE_NUMPAD_ENTER)) {
                                if (key.action == android.view.KeyEvent.ACTION_UP && !key.isCanceled) activate(label)
                                true
                            } else false
                        },colors=ButtonDefaults.outlinedButtonColors(containerColor=if(focused) Theme.accent else Color(0xFF142333),contentColor=if(focused) Color.Black else Color.White),border=BorderStroke(if(focused) 3.dp else 1.dp,if(focused) Color.White else Color.LightGray)) {
                        Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            a?.logos?.get(label)?.let { url -> coil.compose.AsyncImage(model=url,contentDescription=null,modifier=Modifier.size(28.dp)) }
                            Text(label)
                        }
                    }
                }
            }
            selectedProvider?.let { label ->
                val urls = linksFor(label)
                AlertDialog(onDismissRequest={selectedProvider=null},title={Text(label)},text={
                    Column(Modifier.heightIn(max=300.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        if (urls.isNotEmpty()) {
                            Button(onClick={val r=NativeStreaming.open(ctx,label,urls.first());launchMessage=if(r.startsWith("Sent")) "" else r;if(r.startsWith("Sent")) selectedProvider=null}) {Text("Open on $label")}
                            urls.drop(1).take(2).forEachIndexed { i,url -> TextButton(onClick={val r=NativeStreaming.open(ctx,label,url);launchMessage=if(r.startsWith("Sent")) "" else r;if(r.startsWith("Sent"))selectedProvider=null}){Text("Try alternative link ${i+1}")} }
                        } else Text("Direct title link unavailable.",color=wtwMuted)
                        TextButton(onClick={val r=NativeStreaming.home(ctx,label);launchMessage=if(r.startsWith("Sent")) "" else r;if(r.startsWith("Sent"))selectedProvider=null}){Text("Open $label app home (not title)") }
                        if(launchMessage.isNotBlank()) Text(launchMessage,color=wtwMuted)
                    }
                },confirmButton={TextButton(onClick={selectedProvider=null}){Text("Close")}})
            }
            if (!loading && providers.isEmpty() && loaded) Text(if (a == null || (a.subscription + a.free + a.rent + a.buy).isEmpty()) "Availability unknown." else "No matching enabled and installed subscription or free services found.", color = wtwMuted)
            TextButton(modifier = if (tv && providers.isNotEmpty()) Modifier.focusProperties { up = firstService } else Modifier,
                onClick = { details = !details }) { Text(if (details) "Hide all streaming options" else "View all streaming options") }
            if (details) {
                a?.let { Text("Subscription: ${names(it.subscription, mine)}\nFree or with ads: ${names(it.free, mine)}\nRent: ${names(it.rent, mine)}\nBuy: ${names(it.buy, mine)}", color = wtwMuted) }
            }
            TextButton(onClick = { loaded = false; attempt++ }, enabled = !loading) { Text("Refresh availability") }
            TextButton(onClick = {
                val report = buildString {
                    appendLine("Where to watch: $region; TV=$tv")
                    appendLine("TMDB subscription: ${a?.subscription.orEmpty().joinToString()}")
                    appendLine("TMDB free: ${a?.free.orEmpty().joinToString()}")
                    appendLine("Selected: ${mine.joinToString()}")
                    sources.forEach { appendLine("${it.name} | ${it.type} | web=${it.webUrl != null} app=${it.androidUrl != null} TV=${it.tvUrl != null}") }
                    appendLine(message)
                }
                (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Streaming diagnostics", report))
            }) { Text("Copy streaming diagnostics") }
            Text("Availability: JustWatch via TMDB. Links: Watchmode.", color = wtwMuted)
        }
    }
}

@Composable
fun EpisodeStreamingOptions(show: String, imdb: String, season: Int, episode: Int) {
    val ctx = LocalContext.current
    var expanded by remember(show, imdb, season, episode) { mutableStateOf(WhereToWatchPrefs.auto(ctx)) }
    var message by remember(show, imdb, season, episode) { mutableStateOf("") }
    var sources by remember(show, imdb, season, episode) { mutableStateOf<List<WhereToWatch.WmSource>>(emptyList()) }
    var done by remember(show, imdb, season, episode) { mutableStateOf(false) }
    val region = Locale.getDefault().country.ifBlank { "GB" }.uppercase(Locale.ROOT)
    LaunchedEffect(expanded, show, imdb, season, episode) {
        if (!expanded || done) return@LaunchedEffect
        message = "Checking episode availability…"
        if (Ratings.tmdbKey.isBlank() || Ratings.watchmodeKey.isBlank()) {
            message = "Episode lookup requires TMDB and Watchmode keys."; return@LaunchedEffect
        }
        val (title, year) = Ratings.clean(show)
        val hit = WhereToWatch.findMovie(Ratings.tmdbKey, title, year, "tv", imdb).data
        if (hit == null) { message = "Could not identify series."; return@LaunchedEffect }
        val r = WhereToWatch.episodeSources(Ratings.watchmodeKey, hit, region, season, episode)
        sources = r.data.orEmpty()
        message = r.error ?: if (sources.isEmpty()) "No confirmed episode sources." else ""
        done = true
    }
    Column(Modifier.fillMaxWidth()) {
        TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Hide episode streaming options" else "Where to watch this episode") }
        if (expanded) {
            Text("Season $season · Episode $episode ($region)", color = wtwAccent)
            if (message.isNotBlank()) Text(message, color = wtwMuted)
            val mine = WhereToWatchPrefs.services(ctx)
            val tv = (ctx.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK) == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION || ctx.packageManager.hasSystemFeature("amazon.hardware.fire_tv")
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) { sources.filter { it.type in listOf("sub", "free", "ads") && WhereToWatch.isMine(it.name, mine) }.forEach { source ->
                val label=WhereToWatch.serviceLabel(source.name)
                if(label!=null && NativeStreaming.available(ctx,label)) {
                    val links=NativeStreaming.links(source,tv)
                    if(links.isNotEmpty()) Button(onClick={message=links.asSequence().map{NativeStreaming.open(ctx,label,it)}.firstOrNull{it.startsWith("Sent")} ?: "No native episode link accepted"}){Text("Open episode on $label")}
                    else Text("$label: direct episode link unavailable",color=wtwMuted)
                }
            }
            }
            Text("Episode data: Watchmode. Series availability does not confirm this episode.", color = wtwMuted)
        }
    }
}

@Composable internal fun CachedServiceMarks(title:Channel,series:Boolean,refresh:Boolean) {
    val ctx=LocalContext.current
    val marks by produceState(emptyMap<String,String>(),title,refresh) {
        val region=Locale.getDefault().country.ifBlank { "GB" }.uppercase(Locale.ROOT)
        val key=listOf(title.name,series,title.imdbId.orEmpty(),title.releaseYear.orEmpty()).joinToString("|")+":"+region
        value=withContext(Dispatchers.IO) {
            val cached=readAvailability(ctx,key)?.availability ?: return@withContext emptyMap()
            (cached.subscription+cached.free).mapNotNull { WhereToWatch.serviceLabel(it) }.distinct()
                .filter { NativeStreaming.available(ctx,it) }.mapNotNull { name -> cached.logos[name]?.let { name to it } }.toMap()
        }
    }
    marks.entries.take(4).forEach { (name,url) ->
        coil.compose.AsyncImage(model=url,contentDescription=name,modifier=Modifier.size(24.dp))
    }
}
