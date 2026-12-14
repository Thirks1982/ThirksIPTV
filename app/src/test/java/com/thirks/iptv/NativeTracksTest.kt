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

    @Test fun retriesOnlyUntriedNativeAudio() {
        val surround=english.copy(index=2,mime="audio/true-hd")
        val captions=english.copy(index=3,type=TrackInfo.MEDIA_TRACK_TYPE_TIMEDTEXT)
        val tracks=listOf(french,surround,english,captions)
        assertEquals(english,nextNativeAudio(tracks,emptySet(),"en"))
        assertEquals(surround,nextNativeAudio(tracks,setOf(1),"en"))
        assertNull(nextNativeAudio(tracks,setOf(1,2),"en"))
    }

    @Test fun noAudioRequiresRenderedVideoAndRepeatedChecks() {
        assertNull(audioFallbackReason(false,false,null,2,true,false,false))
        assertNull(audioFallbackReason(false,false,null,3,false,false,false))
        assertNull(audioFallbackReason(false,true,null,3,true,false,false))
        assertNull(audioFallbackReason(false,false,"audio/ac3",3,true,false,false))
        assertNotNull(audioFallbackReason(false,false,null,3,true,false,false))
    }

    @Test fun explicitFailureOverridesMetadataButNeverSwitchesLiveOrMutedPlayback() {
        assertNotNull(audioFallbackReason(true,true,"audio/ac3",0,true,false,false))
        assertNull(audioFallbackReason(true,true,"audio/ac3",0,true,true,false))
        assertNull(audioFallbackReason(true,true,"audio/ac3",0,true,false,true))
        assertNull(audioFallbackReason(false,false,null,3,true,false,true))
    }
}
