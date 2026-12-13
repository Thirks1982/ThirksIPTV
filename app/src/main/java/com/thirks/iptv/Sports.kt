package com.thirks.iptv

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

data class SportEvent(
    val id: String,
    val home: String,
    val away: String,
    val title: String,
    val league: String,
    val kind: String,
    val start: Long,
    val score: String = "",
    val liveStatus: String = "",
    val phase: String = "",
    val leagueSlug: String = "",
    val homeBadge: String? = null, val awayBadge: String? = null,
    val homeColour: String? = null, val awayColour: String? = null,
    val venue: String? = null,
    val scorers: List<String>? = null,
    val savedAt: Long? = null,
    val matchId: String? = null,
    val bouts: List<String>? = null
)

data class Standing(
    val pos: Int,
    val team: String,
    val played: Int,
    val win: Int,
    val draw: Int,
    val loss: Int,
    val gd: Int,
    val points: Int,
    val badge: String
)

/**
 * Fixtures & live football scores powered by ESPN public JSON endpoints (no API key limits, multi-week schedules,
 * live scores & match clock) with TheSportsDB as fallback, matched against your own channels and EPG guide.
 */
object Sports {
    private val defaultTeams = listOf("Manchester United", "Oxford United")
    @Volatile var myTeams: List<String> = defaultTeams; private set

    // Popular clubs users can toggle in one click, plus custom text entry
    val presetTeams = listOf(
        "Manchester United", "Oxford United", "Arsenal", "Liverpool", "Manchester City",
        "Chelsea", "Tottenham Hotspur", "Newcastle United", "Aston Villa", "West Ham United",
        "Leeds United", "Sunderland", "Sheffield United", "Burnley", "Coventry City",
        "Real Madrid", "Barcelona", "Bayern Munich", "Celtic", "Rangers"
    )

    // Known TheSportsDB fallback IDs
    private val tsdbTeamIds = mapOf(
        "Manchester United" to "133612",
        "Oxford United" to "134361",
        "Arsenal" to "133604",
        "Liverpool" to "133602",
        "Manchester City" to "133613",
        "Chelsea" to "133610",
        "Tottenham Hotspur" to "133616",
        "Newcastle United" to "134777",
        "Aston Villa" to "133601"
    )

    // ESPN soccer competition slugs covering PL, Championship, League One, domestic cups, and UEFA
    private val espnLeagues = linkedMapOf(
        "eng.1" to "Premier League",
        "eng.2" to "Championship",
        "eng.3" to "League One",
        "eng.fa" to "FA Cup",
        "eng.league_cup" to "Carabao Cup",
        "uefa.champions" to "Champions League",
        "uefa.europa" to "Europa League"
    )

