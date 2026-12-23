package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

class GuideRefreshTest {
    private val rows=listOf(Prog(1000,2000,"title",""))

    @Test fun failureRetainsRowsAndRetriesImmediatelyButSuccessfulEmptyHasTtl() {
        var now=1L
        val cache=ShortGuide { now }
        assertTrue(cache.fetch("a") { rows })
        now+=600000
        for (response in listOf("{}", "bad", """{"epg_listings":[{}]}""", """{"error":1,"epg_listings":[]}""")) {
            assertFalse(cache.fetch("a") { shortListings(response.reader()) { it } })
            assertEquals(rows,cache["a"])
        }
        assertTrue(cache.fetch("a") { rows })
        now+=600000
        assertFalse(cache.fetch("a") { shortListings("""{"epg_listings":[]}""".reader()) { it } })
        assertTrue(cache["a"].isEmpty())
        assertFalse(cache.fetch("a") { throw AssertionError("unexpected download") })
        now+=600000
        assertTrue(cache.fetch("a") { rows })
    }

    @Test fun slowDownloadDoesNotBlockOtherChannelsOrDuplicateRequests() {
        val cache=ShortGuide()
        val started=CountDownLatch(1)
        val finish=CountDownLatch(1)
        val task=FutureTask<Boolean> {
            cache.fetch("a") {
                started.countDown()
                check(finish.await(3,TimeUnit.SECONDS))
                throw java.io.IOException()
            }
        }
        Thread(task).start()
        try {
            assertTrue(started.await(2,TimeUnit.SECONDS))
            assertFalse(cache.fetch("a") { throw AssertionError() })
            assertTrue(cache.fetch("b") { rows })
            assertEquals(rows,cache["b"])
        } finally { finish.countDown() }
        assertFalse(task.get(2,TimeUnit.SECONDS))
        assertTrue(cache.fetch("a") { rows })
    }

    @Test fun batchesBoundWritesAndFlushFinalRows() {
        val sizes=mutableListOf<Int>()
        val batch=GuideBatch { sizes.add(it.size) }
        repeat(513) { batch.add("a", rows.single()) }
        batch.flush()
        assertEquals(listOf(256,256,1), sizes)
    }
}
