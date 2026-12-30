package com.thirks.iptv

import com.google.gson.JsonParser
import org.junit.Assert.*
import kotlinx.coroutines.*
import org.junit.Test
import java.time.LocalDate

class HubTest {
    private fun json(s:String)=JsonParser.parseString(s).asJsonObject
    private val today=LocalDate.parse("2026-12-21")
    private val now=1800000000000L
    private val film=hubTitle("movie",json("""{"id":3,"title":"Ride","release_date":"2004-02-01",
        "poster_path":"/p.jpg","backdrop_path":"/b.jpg","genre_ids":[28,35],"popularity":20}"""))
    private val show=HubTitle("tv/3","The Hunting Wives","2025-01-01","","","18",1.0)

    @Test fun subscriptionRequiresPositiveGBEvidence() {
        val query=netflix.discover(2)
        assertTrue(query.contains("watch_region=GB") && query.contains("with_watch_monetization_types=flatrate"))
        fun offer(region:String,type:String,id:Int)=netflix.subscription(json(
            """{"results":{"$region":{"$type":[{"provider_id":$id}]}}}"""))
        assertEquals(true,offer("GB","flatrate",8))
        assertEquals(true,offer("GB","flatrate",1796))
        assertEquals(false,offer("GB","flatrate",9))
        assertNull(offer("GB","rent",8))
        assertNull(offer("US","flatrate",8))
        assertNull(offer("GB","flatrate",0))
    }

    @Test fun classificationSharesTitlesAndSeparatesObservedDates() {
        assertEquals(0L,hubAdded(null,true,now))
        assertEquals(0L,hubAdded(0L,false,now))
        val added=film.copy(added=hubAdded(null,false,now))
        val rows=hubBuckets(listOf(added,show),today,now)
        for(row in listOf(HubRow.Action,HubRow.Featured,HubRow.Added,HubRow.PopularMovies,HubRow.Comedy))
            assertSame(added,rows.getValue(row).single().title)
        assertTrue(rows.getValue(HubRow.Movies).isEmpty())
        assertSame(show,rows.getValue(HubRow.Drama).single().title)
        assertTrue(hubBuckets(listOf(added),today,now+31*DAY_MS).getValue(HubRow.Added).isEmpty())
        for(row in listOf(HubRow.Episodes,HubRow.Soon,HubRow.Originals)) assertTrue(rows.getValue(row).isEmpty())
    }

    @Test fun matchingUsesTypeIdAndConservativeDatedFallback() {
        val index=HubIndex(listOf(film,show))
        assertSame(film,index.match(Identity(film.channel())))
        assertSame(show,index.match(Identity(show.channel())))
        val iptv=Channel("Ride (2004)","",type="movie",streamId="42")
        assertSame(film,index.match(Identity(iptv)))
        assertNull(index.match(Identity(iptv.copy(name="Ride"))))
        assertNull(index.match(Identity(iptv.copy(tmdbId="99"))))
        val group=groupTitles(listOf(Listing(iptv))).single()
        assertSame(group,index.matches(listOf(group))[film.key])
        assertTrue(index.matches(listOf(group,groupTitles(listOf(Listing(iptv.copy(streamId="43")))).single())).isEmpty())
        assertNotEquals(Library.id(film.channel()),Library.id(show.channel()))
        assertTrue(Library.inWatch(listOf(film.channel()),film.copy(poster="changed").channel()))
    }

