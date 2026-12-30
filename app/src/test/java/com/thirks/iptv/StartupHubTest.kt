package com.thirks.iptv

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class StartupHubTest {
    @Test fun normalAndRecoveryHaveIndependentSessionState() {
        val home=AppSession(false)
        assertEquals("Home",home.tab)
        home.full=true
        home.changeStream=true
        home.tab="Movies"
        val recovery=AppSession(true)
        assertEquals("Settings",recovery.tab)
        assertFalse(recovery.full)
        assertFalse(recovery.changeStream)
        assertNull(recovery.playing)
        assertEquals("Movies",home.tab)
    }

    @Test fun startupOnlyWaitsForColdUpdateAndUserDecision() {
        assertEquals(StartupStep.Library,initialStartupStep(false,false))
        assertEquals(StartupStep.Library,initialStartupStep(true,true))
        val check=initialStartupStep(true,false)
        assertEquals(StartupStep.Library,check.advance(false))
        val offer=check.advance(true)
        assertEquals(StartupStep.Offer,offer)
        assertEquals(StartupStep.Library,offer.advance(false))
        val accepted=offer.advance(true)
        assertEquals(StartupStep.Review,accepted)
        assertEquals(StartupStep.Library,accepted.advance(false))
    }

    @Test fun offlineTimeoutAndCancellation()=runBlocking {
        assertEquals(12,startupRelease { 12 })
        assertNull(startupRelease<Int> { throw java.io.IOException() })
        assertNull(startupRelease<Int>(20) { awaitCancellation() })
        try {
            startupRelease<Int> { throw CancellationException() }
            fail("Leaving startup must cancel the check")
        } catch (_:CancellationException) { }
    }

    @Test fun localQuotesBalanceErasAndNeverRepeat() {
        val recent=(0..7).toList()
        val deck=quoteDeck(recent)
        assertEquals(filmLines.size-recent.size,deck.size)
        assertTrue(deck.none { it in recent })
        assertEquals(deck.size,deck.map { filmLines[it].line }.distinct().size)
        val decades=deck.take(7).map { filmLines[it].film.substringAfterLast('(').take(3).toInt().coerceAtLeast(196) }
        assertEquals((196..202).toSet(),decades.toSet())
    }

    @Test fun revealRequiresMatchingMeasuredRowsAcrossFrames() {
        val keys=listOf("Featured","Watchlist","customise")
        val row=MeasuredHomeRow(0,"Featured",0,348)
        val frame=listOf(row)
        assertTrue(homeFrameReady(keys,3,frame,frame))
        assertFalse(homeFrameReady(keys,2,frame,frame))
        assertFalse(homeFrameReady(keys.reversed(),3,frame,frame))
        assertFalse(homeFrameReady(keys,3,frame,listOf(row.copy(height=300))))
        assertFalse(homeFrameReady(keys,3,emptyList(),emptyList()))
        val empty=listOf(row.copy(height=0))
        assertFalse(homeFrameReady(keys,3,empty,empty))
    }

    @Test fun twoCompleteTvShelvesAndNineOutlines() {
        for(d in listOf(2,4)) {
            val g=hubGeometry(888*d,496*d,d.toFloat(),20*d,1f)
            assertEquals(9,g.columns)
            assertEquals(88*d,g.card-6*d)
            assertTrue(g.columns*g.card+8*5*d<=888*d)
            assertEquals(496*d,g.hero+2*g.shelf+9*d)
            assertEquals(166*d,g.shelf)
        }
        assertEquals(10,hubGeometry(1776,992,2f,36,.9f).columns)
        assertEquals(8,hubGeometry(1776,992,2f,45,1.13f).columns)
    }

    @Test fun remoteKeepsWholeRowsAndHorizontalPosition() {
        assertEquals(0,hubAnchor(0,1,2))
        assertEquals(1,hubAnchor(0,2,2))
        assertEquals(1,hubAnchor(1,2,2))
        assertEquals(0,hubAnchor(1,0,2))
        assertEquals(3,hubAnchor(1,3,1))
    }
}
