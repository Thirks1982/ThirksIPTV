package com.thirks.iptv

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.google.gson.Gson
import java.security.MessageDigest
import java.util.Locale
import java.text.Normalizer

internal object LiveIdentity {
    private val quality = Regex("""(?i)(?<![\p{L}\p{N}])(?:SD|HD|FHD|FULL HD|UHD|4K|8K|[0-9]{3,4}[PI](?:[0-9]{2})?|(?:24|25|30|50|60|120)\s?FPS|HEVC|H[.]?26[45]|AVC|AV1|RAW|HDR10\+?|HDR|HLG)(?![\p{L}\p{N}])""")
    private val spaces = Regex("""[\s\[\]()|:_-]+""")
    private fun normalized(value: String) = value.lowercase(Locale.ROOT).replace(spaces, " ").trim()
    fun labels(c: Channel) = quality.findAll(compatible(c.name)).map { it.value.uppercase(Locale.ROOT) }.distinct().toList()
    fun advertisedHeight(c: Channel) = labels(c).maxOfOrNull {
        when (it) {
            "8K" -> 4320
            "4K", "UHD" -> 2160
            "FHD", "FULL HD" -> 1080
            "HD" -> 720
            "SD" -> 480
            else -> it.takeWhile(Char::isDigit).takeIf { _ -> 'P' in it || 'I' in it }?.toIntOrNull() ?: 0
        }
    } ?: 0
    private val digester = object:ThreadLocal<MessageDigest>() {
        override fun initialValue():MessageDigest = MessageDigest.getInstance("SHA-256")
    }
    fun source(c: Channel): String {
        val address = "${c.url}|${c.streamId}|${c.sourceVariant.orEmpty()}"
        val bytes=digester.get()!!.digest(address.toByteArray())
        val hex="0123456789abcdef"
        return String(CharArray(64) { i ->
            hex[(bytes[i/2].toInt() ushr (if(i%2==0) 4 else 0)) and 15]
        })
    }
    private val region = Regex("(?i)^(UK|GB|US|USA|CA|AU|NZ|IE|IN|DE|FR|ES|IT|PT|BR|AR|MX|NL|BE|SE|NO|DK|FI|PL|TR|GR|ZA|INT|INTL|INTERNATIONAL)(?=$|[\\s|:_\\-])")
    private val language = Regex("""(?i)^(ENGLISH|FRENCH|SPANISH|GERMAN|ITALIAN|PORTUGUESE|ARABIC|HINDI|TURKISH)(?=$|[\s|:_-])""")
    fun legacyKey(c: Channel): String {
        val name = normalized(quality.replace(c.name, " "))
        if (name.isBlank()) return "source:" + source(c)
        val guide = normalized(quality.replace(c.tvgId, " "))
        val territory = normalized(c.country.ifBlank { region.find(c.group.trim())?.value.orEmpty() })
        val groupLanguage = normalized(language.find(c.group.trim())?.value.orEmpty())
        return "auto:$territory|$groupLanguage|$guide|$name"
    }

    private val prefix = Regex("""^([\p{L}]+)\s*:\s*""")
    private val providerTags = setOf("vip", "now")
    private val timeshift = Regex("""\s*\+\s*1(?![\p{L}\p{N}])""")
    private fun compatible(value: String) = Normalizer.normalize(value, Normalizer.Form.NFKC)
    private val displayQuality = Regex(quality.pattern.replace("RAW|", "RAW|DOLBY VISION|"))
    private val displaySeparator = Regex("""[\s\[\]()|:_-]+$""")
    private val displayPrefix = Regex("""^([\p{L}\p{N}]+)\s*[:|]\s*""")

    fun displayName(c: Channel): String {
        if (c.type != "live") return c.name
        var name = compatible(c.name).trim()
        val qualifiers = linkedMapOf<String, String>()
        while (true) {
            val match = displayPrefix.find(name) ?: break
            val tag = match.groupValues[1].lowercase(Locale.ROOT)
            when {
                tag in providerTags || displayQuality.matches(tag) -> Unit
                region.matches(tag) -> territoryAlias(tag).let { qualifiers[it] = it.uppercase(Locale.ROOT) }
                language.matches(tag) -> qualifiers[tag] = tag.replaceFirstChar(Char::uppercase)
                else -> break
            }
            name = name.substring(match.range.last + 1)
        }
        val shift = timeshift.findAll(name).lastOrNull()?.takeIf { it.range.last == name.lastIndex }
        if (shift != null) name = name.substring(0, shift.range.first)
        while (true) {
            val trimmed = name.replace(displaySeparator, "")
            val suffix = displayQuality.findAll(trimmed).lastOrNull()
            if (suffix == null || suffix.range.last != trimmed.lastIndex) break
            name = trimmed.substring(0, suffix.range.first).replace(displaySeparator, "")
        }
        if (shift != null) name += " +1"
        name = name.replace(timeshift, " +1").trim()
        if (name.isBlank()) return c.name
        return if (qualifiers.isEmpty()) name else "$name (${qualifiers.values.joinToString(", ")})"
    }

