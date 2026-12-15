package com.thirks.iptv

import android.content.Context
import android.os.SystemClock
import com.google.gson.Gson
import java.security.MessageDigest
import java.util.Locale

internal object LiveIdentity {
    private val quality = Regex("""(?i)(?<![\p{L}\p{N}])(?:SD|HD|FHD|FULL HD|UHD|4K|8K|[0-9]{3,4}[PI](?:[0-9]{2})?|(?:24|25|30|50|60|120)\s?FPS|HEVC|H[.]?26[45]|AVC|AV1|RAW|HDR10\+?|HDR|HLG)(?![\p{L}\p{N}])""")
    private val spaces = Regex("""[\s\[\]()|:_-]+""")
    private fun normalized(value: String) = value.lowercase(Locale.ROOT).replace(spaces, " ").trim()
    fun labels(c: Channel) = quality.findAll(c.name).map { it.value.uppercase(Locale.ROOT) }.distinct().toList()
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
    fun automatic(c: Channel): String {
        val name = normalized(quality.replace(c.name, " "))
        if (name.isBlank()) return "source:" + source(c)
        val guide = normalized(quality.replace(c.tvgId, " "))
        val territory = normalized(c.country.ifBlank { region.find(c.group.trim())?.value.orEmpty() })
        val groupLanguage = normalized(language.find(c.group.trim())?.value.orEmpty())
        return "auto:$territory|$groupLanguage|$guide|$name"
    }
}

internal class LiveQuality(context: Context) {
    private val prefs = context.getSharedPreferences("live_quality", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val sources = java.util.WeakHashMap<Channel, String>()
    private fun source(c: Channel) = sources.getOrPut(c) { LiveIdentity.source(c) }
    private var indexedRows: List<Channel>? = null
    private var index = emptyMap<String, List<Channel>>()
    private fun invalidate() { indexedRows = null; index = emptyMap() }
    var enabled: Boolean
        get() = prefs.getBoolean("merge", true)
        set(value) { prefs.edit().putBoolean("merge", value).apply(); invalidate() }

    fun key(c: Channel): String {
        val id = source(c)
        return if (enabled) prefs.getString("merge:$id", null) ?: LiveIdentity.automatic(c) else "source:$id"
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
        if (indexedRows !== rows) {
            index = rows.groupBy(::key).mapValues { (_, members) -> members.distinctBy(::source) }
            indexedRows = rows
        }
        return index[key(c)].orEmpty()
    }
    fun preferred(c: Channel, options: List<Channel>): Channel {
        val preferred = prefs.getString("preferred:${key(c)}", null)
        return options.firstOrNull { source(it) == preferred } ?: options.firstOrNull() ?: c
    }
    fun prefer(c: Channel) {
        prefs.edit().putString("preferred:${key(c)}", LiveIdentity.source(c)).apply()
    }

    fun favourite(c: Channel, legacy: Boolean): Boolean = prefs.getBoolean("favourite:${key(c)}", legacy)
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
    fun result(c: Channel): Result? = runCatching {
        gson.fromJson(prefs.getString("result:${LiveIdentity.source(c)}", null), Result::class.java)
    }.getOrNull()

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
    }
    fun finish(failed: Boolean = false) {
        val a = attempt ?: return
        attempt = null
        if (failed || a.startup != null) save(a, if (failed) "Failed" else "Played")
    }
}
