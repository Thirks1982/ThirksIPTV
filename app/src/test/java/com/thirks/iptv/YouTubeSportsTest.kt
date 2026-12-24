package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class YouTubeSportsTest {
    private val time = 1_800_000_000_000L
    private val fixture = listOf("Arsenal","Manchester United")
    private val fight = listOf("Oliveira","Lopes")
    private fun clip(title: String, channel: String="other", day: Int=1, seconds: Long=155) =
        YouTubeVideo("abcdefghijk",channel,"Publisher",title,time+day*DAY_MS,seconds,"",true,emptyList(),time,"GB")

    @Test fun arsenalHighlightsUseTeamAliasesAndWholeNames() {
        val highlights = clip("Arsenal 3-2 Man Utd | Extended Highlights | Premier League",day=2)
        val reverse = clip("Man United v Arsenal | Preview",day=-1)
        val videos = listOf(reverse,clip("Arsenal v Man City"),clip("Arsenal v Newcastle Utd"),
            clip("Arsenal v Man Utd",day=22),clip("Arsenalists against Man Utd"),highlights)
        assertEquals(listOf(highlights,reverse),sportsVideoResults(videos,setOf("other"),
            VideoGroup.Football,fixture,eventTime=time))
        assertEquals(listOf(highlights,reverse),sportsVideoResults(listOf(reverse,videos[1],highlights),setOf("other"),
            VideoGroup.Football,listOf("Manchester United"),teams=true))
    }

    @Test fun aliasesHandleAccentsAndDoNotMistakeManchesterCityForUnited() {
        val videos = listOf(clip("Spurs 1-2 Man City"),clip("Tottenham Hotspur vs Man Utd"))
        assertEquals(listOf(videos.first()),sportsVideoResults(videos,setOf("other"),VideoGroup.Football,
            listOf("Manchester City","Tottenham"),eventTime=time))
        val boxing = clip("Canelo Álvarez vs Crawford highlights")
        assertEquals(listOf(boxing),sportsVideoResults(listOf(boxing),setOf("other"),VideoGroup.Combat,
            listOf("Alvarez","Crawford"),eventTime=time))
    }

    @Test fun tntHighlightsOutrankReactionAndWrongEventIsExcluded() {
        val moment = clip("Diego Lopes shares a moment with Oliveira's dad #ufc335",seconds=9)
        val tnt = clip("58-SECOND SHOCKER! Charles Oliveira vs Diego Lopes | #UFC335 Fight Highlights",TNT_FIGHT_SPORTS)
        val recap = clip("UFC 335 press conference")
        val official = clip("Oliveira vs Lopes | UFC 335 Highlights")
        val videos = listOf(moment,clip("UFC 334 Oliveira vs Lopes"),recap,
            clip("Lopes vs Oliveira UFC 3350"),official,clip("Lopes highlights"),tnt)
        fun matches(ids: Set<String>) = sportsVideoResults(videos,ids,VideoGroup.Combat,fight,
            eventTime=time,ufcTitle="UFC 335: Oliveira vs. Lopes")
        assertEquals(listOf(tnt,official,moment,recap),matches(setOf("other",TNT_FIGHT_SPORTS)))
        assertEquals(listOf(official,moment,recap),matches(setOf("other")))
    }

    @Test fun tntCombatAndFootballHaveIndependentSelections() {
        val tnt = videoPublishers.getValue(VideoGroup.Combat).single { it.id==TNT_FIGHT_SPORTS }
        val football = videoPublishers.getValue(VideoGroup.Football).single { it.name=="TNT Sports" }
        assertNotEquals(tnt.id,football.id)
        val options = VideoOptions(removed=setOf(football.name))
        assertTrue(tnt in options.pendingDefaults(false))
        assertFalse(tnt in options.copy(removed=setOf(tnt.name)).pendingDefaults(false))
        assertEquals("https://www.youtube.com/channel/$TNT_FIGHT_SPORTS/search?query=Oliveira+vs+Lopes+highlights",
            tntFightSearch(fight,"UFC 335"))
    }
}
