package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class TvCatalogueTest {
    @Test fun standardTvKeepsSevenColumnsAndHonoursCustomSizing() {
        assertEquals(7,catalogueColumns(888f,128,1f))
        assertEquals(7,catalogueColumns(1776f,128,1f))
        assertTrue(catalogueColumns(888f,160,1f)<7)
        assertTrue(catalogueColumns(888f,100,1f)>7)
        assertTrue(catalogueColumns(888f,128,1.13f)<7)
        assertTrue(catalogueColumns(410f,128,1f)<7)
        assertEquals(1,catalogueColumns(70f,160,1f))
    }

    @Test fun bannerStaysPinnedAndTracksFocusedPosterAcrossRows() {
        for (index in listOf(3, 10, 11, 18, 25, 18, 11, 4)) {
            val first = (index / 7) * 7
            assertEquals(index, catalogueBannerIndex(index, 28, first, first + 6, 450f))
        }
        assertEquals(10, catalogueBannerIndex(10, 28, 0, 13, 450f))
    }

    @Test fun bannerFollowsManualScrollAndHandlesRestorationAndShortLists() {
        assertEquals(14, catalogueBannerIndex(3, 28, 14, 27, 450f))
        assertEquals(0, catalogueBannerIndex(25, 28, 0, 13, 450f))
        assertEquals(18, catalogueBannerIndex(18, 28, 0, -1, 450f))
        assertEquals(2, catalogueBannerIndex(18, 3, 14, 27, 450f))
        assertNull(catalogueBannerIndex(0, 0, 0, -1, 450f))
        assertNull(catalogueBannerIndex(1, 7, 0, 6, 280f))
    }

    @Test fun restoreByIdentityAfterRefreshOrPageChange() {
        val ids = listOf("film1","film3","film2")
        assertEquals(2,catalogueRestoreIndex("film2",1,ids.size,ids::get))
        assertEquals(1,catalogueRestoreIndex("film3",1,ids.size,ids::get))
        assertEquals(-1,catalogueRestoreIndex("film2",1,0,ids::get))
        assertEquals(-1,catalogueRestoreIndex("absent",4,ids.size,ids::get))
        assertEquals(-1,catalogueRestoreIndex(null,0,ids.size,ids::get))
    }

    @Test fun seriesCatalogueKeepsProvidedArtAndMetadata() {
        val meta=StMeta("tt123","series","Show","https://example.invalid/poster",
            "https://example.invalid/wide","Synopsis","8","2020")
        val row=Listing(stremioChannel(meta),meta=meta)
        val group=TitleGroup().apply { listings.add(row) }
        val title=TvTitle(group.card(row),meta.background,true)
        assertTrue(title.series)
        assertEquals("Synopsis",title.card.plot)
        assertEquals("2020    ★ 8",homeHeroMetadata(title.card))
        assertEquals(listOf(meta.background,meta.poster),
            tvHeroSources("", "", title.backdrop,"",title.card.logo))
    }
}
