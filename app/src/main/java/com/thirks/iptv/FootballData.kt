package com.thirks.iptv

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.*
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*

internal fun JsonObject.field(name: String) = get(name)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
internal fun JsonObject.child(name: String) = get(name)?.takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject()
internal fun JsonObject.rows(name: String) = get(name)?.takeIf { it.isJsonArray }?.asJsonArray
    ?.mapNotNull { it.takeIf { item -> item.isJsonObject }?.asJsonObject }.orEmpty()

internal object FootballData {
    val providers = listOf("Automatic", "API-Football", "ESPN", "TheSportsDB")
    private val ids = mapOf("eng.1" to 39, "eng.2" to 40, "eng.3" to 41, "eng.fa" to 45,
        "eng.league_cup" to 48, "uefa.champions" to 2, "uefa.europa" to 3,
        "esp.1" to 140, "ger.1" to 78, "sco.1" to 179)
    fun prefs(ctx: Context) = ctx.getSharedPreferences("football_data", 0)
    fun interval(ctx: Context): Long {
        val p = prefs(ctx)
        val chosen = p.getInt("minutes",5)
        val remaining = if (usesApi(ctx) && p.getLong("quotaDay",-1L) == System.currentTimeMillis()/86400000L)
            p.getInt("remaining",Int.MAX_VALUE) else Int.MAX_VALUE
        return maxOf(chosen, when {
            remaining <= 5 -> 30
            remaining <= 15 -> 10
            else -> 1
        }) * 60000L
    }
    fun mode(ctx: Context) = prefs(ctx).getString("provider", "Automatic").orEmpty()
    fun usesApi(ctx: Context) = mode(ctx) == "API-Football" ||
        (mode(ctx) == "Automatic" && !prefs(ctx).getString("key", "").isNullOrBlank())
    fun fallback(ctx: Context) = prefs(ctx).getBoolean("fallback", true)

    private val schedules = mutableMapOf<String, Pair<Long,List<SportEvent>>>()
    private val matchAttempts = boundedSportsMap<String, Long>(32)
    private var liveFeed: Pair<Long,List<SportEvent>>? = null
    private val playerCache = boundedSportsMap<Long, Pair<Long,List<PlayerReport>>>(16)
    private var scheduleRetry = 0L
    private var blockedUntil = 0L
    @Synchronized fun clear() { liveFeed = null; playerCache.clear(); scheduleRetry = 0L; schedules.clear(); matchAttempts.clear(); blockedUntil = 0L }

    fun quotaState(ctx: Context): Int {
        val p = prefs(ctx)
        if (p.getLong("quotaDay",-1L) != System.currentTimeMillis()/SPORTS_DAY) return 0
        return quotaLevel(p.getInt("remaining",Int.MAX_VALUE),p.getInt("dailyLimit",0))
    }

    fun quotaNotice(ctx: Context) = when (quotaState(ctx)) {
        95 -> "API-Football · 95% used · enhanced requests stopped"
        80 -> "API-Football · at least 80% used"
        else -> ""
    }

