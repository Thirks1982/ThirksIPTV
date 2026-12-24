package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class M3uTest {
    @Test fun quotedCommasAndAttributeLikeTextInTitle() {
        val channel=M3u.parse("""
            #EXTM3U
            #EXTINF:-1 tvg-id="abc" tvg-country="UK" group-title="TV, News" tvg-logo="a,b" catchup="append" catchup-source="a,b",News, Local, group-title="Title"
            #EXTVLCOPT:network-caching=1000
            stream
        """.trimIndent()).single()
        assertEquals(Channel("""News, Local, group-title="Title"""", "stream","TV, News","a,b","abc","UK"),channel)
    }

    @Test fun mixedQuotingAndPlainPlaylistsPreserveEntryBoundaries() {
        val rows=M3u.parse("""
            #EXTINF:-1 GROUP-TITLE = 'Songs, Hits' tvg-id=one tvg-logo="a\",b",Rock, Pop
            first
            #EXTINF:-1, Simple
            second
            #EXTINF:-1,
            ignored
        """.trimIndent())
        assertEquals(listOf(Channel("Rock, Pop","first","Songs, Hits","a\",b","one"),Channel("Simple","second")),rows)
    }
}
