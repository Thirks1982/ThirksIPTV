package com.thirks.iptv

import android.content.Context
import com.google.gson.Gson
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private val uk = ZoneId.of("Europe/London")

internal fun featuredSportsDay(time: Long): LocalDate = Instant.ofEpochMilli(time).atZone(uk).toLocalDate()

private val popularClubs = setOf(
    "Arsenal", "Liverpool", "Manchester United", "Manchester City", "Chelsea", "Tottenham Hotspur",
    "Newcastle United", "Aston Villa", "Real Madrid", "Barcelona", "Atlético Madrid", "Bayern Munich",
    "Borussia Dortmund", "Paris Saint-Germain", "Juventus", "Inter Milan", "AC Milan", "Napoli",
    "Celtic", "Rangers", "Leeds United"
).map(SportIdentity::team).toSet()

private val rivalries = listOf(
    "Manchester United" to "Manchester City", "Manchester United" to "Liverpool",
    "Liverpool" to "Everton", "Arsenal" to "Tottenham Hotspur", "Chelsea" to "Tottenham Hotspur",
    "Newcastle United" to "Sunderland", "Aston Villa" to "Birmingham City", "Celtic" to "Rangers",
    "Sheffield United" to "Sheffield Wednesday", "Oxford United" to "Swindon Town",
    "Real Madrid" to "Barcelona", "Real Madrid" to "Atlético Madrid",
    "Bayern Munich" to "Borussia Dortmund", "Inter Milan" to "AC Milan", "Roma" to "Lazio"
).map { (a,b) -> setOf(SportIdentity.team(a), SportIdentity.team(b)) }.toSet()

private val highProfileLeagues = setOf("eng.1", "uefa.champions", "esp.1", "ger.1", "ita.1", "fra.1")
private const val featuredFootballCount = 3
private val inactiveFixture = Regex("(?i)postpon|cancel|abandon")

internal fun confirmedFootballResult(event: SportEvent) = event.phase == "post" || event.liveStatus == "FT"

private fun confirmedHomeLive(event: SportEvent, now: Long): Boolean =
    event.phase == "in" && event.savedAt == null && !Sports.finished(event, now) &&
        now - event.start in 0..(6 * 3600000L)

internal fun homeTeamLiveMatches(rows: List<SportEvent>, teams: List<String>, now: Long): List<SportEvent> =
    Sports.dedupeFixtures(rows.filter {
        it.kind == "football" && confirmedHomeLive(it, now) && teams.any { team -> Sports.forTeam(it, team) }
    }).sortedBy { it.start }

internal fun featuredFootballFixtures(rows: List<SportEvent>, leagues: Set<String>, teams: List<String>, now: Long): List<SportEvent> {
    val today = featuredSportsDay(now)
    val candidates = Sports.dedupeFixtures(rows.filter { event ->
        event.kind == "football" && event.home.isNotBlank() && event.away.isNotBlank() &&
            event.phase != "cancelled" && !event.liveStatus.contains(inactiveFixture) &&
            (event.leagueSlug in leagues || confirmedHomeLive(event, now) && teams.any { Sports.forTeam(event, it) })
    })
    val todayResults = candidates.filter { confirmedFootballResult(it) && featuredSportsDay(it.start) == today }
    val live = candidates.filter { confirmedHomeLive(it, now) }
    val nextDay = today.takeIf { day ->
        candidates.any { it.phase == "pre" && it.start >= now && featuredSportsDay(it.start) == day }
    } ?: candidates.asSequence().filter { it.phase == "pre" && it.start >= now }
        .minByOrNull { it.start }?.let { featuredSportsDay(it.start) }
    val upcoming = candidates.filter { it.phase == "pre" && it.start >= now && featuredSportsDay(it.start) == nextDay }
    return (live + upcoming + todayResults).distinctBy { it.id }
}

internal data class FeaturedCoverage(val ukBroadcast: Boolean, val iptv: Int)

internal fun featuredFootball(
    fixtures: List<SportEvent>, teams: List<String>, standings: Map<String, Map<String, Int>>,
    coverage: Map<String, FeaturedCoverage>
): List<SportEvent> = rankFeaturedFootball(fixtures.filterNot(::confirmedFootballResult), teams, standings, coverage)
    .take(featuredFootballCount)

internal fun featuredFootballResults(
    fixtures: List<SportEvent>, teams: List<String>, standings: Map<String, Map<String, Int>>
): List<SportEvent> = rankFeaturedFootball(fixtures.filter(::confirmedFootballResult), teams, standings, emptyMap())
    .take(featuredFootballCount)

