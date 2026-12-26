package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class GridPerformanceTest {
    @Test fun duplicatePositionsAndStableKeys() {
        val ids = listOf("a","b","a","0:a")
        assertEquals(0, firstPositions(ids)["a"])
        val keys = occurrenceKeys(ids)
        assertEquals(ids.size, keys.distinct().size)
        assertEquals(keys, occurrenceKeys(listOf("z") + ids).drop(1))
    }

    @Test fun minuteTicksAlignAfterResume() {
        assertEquals(1L, nextMinuteDelay(119999))
        assertEquals(60000L, nextMinuteDelay(120000))
    }
}
