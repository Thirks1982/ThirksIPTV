package com.thirks.iptv

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class HomeFootballTest {
    @Test fun homeSizeInheritanceAndPinnedOrder() {
        val pin=HomePin("pin:test","movie","Test catalogue")
        val layout=HomeLayout(defaultSize=HomeSize.Large,sizes=mapOf(pin.id to HomeSize.Small),pins=listOf(pin),slotOrder=listOf(pin.id,HomeRow.Featured.name))
        assertEquals(HomeSize.Small,layout.sizeFor(pin.id))
        assertEquals(HomeSize.Large,layout.sizeFor(HomeRow.Featured.name))
        assertEquals(listOf(pin.id,HomeRow.Featured.name),layout.slots.take(2))
    }

    @Test fun cinematicHomeDefaultsAndHeadings() {
        val layout = HomeLayout()
        assertEquals("Below featured",layout.position)
        assertEquals("Premier League fixtures",layout.heading("eng.1","Premier League"))
        assertEquals("Live now",layout.heading("live","Live now"))
        assertEquals("My teams",layout.heading("mine",null))
        assertEquals("UFC fight cards",layout.heading("ufc","UFC"))
    }

    @Test fun homeOrderMigratesLegacySportsPreferences() {
        val defaults = HomeLayout.fromPreferences(null, emptySet(), null, emptySet())
        assertEquals(listOf(HomeRow.Featured, HomeRow.Continue, HomeRow.RecentLive, HomeRow.Sport, HomeRow.Teams),
            defaults.order.take(5))
        val legacy = HomeLayout.fromPreferences("Below featured", setOf("eng.1"), null, emptySet())
        assertEquals(listOf(HomeRow.Featured, HomeRow.Sport, HomeRow.Teams), legacy.order.take(3))
        assertEquals(setOf("eng.1"), legacy.competitions)
        val hidden = HomeLayout.fromPreferences("Hidden", emptySet(), null, emptySet())
        assertEquals(setOf(HomeRow.Sport, HomeRow.Teams, HomeRow.Ufc, HomeRow.FavouriteLive), hidden.hidden)
    }

    @Test fun savedHomeOrderKeepsHiddenRowsAndAddsMissingSections() {
        val layout = HomeLayout.fromPreferences("Top", setOf("eng.1"), "Watchlist,Ufc,Watchlist,obsolete",
            setOf("Featured", "obsolete"))
        assertEquals(listOf(HomeRow.Watchlist, HomeRow.Ufc), layout.order.take(2))
        assertEquals(HomeRow.entries.toSet(), layout.order.toSet())
        assertEquals(HomeRow.entries.size, layout.order.size)
        assertFalse(layout.visible(HomeRow.Featured))
        assertTrue(layout.visible(HomeRow.Teams))
    }

    @Test fun legacySportsVisibilityKeepsExplicitlyHiddenCatalogueRows() {
        val layout = HomeLayout.fromPreferences("Hidden", emptySet(), null, setOf("Movies", "Shows"))
        assertFalse(layout.visible(HomeRow.Movies))
        assertFalse(layout.visible(HomeRow.Shows))
        assertFalse(layout.visible(HomeRow.Sport))
        assertTrue(layout.visible(HomeRow.RecentMovies))
    }

    @Test fun hiddenCatalogueRowsStayHiddenEvenIfARestoredPinSharesTheirId() {
        val layout = HomeLayout.fromPreferences(null, emptySet(), "Movies,Shows,RecentMovies,RecentShows",
            setOf("Movies", "Shows")).copy(
            pins = listOf(HomePin("Movies", "movie", "Legacy pin"), HomePin("pin:shows", "series", "Pinned shows"))
        )
        val slots = layout.displaySlots(HomeRow.entries.toSet())
        assertFalse("Movies" in slots)
        assertFalse("Shows" in slots)
        assertTrue("RecentMovies" in slots)
        assertTrue("RecentShows" in slots)
        assertTrue("pin:shows" in slots)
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
