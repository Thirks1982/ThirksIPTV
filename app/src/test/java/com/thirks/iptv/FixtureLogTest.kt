package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class FixtureLogTest {
    @Test fun hidesSecretsAndKeepsFixtureParameters() {
        val url = "https://site.api.espn.com/soccer/eng.1/scoreboard?dates=202612&key=secret&limit=500"
        assertEquals("GET https://site.api.espn.com/soccer/eng.1/scoreboard?dates=202612&limit=500", FixtureLog.request(url))
        assertEquals("DNS lookup failed", FixtureLog.failure(java.net.UnknownHostException("secret")))
    }

    @Test fun boundedNewestFirstAndClearable() {
        FixtureLog.clear()
        repeat(105) { FixtureLog.add(FixtureTrace("Premier League", it.toString(), "HTTP 200", false)) }
        assertEquals(100, FixtureLog.snapshot().size)
        assertEquals("104", FixtureLog.snapshot().first().request)
        FixtureLog.clear()
        assertTrue(FixtureLog.snapshot().isEmpty())
    }
}
