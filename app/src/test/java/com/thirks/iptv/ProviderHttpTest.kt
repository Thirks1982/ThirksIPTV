package com.thirks.iptv

import java.io.IOException
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import java.net.URL
import org.junit.Assert.*
import org.junit.Test

class ProviderHttpTest {
    private class Reply(val url:URL, code:Int, size:String?) {
        var closed=false
        val body=object : ResponseBody() {
            private val data="12345".toResponseBody()
            override fun source()=data.source()
            override fun contentType()=data.contentType()
            override fun contentLength()=data.contentLength()
            override fun close() { closed=true; super.close() }
        }
        val exchange=HttpExchange(url,SharedHttp.client().newBuilder().addInterceptor { chain ->
            assertEquals(15000,chain.connectTimeoutMillis())
            assertEquals(60000,chain.readTimeoutMillis())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .message("test").code(code).body(body).apply {
                    if(size!=null) header("Content-Length",size)
                }.build()
        }.build())
    }

    @Test fun invalidationReplacesPoolsImmediatelyAndCleanupRunsOffCaller() {
        val original = SharedHttp.client()
        SharedHttp.invalidate()
        val replacement = SharedHttp.client()
        assertNotSame(original.connectionPool, replacement.connectionPool)
        val worker = java.util.concurrent.FutureTask { Thread.currentThread() }
        SharedHttp.cleanup.execute(worker)
        assertNotSame(Thread.currentThread(), worker.get(5, java.util.concurrent.TimeUnit.SECONDS))
        assertSame(replacement, SharedHttp.client())
    }

    @Test fun isolatedRequestsAndRoutePolicy() {
        val url=URL("https://example.org/")
        val client=SharedHttp.client()
        assertSame(client.connectionPool,client.newBuilder().build().connectionPool)
        assertFalse(SharedHttp.bound(url,null).redirects)
        var calls=0
        val fake=client.newBuilder().addInterceptor { chain ->
            val request=chain.request()
            assertEquals(if(calls++==0) "test" else null,request.header("Authorization"))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .message("test").code(200).body("".toResponseBody()).build()
        }.build()
        HttpExchange(url,fake).use { it.header("Authorization","test"); it.post(byteArrayOf()); it.status; it.status }
        HttpExchange(url,fake).use { it.status }
        assertEquals(2,calls)
    }

    @Test fun rejectsNonHttpAndRedactsFailures() {
        listOf("file:///private","ftp://example.org/private","bad private").forEach { url ->
            assertFalse(assertThrows(IOException::class.java) { providerStream(url) { throw AssertionError("Unexpected connection") } }.message!!.contains("private"))
        }
        val reply=Reply(URL("https://example.org/private"),401,null)
        assertFalse(assertThrows(IOException::class.java) { providerStream(reply.url.toString()) { reply.exchange } }.message!!.contains("private"))
        assertTrue(reply.closed)
    }

    @Test fun boundsActualBytesAndDisconnectsOnSuccessOrFailure() {
        val url=URL("http://example.org")
        for(size in listOf(null,"2","5")) {
            val reply=Reply(url,200,size)
            assertThrows(Exception::class.java) { providerStream(url.toString(),4) { reply.exchange }.limited(4) }
            assertTrue(reply.closed)
        }
        val reply=Reply(url,200,null)
        assertEquals("12345",String(providerStream(url.toString(),5) { reply.exchange }.limited(5)))
        assertTrue(reply.closed)
    }
}
