package com.thirks.iptv

import android.content.Context
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

data class StAddon(val url: String, val name: String, val version: String, val description: String, val manifest: JsonObject)
data class StCat(val addonUrl: String, val addon: String, val type: String, val id: String, val name: String, val search: Boolean, val searchOnly: Boolean, val pagination:Boolean = false)
data class StVideo(val id: String, val title: String, val season: Int, val episode: Int, val thumbnail:String?=null, val runtime:String?=null,val released:String?=null)
data class StMeta(val id: String, val type: String, val name: String, val poster: String = "", val background: String = "",
                  val description: String = "", val rating: String = "", val year: String = "", val genres: String = "",
                  val videos: List<StVideo> = emptyList(), val trailer: String = "", val imdbId:String = "", val tmdbId:String = "", val runtime:String?=null, val director:String?=null,val titleLogo:String?=null,val certification:String?=null)
data class StSource(val addon: String, val name: String, val detail: String, val url: String, val playable: Boolean, val note: String, val advertisedSize:Long?=null,val providerKey:String?=null,val info:ReleaseInfo=ReleaseInfo())

/** Stremio add-on client. Reuses Addons for storage and the hardened HTTPS-only fetch (no redirects, 200 only). */
object Stremio {
    const val CINEMETA = "https://v3-cinemeta.strem.io/manifest.json"
    private val cache = ConcurrentHashMap<String, JsonObject>()
    class StremioHttp(msg: String) : Exception(msg)
    @Volatile var lastErrors: List<String> = emptyList()
    /** Short, credential-free reason for the screen: host and status code only, never the full link. */
    fun reason(e: Throwable): String = if (e is StremioHttp) e.message.orEmpty() else e.javaClass.simpleName

    /** HTTPS-only JSON fetch. Follows up to 3 redirects, but only to other HTTPS addresses. Accepts 200 only. */
    private fun fetch(first: String): JsonObject {
        var url = first
        repeat(4) {
            val u = java.net.URL(url)
            if (u.protocol != "https") throw StremioHttp("Blocked a non-HTTPS address")
            val c = HttpExchange(u)
            c.connectTimeout = 15000; c.readTimeout = 30000; c.redirects = false
            c.header("User-Agent", "ThirksIPTV/0.8"); c.header("Accept", "application/json")
            try {
                val code = c.status
                if (code in 301..308 && code != 304) {
                    val loc = c.responseHeader("Location") ?: throw StremioHttp("Redirect without an address from ${u.host}")
                    url = java.net.URL(u, loc).toString(); return@repeat
                }
                if (code != 200) throw StremioHttp("HTTP $code from ${u.host}")
                return c.inputStream.bufferedReader().use { JsonParser.parseReader(it).asJsonObject }
            } finally { c.close() }
        }
        throw StremioHttp("Too many redirects")
    }
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun strs(o: JsonObject, k: String): List<String> =
        o.get(k)?.takeIf { it.isJsonArray }?.asJsonArray?.filter { it.isJsonPrimitive }?.map { it.asString }.orEmpty()
    private fun base(url: String) = url.removeSuffix("manifest.json")
    /** Add-on links can contain debrid keys, so only the host is ever shown. */
    fun host(url: String) = runCatching { java.net.URI(url).host }.getOrNull().orEmpty()