    private fun request(ctx: Context, path: String): JsonObject? {
        val p = prefs(ctx)
        val key = p.getString("key", "").orEmpty()
        val exhausted = quotaState(ctx) >= 95 || !SportsRequests.withinQuota(FOOT)
        if (key.isBlank() || !SportsRequests.ready(FOOT) || (path != "status" && (exhausted || System.currentTimeMillis() < blockedUntil))) {
            FixtureLog.add(FixtureTrace("API-Football","Skipped $path",
                if (key.isBlank()) "No key saved" else if (exhausted) "95% quota stop" else "Waiting after a provider rejection or rate limit",true))
            return null
        }
        val label = when {
            path == "status" -> "Connection test"
            path.startsWith("fixtures/players") -> "Player ratings"
            path.startsWith("fixtures?id") -> "Match details"
            path == "fixtures?live=all" -> "Live now"
            else -> "Fixtures"
        }
        fun quota(left:Int, limit:Int) {
            SportsRequests.allowance(FOOT,left.coerceAtLeast(0),limit)
            p.edit().putString("quota","$left of $limit daily requests left")
                .putInt("dailyLimit",limit).putInt("remaining",left).putLong("quotaDay",System.currentTimeMillis()/86400000L).apply()
        }
        val c = MetadataRoutes.open(URL("https://v3.football.api-sports.io/$path"))
        fun report(message: String, failed: Boolean) {
            p.edit().putString("last", message).apply()
            FixtureLog.add(FixtureTrace("API-Football", "GET $path", message, failed))
        }
        return try {
            c.connectTimeout = 8000
            c.readTimeout = 12000
            c.redirects = false
            c.header("x-apisports-key", key)
            val code = SportsRequests.code(FOOT,c)
            val remaining = c.responseHeader("x-ratelimit-requests-remaining")?.toIntOrNull()
            val limit = c.responseHeader("x-ratelimit-requests-limit")?.toIntOrNull()
            if (remaining != null && limit != null) quota(remaining,limit)
            if (code == 403 && path.startsWith("fixtures?league=")) scheduleRetry = System.currentTimeMillis() + 900000L
            else if (code in listOf(401,403)) blockedUntil = System.currentTimeMillis() + 900000L
            check(code in 200..299) { "HTTP $code" }
            val json = c.inputStream.bufferedReader().use { JsonParser.parseReader(it).asJsonObject }
            val errors = json.get("errors")
            if (errors != null && errors.toString() !in listOf("[]","{}","null")) {
                val reason = when {
                    errors.toString().contains("plan", true) -> "Check plan and season coverage"
                    errors.toString().contains("limit", true) -> "Request limit reached"
                    else -> "Check subscription or API key"
                }
                if (path.startsWith("fixtures?league=") && errors.isJsonObject && errors.asJsonObject.has("plan"))
                    scheduleRetry = System.currentTimeMillis() + 6 * 3600000L
                else if (reason == "Request limit reached") blockedUntil = System.currentTimeMillis() + 900000L
                report("$label · $reason", true)
                null
            } else {
                if (path == "status") {
                    val requests = json.child("response").child("requests")
                    val day = requests.field("limit_day").toIntOrNull()
                    val used = requests.field("current").toIntOrNull()
                    if (day != null && used != null) quota(day-used,day)
                    check(json.child("response").child("subscription").field("active") == "true")
                }
                report(if (path == "status") "Connected · active subscription" else "$label · HTTP $code · ${json.rows("response").size} results", false)
                json
            }
        } catch (ex: Exception) {
            val reason = ex.message?.takeIf { it.matches(Regex("HTTP [0-9]+")) } ?: FixtureLog.failure(ex)
            report("$label failed · $reason", true)
            null
        } finally { c.close() }
    }

    @Synchronized fun test(ctx: Context) = request(ctx, "status") != null

    @Synchronized fun sample(ctx: Context): String {
        val account = request(ctx,"status")?.child("response") ?: return "No account data returned. Check key and quota."
        val plan = account.child("subscription").field("plan").ifBlank { "Plan unavailable" }
        val usage = account.child("requests")
        val summary = listOf(plan,usage.field("current").takeIf { it.isNotBlank() }?.let { "$it of ${usage.field("limit_day")} daily requests used" })
            .filterNotNull().joinToString(" · ")
        val fixtures = request(ctx,"fixtures?live=all")?.rows("response")
            ?: return "$summary · Live fixture lookup unavailable"
        val example = fixtures.firstOrNull()?.child("teams")?.let { teams ->
            listOf(teams.child("home").field("name"),teams.child("away").field("name"))
                .takeIf { it.all(String::isNotBlank) }?.joinToString(" v ")
        }
        return "$summary · ${fixtures.size} live fixtures" + (example?.let { " · $it" } ?: "")
    }

    internal fun parse(o: JsonObject, slug: String): SportEvent? {
        val f = o.child("fixture")
        val id = f.field("id").toLongOrNull() ?: return null
        val start = (f.field("timestamp").toLongOrNull() ?: return null) * 1000L
        val state = f.child("status").field("short")
        if (state in listOf("PST","CANC","ABD","TBD")) return null
        val phase = when (state) {
            "FT","AET","PEN","AWD","WO" -> "post"
            "NS","" -> "pre"
            else -> "in"
        }
        val teams = o.child("teams")
        val home = teams.child("home").field("name")
        val away = teams.child("away").field("name")
        if (home.isBlank() || away.isBlank()) return null
        val goals = o.child("goals")
        val score = if (goals.field("home").isNotEmpty() && goals.field("away").isNotEmpty())
            goals.field("home") + " - " + goals.field("away") else ""
        val elapsed = f.child("status").field("elapsed")
        val event = SportEvent("api:$id", home, away, "$home v $away", Sports.homeLeagues[slug] ?: o.child("league").field("name"),
            "football", start, score, if (phase == "in" && elapsed.isNotEmpty()) "$elapsed′" else state,
            phase, slug, teams.child("home").field("logo"), teams.child("away").field("logo"),
            homeId=teams.child("home").field("id"), awayId=teams.child("away").field("id"),
            venue = f.child("venue").field("name"), scorers = o.rows("events").filter {
                it.field("type") == "Goal" && it.field("detail") != "Missed Penalty"
            }.map { incident(it) }, leagueBadge = o.child("league").field("logo"))
        return if(o.rows("events").isEmpty()) event else event.copy(scoreEvents=scoreEvents(o,event))
    }

