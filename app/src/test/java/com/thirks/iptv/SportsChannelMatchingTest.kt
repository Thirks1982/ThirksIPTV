package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class SportsChannelMatchingTest {
    private val start = Instant.parse("2026-12-19T15:00:00Z").toEpochMilli()
    private val fixture = SportEvent("espn:1","Leeds United","Fulham","Leeds v Fulham",
        "Premier League","football",start,leagueSlug="eng.1")
    private val uk = Channel("UK: TNT Sports 1 FHD","https://example.org/uk",country="GB")
    private val us = Channel("USA Network","https://example.org/us",country="US")
    private val programme = Prog(start-1800000,start+7200000,"Leeds United v Fulham","")

    @Test fun teamFeedIsSuggestedNotConfirmed() {
        val e=fixture.copy(home="Manchester United",away="Oxford United")
        val feeds=listOf(Channel("EPL Manchester United","https://example.org/manu"),Channel("L1: Oxford United","https://example.org/oxford"),Channel("L1: Oxford United Highlights","https://example.org/replay"))
        val matches=SportsChannelMatching.candidates(e,feeds,emptyList(),emptyList()){emptyList()}
        assertEquals(feeds.take(2),matches.map{it.channel})
        assertTrue(matches.all{it.evidence==ChannelEvidence.Suggestion})
    }

    @Test fun overlappingGuideBeatsBroadcasterAndRejectsReplays() {
        val listing = EventBroadcast("UK","TNT Sports 1",DB,true)
        val rows = SportsChannelMatching.candidates(fixture,listOf(uk,us),listOf(listing),emptyList()) {
            if (it==us) listOf(programme) else listOf(programme.copy(title="Replay: Leeds United v Fulham"))
        }.sortedBy { it.evidence }
        assertEquals(listOf(us),rows.map { it.channel })
        assertEquals(ChannelEvidence.Guide,rows.first().evidence)
        assertFalse(SportsChannelMatching.guideMatch(fixture,programme.copy(stop=start)))
        assertFalse(SportsChannelMatching.guideMatch(fixture,programme.copy(title="Other teams",desc=programme.title)))
    }

    @Test fun broadcasterRequiresTheNamedFeedAndTerritory() {
        val listing = EventBroadcast("United Kingdom","TNT Sports 1",DB,true)
        val other = uk.copy(name="US: TNT Sports 1",country="US")
        fun evidence(row:EventBroadcast) = SportsChannelMatching.candidates(
            fixture,listOf(uk,other),listOf(row),emptyList()) { emptyList() }.map { it.evidence }
        assertEquals(listOf(ChannelEvidence.Broadcaster,ChannelEvidence.Suggestion),evidence(listing))
        assertTrue(evidence(listing.copy(linear=false)).all { it==ChannelEvidence.Suggestion })
    }

    @Test fun rightsExcludeExpiredAmbiguousAndStreamingPackages() {
        val raw = """
            UK - TNT Sports 1 [2022-2025]
            UK - BBC One
            US - USA Network [2022-2028]
            UK - Amazon Prime Video [2025-2029]
            NZ - Sky Sport [2022-2028]
            New Zealand - NZ Sky Sport [2023-2029]
        """.trimIndent()
        val rights = SportsChannelMatching.datedRights(fixture,raw)
        assertEquals("USA Network",rights.single().listing.service)
        assertEquals(ChannelEvidence.Rights,SportsChannelMatching.candidates(
            fixture,listOf(us),emptyList(),rights) { emptyList() }.single().evidence)
        assertTrue(SportsChannelMatching.datedRights(fixture,"US - USA Network [2026-2028]").isEmpty())
    }
}
