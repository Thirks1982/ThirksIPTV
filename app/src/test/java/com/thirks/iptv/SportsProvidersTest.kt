package com.thirks.iptv

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class SportsProvidersTest {
    private val time = java.time.Instant.parse("2027-01-16T22:00:00Z").toEpochMilli()
    private val match = SportEvent("espn:1","Brentford","Newcastle United","Match","Premier League",
        "football",time,leagueSlug="eng.1")

    @Test fun providerCheckReturnsWhenTheWorkDoesNotFinish() = kotlinx.coroutines.runBlocking {
        val result = timedProviderCheck(25) {
            kotlinx.coroutines.awaitCancellation()
        }
        org.junit.Assert.assertNull(result)
        org.junit.Assert.assertEquals("sample",timedProviderCheck(1000) { "sample" })
    }

    @Test fun datedArtworkSearchRequiresUniqueMatchingFixture() {
        val game=match.copy(home="AFC Bournemouth",away="Coventry City")
        val row="""{"idLeague":"4328","idEvent":"123","strHomeTeam":"Bournemouth","strAwayTeam":"Coventry City","strTimestamp":"2027-01-16T22:00:00","strThumb":"https://example.org/thumb"}"""
        fun matches(rows:String)=SportsMetadata.matchingEvents(game,"4328",
            JsonParser.parseString("""{"event":[$rows]}""").asJsonObject)
        assertEquals("https://example.org/thumb",matches(row).single().thumbnail)
        assertNull(matches("$row,$row").singleOrNull())
        assertTrue(matches(row.replace("4328","4329")).isEmpty())
        assertTrue(matches(row.replace("22:00","21:00")).isEmpty())
        assertTrue(matches(row.replace("Coventry City","Coventry United")).isEmpty())
    }

    @Test fun rejectMidnightPlaceholderAndKeepEspnTime() {
        val card = match.copy(kind="ufc",leagueSlug="ufc",title="UFC Fight Night: Rodriguez vs. Garcia",
            id="ufc-espn:600062421",venue="American Airlines Center")
        val other = card.copy(id="tsdb:2633545",title="UFC Fight Night 296 Rodríguez vs Garcia",
            start=time-22*3600000L,poster="wrong")
        assertFalse(SportIdentity.same(card,other))
        assertEquals(card,UfcData.mergeCards(listOf(other,card)).single())
        assertNull(Sports.parseTsdb(JsonParser.parseString("""{"idEvent":"2633545","strTimestamp":"2027-01-16T00:00:00"}""").asJsonObject,"ufc"))
        assertTrue(SportIdentity.same(card,other.copy(start=time)))
        val merged = UfcData.mergeCards(listOf(other.copy(start=time+60000L),card)).single()
        assertEquals(time,merged.start)
        assertEquals(card.id,merged.id)
    }

    @Test fun refuseAmbiguousOrDifferentFixtures() {
        val other = match.copy(id="api:5",away="Newcastle")
        assertEquals(other,SportIdentity.unique(match,listOf(other)))
        assertNull(SportIdentity.unique(match,listOf(other,other.copy(id="api:7"))))
        assertFalse(SportIdentity.same(match,other.copy(leagueSlug="eng.fa")))
        assertFalse(SportIdentity.same(match,other.copy(home="Brentford Women")))
        assertFalse(SportIdentity.same(match,other.copy(start=time+16*60000L)))
        assertFalse(SportIdentity.same(match,other.copy(home=match.away,away=match.home)))
    }

    @Test fun requireUniquePlayerAndClub() {
        val row = JsonParser.parseString("""{"idPlayer":"1","strSport":"Soccer","strPlayer":"José Smith","strTeam":"Brentford FC"}""").asJsonObject
        assertSame(row,SportIdentity.player("Jose Smith","Brentford",listOf(row)))
        assertNull(SportIdentity.player("Jose Smith","Other",listOf(row)))
        assertNull(SportIdentity.player("Jose Smith","Brentford",listOf(row,row)))
        assertNull(SportIdentity.player("Smith","Brentford",listOf(row)))
    }

    @Test fun mergeFieldsWithoutErasingConfirmedValues() {
        val standard = Sports.MatchDetails("2 - 0",listOf("goal"),listOf("starter"),
            centre=MatchCentreData(emptyList(),listOf(Comparison("Shots","9","4")),emptyList(),""))
        val enhanced = Sports.MatchDetails("",listOf("other"),emptyList(),
            centre=MatchCentreData(emptyList(),listOf(Comparison("Shots","0","")),emptyList(),""))
        val data = mergeDetails(SportPolicy(true),match,standard,enhanced)!!
        assertEquals("2 - 0",data.score)
        assertEquals(standard.incidents,data.incidents)
        assertEquals(standard.lineups,data.lineups)
        assertEquals(Comparison("Shots","0","4"),data.centre!!.stats.single())
        val art = match.copy(thumbnail="thumb").withArtwork(match.copy(banner="wide",poster="portrait"))
        assertEquals(listOf("thumb","wide","portrait"),listOf(art.thumbnail,art.banner,art.poster))
    }

    @Test fun respectManualSourceAndNoFallback() {
        val policy=SportPolicy(false,mapOf(SportField.Incidents to FOOT,SportField.Cards to MMA))
        assertEquals(listOf(MMA),policy.order(SportField.Cards))
        val basic=Sports.MatchDetails("1 - 0",listOf("goal"),listOf("starter"))
        assertTrue(mergeDetails(policy,match,basic,null)!!.incidents.isEmpty())
        assertEquals(ESPN,SportPolicy(true).first(SportField.Cards))
    }

    @Test fun noStaleOrFutureCacheHits() {
        assertTrue(freshSports(time,time-FINAL_TTL+1,FINAL_TTL))
        assertFalse(freshSports(time,time-FINAL_TTL,FINAL_TTL))
        assertFalse(freshSports(time,time+1,FINAL_TTL))
    }

    @Test fun rateLimitsAreProviderScopedAndHonourRetryAfter() {
        val db=ProviderWindow()
        val espn=ProviderWindow()
        db.response(429,"120",time)
        assertEquals(time+120000,db.until)
        assertEquals(0L,espn.until)
        db.response(429,null,time)
        assertEquals(time+900000,db.until)
        db.response(429,"Sat, 16 Jan 2027 23:00:00 GMT",time)
        assertEquals(time+3600000,db.until)
    }

    @Test fun thresholdBoundariesAndTransitions() {
        assertEquals(0,quotaLevel(21,100))
        assertEquals(80,quotaLevel(20,100))
        assertEquals(95,quotaLevel(5,100))
        assertEquals(95,quotaLevel(50,1000))
        assertNull(snapshotStage(match.copy(phase="in",liveStatus="45′")))
        assertEquals("HT",snapshotStage(match.copy(phase="in",liveStatus="Half Time")))
        assertEquals("FT",snapshotStage(match.copy(phase="post")))
    }

    @Test fun isolateDailyAllowancesAndResetAtMidnight() {
        val mma=ProviderWindow()
        val football=ProviderWindow()
        mma.allowance(20,100,time)
        assertEquals(80,mma.level(time))
        mma.allowance(5,null,time)
        assertEquals(95,mma.level(time))
        assertEquals(0,football.level(time))
        assertEquals(0,mma.level(time+SPORTS_DAY))
    }

    @Test fun rejectConflictingIdentities() {
        assertFalse(SportIdentity.same(match,match.copy(homeId="3",awayId="3")))
        val card=match.copy(kind="ufc",leagueSlug="ufc",title="UFC 335: Oliveira vs Lopes",venue="Arena A")
        assertFalse(SportIdentity.same(card,card.copy(venue="Arena B")))
        val row=JsonParser.parseString("""{"idPlayer":"4","strSport":"Soccer","strPlayer":"J Smith","strTeam":"Brentford"}""").asJsonObject
        assertNull(SportIdentity.player("J Smith","Brentford",listOf(row)))
    }

    @Test fun keepOnlyVerifiedEventMetadata() {
        val data=JsonParser.parseString("""{"events":[
            {"idEvent":"1","idLeague":"4445","strEvent":"A vs B","strTimestamp":"2026-12-19T17:00:00"},
            {"idEvent":"2","idLeague":"4443","strEvent":"C vs D","strTimestamp":"2026-12-19T17:00:00"}],
            "tvevent":[{"idEvent":"1","strChannel":"One","strCountry":"UK"},
            {"idEvent":"2","strChannel":"Two","strCountry":"UK"},{"idEvent":"1","strChannel":"Three"}]}""").asJsonObject
        val boxing=SportsMetadata.boxingRows(data).single()
        assertEquals("tsdb:1",boxing.id)
        assertTrue(boxing.score.isEmpty() && boxing.phase.isEmpty())
        assertEquals("One",SportsMetadata.tvRows(data,1L).single().service)
        val espn=JsonParser.parseString("""{"id":"1","competitions":[{"geoBroadcasts":[{"region":"us","media":{"shortName":"Test"}}]}]}""").asJsonObject
        assertEquals("Test",SportsMetadata.espnTvRows(match,espn).single().service)
        assertTrue(SportsMetadata.espnTvRows(match.copy(id="espn:2"),espn).isEmpty())
    }
}
