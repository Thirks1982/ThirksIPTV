package com.thirks.iptv

import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class DropboxAccessTest {
    @Test fun concurrentRejectionsShareOneRefresh() {
        var calls=0
        val access=DropboxAccess { calls++; "new" }.apply { reset("old") }
        val barrier=CyclicBarrier(2)
        val pool=Executors.newFixedThreadPool(2)
        try {
            val results=List(2) {
                pool.submit<ByteArray> {
                    access.execute {
                        if(it=="old") { barrier.await(5,TimeUnit.SECONDS); null }
                        else it.toByteArray()
                    }
                }
            }
            results.forEach { assertArrayEquals("new".toByteArray(),it.get(10,TimeUnit.SECONDS)) }
            assertEquals(1,calls)
        } finally { pool.shutdownNow() }
    }

    @Test fun failedRefreshStopsAndClearsRejectedToken() {
        var calls=0
        val access=DropboxAccess { if(++calls==1) error("sensitive") else "new" }.apply { reset("old") }
        var sent=0
        val error=assertThrows(CloudFailure::class.java) { access.execute { sent++; null } }
        assertFalse(error.safe.contains("sensitive"))
        assertEquals(1,sent)
        assertArrayEquals("new".toByteArray(),access.execute { it.toByteArray() })
    }

    @Test fun secondRejectionStops() {
        var calls=0
        val access=DropboxAccess { calls++; "new" }.apply { reset("old") }
        var sent=0
        assertThrows(CloudFailure::class.java) { access.execute { sent++; null } }
        assertEquals(2,sent)
        assertEquals(1,calls)
    }
}
