package com.thirks.iptv

import android.content.Context
import com.google.gson.JsonObject
import java.text.Normalizer
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

internal const val ESPN = "ESPN"
internal const val FOOT = "API-Football"
internal const val MMA = "API-MMA"
internal const val SOCCER = "SoccersAPI"
internal const val UFCAL = "UFCalendar"
internal const val BOXER = "Boxerbook"
internal const val DB = "TheSportsDB"
internal const val SPORTS_DAY = 86400000L
internal const val FINAL_TTL = 30 * SPORTS_DAY

internal enum class SportField(val label: String, vararg val sources: String) {
    Schedule("Fixtures and schedules", ESPN, DB),
    Score("Live scores and results", ESPN, FOOT, DB),
    Incidents("Incidents", ESPN, FOOT),
    Cards("UFC cards", ESPN, MMA, DB),
    CombatDetails("UFC event, fighter and bout details", ESPN, UFCAL),
    Stats("Detailed statistics", FOOT, ESPN, SOCCER),
    Lineups("Lineups", FOOT, ESPN, SOCCER),
    Ratings("Player ratings", FOOT),
    Faces("Player portraits", DB, FOOT),
    Bio("Player biographies", DB),
    Competition("Competition information", DB, ESPN, SOCCER),
    Team("Team information", DB, ESPN, FOOT, SOCCER),
    Thumb("Match thumbnails", DB),
    Banner("Event banners", DB),
    Poster("Event posters", DB),
    Boxing("Boxing events", DB, BOXER),
    TV("TV broadcasters", DB, ESPN, UFCAL, BOXER, SOCCER);

    val key get() = "source_$name"
}

internal class SportPolicy(val fallback: Boolean, private val choices: Map<SportField,String> = emptyMap()) {
    fun first(field: SportField) = choices[field] ?: field.sources.first()
    fun order(field: SportField): List<String> {
        val first = first(field)
        if (first == "Off") return emptyList()
        return if (fallback) listOf(first) + field.sources.filterNot { it == first } else listOf(first)
    }
    fun allows(field: SportField, provider: String) = provider in order(field)
    companion object {
        fun read(ctx: Context): SportPolicy {
            val p = FootballData.prefs(ctx)
            val legacy = FootballData.mode(ctx)
            return SportPolicy(FootballData.fallback(ctx), SportField.values().associateWith { field ->
                val default = when {
                    legacy == DB && field == SportField.Schedule -> DB
                    legacy == ESPN && field in listOf(SportField.Lineups,SportField.Stats) -> ESPN
                    legacy == FOOT && field in listOf(SportField.Score,SportField.Incidents) -> FOOT
                    else -> field.sources.first()
                }
                p.getString(field.key, null)?.takeIf { it in field.sources || it == "Off" } ?: default
            })
        }
    }
}

internal fun freshSports(now: Long, stamp: Long, ttl: Long) = stamp > 0 && now - stamp in 0 until ttl
internal fun quotaLevel(left: Int, limit: Int): Int = when {
    left <= 0 -> 95
    limit <= 0 -> 0
    left * 100L <= limit * 5L -> 95
    left * 100L <= limit * 20L -> 80
    else -> 0
}

internal class ProviderWindow {
    var until = 0L
    var count = 0
    var success = 0L
    var last = 0
    private var allowanceDay = -1L
    private var remaining: Int? = null
    private var limit: Int? = null

