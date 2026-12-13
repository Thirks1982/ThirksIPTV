package com.thirks.iptv

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class MatchCentreTest {
    @Test fun liveFeedKeepsUnlistedCompetitions() {
        val root = JsonParser.parseString("""{"response":[
            {"fixture":{"id":1548580,"timestamp":1797181200,"status":{"short":"2H","elapsed":85}},
             "league":{"id":210,"name":"HNL"},"teams":{"home":{"name":"NK Osijek"},"away":{"name":"NK Varazdin"}},
             "goals":{"home":2,"away":1},
             "events":[{"type":"Goal","time":{"elapsed":33},"player":{"name":"Armando León"},"assist":{"name":"Ivan Dolček"}}]},
            {"fixture":{"id":9}}
        ]}""").asJsonObject
        val match = FootballData.parseLive(root).single()
        assertEquals("api:1548580",match.id)
        assertEquals("HNL",match.league)
        assertTrue(match.scorers!!.single().contains("Assist · Ivan Dolček"))
    }

    @Test fun matchTeamsByIdAndKeepMissingValuesDistinctFromZero() {
        val data = parseCentre(JsonParser.parseString("""{
          "teams":{"home":{"id":616},"away":{"id":1483}},
          "statistics":[{"team":{"id":1483},"statistics":[{"type":"Ball Possession","value":"42%"}]},
                        {"team":{"id":616},"statistics":[{"type":"Ball Possession","value":"58%"},{"type":"Saves","value":0}]}],
          "lineups":[{"startXI":[{"player":{"id":210226,"grid":"5:1","name":"A. León"}}],
                      "substitutes":[{"player":{"id":null,"grid":null,"name":"Teo Novak"}}]}],
          "events":[{"type":"Goal","player":{"id":210226}},{"type":"Goal","player":{"id":210226}}]
        }""").asJsonObject)
        assertEquals(Comparison("Ball Possession","58%","42%"),data.stats.first())
        assertEquals(Comparison("Saves","0",""),data.stats.last())
        assertEquals(5,data.squads.single().starters.single().row)
        assertEquals("⚽⚽",data.squads.single().starters.single().marks)
        assertEquals("",data.squads.single().bench.single().marks)
    }

    @Test fun ratingsAreNumericAndUnusedSubsAreUnrated() {
        val data = JsonParser.parseString("""{"response":[{"players":[
            {"player":{"id":1},"statistics":[{"games":{"minutes":0,"rating":"0"}}]},
            {"player":{"id":2},"statistics":[{"games":{"minutes":86,"rating":"7.2"}}]}
        ]}]}""").asJsonObject
        val reports = parsePlayers(data.rows("response"))
        assertEquals(7.2,reports.first().rating!!,0.001)
        assertNull(reports.last().rating)
    }
}
