package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class LiveChannelIndexTest {
    @Test fun legacyMergeVisibilityAndHistory() {
        val uk = Channel("News HD", "one", "UK")
        val alt = uk.copy(name = "News FHD", url = "two")
        val us = uk.copy(group = "US", url = "three")
        val rows = listOf(uk, alt, us)
        val ids = LiveIdentities(rows)
        fun build(manual: Map<String, String> = emptyMap(), visible: List<Channel> = rows) =
            LiveChannelIndex(ids, visible, listOf("US", "UK"), true, manual)
        val initial = build()
        assertEquals(2, initial.rows.size)
        assertEquals(listOf("US", "UK"), initial.groups)
        assertEquals(alt, initial.resolve(alt.copy(name = "Old listing")))
        assertEquals(uk, build(visible = listOf(uk)).resolve(alt))
        assertNotEquals(initial.key(uk), initial.key(us))
        assertEquals(1, build(mapOf(ids.source(us) to LiveIdentity.legacyKey(uk))).rows.size)
        assertEquals(3, build(mapOf(ids.source(alt) to "source:${ids.source(alt)}")).rows.size)
        assertEquals(2, initial.rows.size)
        assertNotEquals(SnapshotKey(rows), SnapshotKey(rows.toList()))
    }

    @Test fun largeCatalogue() {
        val rows = List(15000) { Channel("Station ${it / 2} " + if (it % 2 == 0) "HD" else "SD", "test$it", "UK") }
        val start = System.nanoTime()
        val index = LiveChannelIndex(LiveIdentities(rows), rows, listOf("UK"), true, emptyMap())
        val built = System.nanoTime()
        assertEquals(7500, index.rows.size)
        repeat(1000) { assertEquals(rows[it], index.resolve(rows[it].copy(logo = "old"))) }
        println("15000 live rows: build ${(built-start)/1000000} ms, 1000 history lookups ${(System.nanoTime()-built)/1000000} ms")
    }
}