    private fun territoryAlias(value: String) = when (value) {
        "gb" -> "uk"
        "usa" -> "us"
        "int", "intl" -> "international"
        else -> value
    }

    private data class Feed(val name: String, val territories: Set<String>, val language: String)

    private fun feed(c: Channel): Feed {
        var name = compatible(c.name).trim().lowercase(Locale.ROOT)
        val territories = linkedSetOf<String>()
        while (true) {
            val match = prefix.find(name) ?: break
            val tag = match.groupValues[1]
            if (region.matches(tag)) territories += territoryAlias(tag)
            else if (tag !in providerTags) break
            name = name.substring(match.range.last + 1)
        }
        name = normalized(name)
        while (true) {
            val label = quality.findAll(name).lastOrNull() ?: break
            if (label.range.last != name.lastIndex) break
            name = name.substring(0, label.range.first).trimEnd()
        }
        name = name.replace(timeshift, " +1").trim()
        val country = normalized(c.country)
        if (country.isNotEmpty()) territories += territoryAlias(country)
        if (territories.isEmpty()) {
            region.find(c.group.trim())?.value?.let { territories += territoryAlias(normalized(it)) }
        }
        return Feed(name, territories, normalized(language.find(c.group.trim())?.value.orEmpty()))
    }

    /** Use group qualifiers to resolve omissions only when the channel has a single known feed. */
    fun automaticKeys(rows:List<Channel>,progress:(Int)->Unit={}):Map<Channel,String> {
        val feeds=LinkedHashMap<Channel,Feed>()
        val regions=HashMap<String,MutableSet<Set<String>>>()
        val languages=HashMap<Pair<String,Set<String>>,MutableSet<String>>()
        rows.forEachIndexed { i,c ->
            val f=feed(c)
            feeds[c]=f
            if(f.territories.isNotEmpty()) regions.getOrPut(f.name) { hashSetOf() }.add(f.territories)
            if(f.language.isNotEmpty()) languages.getOrPut(f.name to f.territories) { hashSetOf() }.add(f.language)
            if(i%256==255 || i==rows.lastIndex) progress(i+1)
        }
        return feeds.mapValues { (channel, feed) ->
            if (feed.name.isEmpty()) return@mapValues "source:" + source(channel)
            val territories=feed.territories.ifEmpty { regions[feed.name]?.singleOrNull().orEmpty() }
            val language=feed.language.ifEmpty {
                val any=languages[feed.name to emptySet()].orEmpty()
                val local=languages[feed.name to territories].orEmpty()
                when {
                    any.isEmpty() -> local.singleOrNull().orEmpty()
                    local.isEmpty() || any==local -> any.singleOrNull().orEmpty()
                    else -> ""
                }
            }
            "name:${territories.sorted().joinToString(",")}|$language|${feed.name}"
        }
    }

}