    fun allowance(left: Int?, total: Int?, now: Long) {
        if (left == null || left < 0) return
        if (allowanceDay != now/SPORTS_DAY) limit=null
        allowanceDay=now/SPORTS_DAY
        remaining=left
        if (total!=null && total>0) limit=total
    }
    fun level(now: Long) = if (allowanceDay==now/SPORTS_DAY) quotaLevel(remaining ?: Int.MAX_VALUE,limit ?: 0) else 0
    fun quota(now: Long): String {
        if (allowanceDay!=now/SPORTS_DAY) return ""
        val suffix=when(level(now)) {
            95 -> " · 95% stop"
            80 -> " · 80% warning"
            else -> ""
        }
        return " · $remaining of ${limit ?: "unknown"} left$suffix"
    }
    fun response(code: Int, retry: String?, now: Long) {
        last = code
        if (code in 200..299) success = now
        if (code == 429) {
            val date = retry?.let { runCatching { ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull() }
            val seconds = retry?.toLongOrNull()?.takeIf { it in 1..31536000 } ?: 900L
            until = maxOf(until, date?.takeIf { it > now } ?: now + seconds * 1000)
        }
    }
}

// Only fixed provider labels and numeric transport metadata cross this boundary.
internal object SportsRequests {
    private val windows = listOf(ESPN, FOOT, MMA, DB, BOXER, UFCAL, SOCCER).associateWith { ProviderWindow() }
    @Synchronized fun allowance(source:String,left:Int,total:Int) =
        windows.getValue(source).allowance(left,total,System.currentTimeMillis())
    @Synchronized fun withinQuota(source:String) = windows.getValue(source).level(System.currentTimeMillis()) < 95
    @Synchronized fun ready(source: String) = System.currentTimeMillis() >= windows.getValue(source).until
    @Synchronized fun limited(source: String) = windows.getValue(source).response(429,null,System.currentTimeMillis())
    fun code(source: String, c: HttpExchange): Int {
        val window = windows.getValue(source)
        synchronized(this) {
            if (!ready(source)) throw java.io.IOException("Provider paused")
            window.count++
        }
        val status = c.status
        synchronized(this) {
            window.response(status, c.responseHeader("Retry-After"), System.currentTimeMillis())
            window.allowance(c.responseHeader("x-ratelimit-requests-remaining")?.toIntOrNull(),
                c.responseHeader("x-ratelimit-requests-limit")?.toIntOrNull(),System.currentTimeMillis())
        }
        return status
    }
    @Synchronized fun report(): String {
        val now = System.currentTimeMillis()
        return windows.entries.joinToString("\n") { (name,w) ->
            val age = if (w.success == 0L) "no response cached" else "last 2xx ${(now-w.success)/1000}s ago"
            "$name · ${w.count} requests · $age" + (if (w.last>0) " · HTTP ${w.last}" else "") +
                w.quota(now) + if (w.until>now) " · paused ${(w.until-now)/1000}s" else ""
        }
    }
}

internal object SportIdentity {
    private val marks=Regex("\\p{M}+")
    private val separators=Regex("[^\\p{L}\\p{N}]+")
    fun canonical(text: String) = Normalizer.normalize(text.lowercase(Locale.ROOT),Normalizer.Form.NFD)
        .replace(marks,"").replace(separators," ").trim()
    fun team(name: String) = when (val n = canonical(name).removeSuffix(" fc")) {
        "man utd", "man united" -> "manchester united"
        "afc bournemouth" -> "bournemouth"
        "man city" -> "manchester city"
        "tottenham" -> "tottenham hotspur"
        "newcastle" -> "newcastle united"
        else -> n
    }
    fun validTime(t: Long) = t > 0 && t % SPORTS_DAY != 0L
    fun same(a: SportEvent, b: SportEvent): Boolean {
        if (a.kind != b.kind || a.leagueSlug.isBlank() || a.leagueSlug != b.leagueSlug ||
            !validTime(a.start) || !validTime(b.start) || abs(a.start-b.start) > 900000L) return false
        if ((!a.homeId.isNullOrBlank() && a.homeId==a.awayId) ||
            (!b.homeId.isNullOrBlank() && b.homeId==b.awayId)) return false
        if (a.kind == "ufc") {
            val number = Regex("(?i)\\bufc +(\\d+)\\b")
            val n = number.find(a.title)?.groupValues?.get(1)
            val other = number.find(b.title)?.groupValues?.get(1)
            if (n != other || a.title.contains("TBA",true) || b.title.contains("TBA",true)) return false
            if (!a.venue.isNullOrBlank() && !b.venue.isNullOrBlank() && canonical(a.venue)!=canonical(b.venue)) return false
            val key = UfcData.cardKey(a.title)
            if (key.split("/").any { it in setOf("","tba","tbc","tbd") }) return false
            return '/' in key && key == UfcData.cardKey(b.title) &&
                (n != null || (!a.venue.isNullOrBlank() && canonical(a.venue) == canonical(b.venue.orEmpty())))
        }
        val home = team(a.home)
        val away = team(a.away)
        return home !in setOf("", "tbc","tba","tbd") && away !in setOf("", "tbc","tba","tbd") &&
            home != away && home == team(b.home) && away == team(b.away)
    }
    fun unique(event: SportEvent, options: List<SportEvent>) = options.filter { same(event,it) }.singleOrNull()
    fun player(name: String, club: String, rows: List<JsonObject>): JsonObject? {
        val full = canonical(name)
        if (' ' !in full || full.split(" ").any { it.length<2 } || team(club).isBlank()) return null
        return rows.filter { it.field("strSport") == "Soccer" && canonical(it.field("strPlayer")) == full &&
            team(it.field("strTeam")) == team(club) && (it.field("idPlayer").toLongOrNull() ?: 0)>0 }.singleOrNull()
    }

