package com.thirks.iptv

import org.junit.Assert.assertEquals
import org.junit.Test

class LauncherDiscoveryTest {
    @Test fun cachedImagesAlwaysStartAtFullSizeAndScaleToFit() {
        assertEquals(1, launcherImageSample(1280, 720, 1280))
        assertEquals(2, launcherImageSample(342, 513, 360))
        assertEquals(2, launcherImageSample(780, 439, 480))
        assertEquals(4, launcherImageSample(1280, 720, 480))
        assertEquals(1, launcherImageSample(-1, -1, 480))
    }
    @Test fun resumeImagesPreferHomeSizeThenFallbackWithoutDuplicateKeys() {
        val base = "https://image.tmdb.org/t/p/"
        val wide = base + "w1280/art.jpg"
        val logo = "https://example.org/poster.jpg"
        assertEquals(listOf(base + "w780/art.jpg", wide, logo), resumeImageKeys(wide, logo, logo))
        assertEquals(listOf(logo), resumeImageKeys("", "file:///private", logo))
    }
    @Test fun exportsOnlyVisiblePublicRowsWithoutDuplicateOrUncertainTitles() {
        fun entry(id: Int, unknown: Boolean = false) =
            HubEntry(HubTitle("movie/$id", "Title $id", "", "", "", "", 0.0, unknown = unknown))
        val rows = mapOf(
            HubRow.Movies to listOf(entry(1), entry(2, unknown = true)),
            HubRow.Added to listOf(entry(1), entry(3)),
            HubRow.Films to listOf(entry(4)),
            HubRow.Shows to listOf(entry(5)),
            HubRow.Continue to listOf(entry(6))
        )
        assertEquals(
            listOf("new" to "movie/1", "new" to "movie/3", "trending" to "movie/4"),
            launcherCards(listOf(HubRow.Movies, HubRow.Added, HubRow.Films, HubRow.Continue), rows)
                .map { it.row to it.id }
        )
    }

    @Test fun capsEachRowIndependently() {
        val entries = (1..15).map { HubEntry(HubTitle("movie/$it", "Title $it", "", "", "", "", 0.0)) }
        val rows = mapOf(HubRow.Movies to entries, HubRow.Films to entries)
        assertEquals(mapOf("new" to 12, "trending" to 12),
            launcherCards(rows.keys.toList(), rows).groupingBy { it.row }.eachCount())
    }

    @Test fun mixesMovieAndSeriesRowsAndKeepsArtwork() {
        val movies = (1..15).map { HubEntry(HubTitle("movie/$it", "Film", "", "poster", "art", "", 0.0)) }
        val series = HubEntry(HubTitle("tv/6", "Series", "", "", "", "", 0.0))
        val rows = mapOf(HubRow.PopularMovies to movies, HubRow.PopularShows to listOf(series))
        val cards = launcherCards(rows.keys.toList(), rows)
        assertEquals("popular", cards.first().row)
        assertEquals("art", cards.first().art.backdrop)
        assertEquals("tv/6", cards[1].id)
    }

    @Test fun featuredFollowsHubOrderAndVisibility() {
        val titles = listOf(4, 1, 8).map { HubEntry(HubTitle("movie/$it", "Film", "", "", "art", "", 0.0)) }
        val rows = mapOf(HubRow.Featured to titles)
        assertEquals(emptyList<LauncherCard>(), launcherCards(emptyList(), rows))
        assertEquals(titles.map { it.title.key }, launcherCards(listOf(HubRow.Featured), rows)
            .filter { it.row == "featured" }.map { it.id })
    }

    @Test fun sportsUseLocalDayAndExcludeFinishedEvents() {
        val now = java.time.Instant.parse("2026-07-04T22:30:00Z").toEpochMilli()
        val game = SportEvent("a", "Home", "Away", "Match", "Cup", "football", now)
        val rows = listOf(game, game, game.copy(id="b", start=now+3600000), game.copy(id="c", phase="post"))
        assertEquals(listOf(game), todayEvents(rows, now, java.time.ZoneId.of("Europe/London")))
    }

    @Test fun resumeOnlyIncludesVisibleInProgressItems() {
        val item = Channel("Example", "local", "Movies", type="movie")
        val saved = WatchProgress(item, 60000, 3600000, 1)
        assertEquals(listOf(saved), resumeRows(listOf(saved, saved.copy(hidden=true),
            saved.copy(pos=0), saved.copy(pos=3600000)), emptySet()))
    }
}