    private lateinit var hidePrefs: android.content.SharedPreferences
    fun initHiding(ctx: Context) {
        hidePrefs = ctx.getSharedPreferences("stremio_hidden_cats", 0)
        if (!hidePrefs.getBoolean("hashed_keys_v1", false)) {
            val hidden = hidePrefs.getStringSet("hidden", emptySet()).orEmpty().map(::hashKey).toSet()
            val order = hidePrefs.getString("order", "").orEmpty().split('\u0001').filter { it.isNotEmpty() }.map(::hashKey)
            hidePrefs.edit().putStringSet("hidden", hidden).putString("order", order.joinToString("\u0001")).putBoolean("hashed_keys_v1", true).apply()
        }
    }
    private fun hashKey(value: String) = java.security.MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun catKey(c: StCat) = hashKey(c.addonUrl + "|" + c.type + "|" + c.id)
    /** Catalogues in your saved order; ones you have never moved keep their natural order after the moved ones. */
    fun sorted(list: List<StCat>): List<StCat> {
        if (!::hidePrefs.isInitialized) return list
        val saved = hidePrefs.getString("order", "").orEmpty().split('\u0001').filter { it.isNotEmpty() }
        val idx = saved.withIndex().associate { it.value to it.index }
        return list.sortedBy { idx[catKey(it)] ?: Int.MAX_VALUE }
    }
    private fun saveOrder(keys: List<String>) { if (::hidePrefs.isInitialized) hidePrefs.edit().putString("order", keys.joinToString("\u0001")).apply() }
    fun move(list: List<StCat>, c: StCat, delta: Int) {
        val keys = sorted(list).map { catKey(it) }.toMutableList()
        val i = keys.indexOf(catKey(c)); val j = i + delta
        if (i < 0 || j < 0 || j >= keys.size) return
        keys.removeAt(i); keys.add(j, catKey(c)); saveOrder(keys)
    }
    fun moveToTop(list: List<StCat>, c: StCat) {
        val keys = sorted(list).map { catKey(it) }.toMutableList()
        if (keys.remove(catKey(c))) { keys.add(0, catKey(c)); saveOrder(keys) }
    }
    fun isHidden(c: StCat) = ::hidePrefs.isInitialized && hidePrefs.getStringSet("hidden", emptySet())!!.contains(catKey(c))
    fun setHidden(c: StCat, hidden: Boolean) {
        if (!::hidePrefs.isInitialized) return
        val s = hidePrefs.getStringSet("hidden", emptySet())!!.toMutableSet()
        if (hidden) s.add(catKey(c)) else s.remove(catKey(c))
        hidePrefs.edit().putStringSet("hidden", s).apply()
    }

    /** Adds Cinemeta once (even if you already have other add-ons), so there is always a catalogue to browse. Never re-added after you remove it. */
    fun ensureDefault(ctx: Context) {
        val p = ctx.getSharedPreferences("stremio", 0)
        if (!p.getBoolean("cinemeta_added", false)) { Addons.save((Addons.saved() + CINEMETA).distinct()); p.edit().putBoolean("cinemeta_added", true).apply() }
    }
    fun normalise(input: String): String {
        var u = input.trim()
        if (u.startsWith("stremio://")) u = "https://" + u.removePrefix("stremio://")
        if (!u.endsWith("manifest.json")) u = u.trimEnd('/') + "/manifest.json"
        return u
    }
    fun load(url: String, force: Boolean = false): StAddon {
        val o = (if (force) null else cache[url]) ?: run { require(url.endsWith("manifest.json")); fetch(url) }.also { cache[url] = it }
        return StAddon(url, Addons.str(o, "name").ifBlank { host(url) }, Addons.str(o, "version"), Addons.str(o, "description"), o)
    }
    internal fun cachedAddonFor(type:String,id:String):StAddon? = Addons.saved().asSequence()
        .filter { cache.containsKey(it) }.map { load(it) }.firstOrNull { supports(it,"meta",type,id) }
    fun install(input: String): StAddon { val u = normalise(input); val a = load(u, true); Addons.save((Addons.saved() + u).distinct()); return a }
    fun remove(url: String) { Addons.save(Addons.saved() - url); cache.remove(url); clearCatalogues() }
    suspend fun loadAll(force: Boolean): List<Pair<String, StAddon?>> = coroutineScope {
        Addons.saved().map { u -> async(Dispatchers.IO) { u to runCatching { load(u, force) }.getOrNull() } }.awaitAll()
    }

