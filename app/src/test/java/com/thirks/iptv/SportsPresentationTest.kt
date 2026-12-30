package com.thirks.iptv

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class SportsPresentationTest {
    private val now=1700000000000L
    private val match=SportEvent("a","Everton","Wolves","Fixture","Premier League","football",now+10000,phase="pre",leagueSlug="eng.1")

    @Test fun overviewKeepsOnlyOneUfcAndVerifiedBoxingHeadliners() {
        val next=match.copy(kind="ufc",id="next")
        val bout=UfcBout("Example A","Example B",null,null,"Main event",null,null,1)
        val main=match.copy(id="card",kind="boxing",fights=listOf(bout,bout.copy(group="Prelims",billing=2,first="Example C")))
        val events=listOf(next.copy(id="later",start=now+86400000),next,main,main.copy(id="duplicate"),
            main.copy(id="unverified",fights=emptyList()),main.copy(id="done",phase="post"),match)
        assertEquals(listOf("next","card"),overviewCombat(events,now).map { it.id })
        assertEquals(2,main.fights!!.size)
    }

    @Test fun tablePreservesRankAndNeverDuplicatesFavourite() {
        val table=(1..20).map { Standing(it,"Club $it",1,1,0,0,1,3,"") }
        assertEquals(17,clubRow(table,"Club 17")?.pos)
        assertEquals(table.take(6),clubStandings(table,"Club 1"))
        assertEquals(listOf(1,2,3,4,5,6,17),clubStandings(table,"Club 17").map { it.pos })
        assertEquals(table.take(6),clubStandings(table,"Club 3"))
        assertEquals(table.take(6),clubStandings(table,"Absent"))
    }

    @Test fun rankingPrefersLiveThenFavouritesAndExcludesResults() {
        val derby=match.copy(id="derby",home="Arsenal",away="Tottenham Hotspur")
        val finished=derby.copy(id="done",phase="post")
        assertEquals(listOf(match,derby),rankedCentreMatches(listOf(derby,finished,match),listOf("Everton"),emptyMap()))
        val live=derby.copy(phase="in")
        assertEquals(live,rankedCentreMatches(listOf(match,live),listOf("Everton"),emptyMap()).first())
    }

    @Test fun confirmedAssistAndCardsReachCorrectSidesAndRespectProviderChoice() {
        val data=JsonParser.parseString("""{"date":"2025-01-15T19:00Z","competitions":[{
            "competitors":[{"homeAway":"home","team":{"id":"11","displayName":"One"}},
            {"homeAway":"away","team":{"id":"22","displayName":"Two"}}],
            "details":[{"clock":{"displayValue":"34'"},"scoringPlay":true,"team":{"id":"11"},
            "athletesInvolved":[{"role":"assist","displayName":"Jones"},{"role":"scorer","displayName":"Lee"}]},
            {"redCard":true,"team":{"id":"22"},"athlete":{"displayName":"Smith"}},
            {"redCard":true,"athlete":{"displayName":"Unknown"}}]}]}""").asJsonObject
        val event=Sports.parseEspnEvent(data,"League")!!
        val rows=scoreboardSummary(event,null,true)
        assertEquals(listOf("home","away",null),rows.map { it.side })
        assertTrue(rows[0].text.contains("Lee · Assisted by Jones"))
        assertEquals("Red card · Smith",rows[1].text)
        assertTrue(scoreboardSummary(event,null,false).isEmpty())
    }
}
