package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class HomePlaybackTest {
    @Test fun previewTargetsSavedCardsBeyondFirstPage() {
        val channels=(0..400).map { Channel("Movie $it","",type="movie",streamId="$it") }
        val requested=listOf(channels[311],channels[200],channels[311],Channel("Missing",""))
        assertEquals(listOf(311,200),HomePreview.locate(channels,requested))
        assertEquals(120,HomePreview.locate(channels,channels).size)
    }

    @Test fun previewRejectsInvalidAndDuplicateDatabasePointers() {
        assertEquals(listOf(9,2),HomePreview.ordinals("9,,x,-1,2,9,999999999999"))
        assertEquals(120,HomePreview.ordinals((0..300).joinToString(",")).size)
    }

    @Test fun startupSamplesKeepOnlyFiveValidDurations() {
        assertEquals(listOf(20L),recentHomeSamples("broken,-1",20))
        assertEquals(listOf(2L,3L,4L,5L,6L),recentHomeSamples("1,2,3,4,5",6))
    }

    @Test fun homeKeysSurviveInsertionAndDistinguishRepeatedIds() {
        val a=Channel("A","",streamId="1")
        val b=Channel("B","",streamId="2")
        val before=homeCardKeys(listOf(a,a))
        assertEquals(2,before.distinct().size)
        assertEquals(before,homeCardKeys(listOf(b,a,a)).drop(1))
    }

    @Test fun alternateBackdropSkipsTileAcrossImageSizes() {
        val art=Ratings.CinematicArt("main.jpg",alternatives=listOf("w1280/tile.jpg","w1280/other.jpg"))
        assertEquals("w1280/other.jpg",art.backgroundFor("w500/tile.jpg?size=small"))
        assertEquals("main.jpg",art.copy(alternatives=emptyList()).backgroundFor("tile.jpg"))
    }
    @Test fun bufferingIsIndependentOfPrepareAndSeek() {
        val timing=StartupTiming()
        assertNull(timing.bufferMs(120))
        timing.seeking(140)
        timing.buffering(150,true)
        timing.buffering(180,true)
        timing.sought(190)
        timing.buffering(200,false)
        timing.buffering(230,true)
        timing.rendered(250,100)
        timing.buffering(280,true)
        assertEquals(70L,timing.bufferMs(300))
        assertEquals(50L,timing.seekMs)
        assertEquals(150L,timing.firstFrameMs)
    }
}
