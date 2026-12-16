package com.thirks.iptv

import android.content.Context
import android.os.SystemClock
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
    fun source(c: Channel): String {
        val address = "${c.url}|${c.streamId}|${c.sourceVariant.orEmpty()}"
        return MessageDigest.getInstance("SHA-256").digest(address.toByteArray()).joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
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
    fun automaticKeys(rows: List<Channel>): Map<Channel, String> {
        val feeds = rows.associateWith(::feed)
        val byName = feeds.values.groupBy(Feed::name)
        return feeds.mapValues { (channel, feed) ->
            if (feed.name.isEmpty()) return@mapValues "source:" + source(channel)
            val siblings = byName.getValue(feed.name)
            val territories = feed.territories.ifEmpty {
                siblings.map(Feed::territories).filter { it.isNotEmpty() }.distinct().singleOrNull().orEmpty()
            }
            val language = feed.language.ifEmpty {
                siblings.filter { it.territories.isEmpty() || it.territories == territories }
                    .map(Feed::language).filter(String::isNotEmpty).distinct().singleOrNull().orEmpty()
            }
            "name:${territories.sorted().joinToString(",")}|$language|${feed.name}"
        }
    }

}

internal class LiveQuality(context: Context) {
    private val prefs = context.getSharedPreferences("live_quality", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val sources = java.util.WeakHashMap<Channel, String>()
    private fun source(c: Channel) = sources.getOrPut(c) { LiveIdentity.source(c) }
    private var catalogue: List<Channel>? = null
    private var automaticKeys = emptyMap<Channel, String>()
    private var legacyTargets = emptyMap<String, String>()
    private var legacyAliases = emptyMap<String, List<String>>()
    private fun refreshCatalogue() {
        val rows = Store.state.channels
        if (catalogue === rows) return
        catalogue = rows
        val live = rows.filter { it.type == "live" }
        automaticKeys = LiveIdentity.automaticKeys(live)
        val aliases = live.groupBy(LiveIdentity::legacyKey)
        legacyTargets = aliases.mapNotNull { (old, members) ->
            members.mapNotNull(automaticKeys::get).distinct().singleOrNull()?.let { old to it }
        }.toMap()
        legacyAliases = legacyTargets.entries.groupBy({ it.value }, { it.key })
        invalidate()
    }

    private var indexedRows: List<Channel>? = null
    private var index = emptyMap<String, List<Channel>>()
    private fun invalidate() { indexedRows = null; index = emptyMap() }
    var enabled: Boolean
        get() = prefs.getBoolean("merge", true)
        set(value) { prefs.edit().putBoolean("merge", value).apply(); invalidate() }

    fun key(c: Channel): String {
        val id = source(c)
        if (!enabled) return "source:$id"
        refreshCatalogue()
        val manual = prefs.getString("merge:$id", null)
        if (manual != null) return legacyTargets[manual] ?: manual
        return automaticKeys[c] ?: automaticKeys.entries.firstOrNull { source(it.key) == id }?.value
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
        refreshCatalogue()
        if (indexedRows !== rows) {
            index = rows.groupBy(::key).mapValues { (_, members) -> members.distinctBy(::source) }
            indexedRows = rows
        }
        return index[key(c)].orEmpty()
    }
    fun preferred(c: Channel, options: List<Channel>): Channel {
        val identity = key(c)
        val preferred = prefs.getString("preferred:$identity", null)
        val previous = if (preferred == null) legacyAliases[identity].orEmpty()
            .mapNotNull { prefs.getString("preferred:$it", null) }.toSet() else emptySet()
        return options.firstOrNull { source(it) == preferred || source(it) in previous } ?: options.firstOrNull() ?: c
    }
    fun prefer(c: Channel) {
        prefs.edit().putString("preferred:${key(c)}", LiveIdentity.source(c)).apply()
    }

    fun favourite(c: Channel, legacy: Boolean): Boolean {
        val identity = key(c)
        val entry = "favourite:$identity"
        if (prefs.contains(entry)) return prefs.getBoolean(entry, false)
        val previous = legacyAliases[identity].orEmpty().map { "favourite:$it" }.filter(prefs::contains)
        return if (previous.isEmpty()) legacy else previous.any { prefs.getBoolean(it, false) }
    }
    fun setFavourite(c: Channel, selected: Boolean) {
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
    private val results = androidx.compose.runtime.mutableStateMapOf<String, Result>()
    private fun storedResult(id: String): Result? = runCatching {
        gson.fromJson(prefs.getString("result:$id", null), Result::class.java)
    }.getOrNull()
    fun result(c: Channel): Result? {
        val id = source(c)
        return results[id] ?: storedResult(id)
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
        results[a.id] = result
    }
    fun finish(failed: Boolean = false) {
        val a = attempt ?: return
        attempt = null
        if (failed || a.startup != null) save(a, if (failed) "Failed" else "Played")
    }
}

internal fun LiveQuality.Result?.hasRecentFailure(now: Long = System.currentTimeMillis()): Boolean =
    this != null && outcome == "Failed" && now - observedAt in 0 until 24 * 60 * 60 * 1000L
