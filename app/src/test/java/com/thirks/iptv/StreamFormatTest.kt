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

    @Test fun catchupEncodesRawCredentialsOnceAndRecognisesLegacyPaths() {
        val special=account.copy(user="é /+%",pass="密?#&%2F")
        val url=XtreamClient(special).catchupUrl("42",0,30)
        assertTrue(url.startsWith("https://example.org/timeshift/%C3%A9%20%2F%2B%25/%E5%AF%86%3F%23%26%252F/30/"))
        assertTrue(StreamUrl.matchesAccount(url,special))
        assertTrue(StreamUrl.matchesAccount("${special.host}/timeshift/${special.user}/${special.pass}/30/old",special))
        assertFalse(StreamUrl.matchesAccount(url,account))
        assertEquals(url,StreamUrl.resolve(live.copy(url=url),special))
        assertTrue(XtreamClient(account).catchupUrl("42",0,30).startsWith("${account.host}/timeshift/user/pass/30/"))
    }
}