    private fun incident(item: JsonObject): String {
        val time = item.child("time")
        val extra = time.field("extra").let { if (it.isBlank()) "" else "+$it" }
        return listOf(time.field("elapsed") + extra + "′", item.child("team").field("name"),
            item.field("detail").ifBlank { item.field("type") }, item.child("player").field("name").let { if (item.field("type") == "subst") "Off · $it" else it },
            item.child("assist").field("name").let { name ->
                when {
                    name.isBlank() -> ""
                    item.field("type") == "subst" -> "On · $name"
                    item.field("type") == "Goal" -> "Assist · $name"
                    else -> name
                }
            }).filter { it.isNotBlank() }.joinToString(" · ")
    }

    internal fun details(o: JsonObject, e: SportEvent): Sports.MatchDetails {
        val lineups = o.rows("lineups").flatMap { side ->
            val players = listOf("startXI","substitutes").flatMap { group ->
                side.rows(group).mapNotNull { row ->
                    val player = row.child("player")
                    if (player.field("name").isBlank()) null else listOf(player.field("number"), player.field("name"),
                        player.field("pos"), if (group == "startXI") "Starting XI" else "Substitute")
                        .filter { it.isNotBlank() }.joinToString(" · ")
                }
            }
            if (players.isEmpty()) emptyList() else listOf(side.child("team").field("name") + "  " + side.field("formation")) + players
        }
        return Sports.MatchDetails(e.score, o.rows("events").map(::incident), lineups, phase=e.phase, status=e.liveStatus, centre = parseCentre(o), scoreboard = scoreEvents(o,e))
    }

    private fun scoreEvents(o:JsonObject,e:SportEvent) = o.rows("events").mapNotNull { item ->
            val type = item.field("type")
            val detail = item.field("detail")
            val label = scoreboardIncidentLabel(detail.ifBlank { type }, type == "Goal" && detail != "Missed Penalty") ?: return@mapNotNull null
            val teamId = item.child("team").field("id")
            val side = when {
                teamId.isNotBlank() && teamId == e.homeId -> "home"
                teamId.isNotBlank() && teamId == e.awayId -> "away"
                else -> null
            }
            val time = item.child("time")
            val minute = time.field("elapsed").let { if (it.isBlank()) "" else it + time.field("extra").let { extra -> if (extra.isBlank()) "" else "+$extra" } + "′" }
            val actor = item.child("player").field("name")
            val assist = item.child("assist").field("name")
            ScoreboardIncident(side, listOf(minute, label, actor,
                if (label == "Goal" && assist.isNotBlank() && !assist.equals(actor,true)) "Assisted by $assist" else "").filter { it.isNotBlank() }.joinToString(" · "),
                label in setOf("Goal", "Own goal", "Penalty goal"))
        }.distinct()


    internal fun parseLive(root: JsonObject) = root.rows("response").mapNotNull { row ->
        val league = row.child("league").field("id").toIntOrNull()
        val slug = ids.entries.firstOrNull { it.value == league }?.key ?: "api-$league"
        parse(row, slug)?.takeIf { it.phase == "in" }
    }.distinctBy { it.id }.sortedBy { it.league }

    @Synchronized fun live(ctx: Context, force: Boolean = false): List<SportEvent>? {
        if (!usesApi(ctx)) return null
        val now = System.currentTimeMillis()
        liveFeed?.let {
            if (!force && now - it.first < interval(ctx)) {
                FixtureLog.add(FixtureTrace("API-Football","Live now · cache","${it.second.size} matches · ${(now-it.first)/1000}s old",false))
                return it.second
            }
        }
        val root = request(ctx,"fixtures?live=all") ?: return null
        val feed = parseLive(root)
        val seen = ctx.getSharedPreferences("home_football",0).edit()
        root.rows("response").map { it.child("league") }.distinctBy { it.field("id") }.forEach {
            val league = it.field("id").toIntOrNull()
            if (league != null && league !in ids.values && it.field("name").isNotBlank()) {
                val label = listOf(it.field("country"),it.field("name")).filter(String::isNotBlank).joinToString(" · ")
                seen.putString("seen:api-$league",label)
            }
        }
        seen.apply()
        liveFeed = now to feed
        return feed
    }

