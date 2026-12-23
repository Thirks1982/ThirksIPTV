package com.thirks.iptv

import java.util.concurrent.*
import org.junit.Assert.*
import org.junit.Test

class StoreRefreshTest {
    @Test fun settingsRemainAvailableAndRestoreInvalidatesPendingData() {
        val original=Store.state
        val started=CountDownLatch(1)
        val release=CountDownLatch(1)
        val pool=Executors.newFixedThreadPool(2)
        try {
            val first=pool.submit {
                Store.refresh({
                    assertFalse(Thread.holdsLock(Store))
                    started.countDown()
                    check(release.await(5,TimeUnit.SECONDS))
                }) { _,_ -> fail("Applied stale data") }
            }
            assertTrue(started.await(5,TimeUnit.SECONDS))
            synchronized(Store) { Store.state=original.copy(playlistUrl="changed") }
            val second=pool.submit {
                Store.refresh({ check(release.count==0L) }) { _,_ -> assertTrue(Thread.holdsLock(Store)) }
            }
            assertThrows(TimeoutException::class.java) { second.get(100,TimeUnit.MILLISECONDS) }
            release.countDown()
            assertTrue(assertThrows(ExecutionException::class.java) { first.get(5,TimeUnit.SECONDS) }.cause is IllegalStateException)
            second.get(5,TimeUnit.SECONDS)
        } finally {
            release.countDown()
            pool.shutdownNow()
            Store.state=original
        }
    }
}
