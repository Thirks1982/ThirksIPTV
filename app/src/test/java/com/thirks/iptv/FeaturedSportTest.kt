package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class FeaturedSportTest {
    private val now = Instant.parse("2026-12-19T15:00:00Z").toEpochMilli()
    private val game=SportEvent("espn:1","A","B","A v B","League","football",now+60000,phase="pre",leagueSlug="eng.1")
    private val fight=game.copy(id="ufc-espn:1",kind="ufc",title="UFC Fight Night",leagueSlug="ufc")

    @Test fun footballSeparatesThreeCurrentPicksFromTodaysConfirmedResults() {
        val today = (1..6).map { game.copy(id="espn:$it",home="Team $it",start=now+it*60000) }
        val rows = today + listOf(game.copy(id="other",leagueSlug="eng.2"),game.copy(id="finished",home="Completed A",start=now-3*3600000L,phase="post"),
            game.copy(id="tomorrow",start=now+SPORTS_DAY),game.copy(id="cup",leagueSlug="cup",phase="in",home="Arsenal",start=now-60000))
        val eligible = featuredFootballFixtures(rows,setOf("eng.1"),listOf("Arsenal"),now)
        val featured = featuredFootball(eligible,listOf("Arsenal"),emptyMap(),emptyMap())
        assertEquals(listOf("cup","espn:1","espn:2"),featured.map { it.id })
        assertEquals(listOf("finished"), featuredFootballResults(eligible, listOf("Arsenal"), emptyMap()).map { it.id })
        assertTrue(featuredFootballFixtures(rows,emptySet(),emptyList(),now).isEmpty())
    }

    @Test fun myTeamsOrderPrecedesCombinedRankingAndLocalFallback() {
        val fav1 = game.copy(id="fav1",home="Oxford United")
        val fav2 = game.copy(id="fav2",home="Leeds United",phase="in")
        val derby = game.copy(id="derby",home="Liverpool",away="Everton",start=now+76000)
        val coverage = mapOf(game.id to FeaturedCoverage(true,10))
        val teams = listOf("Oxford United","Leeds United")
        val rows = listOf(game,derby,fav2,fav1)
        assertEquals(listOf(fav2,fav1,derby),featuredFootball(rows,teams,emptyMap(),coverage))
        val table = mapOf("eng.1" to mapOf("a" to 1,"b" to 2))
        assertEquals(listOf(fav2,fav1,game),featuredFootball(rows,teams,table,coverage))
    }

    @Test fun fightsKeepOneVerifiedBoxingHeadlinerAndNextUfc() {
        val late = Instant.parse("2026-12-20T01:00:00Z").toEpochMilli()
        val bout = UfcBout("First Fighter","Other Boxer",null,null,"Main event",null,"scheduled")
        val boxing = fight.copy(id="boxerbook:1",kind="boxing",start=late,fights=listOf(bout))
        val ufcTonight = fight.copy(id="ufc-espn:2",start=late+60000)
        val tomorrow = fight.copy(id="ufc-espn:3",start=late+SPORTS_DAY,title="UFC 350")
        val rows = listOf(boxing,boxing.copy(id="boxerbook:2",start=late+SPORTS_DAY),
            boxing.copy(id="boxerbook:3",fights=listOf(bout.copy(group="Fight card"))),
            boxing.copy(id="boxerbook:4",fights=listOf(bout.copy(status="completed"))),
            boxing.copy(id="boxerbook:5",startTimeKnown=false),ufcTonight,tomorrow)
        assertEquals(listOf(ufcTonight,boxing),featuredFights(rows,now))
        assertEquals(listOf(ufcTonight,boxing),featuredFights(rows,late+120000))
        assertEquals(listOf(fight),featuredFights(listOf(fight,tomorrow),now))
        val laterBoxing = boxing.copy(id = "boxerbook:9", start = late + SPORTS_DAY)
        assertEquals(listOf(tomorrow, laterBoxing), featuredFights(listOf(tomorrow, laterBoxing), now))
    }

    @Test fun liveMyTeamsExcludesScheduledAndSavedMatches() {
        val live = game.copy(home = "Arsenal", start = now - 60000, phase = "in")
        val scheduled = live.copy(id = "scheduled", phase = "pre")
        val saved = live.copy(id = "saved", savedAt = now)
        val other = live.copy(id = "other", home = "Chelsea")
        assertEquals(listOf(live), homeTeamLiveMatches(listOf(live, scheduled, saved, other), listOf("Arsenal"), now))
        assertTrue(homeTeamLiveMatches(listOf(live), emptyList(), now).isEmpty())
    }

    @Test fun nextFootballDayIsUsedWhenTodayHasOnlyCompletedGames() {
        val result = game.copy(id = "result", start = now - 1000, phase = "post")
        val tomorrow = game.copy(id = "tomorrow", home = "C", start = now + SPORTS_DAY)
        val later = game.copy(id = "later", home = "D", start = now + 2 * SPORTS_DAY)
        val available = featuredFootballFixtures(listOf(later, result, tomorrow), setOf("eng.1"), emptyList(), now)
        assertEquals(listOf(tomorrow), featuredFootball(available, emptyList(), emptyMap(), emptyMap()))
        assertEquals(listOf(result), featuredFootballResults(available, emptyList(), emptyMap()))
    }

    @Test fun confirmedSlotsOnly() {
        val main=UfcBout("First A","Second B",null,null,null,null,null,1)
        val second=main.copy(first="C",second="D",billing=2)
        val third=main.copy(first="E",second="F",billing=3)
        val card=fight.copy(fights=listOf(third,main,second))
        assertEquals(listOf(main,second,third),billedBouts(card))
        assertEquals(listOf(main,third),billedBouts(card.copy(fights=listOf(main,second.copy(first="TBA"),third))))
        assertTrue(billedBouts(card.copy(home="Wrong")).isEmpty())
        assertTrue(billedBouts(card.copy(fights=listOf(main,main))).isEmpty())
        assertTrue(billedBouts(card.copy(id="mma:1",fights=listOf(main.copy(billing=null)))).isEmpty())
    }

    @Test fun legacyEspnVanKapeRestoresSixPortraitsOnlyInConfirmedOrder() {
        fun bout(a:String,b:String,x:Int,y:Int) = UfcBout(a,b,"https://cdn/$x","https://cdn/$y",null,null,null)
        val saved=listOf(bout("Manel Kape","Joshua Van",4236504,5120301),
            bout("Carlos Prates","Michael Morales",4294832,4869426),
            bout("Gable Steveson","Terrance Chatman",5214652,5397621))
        val event=fight.copy(title="UFC 336: Van vs. Kape",home="Van",away="Kape",fights=saved)
        assertEquals(saved,billedBouts(event))
        assertTrue(billedBouts(event.copy(fights=saved.reversed())).isEmpty())
        assertTrue(billedBouts(event.copy(fights=saved+saved.first())).isEmpty())
        assertEquals(saved.take(2),billedBouts(event.copy(fights=saved.take(2)+saved.last().copy(group="Prelims"))))
    }

    @Test fun layoutPreferencesAndMissingVariants() {
        val e=game.copy(thumbnail="https://thumb",poster="https://poster",banner="https://banner")
        val all=SportPolicy(true)
        assertEquals(e.thumbnail,artChoices(e,SportShape.Landscape,all).first())
        assertEquals(e.banner,artChoices(e,SportShape.Strip,all).first())
        assertFalse(e.poster in artChoices(e,SportShape.Strip,all,landscapeOnly=true))
        assertEquals(e.poster,artChoices(e,SportShape.Portrait,all).first())
        val off=SportPolicy(false,mapOf(SportField.Thumb to "Off"))
        assertEquals(e.poster,artChoices(e.copy(banner=null),SportShape.Landscape,off).single())
        assertTrue(artChoices(game,SportShape.Landscape,all).isEmpty())
    }

    @Test fun migrationPreservesOrderAndVisibility() {
        val layout=HomeLayout.fromPreferences(null,emptySet(),"Watchlist,Teams,Ufc",setOf("Teams","Ufc"))
        assertFalse(layout.visible(HomeRow.Sport))
        assertEquals(listOf(HomeRow.Watchlist,HomeRow.Teams,HomeRow.Ufc,HomeRow.Sport),layout.order.take(4))
        assertTrue(HomeLayout.fromPreferences(null,emptySet(),"Sport,Teams,Ufc",setOf("Teams","Ufc")).visible(HomeRow.Sport))
    }
}
