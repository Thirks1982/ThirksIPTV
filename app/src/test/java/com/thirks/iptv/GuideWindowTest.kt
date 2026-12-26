package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test
import java.util.Date
import java.util.concurrent.Executors

class GuideWindowTest {
    @Test fun boundariesAreHalfOpen() {
        val range = GuideWindow(100,200)
        val current = Prog(90,150,"","")
        assertTrue(range.overlaps(current))
        assertFalse(range.overlaps(current.copy(stop=100)))
        assertFalse(range.overlaps(current.copy(start=200, stop=220)))
        assertEquals(50L, nextGuideChange(100,listOf(current)))
        assertEquals(60000L, nextGuideChange(150,listOf(current)))
    }

    private val format by UtcFormat("yyyyMMdd")
    @Test fun formatsAreSafeDuringConcurrentRefresh() {
        val pool = Executors.newFixedThreadPool(4)
        try {
            val rows = List(100) { i -> pool.submit<String> { format.format(Date(86400000L*(i%2))) } }
            rows.forEachIndexed { i, future -> assertEquals("1970010${1+i%2}", future.get()) }
        } finally { pool.shutdownNow() }
    }
}
