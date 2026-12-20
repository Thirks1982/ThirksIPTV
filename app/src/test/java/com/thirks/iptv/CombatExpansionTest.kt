package com.thirks.iptv

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class CombatExpansionTest {
    @Test fun boxingCombinesMatchedSourcesAndKeepsOtherCards() {
        val whenUtc = java.time.Instant.parse("2027-01-10T20:00:00Z").toEpochMilli()
        val head = UfcBout("First Boxer","Second Boxer",null,null,"Fight card",null,"scheduled")
        val supporting = head.copy(first="Third Boxer",second="Fourth Boxer")
        val boxer = SportEvent("boxerbook:1","","","Promoter","Boxing","boxing",whenUtc,
            leagueSlug="boxing",fights=listOf(supporting,head))
        val alternate = boxer.copy(id="tsdb:1",home=head.first,away=head.second,banner="https://example.org/banner",
            fights=listOf(head.copy(group="Main event",billing=1)))
        val distinct = alternate.copy(id="tsdb:2",start=whenUtc+SPORTS_DAY)
        val result = combineBoxingCards(listOf(alternate,boxer,distinct))
        assertEquals(listOf("boxerbook:1","tsdb:2"), result.map { it.id })
        assertEquals(alternate.banner,result.first().banner)
        assertEquals(listOf(head.first,supporting.first),boxingBannerBouts(result.first()).map { it.first })
        assertEquals(supporting.first,boxingBannerBouts(boxer).first().first)
    }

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

    @Test fun tszyuLaraReportDoesNotCreateStructuredBouts() {
        val root = JsonParser.parseString("""{"events":[{"idEvent":"2646697","idLeague":"4445","strEvent":"Tszyu vs Lara",
          "strTimestamp":"2026-12-13T03:00:00","strStatus":"FT","strDescriptionEN":"Lara won by tenth-round knockout."}]}""").asJsonObject
        val event = SportsMetadata.boxingRows(root,true).single()
        assertEquals("Lara won by tenth-round knockout.",event.resultReport)
        assertTrue(event.fights.isNullOrEmpty())
    }

    @Test fun squadKeepsOnlyUnambiguousMembersOfTheRequestedClub() {
        val root = JsonParser.parseString("""{"players":[
          {"idPlayer":"1","idTeam":"133612","strPlayer":"Player One","strSport":"Soccer","strNumber":"8"},
          {"idPlayer":"2","idTeam":"133612","strPlayer":"Player Two"},
          {"idPlayer":"2","idTeam":"133612","strPlayer":"Conflicting Name"},
          {"idPlayer":"3","idTeam":"99","strPlayer":"Wrong Club"}]}""").asJsonObject
        assertEquals("8",SportsMetadata.squadRows(root,"133612").single().field("strNumber"))
    }

    @Test fun boxerbookDisplayOrderDoesNotChangeWinnerAndPreservesDraw() {
        val raw = """{"bouts":[{"id":209582,"date":"2026-12-11","event_id":11873,
            "a":{"name":"Mauricio Lara"},"b":{"name":"Joe Cordina"},"display":["b","a"],
            "winner":"b","method":"UD","confirmation":"official","url":"https://boxerbook.com/bouts/209582"},
            {"id":209981,"date":"2026-12-13","event_id":23763,"a":{"name":"Daniel Cahill"},
            "b":{"name":"Eryk Ciureja"},"display":["a","b"],"winner":"draw","method":"PTS",
            "url":"https://boxerbook.com/bouts/209981"}]}"""
        val results = Boxerbook.results(JsonParser.parseString(raw).asJsonObject)
        val card = results.first()
        assertEquals(false,card.startTimeKnown)
        assertEquals("Joe Cordina",card.fights!!.single().first)
        assertEquals("Joe Cordina",card.fights!!.single().winner)
        assertEquals("Draw · PTS",boutResult(results.last().fights!!.single()))
        assertTrue(results.all { it.phase=="post" })
    }

    @Test fun boxerbookCancelledBoutCannotDeclareWinner() {
        val row = JsonParser.parseString("""{"id":210057,"status":"cancelled","winner":"a",
          "a":{"name":"Jensen Irving"},"b":{"name":"Bobbi Flood"}}""").asJsonObject
        assertNull(Boxerbook.bout(row)?.winner)
    }

    @Test fun ufcalendarUsesFirstBellAndExplicitWinnerId() {
        val fixture = SportEvent("ufc-espn:1","Rodriguez","Garcia","UFC Fight Night: Rodriguez vs Garcia",
            "UFC","ufc",java.time.Instant.parse("2027-01-16T22:00:00Z").toEpochMilli(),venue="American Airlines Center")
        val row = JsonParser.parseString("""{"id":3554,"title":"UFC Fight Night: Rodríguez vs Garcia",
          "starts_at":"2027-01-16T22:00:00Z","main_card_at":"2027-01-17T01:00:00Z",
          "venue":{"name":"American Airlines Center"},"card":[{"id":93823,"status":"completed",
           "fighter_a":{"id":1116,"name":"Yair Rodríguez"},"fighter_b":{"id":112,"name":"Steve Garcia"},
           "result":{"winner_fighter_id":112,"method":"UD"}}]}""").asJsonObject
        assertTrue(UfCalendar.matches(fixture,row))
        assertFalse(UfCalendar.matches(fixture.copy(start=fixture.start+22*3600000),row))
        assertEquals("Steve Garcia",UfCalendar.card(row).single().winner)
    }

    @Test fun soccersApiSquadRetainsValidZeroAndMissingNumbers() {
        val row = JsonParser.parseString("""{"squad":[
          {"player":{"id":"441","name":"Bruno Fernandes"},"number":8,"position":"M"},
          {"player":{"id":442,"name":"Another Player"},"number":null,"position":"D"}]}""").asJsonObject
        val squad=SoccersData.squadRows(row,"21033")
        assertEquals("8",squad.first().field("strNumber"))
        assertEquals("Midfielders",squad.first().field("strPosition"))
        assertEquals("",squad.last().field("strNumber"))
    }

    @Test fun ageNeedsVerifiedBirthDate() {
        val event = java.time.Instant.parse("2026-12-18T20:00:00Z").toEpochMilli()
        assertEquals("30",combatAge("1996-12-18",event))
        assertNull(combatAge("unknown",event))
    }
}
