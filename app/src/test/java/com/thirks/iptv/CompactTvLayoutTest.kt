package com.thirks.iptv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompactTvLayoutTest {
    @Test fun balancedCatalogueFitsNineCardsAt1080pLogicalWidth() {
        val contentWidth=960-24 // existing 12dp screen margins
        val width=compactCataloguePosterWidth(128,1f)
        assertEquals(9,contentWidth/width)
    }

    @Test fun existingPosterSizeAndDensityPreferencesStillAffectWidth() {
        assertTrue(compactCataloguePosterWidth(100,1f)<compactCataloguePosterWidth(128,1f))
        assertTrue(compactCataloguePosterWidth(160,1f)>compactCataloguePosterWidth(128,1f))
        assertTrue(compactCataloguePosterWidth(128,0.9f)<compactCataloguePosterWidth(128,1f))
        assertTrue(compactCataloguePosterWidth(128,1.13f)>compactCataloguePosterWidth(128,1f))
    }
}
