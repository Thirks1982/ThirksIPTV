package com.thirks.iptv

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.Protocol
import okhttp3.ResponseBody.Companion.toResponseBody

class RequestWorkTest {
    @Test fun sharedReadSurvivesOneCancellation() = runBlocking {
        val reads = SharedReads<String, Int>(2)
        val release = CompletableDeferred<Int>()
        val first = async(start=CoroutineStart.UNDISPATCHED) { reads.get("same") { release.await() } }
        val second = async(start=CoroutineStart.UNDISPATCHED) { reads.get("same") { error("duplicate") } }
        first.cancelAndJoin()
        release.complete(42)
        assertEquals(42, second.await())
        assertEquals(7, reads.get("same") { 7 })
    }

    @Test fun parallelReadsBounded() = runBlocking {
        val reads = SharedReads<Int, Int>(2)
        val running = AtomicInteger()
        val peak = AtomicInteger()
        List(12) { i -> async { reads.get(i) {
            peak.accumulateAndGet(running.incrementAndGet(), ::maxOf)
            delay(15)
            running.decrementAndGet()
        } } }.awaitAll()
        assertEquals(2, peak.get())
    }

    @Test fun cancellationReachesBlockedExchange() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Boolean>()
        val fake = OkHttpClient.Builder().addInterceptor { chain ->
            entered.complete(Unit)
            val until = System.nanoTime() + 3000000000L
            while (!chain.call().isCanceled() && System.nanoTime() < until) {
                try { Thread.sleep(5) } catch (_: InterruptedException) { }
            }
            cancelled.complete(chain.call().isCanceled())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .message("test").code(200).body("".toResponseBody()).build()
        }.build()
        val job = launch { requestIO { HttpExchange(URL("https://example.org/"),fake).use { it.status } } }
        withTimeout(5000) { entered.await() }
        job.cancelAndJoin()
        assertTrue(cancelled.await())
    }

    @Test fun defaultConfigurationsKeepTimeoutAndRedirectPolicy() {
        val first = SharedHttp.configured(1234,5678,false)
        assertSame(first, SharedHttp.configured(1234,5678,false))
        assertNotSame(first, SharedHttp.configured(1234,5678,true))
        assertEquals(5678, first.writeTimeoutMillis)
        assertEquals(5678, first.readTimeoutMillis)
        assertEquals(1234, first.connectTimeoutMillis)
        assertFalse(first.followSslRedirects)
    }
}
