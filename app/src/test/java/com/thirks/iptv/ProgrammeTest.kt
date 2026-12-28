package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class ProgrammeTest {
    @Test fun priority() {
        assertEquals(WorkMode.Startup,workMode(true,false,false,false,9000))
        assertEquals(WorkMode.InteractiveBrowsing,workMode(true,true,false,false,1999))
        assertEquals(WorkMode.IdleForeground,workMode(true,true,false,false,2000))
        assertEquals(WorkMode.MiniPlayer,workMode(true,true,true,false,2000))
        assertEquals(WorkMode.Fullscreen,workMode(true,true,true,true,0))
        assertEquals(WorkMode.Background,workMode(false,true,true,true,0))
        assertTrue(trimFraction(10)>trimFraction(15) && trimFraction(15)>trimFraction(40))
    }
    @Test fun cachedAndOffline() {
        assertTrue(homeUsable(true,true,true,true,20))
        assertTrue(homeUsable(true,true,false,false,0))
        assertFalse(homeUsable(true,false,true,false,20))
        assertFalse(homeUsable(false,true,true,false,20))
    }
    @Test fun customSlotsAndQuotes() {
        val layout=HomeLayout(slotOrder=listOf("Watchlist","Continue","Featured"),hidden=setOf(HomeRow.Continue))
        assertEquals(listOf("Watchlist","Featured"),layout.displaySlots(setOf(HomeRow.Featured,HomeRow.Watchlist,HomeRow.Continue)))
        assertTrue(filmLines.size>=45)
        repeat(100) { assertTrue(pickLine((0..7).toList())>7) }
    }
    @Test fun exactEmbedOnly() {
        val good="https://www.youtube-nocookie.com/embed/abcDE123_-4"
        assertTrue(allowedTrailer("$good?autoplay=1"))
        for(url in listOf(good.replace("https","http"),good.replace(".com",".com.evil"),good+"/more",
                good.replace("www.","evil@www."),good.replace("/embed/","/embed%2F"),"https://evil.example/?next=$good")) {
            assertFalse(url,allowedTrailer(url))
        }
    }
    @Test fun boundedGuide() {
        val ids=(0..129).map(Int::toString)
        val batches=guideBatches(ids+ids)
        assertEquals(listOf(64,64,2),batches.map { it.size })
        assertEquals(ids,batches.flatten())
    }
    @Test fun closeBeforeExecute() {
        val exchange=HttpExchange(java.net.URL("https://example.invalid/"))
        exchange.close()
        exchange.close()
        assertThrows(java.io.IOException::class.java) { exchange.status }
    }
    @Test fun warmAndRecoveryBypass() {
        assertTrue(showCinema(true,false))
        assertFalse(showCinema(false,false))
        assertFalse(showCinema(true,true))
        assertFalse(showCinema(true,false,false))
    }
    @Test fun changedOrdinalAndIdentity() {
        val a=Channel("Test HD","a",streamId="1")
        val b=a.copy(name="Test SD",url="b",streamId="2")
        val old=listOf(a,b)
        assertFalse(catalogueChanged(old,0,a.copy()))
        assertTrue(catalogueChanged(old,0,b))
        assertTrue(catalogueChanged(old,2,b))
        val keys=LiveIdentity.automaticKeys(old)
        assertEquals(keys[a],keys[b])
        assertNotEquals(LiveIdentity.source(a),LiveIdentity.source(b))
    }
    @Test fun automaticProbesRemainDisabled() { assertFalse(MovieProbe.enabled) }
    @Test fun hiddenInputCannotMarkHomeCached() {
        val rows=setOf(HomeRow.Movies,HomeRow.Sport,HomeRow.Featured)
        val cards=mapOf("pin" to listOf(Channel("News","a")))
        assertFalse(hasDisplayedCache(listOf("Sport","Featured"),false,cards,rows,emptySet()))
        assertTrue(hasDisplayedCache(listOf("pin"),false,cards,rows,emptySet()))
        assertTrue(hasDisplayedCache(listOf("Movies"),false,cards,rows,emptySet()))
    }
    @Test fun shortGuideBeforeDatabaseAndMergedFallback() {
        val a=Channel("Sports","a",streamId="1")
        val b=a.copy(tvgId="Other",streamId="2")
        val rows=listOf(Prog(10,20,"Game",""))
        assertEquals(rows,guideFallback(listOf(a,b),emptyMap()) { if(it=="2") rows else emptyList() })
        assertEquals(rows,guideFallback(listOf(b),mapOf("other" to rows)) { error("Unexpected fallback") })
    }
    @Test fun staleOrChangedVpnCannotAuthorize() {
        assertTrue(protectedRouteReady(true,false,false,10,20,1) { 1 })
        assertFalse(protectedRouteReady(true,false,false,10,20,1) { 2 })
        assertFalse(protectedRouteReady(true,false,false,10,20,1) { null })
        assertFalse(protectedRouteReady(true,false,false,10,180011,1) { error("Expired") })
        assertFalse(protectedRouteReady(true,true,false,10,20,1) { 1 })
        assertFalse(protectedRouteReady(true,false,true,10,20,1) { 1 })
    }
}
