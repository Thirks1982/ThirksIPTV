package com.thirks.iptv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class LiveIdentityTest {
    private fun channel(name: String, group: String = "UK Entertainment") =
        Channel(name, "https://example.test/live/$name", group)

    @Test fun qualityVariantsShareIdentityAcrossGroups() {
        val expected = LiveIdentity.automaticKeys(listOf(channel("Example HD"))).values.single()
        for (label in listOf("SD", "FHD", "UHD", "4K", "HEVC", "RAW", "1080p", "H.265")) {
            assertEquals(expected, LiveIdentity.automaticKeys(listOf(channel("Example [$label]", "UK Sports"))).values.single())
        }
    }

    @Test fun distinctFeedsStaySeparate() {
        val base = channel("Example HD")
        val variants = listOf(
            channel("Example +1 HD"), channel("Example North HD"), channel("Example French UHD"),
            channel("Example International HD"), channel("Example HD", "US Entertainment"),
            channel("Example HD", "French Entertainment"), channel("Example HD", "English Entertainment")
        )
        val keys = LiveIdentity.automaticKeys(listOf(base) + variants)
        variants.forEach { assertNotEquals(keys[base], keys[it]) }
    }

    @Test fun screenshotVariantsMatchAcrossGroupsAndGuideIds() {
        val examples = listOf(
            listOf("VIP: SKY SPORTS PREMIER LEAGUE ᴴᴰ", "VIP: SKY SPORTS PREMIER LEAGUE HD hevc",
                "VIP: SKY SPORTS PREMIER LEAGUE RAW RAW", "NOW: SKY SPORTS PREMIER LEAGUE RAW"),
            listOf("UK: SKY ONE 4K", "UK: UK: SKY ONE HEVC 4K"),
            listOf("NOW: SKY ATLANTIC RAW", "NOW: SKY ATLANTIC HD")
        )
        for (names in examples) {
            val rows = names.mapIndexed { i, name ->
                channel(name, if (i == 0) "UK Entertainment" else "Favourites").copy(tvgId = "variant-$i")
            }
            assertEquals(1, LiveIdentity.automaticKeys(rows).values.toSet().size)
        }
    }

    @Test fun timeshiftAndConflictingTerritoriesRemainDistinct() {
        val base = channel("VIP: Example HD")
        val delayed = channel("NOW: Example +1 RAW")
        val delayedSpaced = channel("UK: Example + 1 HEVC")
        val us = channel("US: Example 4K", "Favourites")
        val unknown = channel("Example", "Favourites")
        val keys = LiveIdentity.automaticKeys(listOf(base, delayed, delayedSpaced, us, unknown))
        assertEquals(keys[delayed], keys[delayedSpaced])
        assertNotEquals(keys[base], keys[delayed])
        assertNotEquals(keys[base], keys[us])
        assertNotEquals(keys[base], keys[unknown])
        assertNotEquals(keys[us], keys[unknown])
    }

    @Test fun codecDoesNotImplyResolution() {
        assertEquals(0, LiveIdentity.advertisedHeight(channel("Example HEVC")))
        assertEquals(1080, LiveIdentity.advertisedHeight(channel("Example FHD HEVC")))
    }
}