internal class LiveQuality(context: Context,private val usePublishedIndex:Boolean=false) {
    private val prefs = context.getSharedPreferences("live_quality", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val sources = java.util.WeakHashMap<Channel, String>()
    private var digests=emptyMap<Channel,String>()
    private var bySource=emptyMap<String,Channel>()
    private var visibleUrls=emptySet<String>()
    private var preferences=emptyMap<String,Channel>()
    private var broadcasters=emptyMap<Channel,String>()
    private fun source(c: Channel) = digests[c] ?: sources.getOrPut(c) { LiveIdentity.source(c) }
    private var catalogue: List<Channel>? = null
    private var sourceKeys=emptyMap<String,String>()
    private var automaticKeys = emptyMap<Channel, String>()
    private var legacyTargets = emptyMap<String, String>()
    private var legacyAliases = emptyMap<String, List<String>>()
    private var buildRows:List<Channel>?=null
    private val app=context.applicationContext
    private fun refreshCatalogue(rows:List<Channel> = Store.state.channels, report:((LiveProgress)->Unit)?=null) {
        if (catalogue === rows) return
        val live = rows.filter { it.type == "live" }
        val file=if(report!=null) java.io.File(app.noBackupFilesDir,"live-derived.bin") else null
        val start=SystemClock.elapsedRealtime()
        val data=LiveIndexCache.prepare(live,file,report ?: {})
        if(report!=null) HomeDiagnostics.marker(if(data.hit) "live_restore_ms" else "live_prepare_ms",SystemClock.elapsedRealtime()-start)
        catalogue=rows
        digests=data.sources
        automaticKeys=data.keys
        broadcasters=data.services
        sourceKeys=automaticKeys.entries.associate { digests.getValue(it.key) to it.value }
        legacyTargets=data.aliases
        legacyAliases = legacyTargets.entries.groupBy({ it.value }, { it.key })
        invalidate()
    }

    private var indexedRows: List<Channel>? = null
    private var index = emptyMap<String, List<Channel>>()
    var mergeRevision by androidx.compose.runtime.mutableIntStateOf(0)
    var favouriteRevision by androidx.compose.runtime.mutableIntStateOf(0)
    var qualityRevision by androidx.compose.runtime.mutableIntStateOf(0)

    fun build(rows:List<Channel>,names:Set<String>,all:List<Channel>,report:(LiveProgress)->Unit):LiveChannelIndex {
        buildRows=all
        refreshCatalogue(all,report)
        report(LiveProgress("Applying channel preferences",0,rows.size))
        val legacy=if(names.isEmpty()) emptySet() else automaticKeys.keys.filter { it.name in names }.map(::key).toSet()
        if(rows.isEmpty()) { indexedRows=rows; index=emptyMap() } else variants(rows.first(),rows)
        val merged=index.values.map { it.first() }
        if(rows!==preparedRows) {
            bySource=rows.asReversed().associateBy(::source)
            visibleUrls=rows.mapTo(hashSetOf()) { it.url }
            preparedRows=rows
        }
        preferences=index.mapNotNull { (id,variants) ->
            preference(id,variants)?.let { id to it }
        }.toMap()
        val recent=Library.recent().filter { !Store.hideChannelPlaceholders() || !Store.isChannelPlaceholder(it) }
            .mapNotNull { c ->
                if(c.type!="live") c else index[key(c)]?.let { options ->
                    options.firstOrNull { sameSource(it,c) } ?: options.firstOrNull()
                }
            }
        return LiveChannelIndex(rows,merged,rows.distinctBy { it.group to key(it) },
            merged.filter { favourite(it,key(it) in legacy) },legacy,recent,index,
            merged.mapIndexed { i,c -> key(c) to i }.toMap(),recent.filter { it.type=="live" }.associateWith(::key),Store.groupOrder("live"))
    }

    private var preparedRows:List<Channel>?=null
    fun containsUrl(rows:List<Channel>,url:String)=if(preparedRows===rows) url in visibleUrls else rows.any { it.url==url }
    fun linkedRows(rows:List<Channel>,id:String)=if(indexedRows===rows) index[id].orEmpty() else rows.filter { key(it)==id }
    fun linkedSource(rows:List<Channel>,id:String?)=if(preparedRows===rows) bySource[id] else rows.firstOrNull { source(it)==id }

    fun adopt(worker:LiveQuality,includePreferences:Boolean=true) {
        preparedRows=worker.preparedRows
        bySource=worker.bySource
        digests=worker.digests
        visibleUrls=worker.visibleUrls
        broadcasters=worker.broadcasters
        preferences=if(includePreferences) worker.preferences else emptyMap()
        catalogue=worker.catalogue
        sourceKeys=worker.sourceKeys
        automaticKeys=worker.automaticKeys
        legacyTargets=worker.legacyTargets
        legacyAliases=worker.legacyAliases
        indexedRows=worker.indexedRows
        index=worker.index
    }
    fun publishBroadcasters() { SportsChannelMatching.channels=broadcasters }
    private fun invalidate() { preferences=emptyMap(); mergeRevision++; indexedRows = null; index = emptyMap() }
    var enabled: Boolean
        get() = prefs.getBoolean("merge", true)
        set(value) { prefs.edit().putBoolean("merge", value).apply(); invalidate() }

    fun key(c: Channel): String {
        val id = source(c)
        if (!enabled) return "source:$id"
        if(!usePublishedIndex) refreshCatalogue(buildRows ?: Store.state.channels)
        val manual = prefs.getString("merge:$id", null)
        if (manual != null) return legacyTargets[manual] ?: manual
        return automaticKeys[c] ?: sourceKeys[id]
            ?: LiveIdentity.automaticKeys(listOf(c)).getValue(c)
    }
    fun merge(channel: Channel, into: Channel) {
        prefs.edit().putString("merge:${source(channel)}", key(into)).apply()
        invalidate()
    }
    fun separate(c: Channel) {
        val id = source(c)
        prefs.edit().putString("merge:$id", "source:$id").apply()
        invalidate()
    }
    fun reset(c: Channel) {
        prefs.edit().remove("merge:${source(c)}").apply()
        invalidate()
    }
    fun variants(c: Channel, rows: List<Channel>): List<Channel> {
        if(usePublishedIndex && indexedRows!==rows) return listOf(c)
        if(!usePublishedIndex) refreshCatalogue(buildRows ?: Store.state.channels)
        if (indexedRows !== rows) {
            index = rows.groupBy(::key).mapValues { (_, members) -> members.distinctBy(::source) }
            indexedRows = rows
        }
        return index[key(c)].orEmpty()
    }
    fun manualPreference(c: Channel, options: List<Channel>): Channel? {
        val identity = key(c)
        if(options===index[identity]) preferences[identity]?.let { return it }
        return preference(identity,options)
    }
    private fun preference(identity:String,options:List<Channel>):Channel? {
        val preferred = prefs.getString("preferred:$identity", null)
        val previous = if (preferred == null) legacyAliases[identity].orEmpty()
            .mapNotNull { prefs.getString("preferred:$it", null) }.toSet() else emptySet()
        return options.firstOrNull { source(it) == preferred || source(it) in previous }
    }

    fun preferred(c: Channel, options: List<Channel>): Channel =
        manualPreference(c, options) ?: ranked(options).firstOrNull() ?: c

    private val observedFps = Regex("""(\d+(?:\.\d+)?) fps""")

    fun ranked(options: List<Channel>): List<Channel> {
        val now = System.currentTimeMillis()
        val evidence = options.associateWith(::result)
        return options.sortedWith(compareBy<Channel> { evidence[it].hasRecentFailure(now) }
            .thenByDescending { candidate ->
                val result = evidence[candidate]
                val resolution = when (result?.height ?: 0) {
                    in 2000..Int.MAX_VALUE -> 4
                    in 1000..1999 -> 3
                    in 700..999 -> 2
                    in 1..699 -> 1
                    else -> 0
                }
                val startupPenalty = (result?.startupMs ?: 0L).coerceIn(0L, 8000L) / 2000.0
                val bufferPenalty = (result?.bufferingMs ?: 0L).coerceIn(0L, 8000L) / 1000.0
                val framePenalty = (result?.dropped ?: 0).coerceIn(0, 120) / 60.0
                2 * resolution + (if (result?.outcome == "Played") 2 else 0) -
                    startupPenalty - bufferPenalty - framePenalty
            }.thenByDescending { evidence[it]?.height ?: 0 }
            .thenByDescending { candidate ->
                evidence[candidate]?.format?.let { format ->
                    val fps = observedFps.find(format)?.groupValues?.get(1)?.toFloatOrNull()
                    fps ?: 0f
                } ?: 0f
            }.thenByDescending { LiveIdentity.advertisedHeight(it) })
    }

    fun prefer(c: Channel) {
        preferences=emptyMap()
        qualityRevision++
        prefs.edit().putString("preferred:${key(c)}", source(c)).apply()
    }

    fun useAutomatic(c: Channel) {
        // An explicit choice also supersedes any preference stored under a legacy key.
        preferences=emptyMap()
        qualityRevision++
        prefs.edit().putString("preferred:${key(c)}", "automatic").apply()
    }

    fun favourite(c: Channel, legacy: Boolean): Boolean {
        val identity = key(c)
        val entry = "favourite:$identity"
        if (prefs.contains(entry)) return prefs.getBoolean(entry, false)
        val previous = legacyAliases[identity].orEmpty().map { "favourite:$it" }.filter(prefs::contains)
        return if (previous.isEmpty()) legacy else previous.any { prefs.getBoolean(it, false) }
    }
    fun setFavourite(c: Channel, selected: Boolean) {
        favouriteRevision++
        prefs.edit().putBoolean("favourite:${key(c)}", selected).apply()
    }

    data class Result(
        val height: Int, val format: String, val startupMs: Long?, val bufferingMs: Long,
        val dropped: Int?, val outcome: String, val observedAt: Long
    )
    private class Attempt(val id: String, val started: Long) {
        var startup: Long? = null
        var buffered = 0L
        var sampledAt = started
        var height = 0
        var format = ""
        var dropped: Int? = null
    }
    private var attempt: Attempt? = null
    private var playingSource by androidx.compose.runtime.mutableStateOf<String?>(null)

    fun rendered() {
        playingSource = attempt?.id
    }

    fun sameSource(a: Channel, b: Channel) = source(a) == source(b)

    fun isPlayingSource(c: Channel) = playingSource != null && playingSource == source(c)
    fun hasCurrentFormat(c: Channel): Boolean {
        val cached = result(c)
        return isPlayingSource(c) && cached != null &&
            attempt?.format?.takeIf(String::isNotBlank) == cached.format
    }
    private val missing=hashSetOf<String>()
    private val results = androidx.compose.runtime.mutableStateMapOf<String, Result>()
    private fun storedResult(id: String): Result? = runCatching {
        gson.fromJson(prefs.getString("result:$id", null), Result::class.java)
    }.getOrNull()
    fun result(c: Channel): Result? {
        val id = source(c)
        results[id]?.let { return it }
        if(id !in missing) {
            storedResult(id)?.let { results[id]=it; return it }
            missing.add(id)
        }
        return null
    }

    fun start(c: Channel) {
        finish()
        if (c.type == "live") attempt = Attempt(LiveIdentity.source(c), SystemClock.elapsedRealtime())
    }
    fun sample(active: Boolean, buffering: Boolean, height: Int, format: String, dropped: Int?) {
        val a = attempt ?: return
        val now = SystemClock.elapsedRealtime()
        if (buffering && a.startup != null) a.buffered += now - a.sampledAt
        a.sampledAt = now
        if (!active) return
        val first = a.startup == null
        if (first) a.startup = now - a.started
        a.dropped = dropped
        if (first || (format.isNotBlank() && (a.height != height || a.format != format))) {
            a.height = height
            a.format = format
            save(a, "Played")
        }
    }
    private fun save(a: Attempt, outcome: String) {
        val key = "result:${a.id}"
        val previous = runCatching { gson.fromJson(prefs.getString(key, null), Result::class.java) }.getOrNull()
        val result = Result(a.height.takeIf { it > 0 } ?: previous?.height ?: 0,
            a.format.ifBlank { previous?.format.orEmpty() }, a.startup, a.buffered, a.dropped, outcome, System.currentTimeMillis())
        prefs.edit().putString(key, gson.toJson(result)).apply()
        qualityRevision++
        results[a.id] = result
    }
    fun finish(failed: Boolean = false) {
        playingSource = null
        val a = attempt ?: return
        attempt = null
        if (failed || a.startup != null) save(a, if (failed) "Failed" else "Played")
    }
}

internal fun LiveQuality.Result?.hasRecentFailure(now: Long = System.currentTimeMillis()): Boolean =
    this != null && outcome == "Failed" && now - observedAt in 0 until 24 * 60 * 60 * 1000L

internal fun liveQualityLabel(c: Channel, result: LiveQuality.Result?, current: Boolean): String {
    val verified = result?.format?.takeIf(String::isNotBlank)
        ?: result?.height?.takeIf { it > 0 }?.let { "$it lines" }
    if (verified != null) return "${if (current) "Verified" else "Last observed"} · $verified"
    val advertised = LiveIdentity.labels(c).joinToString(" · ")
    return if (advertised.isBlank()) "Quality unknown" else "Advertised · $advertised"
}

internal class LiveChannelIndex(
    val visible:List<Channel>,
    val merged:List<Channel>,
    val grouped:List<Channel>,
    val favourites:List<Channel>,
    val legacy:Set<String>,
    val recent:List<Channel>,
    val variants:Map<String,List<Channel>>,
    val positions:Map<String,Int>,
    val recentKeys:Map<Channel,String> = emptyMap(),
    order:List<String> = emptyList()
) {
    // Built once by the index worker for the browser, Guide and playback picker.
    val byGroup=grouped.groupBy(Channel::group)
    val groups=order.withIndex().associate { it.value to it.index }.let { ranks ->
        byGroup.keys.sortedWith(compareBy<String> { ranks[it] ?: Int.MAX_VALUE }.thenBy { it })
    }
    companion object {
        val Empty=LiveChannelIndex(emptyList(),emptyList(),emptyList(),emptyList(),emptySet(),emptyList(),emptyMap(),emptyMap())
    }
}

internal fun visibleHistory(recent:List<Channel>,keys:Map<Channel,String>,hidden:Set<String>) =
    recent.filter { it.type=="live" && keys[it]!=null && keys[it] !in hidden }.distinctBy { keys[it] }
