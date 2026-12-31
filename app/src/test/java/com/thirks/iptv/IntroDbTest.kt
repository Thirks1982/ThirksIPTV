package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class IntroDbTest {
    private val interstellar = IntroDbKey("tt0816692", null)
    private val ironMan = IntroDbKey("tt0371746", null)
    private val breakingBad = IntroDbKey("tt0903747", EpisodeNumber(1, 3))
    private val gameOfThrones = IntroDbKey("tt0944947", EpisodeNumber(1, 3))
    private val strangerThings = IntroDbKey("tt4574334", EpisodeNumber(1, 3))

    private fun read(key: IntroDbKey, segments: String) = parseIntroDb(key, payload(key, segments))!!
    private fun payload(key: IntroDbKey, segments: String): String {
        val movie = key.episode == null
        val mediaType = if (movie) "movie" else "tv"
        return """{"imdb_id":"${key.imdb}","media_type":"$mediaType","is_movie":$movie,
            "season":${key.episode?.season ?: 0},"episode":${key.episode?.episode ?: 0},$segments}"""
    }

    @Test fun boundsAndExactEndForInterstellar() {
        val data = read(interstellar, """"outro":{"start_sec":9839.801,"end_sec":10144.224}""")
        assertTrue(introDbActions(data, 9_839_800, 10_144_224).isEmpty())
        assertTrue(introDbActions(data, 9_839_801, 10_144_223).isEmpty())
        assertTrue(introDbActions(data, 9_839_801, -1).isEmpty())
        assertTrue(introDbActions(data, 9_839_801, 10_144_224).single().terminal)
        assertFalse(introDbActions(data, 9_839_801, 10_144_225).single().terminal)
        assertTrue(introDbActions(data, 10_144_224, 10_144_225).isEmpty())
    }

    @Test fun ironManRetainsContradictoryIntroAndProtectsPostCredits() {
        val data = read(ironMan, """"outro":{"start_sec":7038,"end_sec":7540},
            "intro":{"start_sec":7512,"end_sec":7545},"post_credits":{"start_sec":7540,"end_sec":7580}""")
        val overlap = introDbActions(data, 7_512_000, 7_580_000)
        assertEquals(listOf(IntroDbKind.Intro, IntroDbKind.Credits), overlap.map { it.segment.kind })
        assertTrue(overlap.all { it.target == 7_540_000L && it.label == "Skip to post-credit scene" && !it.terminal })
        assertNull(introDbActions(data, 7_540_000, 7_580_000).single().target)
        val shorterCopy = introDbActions(data, 7_512_000, 7_560_000)
        assertEquals(2, shorterCopy.size)
        assertTrue(shorterCopy.all { it.target == 7_540_000L && !it.terminal })
        assertNull(introDbActions(data, 7_512_000, 7_540_000).single().target)
        assertTrue(introDbActions(data, 7_545_000, 7_580_000).isEmpty())
    }

    @Test fun eachEpisodeOpportunityIsIndependentOfEarlierActions() {
        val bb = read(breakingBad, """"intro":{"start_sec":183,"end_sec":199},"outro":{"start_sec":2847,"end_sec":2901}""")
        assertEquals("Skip intro", introDbActions(bb, 183_000, 2_901_000).single().label)
        assertTrue(introDbActions(bb, 2_847_000, 2_901_000).single().terminal)
        val got = read(gameOfThrones, """"intro":{"start_sec":6,"end_sec":102},"outro":{"start_sec":3366,"end_sec":3437}""")
        assertEquals(102_000L, introDbActions(got, 6_000, 3_437_000).single().target)
        assertEquals(3_437_000L, introDbActions(got, 3_366_000, 3_437_000).single().target)
        val st = read(strangerThings, """"recap":{"start_ms":67234,"end_ms":97244,"start_sec":67.234,"end_sec":97.244},
            "intro":{"start_sec":120,"end_sec":171},"outro":{"start_sec":2965,"end_sec":3051}""")
        assertEquals(97_244L, introDbActions(st, 67_234, 3_051_000).single().target)
        assertEquals("Skip intro", introDbActions(st, 120_000, 3_051_000).single().label)
        assertEquals("Skip credits", introDbActions(st, 2_965_000, 3_051_000).single().label)
    }

    @Test fun rejectsWrongIdentityInvalidNumbersAndConflictingUnits() {
        assertNull(parseIntroDb(strangerThings.copy(episode = EpisodeNumber(1, 4)), payload(strangerThings, """"intro":null""")))
        assertNull(parseIntroDb(interstellar, payload(ironMan, """"intro":null""")))
        val segments = read(interstellar, """"intro":{"start_sec":-1,"end_sec":15},
            "recap":{"start_sec":1,"start_ms":3000,"end_sec":18},
            "outro":{"start_sec":1,"end_sec":1e999},"post_credits":{"start_ms":8,"end_ms":8}""")
        assertTrue(segments.isEmpty())
    }

    @Test fun refusesEpisodeImdbAndConflictingTitleIds() {
        val item = Channel("Episode", "https://example.invalid", type = "episode", imdbId = "tt1234567", catalogueEpisode = "S01E03")
        val series = Channel("Series", "", type = "series", imdbId = strangerThings.imdb)
        assertNull(introDbTitle(item, null, null, null))
        assertEquals(strangerThings, introDbTitle(item, null, series, null)?.key())
        val addon = item.copy(type = "addon", streamId = "series:tt0944947:1:3")
        assertNull(introDbTitle(addon, null, series, null))
        assertNull(introDbTitle(item.copy(catalogueEpisode = "S00E01"), null, series, null))
    }

    @Test fun nearEndRemainsResumableForMoviesWithCreditsProtection() {
        val saved = WatchProgress(Channel("Movie", "", type = "movie"), 98_000, 100_000, 1, keepUntilEnd = true)
        assertTrue(saved.showOnHome())
        assertFalse(saved.finishedForLibrary())
        assertFalse(saved.copy(pos = saved.dur).showOnHome())
        assertTrue(saved.copy(pos = saved.dur).finishedForLibrary())
        assertTrue(saved.copy(keepUntilEnd = false).finishedForLibrary())
    }
}
