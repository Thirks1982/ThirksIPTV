package com.thirks.iptv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class LiveIdentityTest {
    private fun channel(name: String, group: String = "UK Entertainment") =
        Channel(name, "https://example.test/live/$name", group)

    @Test fun qualityVariantsShareIdentityAcrossGroups() {
        val expected = LiveIdentity.automatic(channel("Example HD"))
        for (label in listOf("SD", "FHD", "UHD", "4K", "HEVC", "RAW", "1080p", "H.265")) {
            assertEquals(expected, LiveIdentity.automatic(channel("Example [$label]", "UK Sports")))
        }
    }

    @Test fun distinctFeedsStaySeparate() {
        val base = LiveIdentity.automatic(channel("Example HD"))
        for (name in listOf("Example +1 HD", "Example North HD", "Example French UHD", "Example International HD")) {
            assertNotEquals(base, LiveIdentity.automatic(channel(name)))
        }
        assertNotEquals(base, LiveIdentity.automatic(channel("Example HD", "US Entertainment")))
        assertNotEquals(base, LiveIdentity.automatic(channel("Example HD").copy(tvgId = "alternate.example")))
    }

    @Test fun codecDoesNotImplyResolution() {
        assertEquals(0, LiveIdentity.advertisedHeight(channel("Example HEVC")))
        assertEquals(1080, LiveIdentity.advertisedHeight(channel("Example FHD HEVC")))
    }
}
