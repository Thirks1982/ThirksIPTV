package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class TvHeroImageTest {
    @Test fun selectedCatalogueSuppliesLandscapeWithoutChangingPoster() {
        val cat = StCat("https://example.invalid/manifest.json", "Test", "movie", "featured", "Featured movies", false, false)
        val movie = StMeta("tt123", "movie", "Film", "https://example.invalid/poster", "https://example.invalid/wide")
        val sources = HomeSources(emptyList(), emptyList(), emptyList(), mapOf(
            cat to CataloguePage(listOf(movie.copy(id="tt124", background=""), movie))))
        val channel = stremioChannel(movie)
        assertEquals(movie.background, sources.featuredBackground("", channel))
        assertEquals(movie.background, sources.featuredBackground(homeCataloguePin(cat).id, channel))
        assertEquals("", sources.featuredBackground("other", channel))
        assertEquals("", sources.featuredBackground("", channel.copy(streamId="tt124")))
        assertEquals(movie.poster, channel.logo)
    }

    @Test fun preferLargeTmdbArtAndKeepPosterLast() {
        val small = "https://image.tmdb.org/t/p/w780/example.jpg"
        val poster = "https://example.invalid/poster"
        assertEquals(listOf(small.replace("w780", "w1280"), small, poster),
            tvHeroSources(small, small, "", poster, poster))
        assertEquals(listOf(poster), tvHeroSources("", "", "", poster, poster))
        assertEquals(emptyList<String>(), tvHeroSources("", "", "", "", ""))
    }

    @Test fun actualFireTvBannerDoesNotZoomAPosterOrThumbnail() {
        assertEquals(210f, tvHeroWidth(500,750,1752,315), .01f)
        assertEquals(375f, tvHeroWidth(300,169,1752,315), .01f)
        assertEquals(1120f, tvHeroWidth(1280,720,1752,315), .01f)
        assertEquals(800f, tvHeroWidth(1280,720,800,315), .01f)
        assertEquals(0f, tvHeroWidth(0,0,800,315), .01f)
    }
}
