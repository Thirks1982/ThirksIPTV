package com.thirks.iptv

import java.net.ServerSocket
import java.net.InetAddress
import kotlinx.coroutines.*
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.*
import org.junit.Test

class AiTransportTest {
    @Test(timeout=30000) fun delayedGroundedReplyOutlivesDefaultReadTimeout() {
        val original=SharedHttp.client().readTimeoutMillis
        ServerSocket(0,1,InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout=5000
            runBlocking {
                val mock=launch(Dispatchers.IO) {
                    server.accept().use { socket ->
                        socket.soTimeout=5000
                        val input=socket.getInputStream().bufferedReader()
                        assertTrue(input.readLine().startsWith("POST "))
                        while(!input.readLine().isNullOrEmpty()) Unit
                        delay(11000)
                        val data="""{"candidates":[{"finishReason":"STOP","content":{"parts":[{"text":"{\"missing\":true}"}]},"groundingMetadata":{"webSearchQueries":["test"]}}],"usageMetadata":{"promptTokenCount":78,"candidatesTokenCount":5,"totalTokenCount":83}}"""
                        socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Length: "+data.length+"\r\n\r\n"+data).toByteArray())
                    }
                }
                val request=Request.Builder().url("http://127.0.0.1:${server.localPort}/generateContent")
                    .post("".toRequestBody()).build()
                val reply=AiRest.parse(AiRest.send(request),AiModel.SEARCH)
                assertTrue(reply.reportedMissing())
                assertEquals(AiMeter(78,5,0,1),reply.meter)
                mock.join()
            }
        }
        assertEquals(original,SharedHttp.client().readTimeoutMillis)
    }
}
