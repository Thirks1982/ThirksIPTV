package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class PlaybackTransportTest {
    @Test fun estimatesFinishFromRemainingTimeAndSpeed() {
        assertEquals(61000L,finishAt(1000L,90000L,30000L,1f))
        assertEquals(31000L,finishAt(1000L,90000L,30000L,2f))
        assertNull(finishAt(1000L,-1L,0L,1f))
        assertNull(finishAt(1000L,30000L,30000L,1f))
        assertNull(finishAt(1000L,30000L,0L,0f))
    }

    @Test fun bothEnginesUseTheSameTransportControls() {
        val transport=object:PlaybackTransport {
            override var currentPosition=5000L
            override val duration=30000L
            override var playWhenReady=false
            override val isPlaying get()=playWhenReady
            override fun play(){playWhenReady=true}
            override fun pause(){playWhenReady=false}
            override fun seekTo(position:Long){currentPosition=position}
        }
        PlayerControls.togglePlay(transport)
        assertTrue(transport.isPlaying)
        PlayerControls.seekBy(transport,-10000L)
        assertEquals(0L,transport.currentPosition)
        PlayerControls.seekBy(transport,40000L)
        assertEquals(29000L,transport.currentPosition)
        PlayerControls.togglePlay(transport)
        assertFalse(transport.isPlaying)
    }
}