private fun rankFeaturedFootball(
    fixtures: List<SportEvent>, teams: List<String>, standings: Map<String,Map<String,Int>>,
    coverage: Map<String,FeaturedCoverage>
): List<SportEvent> {
    val favourites = teams.map(SportIdentity::team)
    val ranked = fixtures.map { fixture ->
        val clubs = listOf(SportIdentity.team(fixture.home), SportIdentity.team(fixture.away))
        val priority = favourites.indexOfFirst { it in clubs }.takeIf { it>=0 } ?: Int.MAX_VALUE
        val table = standings[fixture.leagueSlug].orEmpty()
        val tablePoints = clubs.sumOf { club -> table[club]?.let { (9-it).coerceIn(0,8) } ?: 0 }
        val tv = coverage[fixture.id]
        val points = tablePoints + 7 * clubs.count { it in popularClubs } +
            (if (fixture.leagueSlug in highProfileLeagues) 8 else 0) +
            (if (clubs.toSet() in rivalries) 12 else 0) +
            (if (tv?.ukBroadcast==true) 7 else 0) + (tv?.iptv ?: 0)
        Triple(fixture,priority,points)
    }
    return ranked.sortedWith(compareBy<Triple<SportEvent,Int,Int>> {
        when {
            it.first.phase == "in" -> 0
            confirmedFootballResult(it.first) -> 2
            else -> 1
        }
    }.thenBy { it.second }.thenByDescending { it.third }.thenBy {
        if (confirmedFootballResult(it.first)) -it.first.start else it.first.start
    }.thenBy { it.first.id }).map { it.first }
}

internal fun featuredFights(rows: List<SportEvent>, now: Long): List<SportEvent> {
    val today = featuredSportsDay(now)
    val eligible = rows.filter { event ->
        val mainCard = event.mainCardStart?.let { event.copy(start = it, startTimeKnown = true) } ?: event
        event.phase !in setOf("post", "cancelled") && !event.liveStatus.contains(inactiveFixture) &&
            if (mainCard.startTimeKnown == false) featuredSportsDay(mainCard.start) >= today
            else !Sports.finished(mainCard, now) && (event.phase != "in" || now - mainCard.start <= 12 * 3600000L)
    }.sortedWith(compareByDescending<SportEvent> { it.phase == "in" }
        .thenBy { featuredSportsDay(it.mainCardStart ?: it.start) }
        .thenBy { if (it.startTimeKnown == false && it.mainCardStart == null) Long.MAX_VALUE else it.mainCardStart ?: it.start }
        .thenBy { it.id })
    val boxing = eligible.firstOrNull { it.kind == "boxing" && featuredBoxingMain(it) != null }
    val ufc = eligible.firstOrNull { it.kind == "ufc" }
    return listOfNotNull(ufc, boxing)
}

internal fun featuredBoxingMain(event: SportEvent): UfcBout? = boxingBannerBouts(event)
    .singleOrNull { it.group == "Main event" || it.billing == 1 }
    ?.takeUnless { it.winner!=null || it.outcome!=null ||
        it.status.orEmpty().contains(Regex("(?i)completed|finished|final|postpon|cancel|abandon")) }

/** One standings attempt per UK day for each enabled competition with a fixture. */
internal object FeaturedStandings {
    private data class Snapshot(val day: String, val positions: Map<String,Int>)
    private val gson = Gson()
    private val memory = boundedSportsMap<String,Snapshot>(96)

    @Synchronized fun positions(ctx: Context, slug: String, day: LocalDate): Map<String,Int> {
        if (!slug.matches(Regex("[a-z0-9]+(?:[._-][a-z0-9]+)*"))) return emptyMap()
        val stamp = day.toString()
        memory[slug]?.takeIf { it.day==stamp }?.let { return it.positions }
        val file = File(ctx.filesDir,"featured_table_$slug.json")
        val saved = runCatching { gson.fromJson(file.readText(),Snapshot::class.java) }.getOrNull()
        if (saved?.day==stamp) {
            memory[slug] = saved
            return saved.positions
        }
        if (!SportsRequests.ready(ESPN)) return emptyMap()
        val rows = runCatching { Sports.espnStandings(slug) }.getOrDefault(emptyList())
        val positions = rows.filter { it.pos>0 }.groupBy { SportIdentity.team(it.team) }
            .mapNotNull { (name,teams) -> teams.singleOrNull()?.let { name to it.pos } }.toMap()
        val snapshot = Snapshot(stamp,positions)
        memory[slug] = snapshot
        runCatching {
            writeSportsCache(file,gson.toJson(snapshot))
            trimSportsCache(ctx.filesDir,"featured_table_",96)
        }
        return positions
    }
}
