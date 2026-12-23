package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class GeminiTest {
    @Test fun onlyExplicitEnabledTestsCanSendCredentials() {
        val key="local-fixture"
        assertNull(GeminiApi.request(false,key))
        assertNull(GeminiApi.request(true,""))
        assertNull(GeminiApi.request(true,"bad\nheader"))
        val request=requireNotNull(GeminiApi.request(true,key))
        assertEquals("GET",request.method)
        assertNull(request.body)
        assertEquals("generativelanguage.googleapis.com",request.url.host)
        assertEquals("/v1beta/models",request.url.encodedPath)
        assertEquals(key,request.header("x-goog-api-key"))
        assertFalse(request.url.toString().contains(key))
    }

    @Test fun onlyReportValidModelNamesOnFirstPage() {
        val json="""{"models":[{"name":"models/gemini-test"},{"name":"models/gemini-test"},{"name":"models/other"},{"name":"malformed"}],"nextPageToken":"private"}"""
        val result=GeminiApi.summary(200,json)
        assertTrue(result.contains("gemini-test"))
        assertFalse(result.contains("private"))
        assertTrue(result.contains("first page"))
    }

    @Test fun errorsAndUnexpectedResponsesNeverEchoBodies() {
        for(code in listOf(200,301,400,401,403,429,500)) {
            val message=GeminiApi.summary(code,"sensitive fixture")
            assertFalse(message.contains("sensitive"))
            assertFalse(message.contains("Connected"))
        }
        assertTrue(GeminiApi.summary(429,"").contains("quota"))
        assertFalse(GeminiApi.summary(200,"{}").contains("Connected"))
    }
}