    private val keys = listOf("123", "3")
    private val gson = Gson()
    private lateinit var file: File
    private lateinit var teamsFile: File
    private val iso get() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    private val espnIsoShort get() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    private val espnDateRange get() = SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }

    @Volatile var events: List<SportEvent> = emptyList(); private set
    @Volatile var updated = 0L; private set
    @Volatile var status = "Not loaded"; private set

    private fun ensureTeamsLoaded(ctx: Context) {
        if (!::teamsFile.isInitialized) {
            teamsFile = File(ctx.filesDir, "my_teams.json")
            if (teamsFile.exists()) {
                runCatching {
                    val saved = gson.fromJson(teamsFile.readText(), Array<String>::class.java)?.filterNotNull().orEmpty()
                    myTeams = saved
                }
            }
        }
    }

    fun setMyTeams(ctx: Context, teams: List<String>) {
        ensureTeamsLoaded(ctx)
        val cleaned = teams.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        myTeams = cleaned
        runCatching { teamsFile.writeText(gson.toJson(myTeams)) }
    }

    fun toggleTeam(ctx: Context, team: String) {
        ensureTeamsLoaded(ctx)
        val next = if (myTeams.any { it.equals(team, true) }) {
            myTeams.filterNot { it.equals(team, true) }
        } else {
            myTeams + team
        }
        setMyTeams(ctx, next)
    }

    private fun fetchJson(urlStr: String): JsonObject {
        val c = URL(urlStr).openConnection() as HttpURLConnection
        c.connectTimeout = 10000
        c.readTimeout = 15000
        c.setRequestProperty("User-Agent", "ThirksIPTV/1.0 (Android)")
        return try { c.inputStream.bufferedReader().use { JsonParser.parseString(it.readText()).asJsonObject } } finally { c.disconnect() }
    }

    private fun tsdbApi(path: String): JsonObject {
        var last: Exception = IllegalStateException("no key")
        for (k in keys) try {
            return fetchJson("https://www.thesportsdb.com/api/v1/json/$k/$path")
        } catch (e: Exception) {
            last = e
        }
        throw last
    }

    private fun JsonObject.s(k: String) = get(k)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
    private fun JsonObject.obj(k: String) = get(k)?.takeIf { it.isJsonObject }?.asJsonObject
    private fun JsonObject.list(k: String) = get(k)?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { it.takeIf { el -> el.isJsonObject }?.asJsonObject }.orEmpty()

    internal fun ufcSchedule():List<SportEvent> = tsdbApi("eventsnextleague.php?id=4443").list("events").mapNotNull { raw ->
        val event=parseTsdb(raw,"ufc") ?: return@mapNotNull null
        val names=event.title.substringAfter(": ",event.title).split(Regex("(?i) +vs?\\.? +"),limit=2)
        event.copy(home=event.home.ifBlank { names.first() },away=event.away.ifBlank { names.getOrNull(1) ?: "TBC" },
            league=event.title,leagueSlug="ufc")
    }

    private fun parseTsdb(o: JsonObject, kind: String): SportEvent? {
        val ts = o.s("strTimestamp").take(19).replace(' ', 'T')
        val t = runCatching { iso.parse(ts)!!.time }.getOrNull()
            ?: runCatching { iso.parse(o.s("dateEvent") + "T" + o.s("strTime").ifBlank { "12:00:00" })!!.time }.getOrNull()
            ?: return null
        val h = o.s("strHomeTeam")
        val a = o.s("strAwayTeam")
        val hs = o.s("intHomeScore")
        val as_ = o.s("intAwayScore")
        val score = if (hs.isNotBlank() && as_.isNotBlank()) "$hs - $as_" else ""
        return SportEvent(
            id = "tsdb:" + o.s("idEvent"),
            home = h,
            away = a,
            title = o.s("strEvent").ifBlank { "$h v $a" },
            league = o.s("strLeague"),
            kind = kind,
            start = t,
            score = score, homeBadge = o.s("strHomeTeamBadge"), awayBadge = o.s("strAwayTeamBadge"), venue = o.s("strVenue")
        )
    }

    internal fun goals(comp: JsonObject): List<String> {
        val teams = comp.list("competitors").associate { side ->
            val team = side.obj("team")
            team?.s("id") to team?.s("abbreviation")?.ifBlank { team.s("displayName") }
        }
        return comp.list("details").mapNotNull { play ->
            if (play.s("scoringPlay") != "true" || play.s("shootout") == "true") return@mapNotNull null
            val player = play.list("athletesInvolved").firstOrNull()?.s("displayName")
                ?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val note = when {
                play.s("ownGoal") == "true" -> "(OG)"
                play.s("penaltyKick") == "true" -> "(pen)"
                else -> ""
            }
            listOfNotNull(play.obj("clock")?.s("displayValue"), teams[play.obj("team")?.s("id")],
                player, note).filter { it.isNotBlank() }.joinToString("  ")
        }
    }

    internal fun parseEspnEvent(o: JsonObject, fallbackLeague: String, slug: String = ""): SportEvent? {
        val rawDate = o.s("date")
        val t = runCatching { espnIsoShort.parse(rawDate)!!.time }.getOrNull()
            ?: runCatching { iso.parse(rawDate.take(19))!!.time }.getOrNull()
            ?: return null

        val comp = o.list("competitions").firstOrNull() ?: return null
        val competitors = comp.list("competitors")
        val homeComp = competitors.firstOrNull { it.s("homeAway") == "home" } ?: competitors.getOrNull(0) ?: return null
        val awayComp = competitors.firstOrNull { it.s("homeAway") == "away" } ?: competitors.getOrNull(1) ?: return null

        val homeName = homeComp.obj("team")?.s("displayName").orEmpty()
            .ifBlank { homeComp.obj("team")?.s("shortDisplayName").orEmpty() }
        val awayName = awayComp.obj("team")?.s("displayName").orEmpty()
            .ifBlank { awayComp.obj("team")?.s("shortDisplayName").orEmpty() }
        if (homeName.isBlank() || awayName.isBlank()) return null

        val statusObj = comp.obj("status") ?: o.obj("status")
        val statusType = statusObj?.obj("type")
        val state = statusType?.s("state").orEmpty() // "pre", "in", "post"
        val shortDetail = statusType?.s("shortDetail").orEmpty()
        if (statusType?.s("name") in listOf("STATUS_POSTPONED", "STATUS_CANCELED", "STATUS_ABANDONED")) return null

        fun scoreOf(c:JsonObject):String {
            val raw=c.s("score").ifBlank { c.obj("score")?.s("displayValue").orEmpty().ifBlank { c.obj("score")?.s("value").orEmpty() } }
            return raw.toDoubleOrNull()?.takeIf { it.isFinite() && it>=0 && it==it.toInt().toDouble() }?.toInt()?.toString().orEmpty()
        }
        val homeScore = scoreOf(homeComp)
        val awayScore = scoreOf(awayComp)
        val scoreText = if ((state == "in" || state == "post") && homeScore.isNotBlank() && awayScore.isNotBlank()) {
            "$homeScore - $awayScore"
        } else ""
        val liveStatusText = when (state) {
            "in" -> shortDetail.ifBlank { "LIVE" }
            "post" -> shortDetail.ifBlank { "FT" }
            else -> ""
        }

        val leagueName = o.obj("league")?.s("name").orEmpty().ifBlank { fallbackLeague }
        fun badge(side: JsonObject): String? {
            val team = side.obj("team") ?: return null
            return team.s("logo").ifBlank { team.list("logos").firstOrNull()?.s("href").orEmpty() }
        }
        val eventId = o.s("id").ifBlank { "$homeName-$awayName-$t" }

        return SportEvent(
            id = "espn:$eventId",
            home = homeName,
            away = awayName,
            title = "$homeName v $awayName",
            league = leagueName,
            kind = "football",
            start = t,
            homeBadge = badge(homeComp), awayBadge = badge(awayComp),
            homeColour = homeComp.obj("team")?.s("color"), awayColour = awayComp.obj("team")?.s("color"),
            venue = comp.obj("venue")?.s("fullName"),
            score = scoreText, scorers = goals(comp),
            liveStatus = liveStatusText, phase = state, leagueSlug = slug.ifBlank { o.obj("league")?.s("slug").orEmpty() }
        )
    }

    @Synchronized
    fun refresh(ctx: Context, force: Boolean) {
        ensureTeamsLoaded(ctx)
        if (!::file.isInitialized) {
            file = File(ctx.filesDir, "sports_v3.json")
            if (file.exists()) {
                runCatching {
                    events = gson.fromJson(file.readText(), Array<SportEvent>::class.java)
                        ?.filterNotNull()?.map { cached ->
                            SportEvent(
                                cached.id.orEmpty(), cached.home.orEmpty(), cached.away.orEmpty(),
                                cached.title.orEmpty(), cached.league.orEmpty(), cached.kind.orEmpty(),
                                cached.start, cached.score.orEmpty(), cached.liveStatus.orEmpty(), cached.phase.orEmpty(), cached.leagueSlug.orEmpty(), cached.homeBadge, cached.awayBadge, cached.homeColour, cached.awayColour, cached.venue, cached.scorers
                            )
                        }?.filter { it.id.isNotBlank() && it.title.isNotBlank() }.orEmpty()
                    updated = file.lastModified()
                }
            }
        }
        // Cache for 15 minutes (instead of 3 hours) so live scores stay fresh
        if (!force && events.isNotEmpty() && System.currentTimeMillis()-updated < FootballData.interval(ctx) && FootballData.mode(ctx)=="Automatic" && !FootballData.usesApi(ctx)) { status="${events.size} cached events"; return }

        val out = LinkedHashMap<String, SportEvent>()
        val failed = mutableListOf<String>()

        fun addEvent(ev: SportEvent) {
            // Deduplicate across competitions/sources by normalized teams + kickoff day
            val dayBucket = ev.start / (12 * 3600000L)
            val key = "${normalizeTeam(ev.home)}|${normalizeTeam(ev.away)}|$dayBucket"
            val existing = out[key]
            if (existing == null || (ev.score.isNotBlank() && existing.score.isBlank())) {
                out[key] = ev
            }
        }

        fun attempt(name: String, block: () -> Unit) {
            try {
                block()
            } catch (e: Exception) {
                failed += name
            }
        }

        // Fetch window: yesterday through +21 days so recent scores, live matches, and multi-week fixtures all appear
        val windows=listOf(-14 to -7,-7 to 0,0 to 7,7 to 14,14 to 21).map { (a,b) -> val base=System.currentTimeMillis(); espnDateRange.format(java.util.Date(base+a*86400000L))+"-"+espnDateRange.format(java.util.Date(base+b*86400000L)) }

        // 1. Primary Football Source: ESPN public scoreboard across PL, Championship, League One, Cups & UEFA
        espnLeagues.forEach { (slug, leagueName) ->
            attempt(leagueName) {
                scheduleWindow(ctx,slug,System.currentTimeMillis(),force).first.forEach { ev ->
                    addEvent(ev)
                }
            }
        }

        // 2. UFC via TheSportsDB
        attempt("UFC") {
            ufcSchedule().forEach(::addEvent)
        }

        // 3. Fallback per-team lookup via TheSportsDB if ESPN missed any tracked team
        if (FootballData.fallback(ctx)) myTeams.forEach { team ->
            val hasTeamEvents = out.values.any { teamMatches(it.home, team) || teamMatches(it.away, team) }
            if (!hasTeamEvents) {
                val id = tsdbTeamIds.entries.firstOrNull { it.key.equals(team, true) }?.value
                if (id != null) {
                    attempt("$team fallback") {
                        tsdbApi("eventsnext.php?id=$id").list("events").forEach { raw ->
                            parseTsdb(raw, "football")?.let(::addEvent)
                        }
                    }
                }
            }
        }

        val now = System.currentTimeMillis()
        val list = out.values
            .filter { it.start > now - 15 * 86400000L }
            .sortedBy { it.start }

        if (list.isNotEmpty()) {
            events = list
            updated = now
            runCatching { file.writeText(gson.toJson(list)) }
        }
        status = (if (list.isEmpty()) "No events found" else "${events.size} events") +
            if (failed.isEmpty()) "" else " · partial: ${failed.joinToString()}"
    }

    private val guideChannels = java.util.concurrent.ConcurrentHashMap<String, List<Channel>>()
    private val guideEnd = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val guideText = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun loadTeams(ctx:Context) { ensureTeamsLoaded(ctx) }
    fun forTeam(e:SportEvent,team:String):Boolean = teamMatches(e.home,team)||teamMatches(e.away,team)
    fun finished(e:SportEvent,now:Long):Boolean = e.phase=="post" || e.liveStatus=="FT" || (e.phase!="in" && now>=end(e))
    fun liveNow(e:SportEvent,now:Long):Boolean = !finished(e,now) && (e.phase=="in" || now in e.start until end(e))
    fun pastListing(e:SportEvent,now:Long):Boolean {
        if(finished(e,now)) return true
        if(replay.containsMatchIn(e.title)) return true
        if(channelsOf(e)!=null) {
            val description=guideText[e.id] ?: e.title
            val old=(events+fixtureHistory).filter { it.kind=="football" && fixtureMatch(it,description) }.minByOrNull { kotlin.math.abs(it.start-e.start) }
            if(old!=null && finished(old,now) && e.start-old.start>90*60000L) return true
            // Football fixture-like broadcasts with no matching real kick-off are not verified live events.
            if (e.matchId?.startsWith("api:")==true && e.phase=="in") return false
            if(Regex("(?i)champions league|premier league|league one|championship|matchday|week [0-9]+").containsMatchIn(description) && Regex("""(?i)\s(v|vs\.?|versus)\s""").containsMatchIn(e.title) && old==null) return true
            // A football listing without a corresponding kickoff is not a verified live fixture.
            if(Regex("""(?i)\\b(premier league|champions league|championship|league one|fa cup|europa league)\\b""").containsMatchIn(e.title) && (old==null || kotlin.math.abs(old.start-e.start)>90*60000L)) return true
        }
        return false
    }
    /** Wider date window for fixtures, independent of IPTV listings and Events cache. */
    private fun scoreboardWindow(slug:String,name:String,past:Int,future:Int):List<SportEvent> {
        val cal=Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.add(Calendar.DAY_OF_YEAR,-past)
        val rows=ArrayList<SportEvent>()
        var successful=0
        var remaining=past+future+1
        while(remaining>0) {
            val count=minOf(7,remaining)
            val start=espnDateRange.format(cal.time)
            cal.add(Calendar.DAY_OF_YEAR,count-1)
            val end=espnDateRange.format(cal.time)
            val json=runCatching{fetchJson("https://site.api.espn.com/apis/site/v2/sports/soccer/$slug/scoreboard?dates=$start-$end&limit=100")}.getOrNull()
            if(json!=null) { successful++; rows.addAll(json.list("events").mapNotNull { parseEspnEvent(it,name,slug) }) }
            cal.add(Calendar.DAY_OF_YEAR,1)
            remaining-=count
        }
        check(successful>0){"No scoreboard windows available"}
        return dedupeFixtures(rows)
    }
    fun dedupeFixtures(rows:List<SportEvent>):List<SportEvent> {
        val out=mutableListOf<SportEvent>()
        for(e in rows.sortedWith(compareByDescending<SportEvent>{it.id.startsWith("espn:")}.thenByDescending{it.score.isNotBlank()})) {
            if(out.none{it.id==e.id || (it.home.equals(e.home,true) && it.away.equals(e.away,true) && kotlin.math.abs(it.start-e.start)<3*3600000L)}) out.add(e)
        }
        return out.sortedBy{it.start}
    }
    val fixtureCompetitions = linkedMapOf("eng.1" to "Premier League","eng.3" to "League One","eng.2" to "Championship","uefa.champions" to "Champions League","uefa.europa" to "Europa League")
    val homeLeagues = espnLeagues + mapOf("esp.1" to "La Liga", "ger.1" to "Bundesliga", "sco.1" to "Scottish Premiership")
    private val homeCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<SportEvent>>>()
    private fun secondary(slug: String, start: Long, end: Long): List<SportEvent> {
            val league = homeLeagues.getValue(slug)
            val backupId = leagueIds[league] ?: mapOf("esp.1" to "4335", "ger.1" to "4331",
                "sco.1" to "4330", "uefa.champions" to "4480", "uefa.europa" to "4481",
                "eng.fa" to "4482", "eng.league_cup" to "4570")[slug]
            return if (backupId == null) emptyList() else runCatching {
                tsdbApi("eventsnextleague.php?id=$backupId").list("events").mapNotNull {
                    parseTsdb(it, "football")?.copy(leagueSlug = slug, league = league)
                }.filter { it.start in start..end }
            }.onFailure {
                FixtureLog.add(FixtureTrace(league, "TheSportsDB backup", FixtureLog.failure(it), true))
            }.getOrDefault(emptyList())
    }
    fun resetSchedules() {
        homeCache.clear()
        competitionCache.clear()
        events = emptyList()
        updated = 0L
    }
    internal fun overlayLive(live: List<SportEvent>, scheduled: List<SportEvent>): List<SportEvent> {
        if (live.isEmpty()) return scheduled
        return live + scheduled.filterNot { other ->
            other.kind=="football" && live.any { match ->
                match.id==other.id || (kotlin.math.abs(match.start-other.start)<3600000L &&
                    teamMatches(match.home,other.home) && teamMatches(match.away,other.away))
            }
        }
    }

    fun homeFixtures(ctx: Context, slug: String, now: Long, force: Boolean): Pair<List<SportEvent>, Boolean> {
        val live = if (FootballData.usesApi(ctx)) FootballData.live(ctx).orEmpty().filter { it.leagueSlug==slug } else emptyList()
        val (fixtures,complete) = scheduleWindow(ctx,slug,now,force)
        return overlayLive(live,fixtures) to complete
    }

    private fun scheduleWindow(ctx: Context, slug: String, now: Long, force: Boolean): Pair<List<SportEvent>, Boolean> {
        val league = homeLeagues.getValue(slug)
        val fallback = FootballData.fallback(ctx)
        if (FootballData.usesApi(ctx)) {
            val api = FootballData.schedule(ctx,slug,force)
            val window = api.orEmpty().filter { it.start in (now-10800000L)..(now+14*86400000L) }
            if (window.isNotEmpty() || !fallback) return window to (api != null)
            FixtureLog.add(FixtureTrace(league,"Schedule fallback to ESPN",
                if (api == null) "API-Football schedule unavailable · See API-Football log" else "No API-Football fixtures in this window",false))
        } else if (FootballData.mode(ctx) == "TheSportsDB") {
            val rows = secondary(slug,now-10800000L,now+14*86400000L)
            if (rows.isNotEmpty() || !fallback) return rows to rows.isNotEmpty()
        }
        val old = homeCache[slug]
        if (!force && old != null && now - old.first < FootballData.interval(ctx)) {
            FixtureLog.add(FixtureTrace(league, "Local cache", "${old.second.size} fixtures · ${(now-old.first)/1000}s old", false))
            return old.second to true
        }
        val start = now - 3 * 3600000L
        val end = now + 14 * 86400000L
        val months = listOf(start, end).map { espnDateRange.format(java.util.Date(it)).take(6) }.distinct()
        val url = "https://site.api.espn.com/apis/site/v2/sports/soccer/$slug/scoreboard"
        // ESPN soccer accepts YYYYMM even where the date range endpoint returns HTTP 400.
        val disk = File(ctx.cacheDir, "football_$slug.json")
        var refused = false
        fun read(endpoint: String): List<SportEvent>? {
            if (refused) return null
            val request = FixtureLog.request(endpoint)
            val started = System.nanoTime()
            var status = "No HTTP response"
            var connection: HttpURLConnection? = null
            fun record(summary: String, failed: Boolean) {
                val elapsed = (System.nanoTime() - started) / 1_000_000
                FixtureLog.add(FixtureTrace(league, request, "$status · ${elapsed}ms · $summary", failed))
            }
            try {
                val c = URL(endpoint).openConnection() as HttpURLConnection
                connection = c
                c.connectTimeout = 10000
                c.readTimeout = 15000
                c.useCaches = false
                c.setRequestProperty("Accept", "application/json")
                c.setRequestProperty("User-Agent", "ThirksIPTV/1.0 (Android)")
                val code = c.responseCode
                status = "HTTP $code"
                if (code !in 200..299) {
                    refused = code == 403
                    record("Scoreboard request rejected", true)
                    return null
                }
                // Decode one event at a time to bound peak memory on Fire TV.
                var received = 0
                var parsed = 0
                var found = false
                val upcoming = mutableListOf<SportEvent>()
                com.google.gson.stream.JsonReader(c.inputStream.bufferedReader()).use { reader ->
                    reader.beginObject()
                    while (reader.hasNext()) {
                        if (reader.nextName() != "events") {
                            reader.skipValue()
                            continue
                        }
                        found = true
                        reader.beginArray()
                        while (reader.hasNext()) {
                            val event = JsonParser.parseReader(reader)
                            received++
                            val fixture = runCatching { parseEspnEvent(event.asJsonObject, league, slug) }.getOrNull() ?: continue
                            parsed++
                            if (fixture.start in start..end) upcoming.add(fixture)
                        }
                        reader.endArray()
                    }
                    reader.endObject()
                }
                val invalid = !found || (received > 0 && parsed == 0)
                val sample = upcoming.firstOrNull()?.let { " · " + it.title.take(70) }.orEmpty()
                record(if (!found) "Missing events array" else "$received events · $parsed parsed · ${upcoming.size} in window$sample", invalid)
                return if (invalid) null else upcoming
            } catch (error: Exception) {
                record(FixtureLog.failure(error), true)
                return null
            } finally {
                connection?.disconnect()
            }
        }
        var complete = true
        val rows = months.flatMap { month ->
            val normal = "$url?dates=$month"
            val alternate = "$normal&limit=500"
            val result = read(if (force) alternate else normal) ?: read(if (force) normal else alternate)
            if (result == null) {
                complete = false
                emptyList()
            } else result
        }
        val fixtures = if (complete) {
            homeCache[slug] = now to rows
            runCatching { disk.writeText(gson.toJson(rows)) }
            rows
        } else {
            val stamp = old?.first ?: disk.lastModified()
            val saved = old?.second ?: runCatching {
                gson.fromJson(disk.readText(), Array<SportEvent>::class.java).toList()
            }.getOrDefault(emptyList())
            val cached = saved.filter { it.start in start..end && !finished(it, now) }.map { it.copy(savedAt = stamp) }
            val backup = if (FootballData.fallback(ctx)) secondary(slug, start, end) else emptyList()
            FixtureLog.add(FixtureTrace(league, "Fallback", "${cached.size} saved · ${backup.size} from TheSportsDB", false))
            val fresh = read(url).orEmpty() + rows
            val combined = dedupeFixtures(fresh + cached)
            combined + backup.filterNot { other -> combined.any { match ->
                kotlin.math.abs(match.start - other.start) < 3 * 3600000L &&
                    teamMatches(match.home, other.home) && teamMatches(match.away, other.away)
            } }
        }
        return fixtures to complete
    }
    fun savedHomeFixtures(slug: String) = homeCache[slug]?.second ?: events.filter { it.leagueSlug == slug }

    private val competitionCache=java.util.concurrent.ConcurrentHashMap<String,Pair<Long,List<SportEvent>>>()
    @Synchronized fun competitionFixtures(slug:String,force:Boolean):List<SportEvent> {
        val name=fixtureCompetitions[slug] ?: return emptyList()
        val old=competitionCache[slug]
        if(!force && old!=null && System.currentTimeMillis()-old.first<15*60000L) return old.second
        val rows=runCatching{scoreboardWindow(slug,name,7,21)}.getOrElse{err->
            val fallback=events.filter{it.leagueSlug==slug || summarySlug(it)==slug}
            if(fallback.isEmpty()) throw err else return dedupeFixtures(fallback)
        }
        competitionCache[slug]=System.currentTimeMillis() to rows
        return rows
    }
    @Volatile private var fixtureHistory:List<SportEvent> = emptyList()
    private val fixtureMemory=java.util.concurrent.ConcurrentHashMap<String,List<SportEvent>>()
    private fun fixtureKey(team:String)=team.trim().lowercase(Locale.ROOT)
    private fun fixtureFile(ctx:Context,team:String)=File(ctx.filesDir,"fixtures_v4_"+fixtureKey(team).hashCode()+".json")
    fun cachedFixtures(ctx:Context,team:String):List<SportEvent> {
        return fixtureMemory[fixtureKey(team)] ?: runCatching {
            gson.fromJson(fixtureFile(ctx,team).takeIf{it.exists()}?.readText() ?: File(ctx.filesDir,"fixtures_v3_"+fixtureKey(team).hashCode()+".json").readText(),Array<SportEvent>::class.java).filterNotNull().map { it.copy(phase=it.phase.orEmpty(),leagueSlug=it.leagueSlug.orEmpty()) }
        }.getOrDefault(emptyList()).also { if(it.isNotEmpty()) fixtureMemory[fixtureKey(team)]=it }
    }
    fun fixtureCacheExists(ctx:Context,team:String)=fixtureFile(ctx,team).let{it.exists() && System.currentTimeMillis()-it.lastModified()<6*3600000L}
    private val espnTeamIds=mapOf("Manchester United" to "360")
    private fun resolveTeamId(team:String):String? {
        espnTeamIds.entries.firstOrNull { it.key.equals(team,true) }?.let { return it.value }
        for(slug in (espnLeagues.keys+listOf("esp.1","ger.1","sco.1","ita.1","fra.1")).distinct()) {
            val hit=runCatching {
                fetchJson("https://site.api.espn.com/apis/site/v2/sports/soccer/$slug/teams?limit=100").list("sports").flatMap { it.list("leagues") }.flatMap { it.list("teams") }.mapNotNull { it.obj("team") }.firstOrNull { teamMatches(it.s("displayName"),team) }
            }.getOrNull()
            if(hit!=null && hit.s("id").isNotBlank()) return hit.s("id")
        }
        return null
    }
    /** Team schedule plus separate historical and future scoreboard windows as fallback. */
    @Synchronized fun teamFixtures(ctx:Context,team:String,force:Boolean):List<SportEvent> {
        val cache=fixtureFile(ctx,team)
        val old=cachedFixtures(ctx,team)
        if(!force && fixtureCacheExists(ctx,team)) return old
        val now=System.currentTimeMillis()
        val rows=ArrayList<SportEvent>()
        var successful=false
        val id=resolveTeamId(team)
        if(id!=null) {
            runCatching {
                val root=fetchJson("https://site.api.espn.com/apis/site/v2/sports/soccer/all/teams/$id/schedule")
                val found=root.list("events").mapNotNull { parseEspnEvent(it,it.obj("league")?.s("name").orEmpty()) }.filter { forTeam(it,team) }
                if(found.isNotEmpty()) { rows.addAll(found); successful=true }
            }
        }
        if(rows.count { finished(it,now) }<5 || rows.count { it.start>=now }<3) {
            val leagues=espnLeagues+mapOf("esp.1" to "La Liga","ger.1" to "Bundesliga","sco.1" to "Scottish Premiership")
            for((slug,name) in leagues) for(window in listOf(-14 to 0,-30 to -14,-60 to -30,0 to 14,14 to 28,28 to 42)) {
                if(window.second<=0 && rows.distinctBy{it.id}.count{finished(it,now)}>=5) continue
                if(window.first>=0 && rows.distinctBy{it.id}.count{it.start>=now}>=5) continue
                runCatching {
                    val from=espnDateRange.format(java.util.Date(now+window.first*86400000L))
                    val to=espnDateRange.format(java.util.Date(now+window.second*86400000L))
                    val found=fetchJson("https://site.api.espn.com/apis/site/v2/sports/soccer/$slug/scoreboard?dates=$from-$to&limit=100").list("events").mapNotNull { parseEspnEvent(it,name,slug) }.filter { forTeam(it,team) }
                    if(found.isNotEmpty()) { rows.addAll(found);successful=true }
                }
            }
        }
        if(rows.none { it.start<now }) tsdbTeamIds.entries.firstOrNull { it.key.equals(team,true) }?.value?.let { tid ->
            runCatching { tsdbApi("eventslast.php?id=$tid").list("results").mapNotNull { parseTsdb(it,"football") }.filter { forTeam(it,team) }.let { rows.addAll(it); if(it.isNotEmpty()) successful=true } }
        }
        val result=(rows+events.filter { forTeam(it,team) }+old).groupBy { it.id }.values.map { versions -> versions.first().let { newest -> versions.firstOrNull { it.score.isNotBlank() }?.let { scored -> newest.copy(score=scored.score,leagueSlug=newest.leagueSlug.ifBlank { scored.leagueSlug }) } ?: newest } }.filter { it.start in (now-60*86400000L)..(now+42*86400000L) }.sortedBy { it.start }
        val enriched=dedupeFixtures(result).map { e -> if(e.score.isBlank() && finished(e,now)) matchDetails(ctx,e)?.score?.takeIf { it.isNotBlank() }?.let { e.copy(score=it) } ?: e else e }
        fixtureMemory[fixtureKey(team)]=enriched
        if(successful) runCatching { cache.writeText(gson.toJson(enriched)) }
        return enriched
    }
    data class MatchDetails(val score:String,val incidents:List<String>,val lineups:List<String>, val phase:String?=null, val status:String?=null, val goals:List<String>?=null, val centre:MatchCentreData?=null)
    private val detailCache=java.util.concurrent.ConcurrentHashMap<String,MatchDetails>()
    private fun summarySlug(e:SportEvent):String {
        if(e.leagueSlug.isNotBlank() && e.leagueSlug.matches(Regex("[a-zA-Z0-9._-]+"))) return e.leagueSlug
        val name=e.league.lowercase(Locale.ROOT)
        return when {
            "champions league" in name -> "uefa.champions"
            "europa league" in name -> "uefa.europa"
            "premier league" in name -> "eng.1"
            "championship" in name -> "eng.2"
            "league one" in name || "league 1" in name -> "eng.3"
            "efl trophy" in name -> "eng.trophy"
            "fa cup" in name -> "eng.fa"
            "carabao" in name || "league cup" in name -> "eng.league_cup"
            else -> "all"
        }
    }
    internal fun parseMatchSummary(e: SportEvent, root: JsonObject): MatchDetails {
        val comp=root.obj("header")?.list("competitions")?.firstOrNull()
        fun score(c:JsonObject?):String {
            val raw=c?.s("score").orEmpty().ifBlank { c?.obj("score")?.s("displayValue").orEmpty().ifBlank { c?.obj("score")?.s("value").orEmpty() } }
            return raw.toDoubleOrNull()?.takeIf { it>=0 && it==it.toInt().toDouble() }?.toInt()?.toString().orEmpty()
        }
        val home=score(comp?.list("competitors")?.firstOrNull { it.s("homeAway")=="home" })
        val away=score(comp?.list("competitors")?.firstOrNull { it.s("homeAway")=="away" })
        val state = comp?.obj("status")?.obj("type")
        val phase = state?.s("state").orEmpty()
        val result=if(home.isNotBlank() && away.isNotBlank() && (phase == "in" || phase == "post" || finished(e,System.currentTimeMillis()))) "$home - $away" else e.score
        val incidents=(root.list("keyEvents")+root.list("plays")+root.list("commentary")+comp?.list("details").orEmpty()).mapNotNull { item ->
            val type=item.obj("type")?.s("text").orEmpty().ifBlank { item.obj("type")?.s("name").orEmpty() }.ifBlank { item.s("type") }.ifBlank { when { item.s("redCard")=="true"->"Red card";item.s("yellowCard")=="true"->"Yellow card";item.s("scoringPlay")=="true"->"Goal";else->"" } }
            val raw=item.s("text").ifBlank { item.s("shortText") }
            val clock=item.obj("clock")?.s("displayValue").orEmpty()
            val people=item.list("athletesInvolved").map { it.s("displayName") }.filter { it.isNotBlank() }.ifEmpty { item.list("participants").mapNotNull { it.obj("athlete")?.s("displayName")?.takeIf { n->n.isNotBlank() } } }
            if(!Regex("(?i)goal|assist|yellow|red card|substitut|penalty").containsMatchIn(type+" "+raw)) null
            else listOf(clock,type,raw.ifBlank { people.joinToString(" · ") }).filter { it.isNotBlank() }.joinToString("  ")
        }.distinct().take(100)
        val lineups=(root.list("rosters").ifEmpty{root.obj("boxscore")?.list("players").orEmpty()}).flatMap { roster ->
            val title=roster.obj("team")?.s("displayName").orEmpty()
            val players=roster.list("roster").ifEmpty { roster.list("athletes") }.ifEmpty { roster.list("players") }
            val names=players.mapNotNull { player ->
                val person=player.obj("athlete") ?: player
                val name=person.s("displayName").ifBlank { person.s("fullName") }
                if(name.isBlank()) null else listOf(player.s("jersey").ifBlank { person.s("jersey") },name,player.obj("position")?.s("abbreviation").orEmpty(),when(player.s("starter")) {"true"->"Starting XI";"false"->"Substitute";else->""}).filter { it.isNotBlank() }.joinToString(" · ")
            }
            if(names.isEmpty()) emptyList() else listOf(title)+names
        }
        return MatchDetails(result, incidents, lineups, phase, state?.s("shortDetail"), comp?.let { goals(it) })
    }
    fun liveMatch(ctx: Context, event: SportEvent, force: Boolean): Pair<SportEvent, MatchDetails?> {
        val e = event.matchId?.let { event.copy(id=it,matchId=null) } ?: event
        FootballData.match(ctx,e,force)?.let { return it }
        if (!FootballData.fallback(ctx) && FootballData.mode(ctx) != "ESPN") return e to null
        val resolved = if (e.id.startsWith("espn:")) e else {
            val slug = summarySlug(e)
            val date = espnDateRange.format(java.util.Date(e.start))
            if (slug == "all") return e to null
            runCatching {
                fetchJson("https://site.api.espn.com/apis/site/v2/sports/soccer/$slug/scoreboard?dates=$date")
                    .list("events").mapNotNull { parseEspnEvent(it,e.league,slug) }
                    .firstOrNull { kotlin.math.abs(it.start-e.start)<3600000L && teamMatches(it.home,e.home) && teamMatches(it.away,e.away) }
            }.getOrNull() ?: return e to null
        }
        val details = matchDetails(ctx,resolved,force)
        return resolved.copy(score=details?.score?.ifBlank { resolved.score } ?: resolved.score,
            phase=details?.phase?.ifBlank { resolved.phase } ?: resolved.phase,
            liveStatus=details?.status?.ifBlank { resolved.liveStatus } ?: resolved.liveStatus,
            scorers=details?.goals?.ifEmpty { resolved.scorers.orEmpty() } ?: resolved.scorers) to details
    }
    fun matchDetails(ctx:Context,e:SportEvent,force:Boolean=false):MatchDetails? {
        val group = "Match details · " + e.home + " v " + e.away
        fun log(request: String, response: String, failed: Boolean = false) {
            FixtureLog.add(FixtureTrace(group, request, response, failed))
        }
        val id=e.id.removePrefix("espn:")
        if (!e.id.startsWith("espn:") || !id.all { it.isDigit() } || id.isBlank()) {
            log("Match lookup", "No ESPN match ID for this fixture", true)
            return null
        }
        val cache=File(ctx.cacheDir,"match_v2_$id.json")
        val old=detailCache[id] ?: runCatching { gson.fromJson(cache.readText(),MatchDetails::class.java) }.getOrNull()
        if (!force && old != null && old.incidents.isNotEmpty() && old.lineups.isNotEmpty() &&
            cache.exists() && System.currentTimeMillis()-cache.lastModified()<86400000L && finished(e,System.currentTimeMillis())) {
            log("Cache · $id", "${old.incidents.size} incidents · ${old.lineups.size} line-up rows")
            return old
        }
        fun summary(kind: String): JsonObject? {
            val endpoint = "https://site.api.espn.com/apis/site/v2/sports/soccer/$kind/summary?event=$id"
            val request = FixtureLog.request(endpoint)
            val start = System.nanoTime()
            var status = "No HTTP response"
            var connection: HttpURLConnection? = null
            try {
                val c = URL(endpoint).openConnection() as HttpURLConnection
                connection = c
                c.connectTimeout = 10000
                c.readTimeout = 15000
                c.useCaches = false
                c.setRequestProperty("User-Agent", "ThirksIPTV/1.0 (Android)")
                val code = c.responseCode
                status = "HTTP $code"
                if (code !in 200..299) {
                    log(request, "$status · ${(System.nanoTime()-start)/1000000}ms", true)
                    return null
                }
                val root = JsonObject()
                com.google.gson.stream.JsonReader(c.inputStream.bufferedReader()).use { reader ->
                    reader.beginObject()
                    while (reader.hasNext()) {
                        val field = reader.nextName()
                        when (field) {
                            "header", "keyEvents", "plays", "commentary", "rosters", "boxscore" ->
                                root.add(field, JsonParser.parseReader(reader))
                            else -> reader.skipValue()
                        }
                    }
                    reader.endObject()
                }
                val counts = listOf("keyEvents", "plays", "commentary", "rosters").joinToString(" · ") {
                    "$it ${root.list(it).size}"
                }
                log(request, "$status · ${(System.nanoTime()-start)/1000000}ms · $counts", root.entrySet().isEmpty())
                return root
            } catch (error: Exception) {
                log(request, "$status · ${(System.nanoTime()-start)/1000000}ms · " + FixtureLog.failure(error), true)
                return null
            } finally { connection?.disconnect() }
        }
        fun attempt(kind: String) = summary(kind)?.let {
            runCatching { parseMatchSummary(e, it) }.onFailure { error ->
                log("Parse $kind · $id", FixtureLog.failure(error), true)
            }.getOrNull()
        }
        val slug = summarySlug(e)
        val first = attempt(slug)
        val second = if (slug != "all" && (first == null || first.incidents.isEmpty() || first.lineups.isEmpty()))
            attempt("all") else null
        if (first == null && second == null) {
            log("Match lookup · $id", if (old == null) "No available response" else "Using saved details", true)
            return old
        }
        val incidents = first?.incidents.orEmpty().ifEmpty { second?.incidents.orEmpty() }
        val lineups = first?.lineups.orEmpty().ifEmpty { second?.lineups.orEmpty() }
        val result = MatchDetails(first?.score.orEmpty().ifBlank { second?.score.orEmpty() }.ifBlank { old?.score.orEmpty() },
            incidents.ifEmpty { old?.incidents.orEmpty() }, lineups.ifEmpty { old?.lineups.orEmpty() }, first?.phase ?: second?.phase, first?.status ?: second?.status, first?.goals ?: second?.goals)
        val incomplete = incidents.isEmpty() || lineups.isEmpty()
        log("Parsed · $id", "${incidents.size} incidents · ${lineups.size} line-up rows" +
            if (incomplete && old != null) " · retained available saved data" else "", incomplete)
        if (incidents.isNotEmpty() || lineups.isNotEmpty()) {
            detailCache[id] = result
            if (!incomplete || old == null) runCatching { cache.writeText(gson.toJson(result)) }
        }
        return result
    }
    fun channelsOf(e: SportEvent): List<Channel>? = guideChannels[e.id]
    fun end(e: SportEvent) = guideEnd[e.id] ?: (e.start + duration(e))

    private fun normalizeTeam(raw: String): String {
        return raw.lowercase(Locale.ROOT)
            .replace(Regex("""\b(a?fc|cf|sc|rovers|wanderers|hotspur|albion|city|town|united|utd)\b"""), "")
            .replace(Regex("[^a-z0-9]"), "")
            .trim()
    }

    private fun teamMatches(candidate: String, target: String): Boolean {
        if (candidate.isBlank() || target.isBlank()) return false
        if (candidate.equals(target, ignoreCase = true)) return true
        val candVars = variants(candidate)
        val targVars = variants(target)
        return candVars.any { cv -> targVars.any { tv -> cv == tv || (cv.length >= 5 && tv.contains(cv)) || (tv.length >= 5 && cv.contains(tv)) } }
    }

    fun isMine(e: SportEvent): Boolean = myTeams.any { t ->
        teamMatches(e.home, t) ||
            teamMatches(e.away, t) ||
            variants(t).any { v -> e.title.lowercase(Locale.ROOT).contains(v) }
    }

    fun matches(e: SportEvent, f: String): Boolean {
        val t = (e.league + " " + e.title + " " + (guideText[e.id] ?: "")).lowercase(Locale.ROOT)
        return when (f) {
            "My teams" -> isMine(e)
            "Premier League" -> t.contains("premier league")
            "Championship" -> t.contains("championship")
            "Champions League" -> t.contains("champions league")
            "UFC" -> e.kind == "ufc" || t.contains("ufc")
            "Boxing" -> e.kind == "boxing" || t.contains("boxing")
            else -> true
        }
    }

    private val sportChan = Regex("""(?i)sport|espn|eurosport|tnt|\bbt\b|\bsky\b|dazn|premier|ppv|box office|viaplay|nba|nfl|nhl|mlb|\bf1\b|cricket|rugby|golf|tennis|ufc|fight|boxing|bein|supersport|setanta|mutv|motorsport|racing|football|soccer""")
    private val notSport = Regex("(?i)cinema|movie|film|kids|news|drama|series|documentar")
    private val eventTitle = Regex("""(?i)(\sv\s|\svs\.?\s|\sversus\s|\bufc\b|\bboxing\b|fight night|grand prix|^live\b|\blive:)""")

    /** Sports listings found in your own guide for the next 48 hours, merged across channels. Needs the EPG loaded. */
    fun guide(live: List<Channel>): List<SportEvent> {
        val now = System.currentTimeMillis()
        val horizon = now + 48 * 3600000L
        val found = HashMap<String, MutableList<Channel>>()
        val info = HashMap<String, Pair<Prog, String>>()
        for (c in live) {
            val tag = c.group + " " + c.name
            if (!sportChan.containsMatchIn(tag) || notSport.containsMatchIn(tag)) continue
            for (p in Epg.forChannel(c)) {
                if (p.stop <= now || p.start >= horizon || !eventTitle.containsMatchIn(p.title)) continue
                val key = p.title.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9 ]"), "").trim() + "|" + p.start / 600000L
                found.getOrPut(key) { ArrayList() }.add(c)
                info.putIfAbsent(key, p to c.group)
            }
        }
        return found.map { (k, chs) ->
            val (p, grp) = info.getValue(k)
            val id = "g:" + k.hashCode()
            guideChannels[id] = chs.distinctBy { it.streamId.ifBlank { it.name } }
            guideEnd[id] = p.stop
            guideText[id] = p.title + " " + p.desc
            SportEvent(id, "", "", p.title, grp, "guide", p.start)
        }.sortedBy { it.start }
    }

    private fun matchText(raw:String):String = java.text.Normalizer.normalize(raw,java.text.Normalizer.Form.NFKD).lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+")," ").trim()
    private fun hasTeam(text:String,team:String):Boolean {
        val hay=" "+matchText(text)+" "
        return variants(team).any { v -> val needle=matchText(v); needle.length>=3 && hay.contains(" "+needle+" ") }
    }
    private fun fixtureMatch(e:SportEvent,text:String):Boolean {
        if (e.kind=="ufc") {
            val number=Regex("""(?i)\bUFC\s+([0-9]+)\b""").find(e.league)?.groupValues?.get(1)
            if (number!=null && Regex("""(?i)\bUFC\s+$number\b""").containsMatchIn(text)) return true
            if (e.home.isNotBlank() && e.away.isNotBlank() && hasTeam(text,e.home.substringAfterLast(' ')) && hasTeam(text,e.away.substringAfterLast(' '))) return true
        }
        return e.home.isNotBlank() && e.away.isNotBlank() && hasTeam(text,e.home) && hasTeam(text,e.away)
    }
    private val replay=Regex("""(?i)\b(highlights|replay|classic|archive|review|recap|repeat)\b""")

    /** Only associate scores with a guide listing if both sides and the time agree. */
    fun merge(api: List<SportEvent>, guide: List<SportEvent>): List<SportEvent> {
        val matched=HashSet<String>()
        val enriched=guide.map { ge ->
            val text=guideText[ge.id] ?: ge.title
            val hit=api.filter { a -> kotlin.math.abs(ge.start-a.start)<=90*60000L && fixtureMatch(a,text) && !replay.containsMatchIn(ge.title) }.minByOrNull { kotlin.math.abs(ge.start-it.start) }
            if(hit==null) ge else {
                matched.add(hit.id)
                ge.copy(matchId=hit.id,bouts=hit.bouts,homeBadge=hit.homeBadge,awayBadge=hit.awayBadge,leagueSlug=hit.leagueSlug,scorers=hit.scorers,home=hit.home,away=hit.away,league=hit.league.ifBlank{ge.league},score=hit.score,liveStatus=hit.liveStatus,kind=hit.kind,phase=hit.phase)
            }
        }
        return (enriched+api.filterNot{it.id in matched}).sortedBy{it.start}
    }

    fun display(e: SportEvent): String {
        val base = if (e.home.isNotBlank() && e.away.isNotBlank()) "${e.home} v ${e.away}" else e.title
        return if (e.score.isNotBlank()) "$base  [${e.score}]" else base
    }

    fun duration(e: SportEvent) = if (e.kind == "football") 2 * 3600000L else 5 * 3600000L

    private fun variants(team: String): List<String> {
        val b = team.lowercase(Locale.ROOT)
            .replace(Regex("""\b(a?fc)\b"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
        return listOf(
            b,
            b.replace("manchester", "man"),
            b.replace("united", "utd"),
            b.replace("manchester", "man").replace("united", "utd"),
            b.replace("tottenham hotspur", "spurs"),
            b.replace("wolverhampton wanderers", "wolves"),
            b.replace("newcastle united", "newcastle"),
            b.replace("west ham united", "west ham"),
            b.replace("sheffield united", "sheff utd"),
            b.replace("oxford united", "oxford")
        ).distinct().filter { it.length > 2 }
    }

    private val keywords = mapOf(
        "football" to Regex("(?i)premier league|champions league|championship|efl|sky sports (main event|premier|football|efl)|tnt sports|bt sport|prime video|amazon|mutv|football|soccer|viaplay|espn|dazn"),
        "ufc" to Regex("(?i)ufc|fight|dazn|box office|ppv|tnt sports|bt sport|espn|combat"),
        "boxing" to Regex("(?i)boxing|fight|dazn|box office|ppv|sky sports (box|main)|tnt sports|bt sport|espn|combat"),
        "guide" to Regex("(?i)sport|espn|sky|tnt|dazn|premier|football")
    )

    /** Guide matches require both teams; general sports channels are explicitly unverified. */
    fun channelsFor(e: SportEvent, live: List<Channel>): List<Pair<Channel, String>> {
        val from=e.start-90*60000L
        val to=e.start + if (e.kind=="ufc") 6*3600000L else 90*60000L
        val result=ArrayList<Triple<Channel,Int,String>>()
        val known=channelsOf(e).orEmpty().toSet()
        for(c in live) {
            if(c.url.isBlank() || c.name.trim().startsWith("#") || Regex("""^[\s#=*_\-]+$""").matches(c.name)) continue
            if(c in known) { result+=Triple(c,120,"Listed in provider guide"); continue }
            if(replay.containsMatchIn(c.name+" "+c.group)) continue
            val p=Epg.forChannel(c).filter { it.start in from..to && !replay.containsMatchIn(it.title) && fixtureMatch(e,it.title+" "+it.desc) }.minByOrNull { kotlin.math.abs(it.start-e.start) }
            if(p!=null) { result+=Triple(c,110,"Guide match: "+p.title.take(60)); continue }
            if(fixtureMatch(e,c.name)) result+=Triple(c,90,"Both teams in channel name • time unverified")
        }
        return result.sortedWith(compareByDescending<Triple<Channel,Int,String>>{it.second}.thenBy{it.first.name}).distinctBy{it.first.streamId.ifBlank{it.first.name}}.take(40).map{it.first to it.third}
    }

    // ---- League tables (Premier League, Championship, League One) ----
    private lateinit var tableFile: File
    @Volatile var tables: Map<String, List<Standing>> = emptyMap(); private set
    @Volatile var tablesUpdated = 0L; private set
    @Volatile var tablesStatus = "Not loaded"; private set
    private val leagueIds = linkedMapOf(
        "Premier League" to "4328",
        "Championship" to "4329",
        "League One" to "4396"
    )

    private fun JsonObject.i(k: String) = listOf(k, k.replaceFirstChar { it.uppercase() }).firstNotNullOfOrNull { key ->
        get(key)?.takeIf { it.isJsonPrimitive }?.asString?.toDoubleOrNull()?.toInt()
    }

    private fun parseTable(o: JsonObject): Standing? {
        val team = o.s("strTeam").ifBlank { o.s("name") }
        if (team.isBlank()) return null
        fun pick(vararg keys: String) = keys.firstNotNullOfOrNull { o.i(it) } ?: 0
        return Standing(
            pos = pick("intRank", "rank", "intStanding"),
            team = team,
            played = pick("intPlayed", "played"),
            win = pick("intWin", "win"),
            draw = pick("intDraw", "draw"),
            loss = pick("intLoss", "loss"),
            gd = pick("intGoalDifference", "goalsdifference", "goaldifference"),
            points = pick("intPoints", "total", "points"),
            badge = o.s("strBadge").ifBlank { o.s("strTeamBadge") }
        )
    }

    fun expectedTeams(name: String) = if (name == "Premier League") 20 else 24
    private fun espnTable(name: String): List<Standing> {
        val slug = when(name) { "Premier League" -> "eng.1"; "Championship" -> "eng.2"; else -> "eng.3" }
        val root = fetchJson("https://site.api.espn.com/apis/v2/sports/soccer/$slug/standings")
        return root.list("children").flatMap { child ->
            val standings = child.get("standings")?.takeIf { it.isJsonObject }?.asJsonObject ?: return@flatMap emptyList<Standing>()
            standings.list("entries").mapNotNull { entry ->
                val team = entry.get("team")?.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                val stats = entry.list("stats")
                fun stat(vararg keys: String): Int = stats.firstOrNull { it.s("name") in keys || it.s("type") in keys }?.s("value")?.toDoubleOrNull()?.toInt() ?: 0
                val title = team.s("displayName").ifBlank { team.s("name") }
                if (title.isBlank()) null else Standing(stat("rank"), title, stat("gamesPlayed"), stat("wins"), stat("ties","draws"), stat("losses"), stat("pointDifferential","goalDifference"), stat("points"), team.list("logos").firstOrNull()?.s("href").orEmpty())
            }
        }.distinctBy { it.team }.let { rows -> if(rows.all { it.pos > 0 }) rows.sortedBy { it.pos } else rows.sortedWith(compareByDescending<Standing> { it.points }.thenByDescending { it.gd }).mapIndexed { i, row -> row.copy(pos=i+1) } }
    }

    @Synchronized
    fun refreshTables(ctx: Context, force: Boolean) {
        ensureTeamsLoaded(ctx)
        if (!::tableFile.isInitialized) {
            tableFile = File(ctx.filesDir, "sports_tables.json")
            if (tableFile.exists()) {
                runCatching {
                    val type = object : com.google.gson.reflect.TypeToken<Map<String, List<Standing>>>() {}.type
                    tables = gson.fromJson(tableFile.readText(), type)
                    tablesUpdated = tableFile.lastModified()
                }
            }
        }
        if (!force && tables.isNotEmpty()) { tablesStatus="${tables.size} cached tables"; return }
        val cal = Calendar.getInstance()
        val y = cal.get(Calendar.YEAR)
        val season = if (cal.get(Calendar.MONTH) >= 6) "$y-${y + 1}" else "${y - 1}-$y"
        val out = LinkedHashMap<String, List<Standing>>()
        val failed = mutableListOf<String>()
        leagueIds.forEach { (name, id) ->
            try {
                val primary = runCatching { espnTable(name) }.getOrDefault(emptyList())
                val fallback = if(primary.size >= expectedTeams(name)) emptyList() else runCatching { tsdbApi("lookuptable.php?l=$id&s=$season").list("table").mapNotNull(::parseTable).sortedBy { it.pos } }.getOrDefault(emptyList())
                val rows = listOf(primary, fallback, tables[name].orEmpty()).maxByOrNull { it.size }.orEmpty()
                if (rows.isNotEmpty()) out[name] = rows
                if (rows.size < expectedTeams(name)) failed += name
            } catch (_: Exception) {
                failed += name
            }
        }
        if (out.isNotEmpty()) {
            tables = out
            tablesUpdated = System.currentTimeMillis()
            runCatching { tableFile.writeText(gson.toJson(tables)) }
        }
        tablesStatus = (if (out.isEmpty()) "No tables loaded" else "${out.size} table(s) loaded") +
            if (failed.isEmpty()) "" else " · unavailable: ${failed.joinToString()}"
    }

    fun isMineTeam(name: String) = myTeams.any { teamMatches(name, it) }
}

@Composable
fun SportsScreen(live: List<Channel>, play: (Channel) -> Unit, switch: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var rev by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("All") }
    var picked by remember { mutableStateOf<SportEvent?>(null) }
    var showTeamPicker by remember { mutableStateOf(false) }
    val preferences=remember { ctx.getSharedPreferences("sports_ui",0) }
    var showPast by remember { mutableStateOf(preferences.getBoolean("showPast",false)) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while(true) { kotlinx.coroutines.delay(30000); now=System.currentTimeMillis() } }

    fun load(force: Boolean) {
        if (!busy) scope.launch {
            busy = true
            withContext(Dispatchers.IO) { runCatching { Sports.refresh(ctx, force) } }
            busy = false
            rev++
        }
    }

    var ufc by remember { mutableStateOf<List<SportEvent>?>(null) }
    var liveScores by remember { mutableStateOf<List<SportEvent>>(emptyList()) }
    var liveStatus by remember { mutableStateOf("") }
    var liveRetry by remember { mutableIntStateOf(0) }
    LaunchedEffect(filter,liveRetry) {
        if (filter=="UFC") ufc=withContext(Dispatchers.IO) { UfcData.upcoming(ctx,liveRetry>0) }
    }
    LaunchedEffect(liveRetry) {
        if (!FootballData.usesApi(ctx)) return@LaunchedEffect
        var force = liveRetry > 0
        while (true) {
            val feed = withContext(Dispatchers.IO) { FootballData.live(ctx,force) }
            if (feed != null) liveScores=feed
            liveStatus = if (feed==null) "API-Football live update failed · See Diagnostics"
                else "API-Football · ${feed.size} live"
            force=false
            kotlinx.coroutines.delay(FootballData.interval(ctx))
        }
    }
    LaunchedEffect(Unit) { load(false) }

    val fmt = remember { SimpleDateFormat("EEE d MMM · HH:mm", Locale.UK) }
    val blue = Theme.accent
    val muted = Color(0xFF8FA3B5)
    val guideEvents by produceState<List<SportEvent>>(emptyList(), live.size, rev) {
        value = withContext(Dispatchers.Default) { Sports.guide(live) }
    }
    val shown = remember(rev, filter, guideEvents,showPast,now,liveScores,ufc) {
        val events = if (filter=="UFC" && !ufc.isNullOrEmpty()) ufc.orEmpty() + Sports.events.filterNot { it.kind=="ufc" } else Sports.events
        Sports.merge(Sports.overlayLive(liveScores,events), guideEvents).filter { Sports.matches(it, filter) && (showPast || !Sports.pastListing(it,now)) }.let { if(showPast) it else it.distinctBy { e -> if(e.home.isNotBlank() && e.away.isNotBlank()) e.home.lowercase()+"|"+e.away.lowercase()+"|"+(e.start/10800000L) else e.id } }
    }

    Column(Modifier.fillMaxSize()) {
        switch()
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf("All", "My teams", "Premier League", "Championship", "Champions League", "UFC", "Boxing").forEach { f ->
                FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f) })
            }

            OutlinedButton(onClick = { showTeamPicker = true }) {
                Text("★ Teams (${Sports.myTeams.size})")
            }
        }
        Row(verticalAlignment=Alignment.CenterVertically) { FilterChip(selected=showPast,onClick={showPast=!showPast;preferences.edit().putBoolean("showPast",showPast).apply()},label={Text("Show past fixtures / replays")}); Spacer(Modifier.weight(1f)); TextButton(onClick={liveRetry++;load(true)},enabled=!busy){Text(if(busy) "Updating…" else "Refresh")} }
        Text(
            if (guideEvents.isEmpty()) "No sports listings in your guide yet. Refresh the EPG under Live TV > Guide."
            else "${guideEvents.size} listings from your guide",
            color = muted,
            style = MaterialTheme.typography.labelSmall
        )
        Text(
            liveStatus.let { if (it.isEmpty()) "" else "$it · " } + Sports.status + if (Sports.updated > 0) " · updated ${fmt.format(Sports.updated)}" else "",
            color = muted,
            style = MaterialTheme.typography.labelSmall
        )
        if (shown.isEmpty() && !busy) {
            Text("No events for this filter. Tap Refresh, or check your connection.", color = muted)
        }

        val finished=shown.filter { Sports.pastListing(it,now) }
        val liveNow=shown.filter { it !in finished && Sports.liveNow(it,now) }
        val upcoming=shown.filter { it !in finished && it !in liveNow && it.start>=now }

        @Composable
        fun EventCard(e: SportEvent) {
            val isLive = !Sports.pastListing(e,now) && Sports.liveNow(e,now)
            val mine = Sports.isMine(e)
            var focused by remember(e.id) { mutableStateOf(false) }
            Column(
                Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focused=it.isFocused }
                    .glass(RoundedCornerShape(16.dp),focused,if(mine) Theme.accent.copy(alpha=0.12f) else Color.Transparent)
                    .clickable { picked = e }
                    .padding(12.dp)
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = if (e.home.isNotBlank() && e.away.isNotBlank()) "${e.home} v ${e.away}" else e.title,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier.weight(1f)
                    )
                    if (e.score.isNotBlank()) {
                        Text(
                            text = e.score,
                            fontWeight = FontWeight.ExtraBold,
                            color = Theme.accent,
                            modifier = Modifier.glass(RoundedCornerShape(8.dp),tint=Theme.panel.copy(alpha=0.65f)).padding(horizontal=10.dp,vertical=4.dp)
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (isLive) {
                        Text(
                            text = "● ${e.liveStatus.ifBlank { "LIVE" }}",
                            color = Color(0xFFFF3B30),
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelMedium
                        )
                    } else if (Sports.finished(e,now)) {
                        Text(e.liveStatus.ifBlank{"Past"}, color = Color(0xFF34D399), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                    }
                    Text(fmt.format(e.start), color = blue, style = MaterialTheme.typography.labelMedium)
                    Text(e.league + if (mine) " · ★ My team" else "", color = muted, style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (liveNow.isNotEmpty()) {
                item { Text("● LIVE NOW · ${liveNow.size}", color = Color(0xFFFF3B30), fontWeight = FontWeight.Bold) }
                items(liveNow) { EventCard(it) }
            }
            item { Text("UPCOMING · ${upcoming.size}", color = blue, fontWeight = FontWeight.Bold) }
            if (upcoming.isEmpty()) item { Text("No upcoming events for this filter.", color = muted) }
            items(upcoming) { EventCard(it) }
            if (finished.isNotEmpty()) {
                item { Text("PAST FIXTURES / REPLAYS · ${finished.size}", color = Color(0xFF34D399), fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp)) }
                items(finished) { EventCard(it) }
            }
        }
    }

    if (showTeamPicker) {
        var customTeam by remember { mutableStateOf("") }
        var localTeams by remember { mutableStateOf(Sports.myTeams) }
        AlertDialog(
            onDismissRequest = { showTeamPicker = false },
            title = { Text("My Teams") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Select clubs to follow in My Teams and highlight in league tables:", color = muted, style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = customTeam,
                            onValueChange = { customTeam = it },
                            singleLine = true,
                            placeholder = { Text("Add custom team…") },
                            modifier = Modifier.weight(1f)
                        )
                        Button(onClick = {
                            if (customTeam.isNotBlank()) {
                                Sports.toggleTeam(ctx, customTeam.trim())
                                localTeams = Sports.myTeams
                                customTeam = ""
                                rev++
                            }
                        }) { Text("Add") }
                    }
                    LazyColumn(Modifier.heightIn(max = 280.dp)) {
                        val allChoices = (localTeams + Sports.presetTeams).distinct()
                        items(allChoices) { team ->
                            val selected = localTeams.any { it.equals(team, true) }
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        Sports.toggleTeam(ctx, team)
                                        localTeams = Sports.myTeams
                                        rev++
                                    }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(checked = selected, onCheckedChange = null)
                                Text(team, modifier = Modifier.padding(start = 8.dp), color = Color.White)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showTeamPicker = false
                    load(true)
                }) { Text("Done & Refresh") }
            }
        )
    }

    picked?.let { e ->
        FixtureChannels(e, live, play) { picked = null }
    }
}

