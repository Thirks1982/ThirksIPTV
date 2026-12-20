package com.thirks.iptv

import android.content.Context
import com.google.gson.Gson
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

private val uk = ZoneId.of("Europe/London")
private val evening = LocalTime.of(18, 0)
private val morning = LocalTime.of(6, 0)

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
private const val featuredFootballCount = 5

internal fun featuredFootballFixtures(rows: List<SportEvent>, leagues: Set<String>, teams: List<String>, now: Long): List<SportEvent> {
    val today = featuredSportsDay(now)
    val favourites = teams.map(SportIdentity::team).toSet()
    return upcomingFootball(rows.filter { event ->
        featuredSportsDay(event.start) == today && (event.leagueSlug in leagues ||
            (event.phase=="in" && (SportIdentity.team(event.home) in favourites || SportIdentity.team(event.away) in favourites)))
    },now)
}

internal data class FeaturedCoverage(val ukBroadcast: Boolean, val iptv: Int)

internal fun featuredFootball(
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
    return ranked.sortedWith(compareBy<Triple<SportEvent,Int,Int>> { it.second }
        .thenByDescending { it.first.phase=="in" }
        .thenByDescending { it.third }.thenBy { it.first.start }.thenBy { it.first.id })
        .take(featuredFootballCount).map { it.first }
}

internal fun featuredFights(rows: List<SportEvent>, now: Long): List<SportEvent> {
    val local = Instant.ofEpochMilli(now).atZone(uk)
    val night = if (local.toLocalTime()<morning) local.toLocalDate().minusDays(1) else local.toLocalDate()
    val from = night.atTime(evening).atZone(uk).toInstant().toEpochMilli()
    val to = night.plusDays(1).atTime(morning).atZone(uk).toInstant().toEpochMilli()
    fun tonight(event: SportEvent): Boolean {
        val start = event.mainCardStart ?: event.start
        if (event.mainCardStart==null && event.startTimeKnown==false) return false
        return start in from until to
    }

    val eligible = rows.filter {
        val window = it.mainCardStart?.let { start -> it.copy(start=start,startTimeKnown=true) } ?: it
        !Sports.finished(window,now) && !it.liveStatus.contains(Regex("(?i)postpon|cancel|abandon"))
    }
    val ufc = eligible.filter { it.kind=="ufc" && !(it.id.startsWith("tsdb:") && it.startTimeKnown!=true && !SportIdentity.validTime(it.start)) }
        .sortedWith(compareByDescending<SportEvent> { it.phase=="in" }.thenBy { it.start })
        .let { cards -> cards.firstOrNull { it.phase=="in" || tonight(it) } ?: cards.firstOrNull { it.start>=now } }
    val boxing = eligible.filter { it.kind=="boxing" && it.id.startsWith("boxerbook:") && tonight(it) &&
        featuredBoxingMain(it)!=null }
    return (boxing + listOfNotNull(ufc)).sortedWith(compareByDescending<SportEvent> { it.phase=="in" }
        .thenBy { it.mainCardStart ?: it.start }.thenBy { it.id })
}

internal fun featuredBoxingMain(event: SportEvent): UfcBout? = event.fights.orEmpty()
    .singleOrNull { it.group=="Main event" }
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