    private fun resourceNames(a: StAddon): List<String> = a.manifest.get("resources")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull {
        if (it.isJsonPrimitive) it.asString else if (it.isJsonObject) Addons.str(it.asJsonObject, "name") else null }.orEmpty()
    fun provides(a: StAddon): String {
        val r = resourceNames(a); val n = cats(a).size
        return listOfNotNull(if (n > 0) "$n catalogue${if (n == 1) "" else "s"}" else null, if ("meta" in r) "details" else null,
            if ("stream" in r) "streams" else null, if ("subtitles" in r) "subtitles" else null).joinToString(" · ").ifBlank { "No supported resources" }
    }
    fun cats(a: StAddon): List<StCat> = Addons.rows(a.manifest, "catalogs").mapNotNull { o ->
        val extras = Addons.rows(o, "extra")
        val names = extras.map { Addons.str(it, "name") } + strs(o, "extraSupported")
        val required = extras.filter { it.get("isRequired")?.takeIf { p -> p.isJsonPrimitive }?.asBoolean == true }.map { Addons.str(it, "name") } + strs(o, "extraRequired")
        if (required.any { it != "search" }) null   // e.g. genre-only catalogues: skip
        else StCat(a.url, a.name, Addons.str(o, "type"), Addons.str(o, "id"), Addons.str(o, "name").ifBlank { Addons.str(o, "id") }, "search" in names, "search" in required, "skip" in names)
    }.filter { it.type.isNotBlank() && it.id.isNotBlank() }

    /** Does this add-on handle this resource for this type and id (e.g. stream for series tt123:1:2)? */
    fun supports(a: StAddon, resource: String, type: String, id: String): Boolean {
        val res = a.manifest.get("resources")?.takeIf { it.isJsonArray }?.asJsonArray ?: return false
        val topTypes = strs(a.manifest, "types"); val topPrefix = strs(a.manifest, "idPrefixes")
        fun ok(types: List<String>, prefixes: List<String>) = (types.isEmpty() || type in types) && (prefixes.isEmpty() || prefixes.any { id.startsWith(it) })
        return res.any { r ->
            if (r.isJsonPrimitive) r.asString == resource && ok(topTypes, topPrefix)
            else if (r.isJsonObject && Addons.str(r.asJsonObject, "name") == resource) {
                val o = r.asJsonObject; ok(strs(o, "types").ifEmpty { topTypes }, strs(o, "idPrefixes").ifEmpty { topPrefix }) } else false
        }
    }

