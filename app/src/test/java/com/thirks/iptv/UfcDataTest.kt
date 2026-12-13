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
}
