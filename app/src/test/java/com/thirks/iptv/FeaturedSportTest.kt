package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class FeaturedSportTest {
    private val now = 1800000000000L
    private val game=SportEvent("espn:1","A","B","A v B","League","football",now+60000,phase="pre",leagueSlug="eng.1")
    private val fight=game.copy(id="ufc-espn:1",kind="ufc",title="UFC Fight Night",leagueSlug="ufc")

    @Test fun majorAndSelectedFixturesOnly() {
        val major=fight.copy(id="ufc-espn:2",title="UFC 350",start=now+1000000)
        val rows=listOf(game,fight,major,game.copy(id="2",leagueSlug="eng.2"),game.copy(id="3",phase="post"))
        assertEquals(listOf(game,major),featuredSport(rows,setOf("eng.1"),emptyList(),now))
        assertEquals(listOf(fight),featuredSport(listOf(fight),emptySet(),emptyList(),now))
    }

    @Test fun liveAndFavouritePriorityWithLimitedSpace() {
        val fav = game.copy(id="fav",home="Arsenal",start=now+600000)
        val live = game.copy(id="live",home="Chelsea",start=now-60000,phase="in")
        val later = game.copy(id="later",home="Leeds",start=now+500000)
        assertEquals(listOf(live,game,later),featuredSport(listOf(later,fav,game,live),setOf("eng.1"),listOf("Arsenal"),now))
    }

    @Test fun liveFavouriteThenNextUpAcrossSports() {
        val fav=game.copy(id="fav",home="Arsenal",phase="in",start=now-1000,leagueSlug="cup")
        val other=game.copy(id="other",home="Chelsea",phase="in",start=now-60000)
        val next=fight.copy(start=now+30000)
        assertEquals(listOf(fav,other,next,game),
            featuredSport(listOf(other,game,next,fav),setOf("eng.1"),listOf("Arsenal"),now))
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
        assertTrue(billedBouts(card.copy(fights=listOf(main.copy(billing=null)))).isEmpty())
    }

    @Test fun layoutPreferencesAndMissingVariants() {
        val e=game.copy(thumbnail="https://thumb",poster="https://poster",banner="https://banner")
        val all=SportPolicy(true)
        assertEquals(e.thumbnail,artChoices(e,SportShape.Landscape,all).first())
        assertEquals(e.banner,artChoices(e,SportShape.Strip,all).first())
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