@Composable
internal fun FixtureChannels(e: SportEvent, live: List<Channel>, play: (Channel) -> Unit, close: () -> Unit) {
        val ctx = LocalContext.current
        var showDetails by remember(e.id) { mutableStateOf(false) }
        if (showDetails) {
            MatchDetailsDialog(e) { showDetails = false }
            return
        }
        val match by produceState(e, e) {
            if (e.kind == "football") while (true) {
                val now = System.currentTimeMillis()
                if (now >= e.start && now < e.start + 4*3600000L) {
                    value = withContext(Dispatchers.IO) {
                        val shared = if (e.id.startsWith("api:")) FootballData.live(ctx)?.firstOrNull { it.id==e.id } else null
                        shared ?: Sports.liveMatch(ctx,e,false).first
                    }
                    if (value.phase == "post") break
                }
                kotlinx.coroutines.delay(FootballData.interval(ctx))
            }
        }
        val matches by produceState<List<Pair<Channel, String>>?>(null, e, live) {
            value = withContext(Dispatchers.Default) {
                Sports.channelsFor(e, live)
            }
        }
        AlertDialog(
            onDismissRequest = { close() },
            title = { Text(Sports.display(match)) },
            text = {
                val m = matches
                LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (e.kind == "football") item {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            TvCommand(onClick = { showDetails = true }) { Text("Match details") }
                            NotifyButton(match)
                        }
                    }
                    match.savedAt?.let { stamp ->
                        item { Text("Saved score · " + SimpleDateFormat("d MMM HH:mm", Locale.UK).format(java.util.Date(stamp))) }
                    }
                    if (!match.scorers.isNullOrEmpty()) {
                        item { Text("Goals", color = Theme.accent, fontWeight = FontWeight.Bold) }
                        items(match.scorers.orEmpty()) { goal -> Text(goal) }
                    } else if (match.phase == "in") {
                        item { Text(if (match.score == "0 - 0") "No goals yet" else "Scorers unavailable") }
                    }
                    if (!e.bouts.isNullOrEmpty()) item { Text(e.league,color=Theme.accent) }
                    item { Text("Channels", color = Theme.accent, fontWeight = FontWeight.Bold) }
                    when {
                        m == null -> item { Text("Searching your channels…") }
                        m.isEmpty() -> item { Text("No matching channel found. Try closer to kick-off or refresh the EPG.") }
                        else -> items(m) { (c, why) ->
                            TextButton(onClick = { play(c); close() }) {
                                ChannelLogo(c, Modifier.size(38.dp))
                                Spacer(Modifier.width(8.dp))
                                Column { Text(c.name); Text(why, color = Color(0xFF8FA3B5), style = MaterialTheme.typography.labelSmall) }
                            }
                        }
                    }
                    if (!e.bouts.isNullOrEmpty()) {
                        item { Text("Fight card",color=Theme.accent,fontWeight=FontWeight.Bold) }
                        items(e.bouts) { bout -> Text(bout,Modifier.focusable().padding(vertical=5.dp)) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { close() }) { Text("Close") } }
        )
}

