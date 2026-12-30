package com.thirks.iptv

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class FootballFocusTest {
    private val start = 1_000_000L
    private val options = setOf(FocusIncident.Goal, FocusIncident.Red)
    private val event = SportEvent("espn:123", "Arsenal", "Liverpool", "Arsenal v Liverpool",
        "Premier League", "football", start, "0 - 0", "16'", "in", "eng.1")
    private val goal = FocusPlay("g1", FocusIncident.Goal, "17'", "1", "Scorer")
    private val red = FocusPlay("r1", FocusIncident.Red, "19'", "2", "Defender")

    @Test fun processRestartRestoresPinAndIndependentSubscriptionsWithoutHistoricalAlerts() {
        val other=event.copy(id="espn:456",home="Chelsea")
        val expired=event.copy(id="espn:789",start=1)
        val now=start+4*60*60_000L
        val saved=SavedFocus(true,FocusSelection(listOf(other,expired,other)),event,"opaque-source")
        val gson=com.google.gson.Gson()
        val restored=gson.fromJson(gson.toJson(saved),SavedFocus::class.java).restored(now)
        assertTrue(restored.active)
        assertEquals(listOf(other),restored.selection.matches)
        assertEquals(event,restored.pinned)
        assertEquals("opaque-source",restored.boundSource)
        assertTrue(restored.copy(pinned=null).restored(now).active)
        assertFalse(restored.copy(selection=FocusSelection()).restored(now).active)
        val ledger=FocusIncidentLedger()
        assertTrue(ledger.update(FocusMatch(other.copy(score="1 - 0"),listOf(goal),false),options).isEmpty())
        val next=FocusMatch(other.copy(score="2 - 0"),listOf(goal,goal.copy(id="g2",minute="22'",actor="Second")),false)
        assertEquals("Second",ledger.update(next,options).single().actor)
        assertTrue(ledger.update(next,options).isEmpty())
    }

    @Test fun fixtureAlertsAreIndividuallySelectedAndPreserveBroaderFollows() {
        val selection = FocusSelection(teams=setOf("Chelsea"),leagues=setOf("eng.2"))
        val updated = selection.withMatchAlerts(event,true)
        assertTrue(updated.follows(event))
        assertEquals(updated,updated.withMatchAlerts(event.copy(score="1 - 0"),true))
        assertEquals(selection,updated.withMatchAlerts(event,false))
        assertEquals(selection,selection.withMatchAlerts(event.copy(phase="post"),true))
    }

    @Test fun baselinesAndDeduplicatesOverlappingFeedsAndLateGoalscorers() {
        val ledger = FocusIncidentLedger()
        assertTrue(ledger.update(FocusMatch(event, emptyList(), false), options).isEmpty())
        val first = ledger.update(FocusMatch(event.copy(score = "1 - 0"), emptyList(), false), options)
        assertEquals(listOf(FocusIncident.Goal), first.map { it.kind })
        val second = FocusMatch(event.copy(score = "1 - 0"), listOf(goal, red), false)
        assertEquals(listOf(FocusIncident.Red), ledger.update(second, options).map { it.kind })
        assertEquals("Scorer",ledger.enrichedGoal?.actor)
        assertTrue(ledger.update(second.copy(plays = listOf(goal.copy(id = "changed"), red)), options).isEmpty())
    }

    @Test fun disallowedGoalIsAQuietScoreCorrectionAndARealReplacementGoalCanAlert() {
        val ledger = FocusIncidentLedger()
        ledger.update(FocusMatch(event, emptyList(), false), options)
        val scored = FocusMatch(event.copy(score = "1 - 0"), listOf(goal), false)
        assertEquals("Scorer", ledger.update(scored, options).single().actor)
        val overturned = FocusMatch(event, listOf(goal.copy(kind = FocusIncident.Correction)), false)
        assertEquals(FocusIncident.Correction, ledger.update(overturned, options).single().kind)
        assertTrue(ledger.update(overturned, options).isEmpty())
        assertTrue(ledger.update(scored, options).isEmpty())
        ledger.update(overturned, emptySet())
        assertEquals(FocusIncident.Goal, ledger.update(scored.copy(
            plays = listOf(goal.copy(id = "g2", minute = "22'"))), options).single().kind)
    }

    @Test fun halftimeAndErrorsNeverPollFasterThanTheSelectedInterval() {
        footballFocusIntervals.forEach { seconds ->
            assertEquals(seconds * 1000L, focusPollDelay(seconds, listOf(FocusMatch(event, emptyList(), false)), 0))
            assertEquals(maxOf(120_000L, seconds * 1000L),
                focusPollDelay(seconds, listOf(FocusMatch(event, emptyList(), true)), 0))
        }
        assertEquals(30, footballFocusInterval(0))
        assertEquals(900_000L, focusPollDelay(15, emptyList(), 10))
        assertFalse(focusLiveWindow(event.copy(phase = "post"), start + 1))
        assertFalse(focusLiveWindow(event.copy(phase = "pre"), start + 1_300_000))
        assertTrue(focusLiveWindow(event.copy(phase = "pre"), start - 1000))
    }

    @Test fun sharedProviderWindowHonoursQuotaAndRetryAfter() {
        val window = ProviderWindow()
        window.allowance(5, 100, start)
        assertEquals(95, window.level(start))
        window.response(429, "240", start)
        assertEquals(start + 240_000, window.until)
    }

    @Test fun overlapDoesNotChangeTheFixtureAndPinRemainsIndependent() {
        val follow = FocusSelection(listOf(event), setOf("Arsenal"), setOf("eng.1"))
        assertTrue(follow.follows(event))
        assertTrue(follow.follows(event.copy(id = "other", home = "Chelsea", away = "Arsenal", leagueSlug = "eng.2")))
        val pin = FocusMainGame(event)
        val flip = event.copy(id = "other", home = "Chelsea")
        assertFalse(sameFocusMatch(pin.event, flip))
        assertEquals("espn:123", footballFocusMatchId(pin.event))
    }

    @Test fun readsGoalsRedCardsAndHalfTimeFromOneBoardRow() {
        val raw = JsonParser.parseString("""
            {"id":"123","date":"2026-12-18T19:00Z","competitions":[{
                "status":{"type":{"state":"in","name":"STATUS_HALFTIME","shortDetail":"HT"}},
                "competitors":[{"homeAway":"home","score":"1","team":{"id":"1","displayName":"Arsenal"}},
                {"homeAway":"away","score":"0","team":{"id":"2","displayName":"Liverpool"}}],
                "details":[{"id":"g1","scoringPlay":true,"clock":{"displayValue":"17'"},
                "athletesInvolved":[{"athlete":{"fullName":"Scorer"}}]},
                {"id":"r1","type":{"text":"Second Yellow Card"},"clock":{"displayValue":"19'"}},
                {"id":"p1","shootout":true,"scoringPlay":true}]
            }]}
        """).asJsonObject
        val match = requireNotNull(Sports.parseFocusMatch(raw, "Premier League", "eng.1"))
        assertEquals("1 - 0", match.event.score)
        assertEquals(listOf(FocusIncident.Goal, FocusIncident.Red), match.plays.map { it.kind })
        assertEquals("Scorer",match.plays.first().actor)
        assertTrue(match.halfTime)
    }
}
