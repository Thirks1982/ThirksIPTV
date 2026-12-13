package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class ContinueWatchingTest {
    @Test fun tenMinuteBoundaryAndDismissal() {
        val entry = WatchProgress(Channel("Film", "local"), 900000L, 1500000L, 0L)
        assertTrue(entry.showOnHome())
        assertFalse(entry.copy(pos = entry.pos + 1).showOnHome())
        assertFalse(entry.copy(hidden = true).showOnHome())
        assertTrue(entry.copy(dur = 0).showOnHome())
    }
}