@Composable
fun TablesScreen(onTeam:(String)->Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var rev by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var selectedLeague by remember { mutableStateOf("Premier League") }
    var showFullTable by remember(selectedLeague) { mutableStateOf(true) }

    fun load() {
        if (!busy) scope.launch {
            busy = true
            withContext(Dispatchers.IO) { runCatching { Sports.refreshTables(ctx, true) } }
            busy = false
            rev++
        }
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { runCatching { Sports.refreshTables(ctx, false) } }
        rev++
    }

    val blue = Theme.accent
    val muted = Color(0xFF8FA3B5)
    val fmt = remember { SimpleDateFormat("EEE d MMM · HH:mm", Locale.UK) }

    val availableLeagues = remember(rev) {
        listOf("Premier League", "Championship", "League One")
    }
    if (selectedLeague !in availableLeagues && availableLeagues.isNotEmpty()) {
        selectedLeague = availableLeagues.first()
    }

    val allRows = remember(rev, selectedLeague) { Sports.tables[selectedLeague].orEmpty() }
    val displayedRows = remember(allRows, showFullTable) {
        if (showFullTable || allRows.size <= 8) {
            allRows
        } else {
            // Compact view: Top 5 + any My Teams rows (with 1 neighbor above/below for context)
            val keepIndices = LinkedHashSet<Int>()
            for (i in 0 until minOf(5, allRows.size)) keepIndices.add(i)
            allRows.forEachIndexed { idx, st ->
                if (Sports.isMineTeam(st.team)) {
                    if (idx - 1 >= 0) keepIndices.add(idx - 1)
                    keepIndices.add(idx)
                    if (idx + 1 < allRows.size) keepIndices.add(idx + 1)
                }
            }
            keepIndices.sorted().map { allRows[it] }
        }
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            availableLeagues.forEach { league ->
                FilterChip(
                    selected = selectedLeague == league,
                    onClick = { selectedLeague = league },
                    label = { Text(league) }
                )
            }

            TextButton(onClick = { load() }, enabled = !busy) {
                Text(if (busy) "Updating…" else "Refresh")
            }
        }

        if (allRows.size > 8) Button(onClick = { showFullTable = !showFullTable }, modifier = Modifier.fillMaxWidth()) { Text(if (showFullTable) "Collapse league" else "Expand full league (${allRows.size} teams)") }
        if (allRows.isNotEmpty() && allRows.size < Sports.expectedTeams(selectedLeague)) Text("Partial standings: ${allRows.size} of ${Sports.expectedTeams(selectedLeague)} teams available", color = Color(0xFFFFD166))
        Text(
            Sports.tablesStatus + if (Sports.tablesUpdated > 0) " · updated ${fmt.format(Sports.tablesUpdated)}" else "",
            color = muted,
            style = MaterialTheme.typography.labelSmall
        )

        if (allRows.isEmpty() && !busy) {
            Text("No standings loaded yet. Tap Refresh to fetch tables.", color = muted)
        } else {
            // Header row
            Row(
                Modifier
                    .fillMaxWidth()
                    .glass(RoundedCornerShape(12.dp),tint=Theme.panel.copy(alpha=0.55f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("#", color = blue, fontWeight = FontWeight.Bold, modifier = Modifier.width(28.dp))
                Text("Club", color = blue, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("P", color = blue, fontWeight = FontWeight.Bold, modifier = Modifier.width(32.dp))
                Text("W", color = blue, fontWeight = FontWeight.Bold, modifier = Modifier.width(32.dp))
                Text("D", color = blue, fontWeight = FontWeight.Bold, modifier = Modifier.width(32.dp))
                Text("L", color = blue, fontWeight = FontWeight.Bold, modifier = Modifier.width(32.dp))
                Text("GD", color = blue, fontWeight = FontWeight.Bold, modifier = Modifier.width(40.dp))
                Text("Pts", color = blue, fontWeight = FontWeight.Bold, modifier = Modifier.width(38.dp))
            }

            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(displayedRows) { row ->
                    val mine = Sports.isMineTeam(row.team)
                    var focused by remember(row.team) { mutableStateOf(false) }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .onFocusChanged { focused=it.isFocused }
                            .glass(RoundedCornerShape(10.dp),focused,if(mine) Theme.accent.copy(alpha=0.15f) else Color.Transparent)
                            .clickable { onTeam(row.team) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(row.pos.toString(), color = if (mine) Color(0xFFFFD166) else Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.width(28.dp))
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            if (row.badge.isNotBlank()) {
                                AsyncImage(
                                    model = row.badge,
                                    contentDescription = null,
                                    modifier = Modifier
                                        .size(20.dp)
                                        .padding(end = 6.dp)
                                )
                            }
                            Text(
                                text = row.team + if (mine) " ★" else "",
                                color = if (mine) Color(0xFFFFD166) else Color.White,
                                fontWeight = if (mine) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1
                            )
                        }
                        Text(row.played.toString(), color = Color.White, modifier = Modifier.width(32.dp))
                        Text(row.win.toString(), color = muted, modifier = Modifier.width(32.dp))
                        Text(row.draw.toString(), color = muted, modifier = Modifier.width(32.dp))
                        Text(row.loss.toString(), color = muted, modifier = Modifier.width(32.dp))
                        Text((if (row.gd > 0) "+" else "") + row.gd, color = muted, modifier = Modifier.width(40.dp))
                        Text(row.points.toString(), color = blue, fontWeight = FontWeight.Bold, modifier = Modifier.width(38.dp))
                    }
                }
                if (!showFullTable && allRows.size > displayedRows.size) {
                    item {
                        OutlinedButton(
                            onClick = { showFullTable = true },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp)
                        ) {
                            Text("Show full table (${allRows.size} teams)")
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FixturesScreen(team:String?,selectTeam:(String?)->Unit, live:List<Channel>, play:(Channel)->Unit) {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    var teams by remember { mutableStateOf<List<String>>(emptyList()) }
    var competition by remember { mutableStateOf<String?>(null) }
    var rows by remember(team,competition) { mutableStateOf<List<SportEvent>>(emptyList()) }
    var fixtureError by remember(team,competition) { mutableStateOf("") }
    var selectedMatch by remember { mutableStateOf<SportEvent?>(null) }
    var busy by remember(team,competition) { mutableStateOf(false) }
    var revision by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Sports.loadTeams(ctx) }; teams=Sports.myTeams }
    LaunchedEffect(team,revision,teams,competition) {
        fixtureError=""
        val slug=competition
        if (slug == "live") {
            var force = revision > 0
            while (true) {
                busy = true
                val feed = withContext(Dispatchers.IO) { FootballData.live(ctx, force) }
                if (feed != null) rows = feed
                fixtureError = if (feed == null) "Live update failed · Check Fixture API diagnostics" else ""
                busy = false
                force = false
                kotlinx.coroutines.delay(FootballData.interval(ctx))
            }
        }
        if(slug!=null) {
            busy=true
            try { rows=withContext(Dispatchers.IO){
                val scores = FootballData.live(ctx).orEmpty().filter { it.leagueSlug==slug }
                val data = FootballData.schedule(ctx,slug,revision>0)
                val scheduled = runCatching {
                    if (!data.isNullOrEmpty() || (FootballData.usesApi(ctx) && !FootballData.fallback(ctx))) data.orEmpty()
                    else if (FootballData.mode(ctx) == "TheSportsDB") Sports.homeFixtures(ctx,slug,System.currentTimeMillis(),revision>0).first
                    else Sports.competitionFixtures(slug,revision>0)
                }.getOrElse { if (scores.isEmpty()) throw it else emptyList() }
                Sports.overlayLive(scores,scheduled)
            } }
            catch(e:kotlinx.coroutines.CancellationException){throw e}
            catch(e:Exception){fixtureError="Could not load competition fixtures. Select Refresh to retry."}
            finally {busy=false}
            return@LaunchedEffect
        }
        val targets=team?.let { listOf(it) } ?: teams
        if(targets.isEmpty()) { rows=emptyList(); return@LaunchedEffect }
        if (FootballData.usesApi(ctx) || FootballData.mode(ctx)=="TheSportsDB") {
            busy = true
            try {
                rows = withContext(Dispatchers.IO) {
                    val scores = FootballData.live(ctx).orEmpty()
                    val scheduled = Sports.homeLeagues.keys.flatMap { league ->
                        val data = FootballData.schedule(ctx,league,revision>0)
                        if (!data.isNullOrEmpty()) data else Sports.homeFixtures(ctx,league,System.currentTimeMillis(),false).first
                    }
                    Sports.overlayLive(scores,scheduled).filter { event -> targets.any { Sports.forTeam(event,it) } }.distinctBy { it.id }.sortedBy { it.start }
                }
            } finally { busy = false }
            return@LaunchedEffect
        }
        rows=withContext(Dispatchers.IO) { targets.flatMap { Sports.cachedFixtures(ctx,it) }.distinctBy { it.id }.sortedBy { it.start } }
        if(revision==0 && targets.all { Sports.fixtureCacheExists(ctx,it) }) return@LaunchedEffect
        busy=true
        try {
            rows=withContext(Dispatchers.IO) { targets.flatMap { Sports.teamFixtures(ctx,it,revision>0) }.distinctBy { it.id }.sortedBy { it.start } }
        } finally { busy=false }
    }
    val fmt=remember { SimpleDateFormat("EEE d MMM · HH:mm",Locale.UK) }
    val now=System.currentTimeMillis()
    Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            FilterChip(selected=team==null && competition==null,onClick={competition=null;selectTeam(null)},label={Text("My teams")})
            (teams+listOfNotNull(team)).distinct().forEach { t -> FilterChip(selected=team==t && competition==null,onClick={competition=null;selectTeam(t)},label={Text(t)}) }
            TextButton(onClick={revision++},enabled=!busy) { Text(if(busy) "Updating…" else "Refresh") }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            if (FootballData.usesApi(ctx)) FilterChip(selected=competition=="live",onClick={competition="live";selectTeam(null)},label={Text("Live now")})
            Sports.fixtureCompetitions.forEach{(slug,name)->FilterChip(selected=competition==slug,onClick={competition=slug;selectTeam(null)},label={Text(name)})}
        }
        if (competition == "live") {
            if (fixtureError.isNotBlank()) Text(fixtureError)
            if (rows.isEmpty() && fixtureError.isBlank()) Text(if (busy) "Loading matches…" else "No matches live right now")
            LazyColumn(Modifier.weight(1f), verticalArrangement=Arrangement.spacedBy(6.dp)) {
                items(rows, key={it.id}) { e -> FixtureCard(e,fmt.format(e.start),now) { selectedMatch=e } }
            }
        } else {
        Text(Sports.fixtureCompetitions[competition] ?: team ?: "My teams",style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
        if(fixtureError.isNotBlank()) Text(fixtureError,color=Color.LightGray)
        Text("Recent results and upcoming fixtures · local kick-off times",color=Color.LightGray,style=MaterialTheme.typography.labelSmall)
        val past=rows.filter { Sports.finished(it,now) }.sortedByDescending { it.start }
        val next=rows.filterNot { Sports.finished(it,now) }.sortedBy{it.start}
        var morePast by remember(team,competition){mutableStateOf(false)}
        var moreNext by remember(team,competition){mutableStateOf(false)}
        LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            item { Text("UPCOMING",color=Theme.accent,fontWeight=FontWeight.Bold) }
            if(next.isEmpty()) item { Text(if(busy) "Loading fixtures…" else "No upcoming fixtures available from the source.") }
            items(if(moreNext) next else next.take(5)) { e -> FixtureCard(e,fmt.format(e.start),now) { selectedMatch=e } }
            if(next.size>5) item { TextButton(onClick={moreNext=!moreNext}){Text(if(moreNext) "Show fewer upcoming fixtures" else "More upcoming fixtures (${next.size})")} }
            item { Text("RECENT RESULTS",color=Theme.accent,fontWeight=FontWeight.Bold) }
            if(past.isEmpty()&&!busy) item { Text("No recent results available.") }
            items(if(morePast) past else past.take(5)) { e -> FixtureCard(e,fmt.format(e.start),now) { selectedMatch=e } }
            if(past.size>5) item { TextButton(onClick={morePast=!morePast}){Text(if(morePast) "Show fewer results" else "More recent results (${past.size})")} }
        }
        }
    }
    selectedMatch?.let { e ->
        var channels by remember(e.id) { mutableStateOf(false) }
        if (channels) FixtureChannels(e,live,play) { channels=false }
        else MatchDetailsDialog(e,{ channels=true }) { selectedMatch=null }
    }
}
@Composable private fun FixtureCard(e:SportEvent,date:String,now:Long,onClick:()->Unit) {
    var focused by remember(e.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().onFocusChanged{focused=it.isFocused}.glass(RoundedCornerShape(12.dp),focused).clickable(onClick=onClick).padding(12.dp)) {
        Text(e.league+" · "+date,color=Theme.accent,style=MaterialTheme.typography.labelMedium)
        Row(verticalAlignment=Alignment.CenterVertically) {
            Crest(e.home,e.homeBadge,32.dp)
            Crest(e.away,e.awayBadge,32.dp)
            Spacer(Modifier.width(10.dp))
            Text(e.home+" v "+e.away,modifier=Modifier.weight(1f),fontWeight=FontWeight.Bold)
            Text(e.score.ifBlank { if(Sports.liveNow(e,now)) "LIVE" else if(Sports.finished(e,now)) "Score unavailable" else "Upcoming" },color=Color.White,fontWeight=FontWeight.Bold)
        }
        if(e.liveStatus.isNotBlank()) Text(e.liveStatus,color=Color.LightGray,style=MaterialTheme.typography.labelSmall)
    }
}

@Composable internal fun MatchDetailsDialog(e:SportEvent,find:(()->Unit)?=null,close:()->Unit) {
    val ctx=LocalContext.current
    var revision by remember(e.id){mutableStateOf(0)}
    var current by remember(e.id) { mutableStateOf(e) }
    var details by remember(e.id){mutableStateOf<Sports.MatchDetails?>(null)}
    var busy by remember(e.id){mutableStateOf(true)}
    var stale by remember(e.id) { mutableStateOf(false) }
    var section by remember(e.id){mutableStateOf("Incidents")}
    LaunchedEffect(e.id,revision){
        busy=true
        var refresh = revision > 0
        while (true) {
            val data = withContext(Dispatchers.IO) { Sports.liveMatch(ctx,e,refresh) }
            if (data.second != null || details == null) {
                current = data.first
                details = data.second
            }
            stale = data.second == null && details != null
            busy = false
            if (Sports.finished(current,System.currentTimeMillis())) break
            refresh = false
            kotlinx.coroutines.delay(FootballData.interval(ctx))
        }
    }
    val tv=isTelevision(ctx)
    val centre = details?.centre
    androidx.compose.ui.window.Dialog(onDismissRequest=close,properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Column(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(
                listOf(Color(0xff183c54),Color(0xff101b30),Color(0xff071322)))).padding(if(tv) 22.dp else 12.dp),
                verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Crest(current.home,current.homeBadge,42.dp)
                    Text(current.home,Modifier.weight(1f),fontWeight=FontWeight.Bold,maxLines=2)
                    Text(details?.score.orEmpty().ifBlank { current.score }.ifBlank { "v" },
                        style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold)
                    Text(current.away,Modifier.weight(1f),fontWeight=FontWeight.Bold,maxLines=2,textAlign=androidx.compose.ui.text.style.TextAlign.End)
                    Crest(current.away,current.awayBadge,42.dp)
                }
                Text(listOfNotNull(current.league,current.liveStatus,current.venue,centre?.referee).filter { it.isNotBlank() }.joinToString("  ·  "),
                    color=Color(0xffa4ddd9),style=MaterialTheme.typography.labelMedium,maxLines=2)
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically) {
                    if (find!=null) TvCommand(onClick=find) { Text("Find channels") }
                    NotifyButton(current)
                    TextButton(onClick={revision++},enabled=!busy){Text(if(busy) "Updating…" else "Refresh")}
                    TextButton(onClick=close){Text("Close")}
                }
                if (stale) Text("Update failed · Showing the last available match details",color=Color(0xffffd477))
                val tabs = listOf("Incidents","Line-ups") + if (centre!=null) listOf("Statistics","Players") else emptyList()
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    tabs.forEach { name -> FilterChip(selected=section==name,onClick={section=name},label={Text(name)}) }
                }
                if (centre!=null && section!="Incidents" && (section!="Line-ups" || centre.squads.isNotEmpty())) {
                    CentreSection(centre,current,section,revision) { section="Players" }
                } else {
                    val list=if(section=="Line-ups") details?.lineups.orEmpty() else details?.incidents ?: current.scorers.orEmpty()
                    if(list.isEmpty()) Text(if(busy) "Loading match details…" else if (details==null) "Couldn’t load match details. Check Diagnostics → Fixture API → Matches."
                        else "No ${section.lowercase()} supplied by the match source.")
                    else LazyColumn(verticalArrangement=Arrangement.spacedBy(5.dp)) {
                        items(list) { line ->
                            if(section!="Line-ups") MatchIncidentRow(line)
                            else Text(line,Modifier.fillMaxWidth().focusable(enabled=tv).padding(6.dp))
                        }
                    }
                }
            }
        }
    }
}

