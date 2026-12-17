package com.thirks.iptv

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class UfcDataTest {
    @Test fun groupsUfcBoutsAndUsesMainFightersWithFirstStartTime() {
        val data = JsonParser.parseString("""{"response":[
          {"id":1,"slug":"UFC Fight Night: A vs B","timestamp":1700000000,"status":{"short":"LIVE"},
           "fighters":{"first":{"name":"C"},"second":{"name":"D"}}},
          {"id":2,"slug":"UFC Fight Night: A vs B","timestamp":1700006000,"is_main":true,"status":{"short":"NS"},
           "fighters":{"first":{"name":"A","logo":"fighter.png"},"second":{"name":"B"}}},
          {"id":3,"slug":"Other promotion","timestamp":1700009000,"status":{"short":"NS"}},
          {"id":4,"slug":"UFC 100","timestamp":1700009000,"status":{"short":"PST"}},
          {"id":5,"slug":"UFC 101","timestamp":1700001000,"status":{"short":"FT"}}
        ]}""").asJsonObject
        val event = UfcData.cards(data.rows("response"),1700000010000L).single()
        assertEquals("in",event.phase)
        assertEquals(1700000000000L,event.start)
        assertEquals("fighter.png",event.homeBadge)
        assertEquals("B",event.away)
        assertEquals(2,event.bouts!!.size)
    }

    @Test fun reportsProviderErrorsWithoutEchoingDetails() {
        fun reason(error:String)=UfcData.rejection(JsonParser.parseString(error).asJsonObject)
        assertNull(reason("""{"errors":[]}"""))
        assertEquals("Season unavailable on this MMA plan",reason("""{"errors":{"plan":"Access denied for season 2026"}}"""))
        assertEquals("MMA key rejected",reason("""{"errors":{"key":"secret"}}"""))
        assertEquals("MMA request limit reached",reason("""{"errors":{"requests":"daily quota"}}"""))
    }

    @Test fun usesEventNameAndSkipsCompletedCards() {
        val root=JsonParser.parseString("""{"events":[
            {"id":"1","date":"2027-01-16T22:00Z","name":"UFC Fight Night: Rodriguez vs. Garcia",
             "status":{"type":{"state":"pre"}},"competitions":[{"type":{"abbreviation":"Featherweight"},
             "competitors":[{"id":"3023804","athlete":{"displayName":"Steve Garcia"}},{"id":"3155420","athlete":{"displayName":"Yair Rodriguez"}}]}]},
            {"id":"2","date":"2026-12-12T22:00Z","name":"UFC 300","status":{"type":{"state":"post"}}}
        ]}""").asJsonObject
        val card=UfcData.espnCards(root).single()
        assertEquals("Rodriguez",card.home)
        assertEquals("Garcia",card.away)
        assertTrue(card.fights!!.single().firstImage!!.endsWith("/3023804.png"))
        assertTrue(card.fights!!.single().secondImage!!.endsWith("/3155420.png"))
        assertFalse(Sports.needsUfcArtwork(listOf(card)))
        assertTrue(Sports.needsUfcArtwork(listOf(card.copy(fights = null))))
        assertTrue(card.bouts!!.single().contains("Featherweight"))
    }
}