    private fun chart()=buildString {
        appendLine("country_name\tcountry_iso2\tweek\tcategory\tweekly_rank\tshow_title\tseason_title")
        appendLine("France\tFR\t2026-12-20\tTV\t1\tOther\tSeason 1")
        for(i in 10 downTo 1) {
            val name=if(i in 4..5) show.name else "TV $i"
            appendLine("United Kingdom\tGB\t2026-12-20\tTV\t$i\t$name\t$name: Season ${if(i==5) 2 else 1}")
            appendLine("United Kingdom\tGB\t2026-12-20\tFilms\t$i\tFilm $i\tN/A")
        }
    }
    @Test fun preserveTrueSeasonRanksEvenWithUnmatchedTitles() {
        val ranks=ukChart(chart().reader().buffered(),today)
        assertEquals(20,ranks.size)
        val matched=HubIndex(listOf(show)).ranked(ranks)
        assertEquals(listOf(4,5),matched.map { it.rank!!.rank })
        assertEquals("Season 2",matched.last().rank!!.edition)
        assertEquals("2026-12-20",matched.first().rank!!.week)
        assertNotEquals(matched.first().key,matched.last().key)
        assertSame(matched.first().title,matched.last().title)
        assertTrue(HubIndex(listOf(show,show.copy(key="tv/8"))).ranked(ranks).isEmpty())
    }
    @Test fun incompleteOrInvalidChartCannotReplaceCachedWeek() {
        for(raw in listOf(chart().trim().substringBeforeLast('\n'),chart().replace("TV\t4","TV\t5"),"bad header"))
            assertTrue(runCatching { ukChart(raw.reader().buffered(),today) }.isFailure)
    }
    @Test fun disneyOverlapAndWeeklyCadence() {
        assertTrue(usableHubScan(2634,2608,132))
        assertFalse(usableHubScan(2634,2608,131))
        assertFalse(stale(now-6*DAY_MS,now,HUB_INTERVAL))
        assertTrue(stale(now-7*DAY_MS,now,HUB_INTERVAL))
        assertFalse(HubCheckpoint(-132,132,2634,now).usable(now))
    }

    @Test fun bothMediaStartAndFailureDoesNotCancelSibling()=runBlocking {
        val movie=CompletableDeferred<Unit>()
        val tv=CompletableDeferred<Unit>()
        var finished=false
        val failure=runCatching {
            withTimeout(3000) {
                scanHubMedia { media ->
                    if(media=="movie") {
                        movie.complete(Unit)
                        tv.await()
                        error("movie unavailable")
                    }
                    tv.complete(Unit)
                    movie.await()
                    yield()
                    finished=true
                    true
                }
            }
        }
        assertEquals("movie unavailable",failure.exceptionOrNull()?.message)
        assertTrue(finished)
        assertFalse(scanHubMedia { it=="tv" })
        assertTrue(scanHubMedia { true })
    }

    @Test fun livePagesAllowSmallOverlapButRejectMissingPages() {
        assertTrue(usableHubScan(1203,1202,61))
        assertTrue(usableHubScan(1203,1204,61))
        assertFalse(usableHubScan(1203,1183,61))
        assertFalse(usableHubScan(1203,1203,60))
        assertFalse(usableHubScan(1,0,1))
        assertFalse(usableHubScan(0,0,1))
    }
    @Test fun failureReportsStepWithoutSensitiveErrorText() {
        val result=hubFailure("TV shows · page 1",java.io.IOException("secret URL"),false)
        assertTrue(result.contains("TV shows") && result.contains("no complete"))
        assertFalse(result.contains("secret"))
        assertTrue(hubFailure("Movies",IllegalStateException("HTTP 429"),true).contains("HTTP 429"))
    }

