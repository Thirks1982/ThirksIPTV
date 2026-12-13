package com.thirks.iptv

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class FootballDataTest {
    private val raw = JsonParser.parseString("""{
      "fixture":{"id":42,"timestamp":1700000000,"status":{"short":"2H","elapsed":61}},
      "teams":{"home":{"name":"Hosts","logo":"h.png"},"away":{"name":"Visitors"}},
      "goals":{"home":1,"away":0},
      "events":[{"time":{"elapsed":60},"type":"Goal","detail":"Normal Goal","player":{"name":"Lee"}},
                {"time":{"elapsed":61},"type":"Card","detail":"Yellow Card"}],
      "lineups":[{"team":{"name":"Hosts"},"formation":"4-3-3","startXI":[{"player":{"number":9,"name":"Lee"}}]}]
    }""").asJsonObject
    private val event = FootballData.parse(raw,"eng.1")!!

    @Test fun parseScoreGoalsAndTeams() {
        assertEquals("api:42", event.id)
        assertEquals("1 - 0", event.score)
        assertEquals("in", event.phase)
        assertEquals("h.png", event.homeBadge)
        assertTrue(event.scorers!!.single().contains("Lee"))
        val details = FootballData.details(raw,event)
        assertEquals(2,details.incidents.size)
        assertTrue(details.lineups.last().contains("Starting XI"))
    }

    @Test fun sendsOnlyChanges() {
        val before = AlertState(event.copy(phase="pre",score=""))
        val ready = before.copy(lineups=true)
        assertEquals("Line-ups available", alertMessage(before,ready))
        assertEquals("", alertMessage(ready,ready))
        val start = AlertState(event.copy(score="0 - 0"),true)
        assertTrue(alertMessage(ready,start).contains("Kick-off"))
        val goal = AlertState(event,true)
        assertTrue(alertMessage(start,goal).contains("Lee"))
        assertEquals("",alertMessage(goal,goal))
        assertEquals("Full time · 1 - 0",alertMessage(goal, AlertState(event.copy(phase="post"))))
    }
}