    private fun store(ctx: Context) = ctx.getSharedPreferences("sports_links_v1",0)
    private fun eventKey(e: SportEvent, target: String) =
        "event:${e.kind}:${e.leagueSlug}:${e.id}:${e.start}:${team(e.home)}:${team(e.away)}:$target"
    fun event(ctx: Context, e: SportEvent, target: String) = store(ctx).getString(eventKey(e,target),null)
    fun lookup(ctx: Context, key: String) = store(ctx).getString(key,null)
    @Synchronized fun remember(ctx: Context, links: Map<String,String>): Boolean {
        val prefs = store(ctx)
        if (links.any { (k,v) -> prefs.getString(k,null)?.let { it != v } == true }) return false
        val edit = prefs.edit()
        links.forEach { (k,v) -> edit.putString(k,v) }
        edit.apply()
        return true
    }
    fun mappedTeam(ctx:Context,event:SportEvent,id:String?,target:String):String? {
        if (id.isNullOrBlank()) return null
        return lookup(ctx,"team:${event.kind}:${event.id.substringBefore(':')}:$id:$target")
    }
    fun link(ctx: Context, a: SportEvent, b: SportEvent): Boolean {
        if (!same(a,b)) return false
        val source = a.id.substringBefore(':')
        val target = b.id.substringBefore(':')
        if (source == target) return a.id == b.id
        val links = mutableMapOf(eventKey(a,target) to b.id, eventKey(b,source) to a.id)
        fun side(x: String?, y: String?) {
            if (!x.isNullOrBlank() && !y.isNullOrBlank()) {
                links["team:${a.kind}:$source:$x:$target"] = y
                links["team:${a.kind}:$target:$y:$source"] = x
            }
        }
        side(a.homeId,b.homeId)
        side(a.awayId,b.awayId)
        return remember(ctx,links)
    }
}

internal fun SportEvent.withArtwork(other: SportEvent, policy: SportPolicy = SportPolicy(true)): SportEvent {
    fun art(field: SportField, old: String?, next: String?) =
        if (policy.allows(field,DB)) old?.takeIf { it.isNotBlank() } ?: next?.takeIf { it.isNotBlank() } else null
    val wide = art(SportField.Banner,banner,other.banner)
    val thumb = art(SportField.Thumb,thumbnail,other.thumbnail)
    val portrait = art(SportField.Poster,poster,other.poster)
    return copy(banner=wide,thumbnail=thumb,poster=portrait,
        eventArtwork=portrait ?: thumb ?: wide ?: eventArtwork?.takeIf { it.isNotBlank() },
        homeBadge=homeBadge?.takeIf { it.isNotBlank() } ?: other.homeBadge,
        awayBadge=awayBadge?.takeIf { it.isNotBlank() } ?: other.awayBadge,
        venue=venue?.takeIf { it.isNotBlank() } ?: other.venue)
}

internal fun snapshotStage(event: SportEvent): String? = when {
    event.phase == "post" -> "FT"
    event.phase == "in" && canonicalBreak(event.liveStatus) -> "HT"
    else -> null
}

private fun canonicalBreak(value: String) = SportIdentity.canonical(value) in setOf("ht","half time","halftime")

internal fun mergeDetails(policy: SportPolicy, event: SportEvent, standard: Sports.MatchDetails?,
                          enhanced: Sports.MatchDetails?, db: SportEvent? = null, soccer: Sports.MatchDetails? = null): Sports.MatchDetails? {
    if (standard == null && enhanced == null && db == null && soccer == null) return null
    fun <T> select(field: SportField, read: (Sports.MatchDetails) -> T?): T? =
        policy.order(field).firstNotNullOfOrNull { provider ->
            when (provider) {
                ESPN -> standard?.let(read)
                FOOT -> enhanced?.let(read)
                SOCCER -> soccer?.let(read)
                else -> null
            }
        }
    val score = policy.order(SportField.Score).firstNotNullOfOrNull { provider ->
        when (provider) {
            ESPN -> standard?.score?.takeIf(String::isNotBlank)
                ?: event.score.takeIf { event.id.startsWith("espn:") && it.isNotBlank() }
            FOOT -> enhanced?.score?.takeIf { it.isNotBlank() && (standard?.phase != "post" || enhanced.phase=="post") }
            DB -> db?.score?.takeIf { db.phase=="post" && it.isNotBlank() } ?: event.score.takeIf { event.id.startsWith("tsdb:") && it.isNotBlank() }
            else -> null
        }
    }.orEmpty()
    val incidentSource = select(SportField.Incidents) { it.takeIf { source -> source.incidents.isNotEmpty() } }
    val incidents = incidentSource?.incidents.orEmpty()
    val lines = select(SportField.Lineups) { it.lineups.takeIf(List<String>::isNotEmpty) }.orEmpty()
    val squads = select(SportField.Lineups) { detail ->
        detail.centre?.squads?.takeIf { sides -> sides.size == 2 && sides.all { side ->
            side.starters.size == 11 && (detail !== enhanced || side.starters.all { it.row > 0 })
        } }
    } ?: espnSquads(lines)
    val comparisons = linkedMapOf<String,Comparison>()
    for (source in policy.order(SportField.Stats)) {
        val data = when(source) { FOOT -> enhanced; SOCCER -> soccer; ESPN -> standard; else -> null }
        for (row in data?.centre?.stats.orEmpty()) {
            val key = SportIdentity.canonical(row.label)
            val old = comparisons[key]
            comparisons[key] = old?.copy(home=old.home.ifBlank { row.home },away=old.away.ifBlank { row.away }) ?: row
        }
    }
    val reports = select(SportField.Ratings) { it.centre?.reports }.orEmpty()
    val withBench = squads.map { squad ->
        val bench = standard?.centre?.squads?.singleOrNull { SportIdentity.team(it.name)==SportIdentity.team(squad.name) }?.bench
        if (squad.bench.isEmpty() && bench!=null) squad.copy(bench=bench) else squad
    }
    val centre = MatchCentreData(withBench,comparisons.values.toList(),reports,enhanced?.centre?.referee.orEmpty())
    return Sports.MatchDetails(score,incidents,lines,standard?.phase ?: enhanced?.phase,
        standard?.status ?: enhanced?.status,select(SportField.Incidents) { it.goals?.takeIf(List<String>::isNotEmpty) },centre, scoreboard = incidentSource?.scoreboard)
}
