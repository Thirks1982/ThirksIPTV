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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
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
    val bouts: List<String>? = null,
    val leagueBadge: String? = null,
    val eventArtwork: String? = null,
    val fights: List<UfcBout>? = null,
    val keyIncidents: List<String>? = null,
    val homeId: String? = null, val awayId: String? = null,
    val banner: String? = null, val thumbnail: String? = null, val poster: String? = null,
    val broadcasts: List<EventBroadcast>? = null,
    val resultReport: String? = null,
    val startTimeKnown: Boolean? = null,
    val sourceUrl: String? = null,
    val mainCardStart: Long? = null,
    val scoreEvents: List<ScoreboardIncident>? = null
)

// Nullable collection on MatchDetails keeps older disk caches readable.
data class ScoreboardIncident(val side: String?, val text: String, val goal: Boolean = false)

internal fun scoreboardIncidentLabel(type: String, scoring: Boolean = false): String? {
    val label = type.lowercase(Locale.ROOT)
    return when {
        "shootout" in label || "goal kick" in label || "goal attempt" in label -> null
        "red card" in label || "second yellow" in label -> "Red card"
        "disallowed" in label || "no goal" in label -> "Disallowed goal"
        "missed penalty" in label || "penalty missed" in label || "penalty saved" in label -> "Missed penalty"
        "own goal" in label -> "Own goal"
        scoring && "penalty" in label -> "Penalty goal"
        scoring || label == "goal" || label == "normal goal" -> "Goal"
        "var" == label || "var decision" in label -> "VAR"
        "penalty" == label -> "Penalty"
        else -> null
    }
}

private fun isScoreboardGoal(label: String) = label in setOf("Goal", "Own goal", "Penalty goal")

