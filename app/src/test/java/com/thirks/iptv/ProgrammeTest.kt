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
}
