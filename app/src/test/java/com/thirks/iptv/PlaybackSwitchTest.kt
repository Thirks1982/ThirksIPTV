package com.thirks.iptv

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PlaybackSwitchTest {
    private val provider=Xtream("https://example.invalid","test","fake")
    private fun item(id:Int,type:String="live")=Channel("Test $id",provider.host+"/$type/$id.ts",type=type,streamId="$id")

    @Test fun repeatedTransfersAndMovieToLiveWaitForClose()=runBlocking {
        var now=0L
        val gate=MediaHandoff { now }
        var ticket=gate.retire()
        assertFalse(gate.localTransfer(provider))
        repeat(30) { i ->
            val source=item(i,if(i==0) "movie" else "live")
            gate.opening(ticket,source,provider)
            assertTrue(gate.acquire(ticket))
            assertFalse(gate.drained())
            assertEquals(source,gate.outcome(true))
            assertNull(gate.outcome(true))
            val old=ticket
            ticket=gate.retire(true)
            assertFalse(gate.acquire(old))
            now+=1000
            assertFalse(gate.localTransfer(provider))
            gate.released()
            assertTrue(gate.drained())
            assertTrue(gate.awaitRelease(ticket,cooldown=false))
            assertFalse(gate.awaitRelease(old,cooldown=false))
            assertFalse(gate.clear())
            now+=750
            assertTrue(gate.awaitRelease(ticket))
            assertTrue(occupied("1 of 1 in use"))
            assertTrue(gate.localTransfer(provider))
            assertFalse(gate.localTransfer(provider.copy(user="different")))
        }
        now+=16000
        assertFalse(gate.localTransfer(provider))
    }

    @Test fun retryCloseReopenAndAttemptsStaySeparate() {
        var now=0L
        val gate=MediaHandoff { now }
        val stream=item(17,"movie")
        gate.opening(gate.retire(),stream,provider)
        assertEquals(stream,gate.outcome(false))
        assertNull(gate.outcome(false))
        val retry=gate.retire()
        now+=751
        assertTrue(gate.clear())
        assertFalse(gate.localTransfer(provider))
        gate.opening(retry,stream,provider)
        assertSame(stream,gate.outcome(true))
        val reopen=gate.retire()
        assertNull(gate.outcome(false))
        assertFalse(gate.current(retry))
        now+=751
        assertTrue(gate.localTransfer(provider))
        val addon=item(9,"addon")
        gate.opening(reopen,addon,null)
        assertSame(addon,gate.outcome(true))
        assertSame(addon,gate.outcome(false))
        gate.retire()
        assertNull(gate.outcome(true))
        assertFalse(MediaHandoff().localTransfer(provider))
    }

    @Test fun checksDisabledEvenForSavedOptIn() {
        assertFalse(MovieProbe.enabled)
    }
}