data class Standing(
    val pos: Int,
    val team: String,
    val played: Int,
    val win: Int,
    val draw: Int,
    val loss: Int,
    val gd: Int,
    val points: Int,
    val badge: String,
    val gf: Int? = null, val ga: Int? = null, val form: String? = null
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
    private val centreCacheLock = Any()
    private var centreCacheLoaded = false
    private var centreAttempt = 0L
    private var lastCentreSelection: Set<String>? = null
    private const val day = 86400000L
    private const val resultWindow = 30 * day
    private lateinit var teamsFile: File
    private val iso get() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    private val espnIsoShort get() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    private val espnDateRange get() = SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }

    @Volatile var events: List<SportEvent> = emptyList(); private set
    @Volatile var updated = 0L; private set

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
        CloudSync.changed(Part.TEAMS)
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
        val c = MetadataRoutes.open(URL(urlStr))
        c.connectTimeout = 10000
        c.readTimeout = 15000
        c.header("User-Agent", "ThirksIPTV/1.0 (Android)")
        return try {
            val provider = if (c.url.host == "www.thesportsdb.com") DB else ESPN
            check(SportsRequests.code(provider,c) in 200..299)
            c.inputStream.bufferedReader().use { JsonParser.parseString(it.readText()).asJsonObject } } finally { c.close() }
    }

    private val dbLock = Any()
    private val dbCache = boundedSportsMap<String,Pair<Long,JsonObject>>(32)
    internal fun tsdbApi(path: String, ttl: Long = 3600000L): JsonObject = synchronized(dbLock) {
        val now = System.currentTimeMillis()
        dbCache[path]?.takeIf { freshSports(now,it.first,ttl) }?.let { return@synchronized it.second }
        check(SportsRequests.ready(DB))
        val k = keys.first()
        fetchJson("https://www.thesportsdb.com/api/v1/json/$k/$path").also { dbCache[path] = now to it }
    }

    private fun JsonObject.s(k: String) = get(k)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
    private fun JsonObject.obj(k: String) = get(k)?.takeIf { it.isJsonObject }?.asJsonObject
    private fun JsonObject.list(k: String) = get(k)?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { it.takeIf { el -> el.isJsonObject }?.asJsonObject }.orEmpty()

    internal fun ufcSchedule():List<SportEvent> = tsdbApi("eventsnextleague.php?id=4443").list("events").mapNotNull { raw ->
        if (raw.s("idLeague")!="4443") return@mapNotNull null
        val event=parseTsdb(raw,"ufc") ?: return@mapNotNull null
        val names=event.title.substringAfter(": ",event.title).split(Regex("(?i) +vs?\\.? +"),limit=2)
        event.copy(home=event.home.ifBlank { names.first() },away=event.away.ifBlank { names.getOrNull(1) ?: "TBC" },
            league=event.title,leagueSlug="ufc",
            eventArtwork=listOf("strPoster", "strThumb", "strSquare", "strFanart", "strBanner").firstNotNullOfOrNull { key -> raw.s(key).takeIf { it.isNotBlank() } })
    }

    internal fun parseTsdb(o: JsonObject, kind: String): SportEvent? {
        val raw = o.s("strTimestamp").ifBlank { o.s("dateEvent")+"T"+o.s("strTime") }.replace(' ', 'T')
        val t = runCatching {
            val parsed = java.time.format.DateTimeFormatter.ISO_DATE_TIME.parse(raw)
            val local = java.time.LocalDateTime.from(parsed)
            require(local.toLocalTime() != java.time.LocalTime.MIDNIGHT)
            local.toInstant(parsed.query(java.time.temporal.TemporalQueries.offset()) ?: java.time.ZoneOffset.UTC).toEpochMilli()
        }.getOrNull() ?: return null
        if (o.s("idEvent").toLongOrNull() == null || o.s("strStatus") in setOf("PST","CANC","TBD")) return null
        val h = o.s("strHomeTeam")
        val a = o.s("strAwayTeam")
        if (kind=="football" && (h.isBlank() || a.isBlank())) return null
        val hs = o.s("intHomeScore")
        val as_ = o.s("intAwayScore")
        val score = if (hs.isNotBlank() && as_.isNotBlank()) "$hs - $as_" else ""
        return SportEvent(
            banner=o.s("strBanner"), thumbnail=o.s("strThumb"), poster=o.s("strPoster"),
            homeId=o.s("idHomeTeam"), awayId=o.s("idAwayTeam"),
            phase=when(o.s("strStatus")) { "FT","AET","PEN" -> "post"; "NS" -> "pre"; else -> "" },
            id = "tsdb:" + o.s("idEvent"),
            home = h,
            away = a,
            title = o.s("strEvent").ifBlank { "$h v $a" },
            league = o.s("strLeague"),
            kind = kind,
            start = t,
            resultReport = o.s("strDescriptionEN").trim().take(4000).takeIf { kind=="boxing" && o.s("strStatus") in setOf("FT","AET","PEN") && it.isNotBlank() },
            score = score, homeBadge = o.s("strHomeTeamBadge"), awayBadge = o.s("strAwayTeamBadge"), venue = o.s("strVenue")
        )
    }

    /** Athlete records vary by ESPN endpoint; only use a supplied player name, never a guessed scorer. */
    private fun incidentActor(play:JsonObject):String {
        fun name(raw:JsonObject?):String {
            val a=raw ?: return ""
            val athlete=a.obj("athlete") ?: a
            return listOf("displayName","fullName","shortName","name").firstNotNullOfOrNull {
                athlete.s(it).takeIf(String::isNotBlank)
            }.orEmpty()
        }
        val athletes=play.list("athletesInvolved")
        val scorer=athletes.firstOrNull { it.s("role").contains("scor",true) || it.s("type").contains("scor",true) }
        val primary=scorer ?: athletes.firstOrNull { !it.s("role").contains("assist",true) && !it.s("type").contains("assist",true) }
        return name(primary).ifBlank { name(play.obj("athlete")) }.ifBlank { name(play.obj("scorer")) }
    }

    internal fun goals(comp: JsonObject): List<String> {
        val teams = comp.list("competitors").associate { side ->
            val team = side.obj("team")
            team?.s("id") to team?.s("abbreviation")?.ifBlank { team.s("displayName") }
        }
        return comp.list("details").mapNotNull { play ->
            if (play.s("scoringPlay") != "true" || play.s("shootout") == "true") return@mapNotNull null
            val player = incidentActor(play).takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val note = when {
                play.s("ownGoal") == "true" -> "(OG)"
                play.s("penaltyKick") == "true" -> "(pen)"
                else -> ""
            }
            listOfNotNull(play.obj("clock")?.s("displayValue"), teams[play.obj("team")?.s("id")],
                player, note).filter { it.isNotBlank() }.joinToString("  ")
        }
    }

    private fun assistText(play: JsonObject, actor: String): String {
        val name = play.obj("assist")?.s("displayName").orEmpty()
            .ifBlank { play.obj("assistedBy")?.s("displayName").orEmpty() }
            .ifBlank { play.s("assistedBy") }
            .ifBlank {
                val helper = (play.list("athletesInvolved") + play.list("participants")).firstOrNull {
                    it.s("role").equals("assist",true) || it.s("type").equals("assist",true)
                }
                (helper?.obj("athlete") ?: helper)?.s("displayName").orEmpty()
            }
        return if (name.isBlank() || name.equals(actor,true)) "" else "Assisted by $name"
    }

    private fun resultIncidents(comp: JsonObject, home: String?, away: String?) = comp.list("details").mapNotNull { play ->
        val type = play.obj("type")?.s("text").orEmpty()
        val goal = play.s("scoringPlay") == "true" && play.s("shootout") != "true"
        val red = play.s("redCard") == "true" || type.contains("red card", true) ||
            type.contains("second yellow", true)
        if (!goal && !red) return@mapNotNull null
        val actor = incidentActor(play)
        val team = play.obj("team")?.s("id")
        val side = when {
            team.isNullOrBlank() || home == away -> null
            team == home -> "home"
            team == away -> "away"
            else -> null
        }
        val label = when {
            red -> "Red card"
            play.s("ownGoal") == "true" -> "Own goal"
            play.s("penaltyKick") == "true" -> "Penalty goal"
            else -> "Goal"
        }
        val text = listOf(play.obj("clock")?.s("displayValue").orEmpty(), label, actor,
            if (goal && !red && label != "Own goal") assistText(play,actor) else "")
            .filter { it.isNotBlank() }.joinToString(" · ")
        ScoreboardIncident(side,text,isScoreboardGoal(label))
    }.distinct().take(16)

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
        val incidents = resultIncidents(comp,homeComp.obj("team")?.s("id"),awayComp.obj("team")?.s("id"))
        val eventId = o.s("id").ifBlank { "$homeName-$awayName-$t" }

        return SportEvent(
            id = "espn:$eventId",
            broadcasts = SportsMetadata.espnBroadcasts(o),
            homeId=homeComp.obj("team")?.s("id"), awayId=awayComp.obj("team")?.s("id"),
            home = homeName,
            away = awayName,
            title = "$homeName v $awayName",
            league = leagueName,
            kind = "football",
            start = t,
            homeBadge = badge(homeComp), awayBadge = badge(awayComp),
            homeColour = homeComp.obj("team")?.s("color"), awayColour = awayComp.obj("team")?.s("color"),
            venue = comp.obj("venue")?.s("fullName"),
            score = scoreText, scorers = goals(comp), keyIncidents = incidents.map { it.text }, scoreEvents = incidents,
            liveStatus = liveStatusText, phase = state, leagueSlug = slug.ifBlank { o.obj("league")?.s("slug").orEmpty() }
        )
    }

    internal fun focusLeague(event: SportEvent) = summarySlug(event)

    internal fun focusScoreboard(slug: String, date: String): List<FocusMatch> {
        require(slug.matches(Regex("[a-zA-Z0-9._-]+")) && date.matches(Regex("[0-9]{8}")))
        check(SportsRequests.withinQuota(ESPN) && SportsRequests.ready(ESPN))
        val root = fetchJson("https://site.api.espn.com/apis/site/v2/sports/soccer/$slug/scoreboard?dates=$date&limit=100")
        check(root.get("events")?.isJsonArray == true)
        val raw = root.list("events")
        val rows = raw.mapNotNull { parseFocusMatch(it, catalogue[slug] ?: slug, slug) }
        check(raw.isEmpty() || rows.isNotEmpty() || raw.all {
            it.list("competitions").firstOrNull()?.obj("status")?.obj("type")?.s("name") in
                setOf("STATUS_POSTPONED", "STATUS_CANCELED", "STATUS_ABANDONED")
        })
        return rows
    }

    internal fun parseFocusMatch(raw: JsonObject, league: String, slug: String): FocusMatch? {
        val event = parseEspnEvent(raw, league, slug) ?: return null
        val competition = raw.list("competitions").firstOrNull() ?: return null
        val status = competition.obj("status") ?: raw.obj("status")
        val state = status?.obj("type")
        val halfTime = state?.s("name") == "STATUS_HALFTIME" ||
            state?.s("description").orEmpty().replace(" ", "").equals("halftime", true) ||
            event.liveStatus.equals("HT", true)
        val clock = status?.s("displayClock").orEmpty()
        val withClock = event.copy(liveStatus = when {
            halfTime -> "HT"
            event.phase == "in" && clock.isNotBlank() -> clock
            else -> event.liveStatus
        })
        val plays = competition.list("details").mapNotNull { play ->
            val text = play.obj("type")?.s("text").orEmpty().lowercase(Locale.ROOT)
            if (play.s("shootout") == "true") return@mapNotNull null
            val kind = when {
                text.contains("disallow") || text.contains("overturned goal") || text.contains("goal overturned") ->
                    FocusIncident.Correction
                play.s("redCard") == "true" || text.contains("red card") || text.contains("second yellow") ->
                    FocusIncident.Red
                play.s("scoringPlay") == "true" || text in setOf("goal","own goal","penalty goal") -> FocusIncident.Goal
                play.s("penaltyKick") == "true" || text.contains("penalty awarded") || text.contains("penalty missed") ||
                    text.contains("penalty saved") -> FocusIncident.Penalty
                else -> return@mapNotNull null
            }
            FocusPlay(play.s("id"), kind, play.obj("clock")?.s("displayValue").orEmpty(),
                play.obj("team")?.s("id").orEmpty(),
                incidentActor(play).ifBlank { play.list("participants").firstNotNullOfOrNull {
                    it.obj("athlete")?.s("displayName")?.takeIf(String::isNotBlank)
                }.orEmpty() })
        }
        val shootout = state?.s("name").orEmpty().contains("shootout", true) ||
            state?.s("description").orEmpty().contains("shootout", true)
        return FocusMatch(withClock, plays, halfTime, shootout)
    }

    private fun centreFile(ctx: Context) = File(ctx.filesDir, "sports_v3.json")

    fun cachedCentre(ctx: Context): List<SportEvent> = synchronized(centreCacheLock) {
        if (!centreCacheLoaded) {
            val disk = centreFile(ctx)
            runCatching {
                check(disk.length() <= 8 * 1024 * 1024)
                events = android.util.AtomicFile(disk).openRead().bufferedReader().use {
                    gson.fromJson(it, Array<SportEvent>::class.java)
                }.filterNotNull().take(6000).map { cached ->
                        cached.copy(id = cached.id.orEmpty(), title = cached.title.orEmpty(),
                            home = cached.home.orEmpty(), away = cached.away.orEmpty(),
                            league = cached.league.orEmpty(), kind = cached.kind.orEmpty(),
                            score = cached.score.orEmpty(), liveStatus = cached.liveStatus.orEmpty(),
                            phase = cached.phase.orEmpty(), leagueSlug = cached.leagueSlug.orEmpty())
                    }.filter { it.id.isNotBlank() && it.title.isNotBlank() }
                events = UfcData.mergeCards(events)
                updated = disk.lastModified()
            }
            centreCacheLoaded = true
        }
        events
    }

    @Volatile var incompleteCompetitions: Set<String> = emptySet()
        private set

    // Older ESPN snapshots contain fight names but predate the competitor ID fix.
    // Repair just these cards before the football schedule refresh can block them.
    fun needsUfcArtwork(rows: List<SportEvent>) = rows.any { card ->
        card.id.startsWith("ufc-espn:") && card.title.contains(" vs", true) &&
            card.fights.orEmpty().none { !it.firstImage.isNullOrBlank() || !it.secondImage.isNullOrBlank() }
    }

    @Synchronized
    fun repairUfcArtwork(ctx: Context): List<SportEvent> {
        val saved = cachedCentre(ctx)
        if (!needsUfcArtwork(saved)) return saved
        val fresh = runCatching { UfcData.upcoming(ctx, false) }.getOrNull().orEmpty().associateBy { it.id }
        val repaired = saved.map { old ->
            val card = fresh[old.id]
            if (card == null || card.fights.orEmpty().none { !it.firstImage.isNullOrBlank() || !it.secondImage.isNullOrBlank() }) old
            else card.copy(eventArtwork = card.eventArtwork?.takeIf { it.isNotBlank() } ?: old.eventArtwork)
        }
        if (repaired != saved) {
            events = repaired
            runCatching {
                val file = centreFile(ctx)
                writeSportsCache(file, gson.toJson(repaired), 8 * 1024 * 1024)
                file.setLastModified(updated)
            }
        }
        return events
    }

    @Synchronized
    fun refreshHomeUfc(ctx: Context, force: Boolean, isActive: () -> Boolean = { true }): List<SportEvent> {
        val saved = cachedCentre(ctx)
        val old = saved.filter { it.kind == "ufc" }
        if (!isActive()) return old
        val prefs = ctx.getSharedPreferences("sports_cache", 0)
        val now = System.currentTimeMillis()
        val interval = if (old.any { now in it.start..it.start + 12 * 3600000L }) 5 * 60_000L else 60 * 60_000L
        if (!force && old.isNotEmpty() && !stale(prefs.getLong("ufc_time", 0L), now, interval) && !needsUfcArtwork(old)) {
            HomeDiagnostics.trackedHit()
            return old
        }
        val fresh = runCatching { UfcData.upcoming(ctx, force) }.getOrNull()
        if (fresh == null) {
            incompleteCompetitions = incompleteCompetitions + "ufc"
            return old
        }
        incompleteCompetitions = incompleteCompetitions - "ufc"
        prefs.edit().putLong("ufc_time", now).apply()
        if (fresh != old) {
            events = (fresh + saved.filter { it.kind != "ufc" }).take(6000)
            runCatching {
                val file = centreFile(ctx)
                writeSportsCache(file, gson.toJson(events), 8 * 1024 * 1024)
                file.setLastModified(updated)
            }
        }
        return fresh
    }

    fun refresh(ctx: Context, force: Boolean, includeUfc: Boolean = true, isActive: () -> Boolean = { true }): List<SportEvent> =
        refresh(ctx, force, System.currentTimeMillis(), includeUfc, isActive, history=true)

    fun homeSchedule(ctx:Context,includeUfc:Boolean,isActive:()->Boolean):List<SportEvent> =
        refresh(ctx,false,System.currentTimeMillis(),includeUfc,isActive,history=false)

    @Synchronized
    private fun refresh(ctx: Context, force: Boolean, requestedAt: Long, includeUfc: Boolean, isActive: () -> Boolean, history:Boolean): List<SportEvent> {
        val saved = cachedCentre(ctx)
        ensureTeamsLoaded(ctx)
        val now = System.currentTimeMillis()
        val interval = if(history || saved.isEmpty()) FootballData.interval(ctx) else 60*60_000L
        val chosen = SportsCompetitionPrefs.selected(ctx)
        val selectionState = ctx.getSharedPreferences("sports_cache", 0)
        val changed = (lastCentreSelection ?: selectionState.getStringSet("selection", null)) != chosen
        if (!isActive()) return saved
        val needsHistory=history && selectionState.getBoolean("home_schedule_only",false)
        if (!changed && !needsHistory && (requestedAt <= centreAttempt ||
                (!force && (now - updated < interval || now - centreAttempt < interval)))) {
            HomeDiagnostics.trackedHit()
            if (includeUfc && selectionState.getBoolean("football_only", false)) {
                refreshHomeUfc(ctx, force, isActive)
                return events
            }
            return saved
        }

        val targets = chosen.filter { it.matches(Regex("[a-zA-Z0-9._-]+")) }
        val failures = mutableSetOf<String>()
        val refreshed = targets.flatMap { slug ->
            if (!isActive()) return saved
            val (rows, complete) = runCatching { scheduleWindow(ctx, slug, now, force, history = history) }
                .getOrDefault(emptyList<SportEvent>() to false)
            if (!complete) failures += slug
            // Keep confirmed scores if a provider omits them or a request only partially succeeds.
            val old = saved.filter { it.leagueSlug == slug }
            val retained = if (complete) old.filter { it.phase == "post" || it.liveStatus == "FT" } else old
            dedupeFixtures(rows + retained)
        }
        val policy=SportPolicy.read(ctx)
        val teamMatches = myTeams.take(32).filter { policy.allows(SportField.Schedule,ESPN) }.filterNot { team -> refreshed.any { forTeam(it, team) } }
            .flatMap {
                if (!isActive()) return saved
                teamFixtures(ctx, it, force)
            }
        if (!isActive()) return saved
        val ufc = if (includeUfc) runCatching { UfcData.upcoming(ctx, force) }.getOrNull() else null
        if (includeUfc && ufc == null || !includeUfc && "ufc" in incompleteCompetitions) failures += "ufc"
        incompleteCompetitions = failures
        lastCentreSelection = chosen
        centreAttempt = System.currentTimeMillis()
        val prior=saved.associateBy { it.id }
        val active = dedupeFixtures(refreshed + teamMatches + (ufc ?: saved.filter { it.kind == "ufc" })).map { row ->
            val old=prior[row.id]
            if (old!=null && row.start==old.start && row.home==old.home && row.away==old.away &&
                row.kind==old.kind && row.leagueSlug==old.leagueSlug && row.title==old.title)
                row.withArtwork(old,policy) else row
        }
        val next = (active + saved.filter { it.leagueSlug !in targets && it.kind != "ufc" })
            .distinctBy { it.id }
            .filter { it.start >= now - resultWindow }
            .take(6000)
        if (next.isEmpty() && saved.any { it.start >= now - resultWindow }) return saved
        events = next
        updated = now
        selectionState.edit().putStringSet("selection", chosen)
            .putBoolean("football_only", !includeUfc)
            .putBoolean("home_schedule_only",!history)
            .apply {
                if (ufc != null) putLong("ufc_time", now)
            }.apply()
        runCatching { writeSportsCache(centreFile(ctx), gson.toJson(next), 8 * 1024 * 1024) }
        return next
    }

    private val guideChannels = java.util.concurrent.ConcurrentHashMap<String, List<Channel>>()
    private val guideEnd = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val guideText = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun loadTeams(ctx:Context) { ensureTeamsLoaded(ctx) }
    fun forTeam(e:SportEvent,team:String):Boolean = teamMatches(e.home,team)||teamMatches(e.away,team)
    fun finished(e:SportEvent,now:Long):Boolean = e.phase in setOf("post","cancelled") || e.liveStatus=="FT" || (e.phase!="in" && now>=end(e))
    fun liveNow(e:SportEvent,now:Long):Boolean = !finished(e,now) && (e.phase=="in" || (e.startTimeKnown!=false && now in e.start until end(e)))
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
        for(e in UfcData.mergeCards(rows).sortedWith(compareByDescending<SportEvent>{it.id.startsWith("espn:")}.thenByDescending{it.score.isNotBlank()})) {
            if (out.none { it.id==e.id || (it.kind=="football" && it.leagueSlug==e.leagueSlug &&
                    it.home.equals(e.home,true) && it.away.equals(e.away,true) && kotlin.math.abs(it.start-e.start)<=900000L) }) out.add(e)
        }
        return out.sortedBy{it.start}
    }
    val fixtureCompetitions = linkedMapOf("eng.1" to "Premier League","eng.3" to "League One","eng.2" to "Championship","uefa.champions" to "Champions League","uefa.europa" to "Europa League")
    val homeLeagues = espnLeagues + mapOf("esp.1" to "La Liga", "ger.1" to "Bundesliga", "sco.1" to "Scottish Premiership")
    @Volatile var catalogue: Map<String, String> = homeLeagues
        private set
    private var catalogueLoaded = false
    private var catalogueAttempt = 0L

    @Synchronized fun cachedCatalogue(ctx: Context): Map<String, String> {
        val file = File(ctx.filesDir, "espn_competitions.json")
        if (!catalogueLoaded) {
            val cached = runCatching {
                val root = JsonParser.parseString(file.readText()).asJsonObject
                root.entrySet().associate { it.key to it.value.asString }
            }.getOrDefault(emptyMap())
            val knownNames = ctx.getSharedPreferences("espn_competition_names", 0)
            catalogue = homeLeagues + cached.mapValues { (slug, name) -> knownNames.getString(slug, name) ?: name }
            catalogueLoaded = true
        }
        return catalogue
    }

    @Synchronized fun loadCatalogue(ctx: Context, force: Boolean = false): Map<String, String> {
        cachedCatalogue(ctx)
        val file = File(ctx.filesDir, "espn_competitions.json")
        if (!force && file.exists() && System.currentTimeMillis() - file.lastModified() < 7 * day) return catalogue
        val now = System.currentTimeMillis()
        if (!force && now - catalogueAttempt < 300000L) return catalogue
        catalogueAttempt = now
        val loaded = runCatching {
            val root = fetchJson("https://sports.core.api.espn.com/v2/sports/soccer/leagues?limit=500")
            val count = root.s("count").toIntOrNull() ?: error("Missing competition count")
            val pages = root.s("pageCount").toIntOrNull() ?: error("Missing page count")
            val items = (1..pages).flatMap { page ->
                (if (page == 1) root else fetchJson("https://sports.core.api.espn.com/v2/sports/soccer/leagues?limit=500&page=$page")).list("items")
            }
            val slugs = items.map { it.s("\$ref").substringBefore('?').substringAfterLast('/') }
                .filter { it.matches(Regex("[a-zA-Z0-9._-]+")) }.distinct()
            check(slugs.size == count)
            slugs.associateWith { slug ->
                catalogue[slug] ?: slug.replace('.', ' ').replace('_', ' ').uppercase(Locale.UK)
            }
        }.getOrNull() ?: return catalogue
        catalogue = homeLeagues + loaded
        runCatching { file.writeText(gson.toJson(catalogue)) }
        return catalogue
    }

    private val archivedScores = boundedSportsMap<String, Pair<Long, List<SportEvent>>>(40)
    private val homeCache = boundedSportsMap<String, Pair<Long, List<SportEvent>>>(32)
    internal fun dbLeague(slug: String) = mapOf("eng.1" to "4328","eng.2" to "4329","eng.3" to "4396",
        "esp.1" to "4335","ger.1" to "4331","sco.1" to "4330","uefa.champions" to "4480",
        "uefa.europa" to "4481","eng.fa" to "4482","eng.league_cup" to "4570")[slug]

    private fun secondary(slug: String, start: Long, end: Long, history: Boolean = false): List<SportEvent> {
            val league = catalogue[slug] ?: slug
            val backupId = dbLeague(slug)
            return if (backupId == null) emptyList() else runCatching {
                val future = tsdbApi("eventsnextleague.php?id=$backupId").list("events")
                val past = if (history) runCatching { tsdbApi("eventspastleague.php?id=$backupId").list("events") }
                    .getOrDefault(emptyList()) else emptyList()
                (future + past).filter { it.s("idLeague")==backupId }.mapNotNull {
                    parseTsdb(it, "football")?.copy(leagueSlug = slug, league = league)
                }.filter { it.start in start..end }
            }.onFailure {
                FixtureLog.add(FixtureTrace(league, "TheSportsDB backup", FixtureLog.failure(it), true))
            }.getOrDefault(emptyList())
    }
    @Synchronized fun resetSchedules() {
        archivedScores.clear()
        homeCache.clear()
        competitionCache.clear()
        events = emptyList()
        updated = 0L
        centreAttempt = 0L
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
        val (fixtures, complete) = scheduleWindow(ctx, slug, now, force)
        return fixtures.filter { it.start >= now - 3 * 3600000L } to complete
    }

    private val scheduleLocks = Array(16) { Any() }

    private fun scheduleWindow(
        ctx: Context, slug: String, now: Long, force: Boolean, history: Boolean = false
    ): Pair<List<SportEvent>, Boolean> =
        synchronized(scheduleLocks[(slug.hashCode() and Int.MAX_VALUE) % scheduleLocks.size]) {
            fetchSchedule(ctx, slug, now, force, history)
        }

    private fun fetchSchedule(
        ctx: Context, slug: String, now: Long, force: Boolean, history: Boolean
    ): Pair<List<SportEvent>, Boolean> {
        val league = catalogue[slug] ?: slug
        val policy = SportPolicy.read(ctx)
        if (policy.first(SportField.Schedule) == DB) {
            val primary = secondary(slug, now-resultWindow, now+14*day, history)
            if (primary.isNotEmpty() || !policy.fallback) return primary to primary.isNotEmpty()
        }
        val disk = File(ctx.cacheDir, "football_$slug.json")
        val old = homeCache[slug] ?: runCatching {
            check(disk.length() in 1..(1024L * 1024))
            disk.lastModified() to disk.bufferedReader().use {
                gson.fromJson(it, Array<SportEvent>::class.java)
            }.filterNotNull().take(1500)
        }.getOrNull()
        val start = now - resultWindow
        val end = now + 14 * day
        fun monthOf(stamp: Long) = espnDateRange.format(java.util.Date(stamp)).take(6)
        val activeMonths = listOf(now - 3 * 3600000L, now, end).map(::monthOf).distinct()
        val pastMonths = listOf(start, now - 15 * day).map(::monthOf).distinct().filterNot { it in activeMonths }
        val url = "https://site.api.espn.com/apis/site/v2/sports/soccer/$slug/scoreboard"
        // ESPN soccer accepts YYYYMM even where the date range endpoint returns HTTP 400.
        var refused = false
        fun read(endpoint: String): List<SportEvent>? {
            if (refused) return null
            val request = FixtureLog.request(endpoint)
            val started = System.nanoTime()
            var status = "No HTTP response"
            var connection: HttpExchange? = null
            fun record(summary: String, failed: Boolean) {
                val elapsed = (System.nanoTime() - started) / 1_000_000
                FixtureLog.add(FixtureTrace(league, request, "$status · ${elapsed}ms · $summary", failed))
            }
            try {
                val c = MetadataRoutes.open(URL(endpoint))
                connection = c
                c.connectTimeout = 10000
                c.readTimeout = 15000
                c.header("Accept", "application/json")
                c.header("User-Agent", "ThirksIPTV/1.0 (Android)")
                val code = SportsRequests.code(ESPN,c)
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
                val fixtures = mutableListOf<SportEvent>()
                var badge: String? = null
                com.google.gson.stream.JsonReader(c.inputStream.bufferedReader()).use { reader ->
                    reader.beginObject()
                    while (reader.hasNext()) {
                        when (reader.nextName()) {
                            "leagues" -> {
                                badge = runCatching {
                                    JsonParser.parseReader(reader).asJsonArray.firstOrNull()?.asJsonObject
                                        ?.list("logos")?.firstOrNull()?.s("href")
                                }.getOrNull()
                                continue
                            }
                            "events" -> Unit
                            else -> {
                                reader.skipValue()
                                continue
                            }
                        }
                        found = true
                        reader.beginArray()
                        while (reader.hasNext()) {
                            val event = JsonParser.parseReader(reader)
                            received++
                            val fixture = runCatching { parseEspnEvent(event.asJsonObject, league, slug) }.getOrNull() ?: continue
                            parsed++
                            if (fixture.start in start..end && fixtures.size < 500) fixtures.add(fixture)
                        }
                        reader.endArray()
                    }
                    reader.endObject()
                }
                val invalid = !found || (received > 0 && parsed == 0)
                val sample = fixtures.firstOrNull()?.let { " · " + it.title.take(70) }.orEmpty()
                record(if (!found) "Missing events array" else "$received events · $parsed parsed · ${fixtures.size} in window$sample", invalid)
                return if (invalid) null else fixtures.map { it.copy(leagueBadge = badge ?: it.leagueBadge) }
            } catch (error: Exception) {
                record(FixtureLog.failure(error), true)
                return null
            } finally {
                connection?.close()
            }
        }
        fun monthly(month: String): List<SportEvent>? {
            val normal = "$url?dates=$month"
            val alternate = "$normal&limit=500"
            return read(if (force) alternate else normal) ?: read(if (force) normal else alternate)
        }
        val fresh = !force && old != null && now - old.first < FootballData.interval(ctx)
        val active = if (fresh) listOf(old!!.second) else activeMonths.map(::monthly)
        val complete = active.all { it != null }
        val rows = active.filterNotNull().flatten()
        val historical = if (history) pastMonths.map { month ->
            val key = "$slug/$month"
            val previous = archivedScores[key]
            val maxAge = if (month == monthOf(now - 2 * day)) FootballData.interval(ctx) else day
            if (!force && previous != null && now - previous.first < maxAge) previous.second
            else monthly(month)?.also { archivedScores[key] = now to it }
        } else emptyList()

        val fixtures = if (complete) {
            if (!fresh) {
                homeCache[slug] = now to rows
                runCatching { writeSportsCache(disk, gson.toJson(rows)); trimSportsCache(ctx.cacheDir, "football_", 48) }
            }
            rows
        } else {
            val stamp = old?.first ?: disk.lastModified()
            val saved = old?.second.orEmpty()
            val cached = saved.filter { it.start in start..end }.map { it.copy(savedAt = stamp) }
            val backup = if (policy.allows(SportField.Schedule,DB)) secondary(slug, start, end) else emptyList()
            FixtureLog.add(FixtureTrace(league, "Fallback", "${cached.size} saved · ${backup.size} from TheSportsDB", false))
            val available = read(url).orEmpty() + rows
            val combined = dedupeFixtures(available + cached)
            val extra = backup.filter { other -> combined.none { SportIdentity.same(it,other) } }
            combined.map { event ->
                SportIdentity.unique(event,backup)?.takeIf { SportIdentity.unique(it,combined) == event && SportIdentity.link(ctx,event,it) }
                    ?.let { event.withArtwork(it,policy) } ?: event
            } + extra
        }
        return dedupeFixtures(fixtures + historical.filterNotNull().flatten()).filter { it.start >= start } to
            (complete && historical.all { it != null })
    }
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
    private val fixtureMemory=boundedSportsMap<String, List<SportEvent>>(32)
    private fun fixtureKey(team:String)=team.trim().lowercase(Locale.ROOT)
    private fun fixtureFile(ctx:Context,team:String)=File(ctx.filesDir,"fixtures_v4_"+fixtureKey(team).hashCode()+".json")
    fun cachedFixtures(ctx:Context,team:String):List<SportEvent> {
        return fixtureMemory[fixtureKey(team)] ?: runCatching {
            gson.fromJson(fixtureFile(ctx,team).takeIf{it.exists()}?.readText() ?: File(ctx.filesDir,"fixtures_v3_"+fixtureKey(team).hashCode()+".json").readText(),Array<SportEvent>::class.java).filterNotNull().map { it.copy(phase=it.phase.orEmpty(),leagueSlug=it.leagueSlug.orEmpty()) }
        }.getOrDefault(emptyList()).also { if(it.isNotEmpty()) fixtureMemory[fixtureKey(team)]=it }
    }
    fun fixtureCacheExists(ctx:Context,team:String)=fixtureFile(ctx,team).let{it.exists() && System.currentTimeMillis()-it.lastModified()<6*3600000L}
    private val espnTeamIds = mutableMapOf("manchester united" to "360")
    private val teamAttempts = mutableMapOf<String, Long>()
    private val leagueTeams = mutableMapOf<String, Pair<Long, List<JsonObject>>>()

    private fun resolveTeamId(team: String, now: Long): String? {
        val key = fixtureKey(team)
        espnTeamIds[key]?.let { return it }
        for (slug in homeLeagues.keys + listOf("ita.1", "fra.1")) {
            val saved = leagueTeams[slug]
            val clubs = if (saved != null && now - saved.first < day) saved.second else {
                val rows = runCatching {
                    fetchJson("https://site.api.espn.com/apis/site/v2/sports/soccer/$slug/teams?limit=100")
                        .list("sports").flatMap { it.list("leagues") }.flatMap { it.list("teams") }.mapNotNull { it.obj("team") }
                }.getOrDefault(emptyList())
                leagueTeams[slug] = now to rows
                rows
            }
            val id = clubs.filter { SportIdentity.team(it.s("displayName")) == SportIdentity.team(team) }
                .map { it.s("id") }.filter(String::isNotBlank).distinct().singleOrNull()
            if (id != null) {
                espnTeamIds[key] = id
                return id
            }
        }
        return null
    }

    private fun teamFixtures(ctx: Context, team: String, force: Boolean): List<SportEvent> {
        val old = cachedFixtures(ctx, team)
        val now = System.currentTimeMillis()
        val key = fixtureKey(team)
        if (!force && (fixtureCacheExists(ctx, team) || now - (teamAttempts[key] ?: 0L) < 6 * 3600000L)) return old
        teamAttempts[key] = now
        val id = resolveTeamId(team, now) ?: return old
        val rows = runCatching {
            fetchJson("https://site.api.espn.com/apis/site/v2/sports/soccer/all/teams/$id/schedule")
                .list("events").mapNotNull { parseEspnEvent(it, it.obj("league")?.s("name").orEmpty()) }
                .filter { forTeam(it, team) }
        }.getOrElse { return old }
        if (rows.isEmpty()) return old
        val result = dedupeFixtures(rows + old.filter { it.phase == "post" })
            .filter { it.start in (now - resultWindow)..(now + 42 * day) }
        fixtureMemory[key] = result
        runCatching { fixtureFile(ctx, team).writeText(gson.toJson(result)) }
        return result
    }
    data class MatchDetails(val score:String,val incidents:List<String>,val lineups:List<String>, val phase:String?=null, val status:String?=null, val goals:List<String>?=null, val centre:MatchCentreData?=null, val scoreboard: List<ScoreboardIncident>? = null)
    private val detailCache=boundedSportsMap<String, MatchDetails>(24)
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
        val sides = if (phase == "pre") emptyList() else root.obj("boxscore")?.list("teams").orEmpty()
        fun teamStats(side: String): Map<String, Pair<String, String>> {
            val competitor = comp?.list("competitors")?.firstOrNull { it.s("homeAway") == side }
            val id = competitor?.obj("team")?.s("id").orEmpty()
            val team = sides.firstOrNull { it.obj("team")?.s("id") == id }
            return team?.list("statistics").orEmpty().mapNotNull { stat ->
                val key = stat.s("name").ifBlank { stat.s("label") }
                if (key.isBlank()) null else key to (stat.s("label").ifBlank { key } to stat.s("displayValue"))
            }.toMap()
        }
        val homeStats = teamStats("home")
        val awayStats = teamStats("away")
        val comparisons = (homeStats.keys + awayStats.keys).distinct().map { key ->
            Comparison(homeStats[key]?.first ?: awayStats[key]?.first ?: key,
                homeStats[key]?.second.orEmpty(), awayStats[key]?.second.orEmpty())
        }
        val formations = root.list("rosters").associate {
            it.obj("team")?.s("displayName").orEmpty() to it.s("formation")
        }
        val squads = espnSquads(lineups, formations)
        val centre = if (comparisons.isEmpty() && squads.isEmpty()) null else MatchCentreData(squads, comparisons, emptyList(), "")
        val sideById = comp?.list("competitors").orEmpty().mapNotNull { side ->
            val id = side.obj("team")?.s("id").orEmpty()
            val homeAway = side.s("homeAway")
            if (id.isBlank() || homeAway !in setOf("home", "away")) null else id to homeAway
        }.toMap()
        val scoreboard = (comp?.list("details").orEmpty() + root.list("keyEvents")).mapNotNull { item ->
            if (item.s("shootout") == "true") return@mapNotNull null
            val type = item.obj("type")?.s("text").orEmpty().ifBlank { item.obj("type")?.s("name").orEmpty() }.ifBlank { item.s("type") }
            val label = scoreboardIncidentLabel(when {
                item.s("redCard") == "true" -> "Red card"
                item.s("ownGoal") == "true" -> "Own goal"
                item.s("penaltyKick") == "true" && item.s("scoringPlay") == "true" -> "Penalty"
                else -> type
            }, item.s("scoringPlay") == "true") ?: return@mapNotNull null
            val actor = incidentActor(item).ifBlank { item.list("participants").firstOrNull()?.obj("athlete")?.s("displayName").orEmpty() }
            val clock = item.obj("clock")?.s("displayValue").orEmpty()
            val teamId = item.obj("team")?.s("id").orEmpty()
            val side = sideById[teamId] ?: when {
                teamId.isNotBlank() && teamId == e.homeId -> "home"
                teamId.isNotBlank() && teamId == e.awayId -> "away"
                else -> null
            }
            val text = listOf(clock, label, actor.ifBlank { item.s("shortText").ifBlank { item.s("text") } },
                if (label == "Goal" || label == "Penalty goal") assistText(item,actor) else "").filter { it.isNotBlank() }.joinToString(" · ")
            ScoreboardIncident(side, text, isScoreboardGoal(label))
        }.groupBy { it.side to it.text.substringBefore(" · Assisted by") }
            .values.map { variants -> variants.maxBy { it.text.length } }
        return MatchDetails(result, incidents, lineups, phase, state?.s("shortDetail"), comp?.let { goals(it) }, centre = centre, scoreboard = scoreboard)
    }
    fun liveMatch(ctx: Context, event: SportEvent, force: Boolean, enrich: Boolean? = null,
                  milestone: String? = null, manual: Boolean = false): Pair<SportEvent, MatchDetails?> {
        val e = event.matchId?.let { event.copy(id=it,matchId=null) } ?: event
        val policy = SportPolicy.read(ctx)
        val resolved = if (e.id.startsWith("espn:") || !policy.fallback) e else {
            val slug = summarySlug(e)
            val date = espnDateRange.format(java.util.Date(e.start))
            val mapped = SportIdentity.event(ctx,e,"espn")
            if (mapped != null) e.copy(id=mapped,
                homeId=SportIdentity.mappedTeam(ctx,e,e.homeId,"espn"),
                awayId=SportIdentity.mappedTeam(ctx,e,e.awayId,"espn")) else if (slug == "all") e else runCatching {
                val options = fetchJson("https://site.api.espn.com/apis/site/v2/sports/soccer/$slug/scoreboard?dates=$date")
                    .list("events").mapNotNull { parseEspnEvent(it,e.league,slug) }
                SportIdentity.unique(e,options)?.takeIf { SportIdentity.link(ctx,e,it) }
            }.getOrNull() ?: e
        }
        val details = if (resolved.id.startsWith("espn:")) matchDetails(ctx,resolved,force) else null
        val current = resolved.copy(phase=details?.phase?.ifBlank { resolved.phase } ?: resolved.phase,
            liveStatus=details?.status?.ifBlank { resolved.liveStatus } ?: resolved.liveStatus)
        val extra = if (enrich == null) null else runCatching {
            FootballData.match(ctx,current,manual,enrich,milestone)
        }.getOrNull()?.second
        val requestArt = enrich == true && !manual && listOf(SportField.Banner,SportField.Thumb,SportField.Poster)
            .any { policy.allows(it,DB) }
        val db = if (requestArt || (enrich != null && policy.first(SportField.Score)==DB && current.phase=="post"))
            runCatching { SportsMetadata.event(ctx,current) }.getOrNull() else null
        val merged = if (db == null) current else current.withArtwork(db,policy).also { saveEventArt(ctx,it) }
        val soccer = if (enrich==true && milestone==null && SoccersData.configured(ctx) &&
            (policy.allows(SportField.Stats,SOCCER) || policy.allows(SportField.Lineups,SOCCER))) SoccersData.details(ctx,current) else null
        val combined = mergeDetails(policy,e,details,extra,db,soccer)
        if (enrich != null) {
            val missing = listOfNotNull("lineups".takeIf { combined?.lineups.isNullOrEmpty() },
                "incidents".takeIf { combined?.incidents.isNullOrEmpty() },
                "statistics".takeIf { combined?.centre?.stats.isNullOrEmpty() },
                "ratings".takeIf { combined?.centre?.reports.isNullOrEmpty() })
            val sources = listOfNotNull(ESPN.takeIf { details!=null }, FOOT.takeIf { extra!=null }, DB.takeIf { db!=null }, SOCCER.takeIf { soccer!=null })
            val age = if (extra==null) "" else " · enhanced age ${(System.currentTimeMillis()-FootballData.lastEnhanced(ctx,current))/1000}s"
            FixtureLog.add(FixtureTrace("Match details · sources",sources.joinToString().ifBlank { "No verified source" },
                "Missing · "+missing.joinToString().ifBlank { "none" }+age,combined==null))
        }
        return merged.copy(score=combined?.score ?: resolved.score,
            scorers=combined?.goals ?: resolved.scorers) to combined
    }
    @Synchronized private fun saveEventArt(ctx: Context, event: SportEvent) {
        if (events.none { it.id==event.id && it.start==event.start }) return
        events=events.map { if (it.id==event.id && it.start==event.start) it.copy(
            banner=event.banner,thumbnail=event.thumbnail,poster=event.poster,eventArtwork=event.eventArtwork) else it }
        runCatching {
            val file=centreFile(ctx)
            writeSportsCache(file,gson.toJson(events),8*1024*1024)
            file.setLastModified(updated)
        }
    }

    fun cachedMatchDetails(ctx: Context, e: SportEvent): MatchDetails? {
        if (!e.id.matches(Regex("espn:[0-9]+"))) return null
        val id = e.id.substringAfter(':')
        val file = File(ctx.cacheDir, "match_v2_$id.json")
        if (!freshSports(System.currentTimeMillis(),file.lastModified(),FINAL_TTL)) return null
        return detailCache[id] ?: runCatching {
            check(file.length() in 1..1048576L)
            android.util.AtomicFile(file).openRead().bufferedReader().use {
                gson.fromJson(it, MatchDetails::class.java)
            }?.let { it.copy(incidents = it.incidents.orEmpty(), lineups = it.lineups.orEmpty(), score = it.score.orEmpty()) }
        }.getOrNull()
    }

    @Synchronized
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
        val old=cachedMatchDetails(ctx, e)
        if (!force && old != null &&
            freshSports(System.currentTimeMillis(),cache.lastModified(),
                if (old.phase == "post") FINAL_TTL else FootballData.interval(ctx))) {
            log("Cache · $id", "${old.incidents.size} incidents · ${old.lineups.size} line-up rows")
            return old
        }
        fun summary(kind: String): JsonObject? {
            val endpoint = "https://site.api.espn.com/apis/site/v2/sports/soccer/$kind/summary?event=$id"
            val request = FixtureLog.request(endpoint)
            val start = System.nanoTime()
            var status = "No HTTP response"
            var connection: HttpExchange? = null
            try {
                val c = MetadataRoutes.open(URL(endpoint))
                connection = c
                c.connectTimeout = 10000
                c.readTimeout = 15000
                c.header("User-Agent", "ThirksIPTV/1.0 (Android)")
                val code = SportsRequests.code(ESPN,c)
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
            } finally { connection?.close() }
        }
        fun attempt(kind: String) = summary(kind)?.let {
            runCatching { parseMatchSummary(e, it) }.onFailure { error ->
                log("Parse $kind · $id", FixtureLog.failure(error), true)
            }.getOrNull()
        }
        val slug = summarySlug(e)
        val first = attempt(slug)
        val second = if (slug != "all" && (first == null || (first.phase != "pre" && first.lineups.isEmpty())))
            attempt("all") else null
        if (first == null && second == null) {
            log("Match lookup · $id", if (old == null) "No available response" else "Using saved details", true)
            return old
        }
        val incidents = first?.incidents.orEmpty().ifEmpty { second?.incidents.orEmpty() }
        val lineups = first?.lineups.orEmpty().ifEmpty { second?.lineups.orEmpty() }
        val result = MatchDetails(first?.score.orEmpty().ifBlank { second?.score.orEmpty() }.ifBlank { old?.score.orEmpty() },
            incidents.ifEmpty { old?.incidents.orEmpty() }, lineups.ifEmpty { old?.lineups.orEmpty() }, first?.phase ?: second?.phase, first?.status ?: second?.status, first?.goals ?: second?.goals, centre = first?.centre ?: second?.centre ?: old?.centre,
            scoreboard = first?.scoreboard.orEmpty().ifEmpty { second?.scoreboard.orEmpty() }.ifEmpty { old?.scoreboard.orEmpty() })
        val incomplete = incidents.isEmpty() || lineups.isEmpty()
        log("Parsed · $id", "${incidents.size} incidents · ${lineups.size} line-up rows" +
            if (incomplete && old != null) " · retained available saved data" else "", incomplete)
        if (result.phase != null || incidents.isNotEmpty() || lineups.isNotEmpty()) {
            detailCache[id] = result
            runCatching {
                writeSportsCache(cache, gson.toJson(result))
                trimSportsCache(ctx.cacheDir, "match_v2_", 48, FINAL_TTL)
            }
        }
        return result
    }
    fun channelsOf(e: SportEvent): List<Channel>? = guideChannels[e.id]
    fun end(e: SportEvent) = guideEnd[e.id] ?: (e.start + if (e.startTimeKnown==false) SPORTS_DAY else duration(e))

    private fun normalizeTeam(raw: String): String {
        return raw.lowercase(Locale.ROOT)
            .replace(Regex("""\b(a?fc|cf|sc|rovers|wanderers|hotspur|albion|city|town|united|utd)\b"""), "")
            .replace(Regex("[^a-z0-9]"), "")
            .trim()
    }

    internal fun teamMatches(candidate: String, target: String): Boolean {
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

    internal fun variants(team: String): List<String> {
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

    internal fun listedFixture(e: SportEvent, text: String): Boolean = fixtureMatch(e,text)
    internal fun exactTeamName(a:String,b:String):Boolean = variants(a).map(SportIdentity::canonical).intersect(variants(b).map(SportIdentity::canonical).toSet()).any{it.isNotBlank()}

    internal fun broadcastEvent(e: SportEvent): SportEvent =
        e.matchId?.let { id -> (events + fixtureHistory).firstOrNull { it.id==id } } ?: e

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
            badge = o.s("strBadge").ifBlank { o.s("strTeamBadge") },
            gf = o.i("intGoalsFor"), ga = o.i("intGoalsAgainst")
        )
    }

    fun expectedTeams(name: String) = if (name == "Premier League") 20 else 24
    private fun espnTable(name: String): List<Standing> {
        val slug = when(name) { "Premier League" -> "eng.1"; "Championship" -> "eng.2"; else -> "eng.3" }
        return espnStandings(slug)
    }

    internal fun espnStandings(slug: String): List<Standing> {
        require(slug.matches(Regex("[a-z0-9]+(?:[._-][a-z0-9]+)*")))
        val root = fetchJson("https://site.api.espn.com/apis/v2/sports/soccer/$slug/standings")
        return root.list("children").flatMap { child ->
            val standings = child.get("standings")?.takeIf { it.isJsonObject }?.asJsonObject ?: return@flatMap emptyList<Standing>()
            standings.list("entries").mapNotNull { entry ->
                val team = entry.get("team")?.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                val stats = entry.list("stats")
                fun rawStat(vararg keys: String): Int? = stats.firstOrNull { it.s("name") in keys || it.s("type") in keys }?.s("value")?.toDoubleOrNull()?.toInt()
                fun stat(vararg keys:String) = rawStat(*keys) ?: 0
                val title = team.s("displayName").ifBlank { team.s("name") }
                if (title.isBlank()) null else Standing(stat("rank"), title, stat("gamesPlayed"), stat("wins"), stat("ties","draws"), stat("losses"), stat("pointDifferential","goalDifference"), stat("points"), team.list("logos").firstOrNull()?.s("href").orEmpty(),rawStat("pointsFor","goalsFor"),rawStat("pointsAgainst","goalsAgainst"))
            }
        }.distinctBy { it.team }.let { rows -> if(rows.all { it.pos > 0 }) rows.sortedBy { it.pos } else rows.sortedWith(compareByDescending<Standing> { it.points }.thenByDescending { it.gd }).mapIndexed { i, row -> row.copy(pos=i+1) } }
    }

    @Synchronized
    internal fun cachedTables(ctx: Context): Map<String,List<Standing>> {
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
        return tables
    }

    @Synchronized
    fun refreshTables(ctx: Context, force: Boolean) {
        cachedTables(ctx)
        if (!force && tables.isNotEmpty()) { tablesStatus="${tables.size} cached tables"; return }
        val cal = Calendar.getInstance()
        val y = cal.get(Calendar.YEAR)
        val season = if (cal.get(Calendar.MONTH) >= 6) "$y-${y + 1}" else "${y - 1}-$y"
        val out = LinkedHashMap<String, List<Standing>>()
        val failed = mutableListOf<String>()
        leagueIds.forEach { (name, id) ->
            try {
                val primary = runCatching { espnTable(name) }.getOrDefault(emptyList())
                val fallback = if(!FootballData.fallback(ctx) || primary.size >= expectedTeams(name)) emptyList() else runCatching { tsdbApi("lookuptable.php?l=$id&s=$season").list("table").mapNotNull(::parseTable).sortedBy { it.pos } }.getOrDefault(emptyList())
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
fun TablesScreen(initialLeague:String = "Premier League", onTeam:(String)->Unit = {}) {
    val ctx = LocalContext.current
    val tv = isTelevision(ctx)
    val scope = rememberCoroutineScope()
    var rev by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var selectedLeague by remember(initialLeague) { mutableStateOf(initialLeague) }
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

        if (allRows.size > 8) DetailCommand(onClick = { showFullTable = !showFullTable }) { Text(if (showFullTable) "Collapse league" else "Expand full league (${allRows.size} teams)") }
        if (allRows.isNotEmpty() && allRows.size < Sports.expectedTeams(selectedLeague)) Text("Partial standings: ${allRows.size} of ${Sports.expectedTeams(selectedLeague)} teams available", color = Color(0xFFFFD166))
        Text(
            Sports.tablesStatus + if (Sports.tablesUpdated > 0) " · updated ${fmt.format(Sports.tablesUpdated)}" else "",
            color = muted,
            style = MaterialTheme.typography.labelSmall
        )

        if (allRows.isEmpty() && !busy) {
            Text("No standings loaded yet. Tap Refresh to fetch tables.", color = muted)
        } else if(tv) {
            CompactStanding(null)
            LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                items(displayedRows,key={it.team}) { row -> CompactStanding(row,Sports.isMineTeam(row.team)){onTeam(row.team)} }
            }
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

internal fun scoreboardSummary(event: SportEvent, details: Sports.MatchDetails?, allowEspn: Boolean): List<ScoreboardIncident> {
    details?.scoreboard?.takeIf { it.isNotEmpty() }?.let { return it }
    if (details?.incidents.isNullOrEmpty() && allowEspn) event.scoreEvents?.takeIf { it.isNotEmpty() }?.let { return it }
    val source = details?.incidents.orEmpty().ifEmpty {
        if (allowEspn) event.keyIncidents.orEmpty() else emptyList()
    }
    val rows = source.mapNotNull { line ->
        val parts = line.split(" · ")
        val home = parts.any { it.equals(event.home, true) }
        val away = parts.any { it.equals(event.away, true) }
        val side = when { home && !away -> "home"; away && !home -> "away"; else -> null }
        val label = parts.firstNotNullOfOrNull { scoreboardIncidentLabel(it) }
            ?: scoreboardIncidentLabel(line.takeIf { it.contains("red card", true) || it.contains("own goal", true) || it.contains("disallowed", true) } ?: "")
            ?: (if (Regex("""(?i)^\s*\d[^ ]*\s+goal\b""").containsMatchIn(line)) "Goal" else null)
            ?: return@mapNotNull null
        ScoreboardIncident(side, parts.filterNot { it.equals(event.home, true) || it.equals(event.away, true) }.joinToString(" · "), isScoreboardGoal(label))
    }
    return rows.distinct().ifEmpty {
        // Older caches have no verified team identifiers. Never guess from club abbreviations.
        details?.goals.orEmpty().ifEmpty { if (allowEspn && details?.incidents.isNullOrEmpty()) event.scorers.orEmpty() else emptyList() }
            .distinct().map { ScoreboardIncident(null, it, true) }
    }
}

@Composable
internal fun ScoreboardIncidentSummary(rows: List<ScoreboardIncident>, modifier: Modifier = Modifier, align: androidx.compose.ui.text.style.TextAlign = androidx.compose.ui.text.style.TextAlign.Start) {
    if (rows.isEmpty()) return
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val ordered = rows.sortedBy { when {
            it.text.contains("Red card",true) -> 0
            it.goal -> 1
            else -> 2
        } }
        ordered.take(3).forEach { incident ->
            Text(incident.text.replace(" · Goal · ", "  ").replace("Assisted by ", "Assist · "), Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelMedium, textAlign = align,
                maxLines = if (incident.text.contains("Assist")) 2 else 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                color = if (incident.text.contains("Red card",true)) Color(0xFFFF9999) else Color(0xFFDCE3EE))
        }
        if (ordered.size > 3) Text("+${ordered.size - 3} more in Incidents", Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelSmall, textAlign = align)
    }
}

@Composable internal fun MatchDetailsDialog(e:SportEvent,find:(()->Unit)?=null,onTeam:((String)->Unit)?=null,onCompetition:((String)->Unit)?=null,close:()->Unit) {
    val ctx=LocalContext.current
    var revision by remember(e.id){mutableStateOf(0)}
    var current by remember(e.id) { mutableStateOf(e) }
    var details by remember(e.id){mutableStateOf<Sports.MatchDetails?>(null)}
    var busy by remember(e.id){mutableStateOf(true)}
    var stale by remember(e.id) { mutableStateOf(false) }
    var section by remember(e.id){mutableStateOf("Overview")}
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val infoScope = rememberCoroutineScope()
    var info by remember(e.id) { mutableStateOf("") }
    var loadingInfo by remember(e.id) { mutableStateOf(false) }
    fun loadInfo(field: SportField, home: Boolean) {
        loadingInfo=true
        infoScope.launch {
            val target=current
            info=withContext(Dispatchers.IO) { SportsMetadata.info(ctx,target,field,home) }
            loadingInfo=false
        }
    }
    var more by remember(e.id) { mutableStateOf(false) }
    var manual by remember(e.id) { mutableStateOf(false) }
    var enhancedAt by remember(e.id) { mutableLongStateOf(0L) }
    var quota by remember(e.id) { mutableStateOf(FootballData.quotaNotice(ctx)) }
    LaunchedEffect(e.id,revision) {
        busy=true
        if (revision==0 && details==null) {
            val cached=withContext(Dispatchers.IO) {
                val target=e.matchId?.let { e.copy(id=it,matchId=null) } ?: e
                val standard=Sports.cachedMatchDetails(ctx,target)
                val enhanced=FootballData.match(ctx,target,false,false)?.second
                mergeDetails(SportPolicy.read(ctx),target,standard,enhanced)
            }
            if (cached!=null) details=cached
        }
        var refresh = revision > 0 && !more
        var explicit = more
        var previous: String? = snapshotStage(current)
        var soccerDetails: Sports.MatchDetails? = null
        while (true) {
            if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                kotlinx.coroutines.delay(1000)
                continue
            }
            val data = withContext(Dispatchers.IO) {
                val base = Sports.liveMatch(ctx,e,refresh,enrich=explicit,manual=manual && explicit)
                if (explicit) soccerDetails = base.second?.takeIf { SoccersData.configured(ctx) }
                val stage = snapshotStage(base.first)
                if (!explicit && stage != null && stage != previous && FootballData.lastEnhanced(ctx,base.first)>0 &&
                    kotlinx.coroutines.currentCoroutineContext().isActive &&
                    lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                    val extra = FootballData.match(ctx,base.first,false,true,stage)?.second
                    val standard = Sports.cachedMatchDetails(ctx,base.first)
                    base.first to mergeDetails(SportPolicy.read(ctx),base.first,standard,extra)
                } else if (!explicit && soccerDetails!=null && base.second!=null) {
                    val fresh = base.second!!
                    val old = soccerDetails!!.centre
                    val currentCentre = fresh.centre
                    val filled = currentCentre?.copy(
                        squads=old?.squads.orEmpty().ifEmpty { currentCentre.squads },
                        stats=(old?.stats.orEmpty() + currentCentre.stats).distinctBy { SportIdentity.canonical(it.label) })
                        ?: old
                    base.first to fresh.copy(centre=filled)
                } else base
            }
            enhancedAt = withContext(Dispatchers.IO) { FootballData.lastEnhanced(ctx,data.first) }
            quota = FootballData.quotaNotice(ctx)
            previous = snapshotStage(data.first)
            if (data.second != null || details == null) {
                current = data.first
                details = data.second
            }
            stale = data.second == null && details != null
            busy = false
            if (Sports.finished(current,System.currentTimeMillis())) break
            refresh = false
            explicit = false
            kotlinx.coroutines.delay(FootballData.interval(ctx))
        }
    }
    val tv=isTelevision(ctx)
    val centre = details?.centre
    val hideScores = ctx.getSharedPreferences("sports_ui",0).getBoolean("hideScores",false)
    val headerEvents = if (hideScores) emptyList() else remember(current, details) {
        scoreboardSummary(current, details, SportPolicy.read(ctx).allows(SportField.Incidents, if(current.id.startsWith("api:")) FOOT else ESPN))
    }
    androidx.compose.ui.window.Dialog(onDismissRequest=close,properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Column(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(
                listOf(Color(0xFF0E203C), Color(0xFF060F20)))).padding(sportsDp(tv,12,9)),
                verticalArrangement=Arrangement.spacedBy(sportsDp(tv,6,4))) {
                Column(Modifier.fillMaxWidth().scoreGlass(current).padding(sportsDp(tv,9,6)),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        Crest(current.home,current.homeBadge,sportsDp(tv,30,38))
                        Column(Modifier.weight(1f)) {
                            Text(current.home,fontWeight=FontWeight.Bold,maxLines=2)
                            ScoreboardIncidentSummary(headerEvents.filter { it.side == "home" })
                        }
                        Text(if (hideScores) "–" else details?.score.orEmpty().ifBlank { current.score }.ifBlank { "v" },
                            style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
                        Column(Modifier.weight(1f)) {
                            Text(current.away,Modifier.fillMaxWidth(),fontWeight=FontWeight.Bold,maxLines=2,textAlign=androidx.compose.ui.text.style.TextAlign.End)
                            ScoreboardIncidentSummary(headerEvents.filter { it.side == "away" }, align=androidx.compose.ui.text.style.TextAlign.End)
                        }
                        Crest(current.away,current.awayBadge,sportsDp(tv,30,38))
                    }
                    ScoreboardIncidentSummary(headerEvents.filter { it.side !in setOf("home","away") },
                        Modifier.fillMaxWidth(), androidx.compose.ui.text.style.TextAlign.Center)
                }
                Text(listOfNotNull(current.league,current.liveStatus,current.venue,centre?.referee).filter { it.isNotBlank() }.joinToString("  ·  "),
                    color=Color(0xffa4ddd9),style=MaterialTheme.typography.labelMedium,maxLines=2)
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically) {
                    if (find!=null) DetailCommand(onClick=find) { Text("Where to watch") }
                    NotifyButton(current)
                    DetailCommand(onClick={more=false; manual=false; revision++},enabled=!busy){Text(if(busy) "Updating…" else "Refresh")}
                    if (FootballData.usesApi(ctx)) {
                        DetailCommand(onClick={more=true; manual=false; revision++},enabled=!busy && FootballData.quotaState(ctx)<95) { Text("More info") }
                        if (enhancedAt>0) DetailCommand(onClick={more=true; manual=true; revision++},enabled=!busy && FootballData.quotaState(ctx)<95) { Text("Refresh enhanced") }
                    }
                    DetailCommand(onClick={ if (onCompetition!=null) onCompetition(current.leagueSlug) else loadInfo(SportField.Competition,true) },enabled=!loadingInfo){Text("Competition info")}
                    DetailCommand(onClick={ if (onTeam!=null) onTeam(current.home) else loadInfo(SportField.Team,true) },enabled=!loadingInfo){Text(current.home)}
                    DetailCommand(onClick={ if (onTeam!=null) onTeam(current.away) else loadInfo(SportField.Team,false) },enabled=!loadingInfo){Text(current.away)}
                    DetailCommand(onClick=close){Text("Close")}
                }
                if(!busy && current.kind=="football" && current.venue.isNullOrBlank()) {
                    AiAction(AiTask.VENUE,current.id,current) { eventLookup(ctx,current,AiTask.VENUE) }
                }
                if (loadingInfo || info.isNotBlank()) Text(if(loadingInfo) "Loading…" else info,maxLines=2)
                if (quota.isNotEmpty()) Text(quota,color=Color(0xffffd477))
                if (enhancedAt>0) Text("API-Football · " + java.text.DateFormat.getDateTimeInstance().format(java.util.Date(enhancedAt)),style=MaterialTheme.typography.labelSmall)
                else if (more && !busy) Text("No enhanced data available. Check provider diagnostics.")
                if (stale) Text("Update failed · Showing the last available match details",color=Color(0xffffd477))
                val tabs = listOf("Overview", "Line-ups", "Stats", "Incidents") +
                    if (centre?.reports?.isNotEmpty() == true) listOf("Ratings") else emptyList()
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    tabs.forEach { name -> if(tv) DetailCommand(onClick={section=name},selected=section==name){Text(name)} else FilterChip(selected=section==name,onClick={section=name},label={Text(name)}) }
                }
                val incidents = if (ctx.getSharedPreferences("sports_ui",0).getBoolean("hideScores",false)) emptyList() else details?.incidents.orEmpty().ifEmpty {
                    if (SportPolicy.read(ctx).allows(SportField.Incidents,ESPN))
                        current.keyIncidents.orEmpty().ifEmpty { current.scorers.orEmpty() } else emptyList()
                }
                val message = if (busy) "Loading match details…" else "No incidents supplied."
                when (section) {
                    "Line-ups" -> MatchLineups(current, centre, details?.lineups.orEmpty(), Modifier.weight(1f))
                    "Stats" -> LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        val stats = centre?.stats.orEmpty()
                        if (stats.isEmpty()) item { Text("No statistics supplied.") }
                        items(stats) { ComparisonRow(it) }
                    }
                    "Incidents" -> LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        if (incidents.isEmpty()) item { Text(message) }
                        items(incidents) { MatchIncidentRow(it) }
                    }
                    "Ratings" -> if (centre != null) CentreSection(centre,current,"Players",revision) { section="Ratings" }
                    else -> MatchOverview(centre, incidents, message, Modifier.weight(1f), e)
                }
            }
        }
    }
}

