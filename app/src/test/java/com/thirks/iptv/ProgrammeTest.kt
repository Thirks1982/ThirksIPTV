package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class ProgrammeTest {
    @Test fun priority() {
        assertEquals(WorkMode.Startup,workMode(true,false,false,false,9000))
        assertEquals(WorkMode.InteractiveBrowsing,workMode(true,true,false,false,1999))
        assertEquals(WorkMode.IdleForeground,workMode(true,true,false,false,2000))
        assertEquals(WorkMode.MiniPlayer,workMode(true,true,true,false,2000))
        assertEquals(WorkMode.Fullscreen,workMode(true,true,true,true,0))
        assertEquals(WorkMode.Background,workMode(false,true,true,true,0))
        assertTrue(trimFraction(10)>trimFraction(15) && trimFraction(15)>trimFraction(40))
    }
    @Test fun cachedAndOffline() {
        assertTrue(homeUsable(true,true,true,true,20))
        assertTrue(homeUsable(true,true,false,false,0))
        assertFalse(homeUsable(true,false,true,false,20))
        assertFalse(homeUsable(false,true,true,false,20))
    }
    @Test fun customSlotsAndQuotes() {
        val layout=HomeLayout(slotOrder=listOf("Watchlist","Continue","Featured"),hidden=setOf(HomeRow.Continue))
        assertEquals(listOf("Watchlist","Featured"),layout.displaySlots(setOf(HomeRow.Featured,HomeRow.Watchlist,HomeRow.Continue)))
        assertTrue(filmLines.size>=45)
        repeat(100) { assertTrue(pickLine((0..7).toList())>7) }
    }
}
