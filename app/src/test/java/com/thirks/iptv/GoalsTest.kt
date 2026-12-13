package com.thirks.iptv

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Test

class GoalsTest {
    @Test fun scorersIncludeMinutesAndExcludeCardsAndShootouts() {
        val comp = JsonParser.parseString("""{
          "competitors":[{"team":{"id":"1","abbreviation":"ARS"}}],
          "details":[
            {"scoringPlay":true,"clock":{"displayValue":"45+2'"},"team":{"id":"1"},
             "penaltyKick":true,"athletesInvolved":[{"displayName":"A Player"}]},
            {"scoringPlay":false,"yellowCard":true,"athletesInvolved":[{"displayName":"B Player"}]},
            {"scoringPlay":true,"shootout":true,"athletesInvolved":[{"displayName":"C Player"}]},
            {"scoringPlay":true,"ownGoal":true,"athletesInvolved":[{"displayName":"D Player"}]}
          ]}""").asJsonObject
        assertEquals(listOf("45+2'  ARS  A Player  (pen)", "D Player  (OG)"), Sports.goals(comp))
    }

    @Test fun summaryDecodesIncidentPlayersAndLineups() {
        val fixture = SportEvent("espn:42","A","B","A v B","Premier League","football",0L)
        val root = JsonParser.parseString("""{
            "keyEvents":[{"type":{"text":"Yellow card"},"athletesInvolved":[{"displayName":"Sam"}]}],
            "rosters":[{"team":{"displayName":"A"},"roster":[
                {"athlete":{"displayName":"Lee"},"starter":true},
                {"athlete":{"displayName":"Kim"},"starter":false}]}]
        }""").asJsonObject
        val details = Sports.parseMatchSummary(fixture, root)
        assertEquals("Yellow card  Sam", details.incidents.single())
        assertEquals(listOf("A", "Lee · Starting XI", "Kim · Substitute"), details.lineups)
    }
}
