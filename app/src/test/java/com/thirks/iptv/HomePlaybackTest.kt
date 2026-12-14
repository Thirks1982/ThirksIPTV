package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class HomePlaybackTest {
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
