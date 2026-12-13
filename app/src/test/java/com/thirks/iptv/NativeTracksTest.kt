package com.thirks.iptv

import android.media.MediaPlayer.TrackInfo
import org.junit.Assert.*
import org.junit.Test

class NativeTracksTest {
    private val french=NativeTrack(0,TrackInfo.MEDIA_TRACK_TYPE_AUDIO,"fr","audio/ac3",true)
    private val english=NativeTrack(1,TrackInfo.MEDIA_TRACK_TYPE_AUDIO,"eng","audio/mp4a-latm",false)
    @Test fun choosesPreferredLanguageAndRetainsAutomaticSelection() {
        val tracks=listOf(english,french)
        assertEquals(english,preferredSound(tracks,"en"))
        assertEquals(french,preferredSound(tracks,""))
        assertEquals(french,preferredSound(tracks,"it"))
    }
    @Test fun selectsAudioIfDeviceHasNoDefault() {
        val caption=english.copy(type=TrackInfo.MEDIA_TRACK_TYPE_TIMEDTEXT)
        assertEquals(english,preferredSound(listOf(caption,english),""))
        assertNull(preferredSound(listOf(caption),"en"))
    }
    @Test fun requiresExplicitAtmosMetadata() {
        assertTrue(atmosSource("audio/eac3-joc"))
        assertTrue(atmosSource(null,"hvc1, ec+3"))
        assertFalse(atmosSource("audio/eac3","ec-3"))
        assertFalse(atmosSource("audio/true-hd"))
        assertFalse(atmosSource(null))
    }
}
