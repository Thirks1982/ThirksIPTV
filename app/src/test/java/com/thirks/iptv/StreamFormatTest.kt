package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class StreamFormatTest {
    private val account=Xtream("https://example.org","user","pass")
    private val live=Channel("Sport","https://example.org/live/user/pass/42.ts",streamId="42")

    @Test fun xtreamOffersTheThreePlaybackFormats() {
        assertTrue(StreamUrl.canChangeFormat(live,account))
        assertEquals(live.url,StreamUrl.resolve(live,account,"auto"))
        assertEquals(live.url,StreamUrl.resolve(live,account,"ts"))
        assertEquals(live.url.removeSuffix(".ts")+".m3u8",StreamUrl.resolve(live,account,"m3u8"))
    }

    @Test fun fixedAndNonLiveStreamsDoNotOfferInapplicableFormatControls() {
        assertFalse(StreamUrl.canChangeFormat(null,account))
        assertFalse(StreamUrl.canChangeFormat(live,null))
        assertFalse(StreamUrl.canChangeFormat(live.copy(type="movie"),account))
        assertFalse(StreamUrl.canChangeFormat(live.copy(url="https://example.net/stream"),account))
        assertFalse(StreamUrl.canChangeFormat(live.copy(streamId="999"),account))
    }
}