    @Synchronized fun players(ctx: Context, event: SportEvent): List<PlayerReport>? {
        if (!usesApi(ctx) || !event.id.startsWith("api:")) return null
        val id = event.id.removePrefix("api:").toLongOrNull() ?: return null
        val now = System.currentTimeMillis()
        playerCache[id]?.let { if (now - it.first < maxOf(300000L, interval(ctx))) return it.second }
        val root = request(ctx, "fixtures/players?fixture=$id") ?: return null
        playerCache.entries.removeAll { now - it.value.first > 3600000L }
        return parsePlayers(root.rows("response")).also { playerCache[id] = now to it }
    }

    @Synchronized fun schedule(ctx: Context, slug: String, force: Boolean = false): List<SportEvent>? {
        if (!usesApi(ctx)) return null
        val league = ids[slug] ?: return null
        val now = System.currentTimeMillis()
        val old = schedules[slug]
        if (!force && old != null) {
            val active = old.second.any { now in it.start..(it.start + 10800000L) && it.phase != "post" }
            if (now-old.first < (if (active) interval(ctx) else 3600000L)) return old.second
        }
        if (now < scheduleRetry) {
            FixtureLog.add(FixtureTrace("API-Football","Schedule · $slug","Skipped after schedule rejection · Live now remains available",true))
            return null
        }
        val format = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val from = format.format(Date(now - 30 * 86400000L))
        val to = format.format(Date(now + 21 * 86400000L))
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        val season = cal.get(Calendar.YEAR) - if (cal.get(Calendar.MONTH) < Calendar.JULY) 1 else 0
        val result = request(ctx, "fixtures?league=$league&season=$season&from=$from&to=$to") ?: return null
        val rows = result.rows("response").mapNotNull { parse(it, slug) }.sortedBy { it.start }
        schedules[slug] = now to rows
        return rows
    }

    private fun cache(ctx: Context, e: SportEvent) =
        java.io.File(ctx.cacheDir, "enrichment_${e.id.replace(':', '_')}.json")

    fun lastEnhanced(ctx: Context, e: SportEvent) =
        if (e.id.matches(Regex("(espn|api|tsdb):[0-9]+"))) cache(ctx,e).lastModified().takeIf {
            freshSports(System.currentTimeMillis(),it,FINAL_TTL)
        } ?: 0L else 0L

    @Synchronized fun match(ctx: Context, e: SportEvent, force: Boolean, allowNetwork: Boolean,
                            milestone: String? = null): Pair<SportEvent,Sports.MatchDetails>? {
        if (!usesApi(ctx) || e.kind != "football" || !e.id.matches(Regex("(espn|api|tsdb):[0-9]+"))) return null
        val league = ids[e.leagueSlug] ?: return null
        val file = cache(ctx,e)
        val now = System.currentTimeMillis()
        fun verified(row: JsonObject): SportEvent? {
            if (row.child("league").field("id").toIntOrNull() != league) return null
            return parse(row,e.leagueSlug)?.takeIf { candidate ->
                SportIdentity.same(e,candidate) &&
                    SportIdentity.event(ctx,e,"api")?.let { it==candidate.id } != false &&
                    SportIdentity.mappedTeam(ctx,e,e.homeId,"api")?.let { it==candidate.homeId } != false &&
                    SportIdentity.mappedTeam(ctx,e,e.awayId,"api")?.let { it==candidate.awayId } != false
            }
        }
        val old = runCatching {
            check(file.length() in 1..1048576L && freshSports(now,file.lastModified(),FINAL_TTL))
            android.util.AtomicFile(file).openRead().bufferedReader().use { JsonParser.parseReader(it).asJsonObject }
        }.getOrNull()?.takeIf { verified(it) != null }
        fun result(row: JsonObject?): Pair<SportEvent,Sports.MatchDetails>? {
            val event = row?.let(::verified) ?: return null
            val data=details(row,event)
            val outdated = event.phase!="post" && !freshSports(now,file.lastModified(),maxOf(300000L,interval(ctx)))
            return event to if (row === old && outdated) data.copy(score="",phase=null,status=null) else data
        }
        if (!allowNetwork || quotaState(ctx) >= 95 || !SportsRequests.ready(FOOT)) return result(old)
        val stage = milestone ?: snapshotStage(e)
        val snapshot = stage?.let { java.io.File(ctx.cacheDir,"snapshot_${it}_${file.name}") }
        val freshness = if (old?.let(::verified)?.phase == "post") FINAL_TTL else maxOf(300000L,interval(ctx))
        if (milestone != null) {
            // A transition on an open, previously enriched match can spend one cycle.
            if (old == null || snapshot == null || snapshot.exists()) return result(old)
            val marker = "attempt_${e.id}_${e.start}_$milestone"
            if (prefs(ctx).getBoolean(marker,false)) return result(old)
            prefs(ctx).edit().putBoolean(marker,true).apply()
        } else if ((!force && old != null && freshSports(now,file.lastModified(),freshness)) ||
            freshSports(now,matchAttempts[e.id] ?: 0L,if (force) 15000L else 30000L)) return result(old)
        matchAttempts[e.id] = now
        val id = old?.child("fixture")?.field("id")?.toLongOrNull()
            ?: e.id.takeIf { it.startsWith("api:") }?.substringAfter(':')?.toLongOrNull()
            ?: SportIdentity.event(ctx,e,"api")?.substringAfter(':')?.toLongOrNull()
            ?: run {
                val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = e.start }
                val season = calendar.get(Calendar.YEAR) - if (calendar.get(Calendar.MONTH) < Calendar.JULY) 1 else 0
                val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }.format(Date(e.start))
                val candidates = request(ctx,"fixtures?league=$league&season=$season&date=$date")
                    ?.rows("response").orEmpty().mapNotNull(::verified)
                val selected = candidates.singleOrNull() ?: run {
                    FixtureLog.add(FixtureTrace("API-Football","Identity check",
                        if (candidates.isEmpty()) "No verified fixture" else "Ambiguous fixtures",true))
                    return result(old)
                }
                selected.id.substringAfter(':').toLongOrNull()
            } ?: return result(old)
        val row = request(ctx,"fixtures?id=$id")?.rows("response")?.singleOrNull() ?: return result(old)
        val parsed = result(row) ?: return result(old)
        if (parsed.first.id != "api:$id" || !SportIdentity.link(ctx,e,parsed.first)) return result(old)
        runCatching {
            val body = row.toString()
            writeSportsCache(file,body)
            if (snapshot != null && !snapshot.exists() && (stage!="FT" || parsed.first.phase=="post")) writeSportsCache(snapshot,body)
            trimSportsCache(ctx.cacheDir,"enrichment_",32,FINAL_TTL)
            trimSportsCache(ctx.cacheDir,"snapshot_",64,FINAL_TTL)
        }
        return parsed
    }
}

