package com.thirks.iptv

import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class LiveRefinementTest {
    private val hd=Channel("Station HD","one","News",streamId="1",archiveDays=1)
    private val sd=hd.copy(name="Station SD",group="Local",url="two",streamId="2")
    private val show=Prog(1000,61000,"The News","Headlines")

    @Test fun mergedGroupSelectionSharesFavouriteAndRecent() {
        val keys=LiveIdentity.automaticKeys(listOf(hd,sd))
        val id=keys.getValue(hd)
        assertEquals(id,keys[sd])
        val rows=listOf(sd,hd)
        val index=LiveChannelIndex(rows,listOf(hd),rows,listOf(hd),emptySet(),rows,
            mapOf(id to rows),mapOf(id to 0),keys,listOf("News","Local"))
        assertEquals(listOf("News","Local"),index.groups)
        assertSame(index.merged,index.filterGroup(null))
        assertEquals(listOf(sd),index.filterGroup("Local"))
        assertEquals(listOf(hd),index.filterGroup("★"))
        assertTrue(index.filterGroup("Hidden").isEmpty())
        assertEquals(listOf(sd),visibleHistory(rows,keys,emptySet()))
        assertTrue(visibleHistory(rows,keys,setOf(id)).isEmpty())
    }

    @Test fun restoredFocusRemainsInBoundedGuideWindow() {
        val rows=List(2000) { hd.copy(streamId="$it") }
        for(first in listOf(0,7,8,15,159,1989,1999)) {
            val visible=channelWindow(rows,first)
            assertTrue(visible.size<=32)
            assertEquals(rows[first],visible[first%8])
            assertTrue(visible.containsAll(rows.drop(first).take(10)))
        }
        assertTrue(channelWindow(emptyList(),800).isEmpty())
        assertEquals(-72,guideOffset(-73))
        assertEquals(48,guideOffset(66))
        assertEquals(0,guideOffset(0))
    }

    @Test fun sameGuideTargetKeepsPositionAndExplicitJumpsUseLocalIndices() {
        val rows=listOf(sd,hd)
        assertEquals(-1,guideFocusIndex(rows,emptyMap(),"1","1",Channel::streamId))
        assertEquals(1,guideFocusIndex(rows,mapOf("1" to 1),"1","2") { error("Unexpected scan") })
        assertEquals(0,guideFocusIndex(listOf(hd),emptyMap(),"1","2",Channel::streamId))
        assertEquals(-1,guideFocusIndex(listOf(sd),emptyMap(),"1",null,Channel::streamId))
    }

    @Test fun programmeTimingAndArchiveRespectAvailability() {
        assertEquals(0f,guideFraction(show,1))
        assertEquals(.5f,guideFraction(show,31000))
        assertEquals(1f,guideFraction(show,62000))
        assertFalse(archiveAvailable(hd,show,60000))
        assertTrue(archiveAvailable(hd,show,61000))
        assertFalse(archiveAvailable(hd.copy(archiveDays=0),show,62000))
        assertFalse(archiveAvailable(hd.copy(streamId=""),show,62000))
        assertFalse(archiveAvailable(hd,show,86401001))
    }

    @Test fun observationDoesNotUpgradeAdvertisedVariant() {
        val result=LiveQuality.Result(720,"720p · AVC",500,0,0,"Played",1)
        assertEquals("Verified · 720p · AVC",liveQualityLabel(hd,result,true))
        assertEquals("Last observed · 720p · AVC",liveQualityLabel(hd,result,false))
        assertEquals("Advertised · HD",liveQualityLabel(hd,null,false))
        assertEquals("Quality unknown",liveQualityLabel(hd.copy(name="Station"),null,false))
    }

    @Test fun rapidSwitchWaitsForCleanupAndRequiresRoute() {
        var now=10L
        val gate=MediaHandoff { now }
        assertTrue(gate.acquire(gate.retire()))
        val old=gate.retire(true)
        val replacement=gate.retire(true)
        assertFalse(gate.current(old))
        assertFalse(gate.clear())
        val ui=Thread.currentThread()
        val closed=CompletableFuture<Thread>()
        SharedHttp.closeNetwork(ui) { gate.released();closed.complete(Thread.currentThread()) }
        assertNotSame(ui,closed.get(4,TimeUnit.SECONDS))
        assertFalse(gate.clear())
        now+=750
        assertTrue(gate.current(replacement))
        assertFalse(canPrepareReplacement(gate.clear(),true,false))
        assertTrue(canPrepareReplacement(gate.clear(),true,true))
    }
}