    @Test fun completeDistinctCoverageBeforePublish() {
        assertTrue(completeHubPart(21,21,2))
        assertFalse(completeHubPart(21,20,2))
        assertFalse(completeHubPart(0,0,0))
        assertFalse(completeHubPart(10001,10000,501))
        assertTrue(stale(now-DAY_MS,now,DAY_MS))
        assertFalse(stale(now-1,now,DAY_MS))
    }
    @Test fun offlineBootstrapOnlyUsesFreshSubscriptionRecords() {
        val availability=WhereToWatch.Availability("GB",listOf("Netflix"),emptyList(),emptyList(),emptyList(),null)
        val release=Release("Ride","2026-12-21","2004",ReleaseKind.Movie,tmdb=3,uk=availability,checked=now)
        val rows=hubSeed(listOf(release,release,release.copy(tmdb=7,checked=now-DAY_MS),
            release.copy(tmdb=9,uk=availability.copy(region="US"))),now,netflix)
        assertEquals(listOf("movie/3"),rows.map { it.key })
        assertEquals(0L,rows.single().added)
    }
    @Test fun preferenceRoundTripAndEncryptedUiScope() {
        assertEquals(21,netflix.rows().size)
        val prefs=HubPrefs(false,hidden=setOf(HubRow.Soon)).move(HubRow.Continue,-1)
        assertEquals(HubRow.Continue,prefs.order.first())
        val rows=listOf(Entry(Part.UI,"theme","netflixRows",listOf(prefs.encode())),
            Entry(Part.UI,"theme","netflixVisible",listOf("false")))
        val archive=Backup.open(Backup.seal(Archive(rows),"example test passphrase"),"example test passphrase")
        assertTrue(runCatching { archive.select(setOf(Part.SERVICES)) }.isFailure)
        val restored=archive.select(setOf(Part.UI)).associate { it.key to it.values.single() }
        assertEquals(prefs,HubPrefs.decode(restored.getValue("netflixVisible").toBoolean(),restored.getValue("netflixRows")))
        assertEquals(21,HubPrefs.decode(true,"Drama|Drama|Removed").order.distinct().size)
    }
    @Test fun metadataOnlyNeverSuppliesPlaybackAndPreservesResumeIdentity() {
        val channel=show.channel()
        val listing=homeListing(channel)
        val group=groupTitles(listOf(listing)).single()
        val details=TitleDetails(group,listing,true)
        assertTrue(details.discoveryOnly && details.iptv.isEmpty())
        assertTrue(details.card.url.isEmpty())
        assertEquals("series:42",watchTitleKey(Channel("Episode","",type="episode",seriesId="42")))
        assertEquals(WorkMode.MiniPlayer,workMode(true,true,true,false,9000))
        assertEquals(WorkMode.InteractiveBrowsing,workMode(true,true,false,false,300))
    }
    @Test fun concurrentRefreshJoinsExistingRequestAndFailuresAllowRetry()=runBlocking {
        val flights=HubFlights()
        val gate=CompletableDeferred<Unit>()
        var calls=0
        val jobs=List(5) { launch(start=CoroutineStart.UNDISPATCHED) {
            flights.join(netflix.key) { calls++;gate.await() }
        } }
        gate.complete(Unit)
        jobs.joinAll()
        assertEquals(1,calls)
        assertTrue(runCatching { flights.join(netflix.key) { error("offline") } }.isFailure)
        flights.join(netflix.key) { calls++ }
        assertEquals(2,calls)
    }

    @Test fun resumeOnlyValidPagesWithinDailyWindow() {
        val cursor=HubCheckpoint(76,293,5850,now)
        assertTrue(cursor.usable(now+60000))
        assertFalse(cursor.usable(now+DAY_MS))
        assertFalse(cursor.copy(page=294).usable(now))
        assertFalse(cursor.copy(total=200).usable(now))
    }
    @Test fun leavingHubReleasesRecordsWithoutResettingTab() {
        val nav=HubNavigation()
        nav.tab=3
        nav.snapshot=HubSnapshot(HubIndex(listOf(show)),emptyList())
        nav.releaseCatalogue()
        assertEquals(3,nav.tab)
        assertNull(nav.snapshot)
        assertEquals(-1,nav.version)
    }
    @Test fun navigationRetainsTabAndRankIdentity() {
        val nav=HubNavigation()
        nav.tab=3
        nav.restore="Shows/tv/3/5"
        nav.clearFilter()
        assertEquals(3,nav.tab)
        assertEquals("Shows/tv/3/5",nav.restore)
        assertEquals(4,nav.vertical.size)
    }
}
