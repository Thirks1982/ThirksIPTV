package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class WorkloadTest {
    @Test fun modesAndBounds() {
        val state = WorkState(foreground = true, input = 90)
        assertEquals(Mode.Startup, state.mode(100))
        val ready = state.copy(ready = true)
        assertEquals(Mode.InteractiveBrowsing, ready.mode(100))
        assertEquals(Mode.IdleForeground, ready.mode(20000))
        assertEquals(Mode.Background, ready.copy(foreground = false).mode(100))
        assertEquals(Mode.ActivePlayback, ready.copy(playing = true).mode(100))
        assertEquals(990L, ready.waitMs(100, 0, 2))
        assertEquals(0L, ready.copy(input = 30000).waitMs(30000, 0, 2))
        assertNull(ready.copy(running = 1).waitMs(2000, 0, 1))
        assertNull(ready.copy(running = 2).waitMs(2000, 0, 3))
        assertNull(ready.copy(fullscreen = true).waitMs(40000, 0, 2))
    }
    @Test fun trimsAndHeartbeat() {
        assertEquals(Pressure.Moderate, pressure(20))
        assertEquals(Pressure.Low, pressure(10))
        assertEquals(Pressure.Critical, pressure(15))
        assertFalse(journalDue("Home", "Home", 1000))
        assertTrue(journalDue("Home", "Home", 30000))
        assertTrue(journalDue("Home", "Player", 1000))
    }
}