@Composable
internal fun FootballSettings() {
    val ctx = LocalContext.current
    val p = FootballData.prefs(ctx)
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf(p.getString("key","").orEmpty()) }
    var mmaKey by remember { mutableStateOf(p.getString("mmaKey","").orEmpty()) }
    var mode by remember { mutableStateOf(FootballData.mode(ctx)) }
    var minutes by remember { mutableIntStateOf(p.getInt("minutes",5)) }
    var status by remember { mutableStateOf(p.getString("last","").orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    Text("Football data sources", color = Theme.accent)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FootballData.providers.forEach { label ->
            SettingsChip(selected = mode == label, onClick = { mode = label }) { Text(label) }
        }
    }
    Text("ESPN supplies fixtures and scores. Use More info for API-Football details. Field settings are under Provider preferences.")
    ProviderField(key, { key = it }, "API-Football key (API-Sports)", password = true)
    ProviderField(mmaKey,{ mmaKey=it },"API-MMA key (optional)",password=true)
    Text("Leave blank to use your API-Sports key for MMA. ESPN is the default UFC source. MMA access depends on your subscription.")
    Text("Keys are stored on this device. More info and active HT/FT snapshots use your allowance.")
    Text("Live refresh · slows automatically at 15 and 5 requests remaining")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(1,2,5,10).forEach { n -> SettingsChip(selected = minutes == n, onClick = { minutes = n }) { Text("$n min") } }
    }
    SettingsButton(enabled = !busy, onClick = {
        if (mode == "API-Football" && key.isBlank()) status = "Enter an API-Football key first"
        else {
            busy = true
            p.edit().putString("key",key.trim()).putString("mmaKey",mmaKey.trim()).putString("provider",mode)
                .putInt("minutes",minutes).apply {
                    if (key.trim() != p.getString("key","")) remove("quota").remove("remaining").remove("dailyLimit")
                }.apply()
            scope.launch {
                status = withContext(Dispatchers.IO) {
                    FootballData.clear()
                    UfcData.clear()
                    Sports.resetSchedules()
                    if (key.isBlank()) "Saved · no football key" else {
                        FootballData.test(ctx)
                        p.getString("last","").orEmpty()
                    }
                }
                busy = false
            }
        }
    }) { Text(if (busy) "Checking…" else "Save & test") }
    Text(status)
    Text(p.getString("quota","").orEmpty())
    Text(FootballData.quotaNotice(ctx))
}
