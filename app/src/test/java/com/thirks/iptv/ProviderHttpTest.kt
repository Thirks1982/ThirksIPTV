package com.thirks.iptv

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import org.junit.Assert.*
import org.junit.Test

class ProviderHttpTest {
    private class Reply(url:URL,val code:Int,val size:String?):HttpURLConnection(url) {
        var closed=false
        override fun disconnect() { closed=true }
        override fun usingProxy()=false
        override fun connect() {}
        override fun getResponseCode()=code
        override fun getHeaderField(name:String)=size
        override fun getInputStream()="12345".byteInputStream()
    }

    @Test fun rejectsNonHttpAndRedactsFailures() {
        listOf("file:///private","ftp://example.org/private","bad private").forEach { url ->
            assertFalse(assertThrows(IOException::class.java) { providerStream(url) { throw AssertionError("Unexpected connection") } }.message!!.contains("private"))
        }
        val reply=Reply(URL("https://example.org/private"),401,null)
        assertFalse(assertThrows(IOException::class.java) { providerStream(reply.url.toString()) { reply } }.message!!.contains("private"))
        assertTrue(reply.closed)
    }

    @Test fun boundsActualBytesAndDisconnectsOnSuccessOrFailure() {
        val url=URL("http://example.org")
        for(size in listOf(null,"2","5")) {
            val reply=Reply(url,200,size)
            assertThrows(Exception::class.java) { providerStream(url.toString(),4) { reply }.limited(4) }
            assertTrue(reply.closed)
        }
        val reply=Reply(url,200,null)
        assertEquals("12345",String(providerStream(url.toString(),5) { reply }.limited(5)))
        assertTrue(reply.closed && reply.connectTimeout>0 && reply.readTimeout>0)
    }
}
