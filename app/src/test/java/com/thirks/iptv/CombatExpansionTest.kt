package com.thirks.iptv

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class CombatExpansionTest {
    @Test fun completedBoxingListingsOnlyExposeVerifiedHeadliner() {
        val root = JsonParser.parseString("""{"events":[
          {"idEvent":"1","idLeague":"4445","strEvent":"Ada Boxer vs Bea Fighter","strHomeTeam":"Ada Boxer","strAwayTeam":"Bea Fighter","strTimestamp":"2026-12-18T19:00:00"},
          {"idEvent":"2","idLeague":"4445","strEvent":"Boxing Gala","strHomeTeam":"Unknown","strAwayTeam":"Someone","strTimestamp":"2026-12-18T19:00:00"}
        ]}""").asJsonObject
        val events = SportsMetadata.boxingRows(root, completed = true)
        assertEquals("post",events.first().phase)
        assertEquals(1,events.first().fights.orEmpty().size)
        assertTrue(events.last().fights.isNullOrEmpty())
    }

    @Test fun completedUfcScoreboardRetainsVerifiedWinner() {
        val root = JsonParser.parseString("""{"events":[{"id":"9","date":"2026-12-18T20:00Z","name":"UFC 900: One vs Two",
          "status":{"type":{"state":"post"}},"competitions":[{"competitors":[
          {"athlete":{"displayName":"One Fighter"},"winner":true},{"athlete":{"displayName":"Two Fighter"},"winner":false}]}]}]}""").asJsonObject
        val card = UfcData.espnCards(root, completed = true).single()
        assertEquals("post",card.phase)
        assertEquals("One Fighter",card.fights!!.single().winner)
    }

    @Test fun ageNeedsVerifiedBirthDate() {
        val event = java.time.Instant.parse("2026-12-18T20:00:00Z").toEpochMilli()
        assertEquals("30",combatAge("1996-12-18",event))
        assertNull(combatAge("unknown",event))
    }
}