    private fun meta(o: JsonObject): StMeta? {
        val id = Addons.str(o, "id"); if (id.isBlank()) return null
        fun int(v: JsonObject, k: String) = v.get(k)?.takeIf { it.isJsonPrimitive }?.asString?.toDoubleOrNull()?.toInt() ?: 0
        val vids = Addons.rows(o, "videos").mapNotNull { v ->
            val vid = Addons.str(v, "id"); if (vid.isBlank()) null
            else StVideo(vid, Addons.str(v, "title").ifBlank { Addons.str(v, "name") }, int(v, "season"), int(v, "episode").let { if (it == 0) int(v, "number") else it },Addons.str(v,"thumbnail").takeIf{it.startsWith("http")},Addons.str(v,"runtime").ifBlank{Addons.str(v,"duration")}.takeIf{it.isNotBlank()},Addons.str(v,"released").takeIf{it.isNotBlank()}) }
            .sortedWith(compareBy<StVideo>({ if (it.season == 0) Int.MAX_VALUE else it.season }, { it.episode }))
        return StMeta(id, Addons.str(o, "type"), Addons.str(o, "name"), Addons.str(o, "poster"), Addons.str(o, "background"), Addons.str(o, "description"),
            Addons.str(o, "imdbRating"), Addons.str(o, "releaseInfo").ifBlank { Addons.str(o, "year") }, strs(o, "genres").joinToString(", "), vids,
            Addons.rows(o, "trailers").firstOrNull { Addons.str(it, "type").equals("Trailer", true) }?.let { Addons.str(it, "source") }.orEmpty()
                .ifBlank { Addons.rows(o, "trailerStreams").firstOrNull()?.let { Addons.str(it, "ytId") }.orEmpty() },
            Addons.str(o,"imdb_id").ifBlank { id.removePrefix("imdb:") }, Addons.str(o,"tmdb_id").ifBlank { if(id.startsWith("tmdb:")) id.substringAfter(":") else "" },Addons.str(o,"runtime").takeIf{it.isNotBlank()},strs(o,"director").joinToString(", ").ifBlank{Addons.str(o,"director")}.takeIf{it.isNotBlank()},
            Addons.str(o,"logo").takeIf { it.startsWith("https://") },Addons.str(o,"certification").takeIf { it.isNotBlank() })
    }
    data class Browse(val titles:List<StMeta>,val offset:Int,val ended:Boolean,val time:Long=android.os.SystemClock.elapsedRealtime())
    private val browse=object:LinkedHashMap<String,Browse>(16,0.75f,true){
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<String,Browse>?)=size>maxOf(3,DeviceMemory.budget.pages/4)
    }
    private val pages=object:LinkedHashMap<String,Pair<Long,List<StMeta>>>(32,0.75f,true){
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<String,Pair<Long,List<StMeta>>>?)=size>DeviceMemory.budget.pages
    }
    private const val ttl=1800000L
    fun lastCatalogue(cats:List<StCat>)=cats.firstOrNull { catKey(it)==hidePrefs.getString("last_catalogue","") } ?: cats.firstOrNull()
    fun selectCatalogue(c:StCat){hidePrefs.edit().putString("last_catalogue",catKey(c)).apply()}
    @Synchronized fun savedBrowse(c:StCat):Browse?=browse[catKey(c)]?.takeIf{android.os.SystemClock.elapsedRealtime()-it.time<ttl}
    @Synchronized fun saveBrowse(c:StCat,b:Browse){if(b.titles.size<=1500)browse[catKey(c)]=b else browse.remove(catKey(c))}
    @Synchronized fun clearIndexCaches() { cache.clear(); clearCatalogues() }
    @Synchronized fun clearCatalogues(){browse.clear();pages.clear()}
    fun catalog(c: StCat, search: String? = null, skip: Int = 0, refresh:Boolean=false): List<StMeta> {
        val extra = listOfNotNull(search?.takeIf { it.isNotBlank() }?.let { "search=${enc(it)}" }, if (skip > 0) "skip=$skip" else null).joinToString("&")
        val path = "catalog/${enc(c.type)}/${enc(c.id)}" + (if (extra.isEmpty()) "" else "/$extra") + ".json"
        val key=hashKey(c.addonUrl+path)
        if(!refresh) synchronized(this){pages[key]?.takeIf{android.os.SystemClock.elapsedRealtime()-it.first<ttl}?.let{return it.second}}
        val result=Addons.rows(fetch(base(c.addonUrl) + path), "metas").mapNotNull(::meta).map { if (it.type.isBlank()) it.copy(type = c.type) else it }
        if(result.size<=500) synchronized(this){pages[key]=android.os.SystemClock.elapsedRealtime() to result}
        return result
    }
    internal fun searchCatalogues(cats:List<StCat>) =
        cats.filter { it.search }.distinctBy { Triple(it.addonUrl,it.type,it.id) }

    internal suspend fun searchPage(c:StCat,q:String):List<StMeta> =
        kotlinx.coroutines.runInterruptible(Dispatchers.IO) { catalog(c,q) }.filter { it.type==c.type }

    suspend fun search(cats: List<StCat>, q: String): List<StMeta> = coroutineScope {
        searchCatalogues(cats).map { c -> async {
            try { searchPage(c,q) } catch(e:kotlinx.coroutines.CancellationException) { throw e }
            catch(e:Exception) { emptyList() }
        } }.awaitAll().flatten().distinctBy { it.type to it.id }
    }
    /** Full details (artwork, description, episodes) from an add-on that provides them, usually Cinemeta. */
    fun fullMeta(m: StMeta, addons: List<StAddon>, hint: String?): StMeta {
        val a = addons.sortedByDescending { it.url == hint }.firstOrNull { supports(it, "meta", m.type, m.id) } ?: return m
        val o = fetch(base(a.url) + "meta/${enc(m.type)}/${enc(m.id)}.json").getAsJsonObject("meta") ?: return m
        val full = meta(o) ?: return m
        return full.copy(poster = full.poster.ifBlank { m.poster }, name = full.name.ifBlank { m.name })
    }

    private fun sources(a: StAddon, o: JsonObject): List<StSource> = Addons.rows(o, "streams").map { s ->
        val url = Addons.str(s, "url")
        val needsHeaders = s.get("behaviorHints")?.takeIf { it.isJsonObject }?.asJsonObject?.get("proxyHeaders")?.isJsonObject == true
        val (ok, note) = when {
            url.startsWith("https://") && !needsHeaders -> true to ""
            needsHeaders -> false to "Needs custom request headers (not supported yet)"
            url.isNotBlank() -> false to "Not an HTTPS link"
            Addons.str(s, "infoHash").isNotBlank() -> false to "Torrent only. The add-on needs a debrid service configured"
            Addons.str(s, "externalUrl").isNotBlank() -> false to "Opens in a browser (not supported)"
            Addons.str(s, "ytId").isNotBlank() -> false to "YouTube (not supported)"
            else -> false to "Unsupported stream" }
        val hints=s.get("behaviorHints")?.takeIf { it.isJsonObject }?.asJsonObject
        fun field(key:String):String {
            val v=s.get(key) ?: hints?.get(key) ?: return ""
            return when {
                v.isJsonArray -> v.asJsonArray.mapNotNull { if(it.isJsonPrimitive) it.asString else if(it.isJsonObject) Addons.str(it.asJsonObject,"lang") else null }.joinToString(", ")
                v.isJsonPrimitive -> v.asString
                else -> ""
            }
        }
        StSource(a.name, Addons.str(s, "name").replace("\n", " · ").ifBlank { a.name },
            Addons.str(s, "title").ifBlank { Addons.str(s, "description") }.trim(), url, ok, note, s.get("behaviorHints")?.takeIf { it.isJsonObject }?.asJsonObject
                ?.let { Addons.str(it,"videoSize").toLongOrNull() }?.takeIf { it>0 },streamKey(a.url),
            ReleaseInfo(a.name,field("filename"),field("description"),field("title"),field("cached"),
                field("audioLanguages").ifBlank { field("audioLanguage") },field("subtitleLanguages").ifBlank { field("subtitles") }))
    }
    internal fun streamsFrom(addon:StAddon,type:String,id:String):List<StSource> =
        sources(addon,fetch(base(addon.url)+"stream/${enc(type)}/${enc(id)}.json"))

    internal fun captionLinks(type: String, id: String): List<CaptionLink> = Addons.saved().take(6).flatMap { url ->
        if (Thread.currentThread().isInterrupted) return emptyList()
        runCatching {
            val addon = load(url)
            if (!supports(addon, "subtitles", type, id)) return@runCatching emptyList()
            val response = captionRequest(base(addon.url) + "subtitles/${enc(type)}/${enc(id)}.json", 128 * 1024)
            Addons.rows(JsonParser.parseString(response).asJsonObject, "subtitles").take(100).mapNotNull { row ->
                val link = Addons.str(row, "url")
                if (!safeCaptionUrl(link)) null else CaptionLink(addon.name.take(80), Addons.str(row, "lang").take(24), link)
            }
        }.getOrDefault(emptyList())
    }

    /** Asks every stream add-on that handles this id, in parallel. Returns the sources and how many add-ons were asked. */
    suspend fun streams(type: String, id: String, addons: List<StAddon>): Pair<List<StSource>, Int> {
        val targets = addons.filter { supports(it, "stream", type, id) }
        val errs = java.util.Collections.synchronizedList(mutableListOf<String>())
        val results = coroutineScope {
            targets.map { a -> async(Dispatchers.IO) {
                runCatching { streamsFrom(a,type,id) }
                    .getOrElse { errs.add(a.name + ": " + reason(it)); emptyList() } } }.awaitAll() }
        lastErrors = errs.toList()
        return results.flatten().sortedByDescending { it.playable } to targets.size
    }
}
