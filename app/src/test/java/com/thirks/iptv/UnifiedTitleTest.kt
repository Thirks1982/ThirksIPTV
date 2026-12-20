package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class UnifiedTitleTest {
    @Test fun nextEpisodeAdvancesAcrossSeasonsWithoutReturningToSpecials() {
        val available = listOf(EpisodeNumber(2,3),EpisodeNumber(1,4),EpisodeNumber(0,12),
            EpisodeNumber(2,0),EpisodeNumber(2,1),EpisodeNumber(1,2))
        assertEquals(EpisodeNumber(1,4),nextEpisodeNumber(EpisodeNumber(1,2),available))
        assertEquals(EpisodeNumber(2,1),nextEpisodeNumber(EpisodeNumber(1,4),available))
        assertNull(nextEpisodeNumber(EpisodeNumber(2,3),available))
    }

    @Test fun selectedEpisodeUsesOriginalSourceIdsAndSeason() {
        val videos=listOf(StVideo("custom:pilot","Pilot",1,1),StVideo("custom:7","Episode 3",2,3))
        val meta=StMeta("custom:show","series","Show",year="2007",videos=videos)
        val cat=StCat("local","Test","series","show","Shows",true,false)
        val group=groupTitles(listOf(Listing(stremioChannel(meta),cat,meta))).single()
        assertEquals(listOf("custom:7"),streamTargets(group,emptyMap(),EpisodeNumber(2,3)))
        assertTrue(streamTargets(group,emptyMap(),EpisodeNumber(1,3)).isEmpty())
        assertEquals(EpisodeNumber(2,3),episodeNumber("S02E03  Episode 3"))
    }

    @Test fun imdbEpisodeFallbackUsesSelectedNumbers() {
        val meta=StMeta("tt1234567","series","Show")
        val group=groupTitles(listOf(homeListing(stremioChannel(meta)))).single()
        assertEquals(listOf("tt1234567:2:3"),streamTargets(group,emptyMap(),EpisodeNumber(2,3)))
    }

    @Test fun titlePreferenceKeysSurviveAddingSourcesAndIptvEpisodeChanges() {
        val iptv=Channel("Show (2007)","",type="series",seriesId="1")
        val meta=StMeta("tt1234567","series","Show",year="2007")
        val first=groupTitles(listOf(Listing(iptv))).single()
        val updated=groupTitles(listOf(Listing(iptv),homeListing(stremioChannel(meta)))).single()
        assertTrue(listingKeys(updated).containsAll(listingKeys(first)))
        val episode=Channel("S01E01","local",type="episode",seriesId="1",streamId="41")
        assertEquals(playbackKey(episode),playbackKey(episode.copy(streamId="42")))
        assertNotEquals(playbackKey(episode),playbackKey(episode.copy(seriesId="2")))
    }
}