/** Render icons only for recognised event labels; retain the supplied incident text. */
@Composable internal fun MatchIncidentRow(line:String, compact: Boolean = false) {
    val tv=isTelevision(LocalContext.current)
    val event=line.lowercase(Locale.ROOT)
    val red=Regex("red card|second yellow").containsMatchIn(event)
    val yellow=!red && event.contains("yellow card")
    val sub=event.contains("substitut")
    val goal=Regex("\\bgoal\\b|penalty scored|own goal").containsMatchIn(event) && !Regex("goal kick|missed|saved|disallowed|no goal|goal attempt|goalkeeper").containsMatchIn(event)
    var focused by remember(line){mutableStateOf(false)}
    Row(Modifier.fillMaxWidth().onFocusChanged{focused=it.isFocused}.glass(RoundedCornerShape(8.dp),focused).focusable(enabled=isTelevision(LocalContext.current)) .padding(sportsDp(tv,6,3)),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(sportsDp(tv,8,5))){
        Box(Modifier.width(sportsDp(tv,34,26)).height(sportsDp(tv,24,21)),contentAlignment=Alignment.Center) {
            when {
                red || yellow -> Box(Modifier.width(13.dp).height(19.dp).background(if(red) Color(0xFFEF4444) else Color(0xFFFACC15),RoundedCornerShape(2.dp)))
                sub -> Row { Icon(Icons.Filled.ArrowUpward,contentDescription="Player on",tint=Color(0xFF4ADE80),modifier=Modifier.size(16.dp));Icon(Icons.Filled.ArrowDownward,contentDescription="Player off",tint=Color(0xFFF87171),modifier=Modifier.size(16.dp)) }
                goal -> Icon(Icons.Filled.SportsSoccer,contentDescription="Goal",tint=Color.White,modifier=Modifier.size(20.dp))
                else -> Text("·",color=Theme.accent)
            }
        }
        Text(line,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium,
            maxLines = if (compact) 2 else Int.MAX_VALUE, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}
