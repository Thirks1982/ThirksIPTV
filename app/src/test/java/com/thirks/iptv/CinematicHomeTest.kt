package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class CinematicHomeTest {
    @Test fun onlyNewTvLayoutsPrioritiseSport() {
        val fresh = HomeLayout.fromPreferences(null, emptySet(), null, emptySet(), true)
        assertEquals(listOf(HomeRow.Featured, HomeRow.Sport, HomeRow.Continue), fresh.order.take(3))
        val saved = HomeLayout.fromPreferences(null, emptySet(), "Watchlist,Continue,Sport", setOf("Featured"), true)
        assertEquals(listOf("Watchlist","Continue","Sport"), saved.displaySlots(HomeRow.entries.toSet()).take(3))
        assertFalse(saved.visible(HomeRow.Featured))
        assertEquals(HomeRow.Sport, HomeLayout.fromPreferences("Top", emptySet(), null, emptySet(), true).order.first())
    }

    @Test fun noPlaceholderMetadata() {
        val film = Channel("Film","",type="movie")
        assertEquals("", homeHeroMetadata(film.copy(releaseYear="N/A",rating="0")))
        assertEquals("2026", homeHeroMetadata(film.copy(releaseYear="2026")))
        assertEquals("2026    ★ 7.5", homeHeroMetadata(film.copy(releaseYear="2026", rating="7.5")))
    }

    @Test fun fourCardsFitWithPaddingAndGaps() {
        val card = homeShelfWidth(876f, 5f, 1f)
        assertEquals(876f, 4 * card + 3 * 5 + 4, .001f)
        assertTrue(homeShelfWidth(876f, 5f, HomeSize.Large.scale) > card)
        assertEquals(144f, homeShelfWidth(300f, 5f, 1f), .001f)
    }

    @Test fun railOnlyWaitsOnCollapsedFocusedEntries() {
        assertNull(homeRailDelay(null,false))
        assertEquals(2000L, homeRailDelay("Movies",false))
        assertNull(homeRailDelay("Movies",true))
    }
}
