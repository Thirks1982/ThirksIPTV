package com.thirks.iptv

import com.google.gson.Gson
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class ReleaseDiscoveryTest {
    private val day = "2026-12-23"
    private val show = Release("One", day, "2022", ReleaseKind.Returning, "tt1234567", 7, 10, season=2, episode=1)
    private val now = 1798000000000L

    @Test fun premieresIncludeAnnualShowsOnlyWithEvidence() {
        assertEquals(ReleaseKind.New, premiere(1,1,null))
        assertEquals(ReleaseKind.New, premiere(2026,1,2026))
        assertEquals(ReleaseKind.Returning, premiere(2026,1,2024))
        assertEquals(ReleaseKind.Episode, premiere(2026,1,null))
        assertEquals(ReleaseKind.Episode, premiere(3,2,2023))
    }

    private fun episode(n: Int, type: String = "regular") = """
        {"airdate":"$day","number":$n,"season":2,"type":"$type","_embedded":{"show":{
        "id":10,"name":"One","premiered":"2022-01-01","externals":{"imdb":"tt1234567"}}}}
    """.trimIndent()

    @Test fun dropsAreOrderIndependentAndSpecialsExcluded() {
        val schedule = Schedule(day,day)
        schedule.read("[${episode(2)},${episode(3,"significant_special")},${episode(0)}]".reader())
        schedule.read("[${episode(1)},${episode(2)}]".reader())
        assertEquals(show.copy(tmdb=0,count=2),schedule.cards().single())
    }

    @Test fun ukDigitalIgnoresCinemaAndForeignReleases() {
        fun date(type: Int) = ukDigitalDate(JsonParser.parseString("""
            {"release_dates":{"results":[{"iso_3166_1":"US","release_dates":[{"type":4,"release_date":"2026-01-01"}]},
            {"iso_3166_1":"GB","release_dates":[{"type":$type,"release_date":"${day}T00:00:00Z"}]}]}}
        """).asJsonObject)
        assertNull(date(3))
        assertEquals(day,date(4))
        val uk = WhereToWatch.Availability("GB",listOf("Netflix"),emptyList(),listOf("A"),listOf("B"),null)
        assertEquals(listOf("Sub","Rent","Buy"), uk.ukOffers().map { it.first })
        assertTrue(uk.copy(region="US").ukOffers().isEmpty())
        val o = ReleaseOptions(ukOnly=true)
        fun rows(r: Release) = releaseRows(listOf(r),LocalDate.parse(day),o,emptyList(),ReleaseMatches(listOf(r)),now)
        assertTrue(rows(show.copy(service="Netflix")).isEmpty())
        assertTrue(HomeRow.Returning in rows(show.copy(uk=uk)))
    }

    @Test fun idsWinButConflictsAmbiguityAndMissingYearDoNotMerge() {
        val m = ReleaseMatches(listOf(show))
        val local = Channel("One","",type="series",releaseYear="2022")
        fun add(c: Channel) = groupTitles(listOf(Listing(c))).single().also(m::catalogue)
        add(local.copy(imdbId="tt9999999"))
        add(local.copy(tmdbId="8",imdbId=show.imdb))
        add(local.copy(type="movie"))
        add(local.copy(releaseYear=null))
        assertNull(m.group(show))
        assertSame(add(local),m.group(show))
        add(local)
        assertNull(m.group(show))
        assertSame(add(local.copy(name="Other",tmdbId="7")),m.group(show))
        assertSame(add(show.channel().copy(name="Localized")),m.group(show))
        m.history(show.channel())
        assertTrue(show.key in m.personal)
    }

    @Test fun truncatedFeedCannotReplaceLastSuccessOrResetExpiry() {
        val old = ReleaseBatch(now,listOf(show),14,30,now)
        val result = runCatching {
            val schedule = Schedule(day,day)
            schedule.read("[${episode(1)},".reader())
            old.copy(cards=schedule.cards(),time=now+1)
        }.getOrDefault(old)
        assertSame(old,result)
        assertTrue(old.usable(now+DAY_MS))
        assertFalse(old.usable(now+14*DAY_MS))
        assertFalse(old.usable(now-1))
        assertEquals(now+DAY_MS,ReleaseOptions(cadence="Daily").due(old,now))
        assertNull(ReleaseOptions(cadence="Manual").due(old,now))
        assertEquals(now,ReleaseOptions(upcoming=60).due(old,now))
        assertTrue(parseBatch("{").cards.isEmpty())
        assertEquals(old,parseBatch(Gson().toJson(old)))
    }

    @Test fun rateLimitHonoursServerDelayAndHasSafeDefault() {
        assertEquals(0L, mazeCooldown(200, null))
        assertEquals(60000L, mazeCooldown(429, "bad header"))
        assertEquals(180000L, mazeCooldown(429, "180"))
    }

    @Test fun futureCardsStaySeparateAndTrackedEpisodesRankFirst() {
        val dated = LocalDate.parse(day)
        val future = show.copy(day=dated.plusDays(2).toString(), kind=ReleaseKind.Episode, episode=2)
        val other = future.copy(name="Two", day=dated.plusDays(1).toString(), maze=22, imdb="tt8888888", tmdb=8)
        val items = listOf(show, future, future, other)
        val matches = ReleaseMatches(items)
        matches.history(Channel("Episode", "", type="addon", streamId="series:tt1234567:2:1"))
        val rows = releaseRows(items,dated,ReleaseOptions(),emptyList(),matches,now)
        assertEquals(show,rows.getValue(HomeRow.Returning).single().item)
        val upcoming = rows.getValue(HomeRow.ComingSoon)
        assertEquals(listOf(future,other),upcoming.map { it.item })
        assertTrue(upcoming.first().date.contains("in 2d"))
        assertTrue(upcoming.first().offers.contains("unconfirmed"))
    }

    @Test fun newerDiscoveryWinsOnlyWithServicesEnabled() {
        fun item(ms: Long) = SyncRows { false }.split(listOf(Entry(Part.SERVICES, RELEASE_STORE,
            "tv", listOf(Gson().toJson(ReleaseBatch(ms,listOf(show)))))))
        val remote = item(now)
        assertEquals(now+1,reconcile(item(now+1),remote,emptyMap(),setOf(Part.SERVICES),now=now).values.single().event)
        assertEquals(remote,reconcile(item(now+1),remote,emptyMap(),emptySet()))
        assertEquals(remote,reconcile(item(now-1),remote,emptyMap(),setOf(Part.SERVICES),now=now))
    }

    @Test fun hideWholeShowAcrossDatesSourcesAndRefreshes() {
        val future = show.copy(day="2026-12-24", season=3, maze=33)
        val episode = show.copy(kind=ReleaseKind.Episode, episode=2, imdb="", tmdb=0)
        val remake = show.copy(maze=80, imdb="tt7654321", tmdb=90, year="2026")
        val movie = Release(show.name, day, show.year, ReleaseKind.Movie, tmdb=show.maze)
        val items = listOf(show, future, episode, remake, movie)
        val rows = releaseRows(items,LocalDate.parse(day),ReleaseOptions(),emptyList(),ReleaseMatches(items),now)
        val hidden = ReleaseVisibility().hide(show)
        val result = visibleReleases(rows,hidden)
        assertEquals(setOf(HomeRow.Returning,HomeRow.NewMovies),result.keys)
        assertEquals(remake,result.getValue(HomeRow.Returning).single().item)
        assertEquals(movie,result.getValue(HomeRow.NewMovies).single().item)
        assertEquals(rows,visibleReleases(rows,hidden.restore(show.key)))
        assertEquals(rows,visibleReleases(rows,hidden.copy(respectHidden=false)))
        assertFalse(HomeRow.NewMovies in visibleReleases(rows,hidden.hide(movie)))
    }

    @Test fun hiddenTitlesSurviveSettingsRoundTripWithoutChangingSchedule() {
        val gson = Gson()
        val old = gson.fromJson("""{"cadence":"Manual","recent":7}""",ReleaseOptions::class.java)
        assertTrue(old.visibility.hidden.isEmpty())
        val saved = old.copy(visibility=old.visibility.hide(show))
        assertEquals(saved,gson.fromJson(gson.toJson(saved),ReleaseOptions::class.java))
        assertEquals(old,saved.withoutVisibility())
        assertNull(saved.due(ReleaseBatch(),now))
    }

    @Test fun hidingOneCardRevealsNextCachedCard() {
        val items = (1..31).map { Release("Movie $it",day,"2026",ReleaseKind.Movie,tmdb=it) }
        val rows = releaseRows(items,LocalDate.parse(day),ReleaseOptions(),emptyList(),ReleaseMatches(items),now)
        val visible = visibleReleases(rows,ReleaseVisibility().hide(items.first()))
        assertEquals(items.drop(1),visible.getValue(HomeRow.NewMovies).map { it.item })
    }
}
