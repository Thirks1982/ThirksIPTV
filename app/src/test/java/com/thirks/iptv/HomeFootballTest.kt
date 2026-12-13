package com.thirks.iptv

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class HomeFootballTest {
    @Test fun cinematicHomeDefaultsAndHeadings() {
        val layout = HomeLayout()
        assertEquals("Below featured",layout.position)
        assertFalse(layout.alwaysShowBanner)
        assertEquals("Premier League fixtures",layout.heading("eng.1","Premier League"))
        assertEquals("Live now",layout.heading("live","Live now"))
        assertEquals("My teams",layout.heading("mine",null))
        assertEquals("UFC fight cards",layout.heading("ufc","UFC"))
    }

    @Test fun preservesSidesAndArtwork() {
        val raw = JsonParser.parseString("""{"date":"2026-12-13T14:00Z","id":"42","competitions":[{
            "venue":{"fullName":"City Ground"},"competitors":[
            {"homeAway":"away","team":{"displayName":"Visitors","logos":[{"href":"away.png"}]}},
            {"homeAway":"home","team":{"displayName":"Hosts","logo":"home.png","color":"ff0022"}}
        ]}]}""").asJsonObject
        val e = Sports.parseEspnEvent(raw,"Premier League","eng.1")!!
        assertEquals("home.png",e.homeBadge)
        assertEquals("away.png",e.awayBadge)
        assertEquals("ff0022",e.homeColour)
        assertEquals("City Ground",e.venue)
    }

    @Test fun sortsAndFiltersFixtures() {
        val now = 1700000000000L
        val e = SportEvent("1","A","B","A v B","League","football",now + 60000)
        val live = e.copy(id="2", home="C", phase="in", start=now-30000)
        val result = upcomingFootball(listOf(e,e,live,e.copy(id="3",phase="post"),
            e.copy(id="4",kind="ufc"),e.copy(id="5",home="D",start=now-14400000)),now)
        assertEquals(listOf(live,e),result)
    }

    @Test fun selectedCompetitionsOnly() {
        val home = HomeLayout("Below featured",setOf("eng.1","api-210"))
        assertTrue(home.includes("eng.1"))
        assertTrue(home.includes("api-210"))
        assertFalse(home.includes("api-141"))
        assertTrue(HomeLayout().includes("api-141"))
    }

    @Test fun liveScoreWinsWithoutLosingUpcomingFixtures() {
        val old = SportEvent("espn:1","Arsenal","Chelsea","Arsenal v Chelsea","Premier League","football",1700000000000L)
        val live = old.copy(id="api:2",score="1 - 0",phase="in")
        val next = old.copy(id="espn:3",start=old.start+86400000L)
        assertEquals(listOf(live,next),Sports.overlayLive(listOf(live),listOf(old,next)))
        assertEquals(listOf(old,next),Sports.overlayLive(emptyList(),listOf(old,next)))
    }
}
