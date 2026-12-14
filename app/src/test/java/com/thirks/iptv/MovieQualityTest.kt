package com.thirks.iptv

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class MovieQualityTest {
    @Test fun cinemaDimensions() {
        assertEquals(2160,MovieQuality.lines(3840,1600))
        assertEquals(1080,MovieQuality.lines(1920,804))
        assertEquals(720,MovieQuality.lines(1280,544))
    }
    @Test fun titleTags() {
        assertEquals(2160,MovieQuality.titleLines("UK | Name [4K]"))
        assertEquals(720,MovieQuality.titleLines("Title.720p.WEB"))
        assertEquals(0,MovieQuality.titleLines("The 720 (2026)"))
        assertEquals("",MovieQuality.recording("Camera Test"))
        assertEquals("TS",MovieQuality.recording("Title HDTS"))
        assertEquals("CAM",MovieQuality.recording("Name.HDCAM.1080p"))
    }
    @Test fun hideLowQuality() {
        val rules=QualityRules(1080)
        assertFalse(rules.accepts(720,""))
        assertFalse(rules.accepts(2160,"CAM"))
        assertTrue(rules.accepts(1080,""))
        assertTrue(rules.accepts(0,""))
        assertFalse(rules.copy(hideUnknown=true).accepts(0,""))
    }
    @Test fun providerMetadata() {
        val v=JsonParser.parseString("""{"video":{"width":"3840","height":1600,"codec_name":"hevc"},"audio":{"codec_name":"eac3","channels":6}}""").asJsonObject
        assertEquals(2160 to listOf("HEVC","EAC3","5.1"),MovieQuality.provider(v))
        assertEquals(0 to emptyList<String>(),MovieQuality.provider(JsonParser.parseString("""{"video":null,"audio":[]}""").asJsonObject))
    }
}