/** Render icons only for recognised event labels; retain the supplied incident text. */
@Composable private fun MatchIncidentRow(line:String) {
    val event=line.lowercase(Locale.ROOT)
    val red=Regex("red card|second yellow").containsMatchIn(event)
    val yellow=!red && event.contains("yellow card")
    val sub=event.contains("substitut")
    val goal=Regex("\\bgoal\\b|penalty scored|own goal").containsMatchIn(event) && !Regex("goal kick|missed|saved|disallowed|no goal|goal attempt|goalkeeper").containsMatchIn(event)
    var focused by remember(line){mutableStateOf(false)}
    Row(Modifier.fillMaxWidth().onFocusChanged{focused=it.isFocused}.glass(RoundedCornerShape(8.dp),focused).focusable(enabled=isTelevision(LocalContext.current)).padding(6.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Box(Modifier.width(34.dp).height(24.dp),contentAlignment=Alignment.Center) {
            when {
                red || yellow -> Box(Modifier.width(13.dp).height(19.dp).background(if(red) Color(0xFFEF4444) else Color(0xFFFACC15),RoundedCornerShape(2.dp)))
                sub -> Row { Icon(Icons.Filled.ArrowUpward,contentDescription="Player on",tint=Color(0xFF4ADE80),modifier=Modifier.size(16.dp));Icon(Icons.Filled.ArrowDownward,contentDescription="Player off",tint=Color(0xFFF87171),modifier=Modifier.size(16.dp)) }
                goal -> Icon(Icons.Filled.SportsSoccer,contentDescription="Goal",tint=Color.White,modifier=Modifier.size(20.dp))
                else -> Text("·",color=Theme.accent)
            }
        }
        Text(line,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium)
    }
}
