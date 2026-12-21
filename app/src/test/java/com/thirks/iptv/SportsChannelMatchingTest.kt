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

    @Test fun listedSkyFeedsAreFoundIndependentlyOfProgrammeGuide() {
        val sky = Channel("FHD: SKY SPORTS MAIN EVENTS HD (UK)","https://example.org/sky")
        val premier = Channel("UK: SKY SPORTS PREMIER LEAGUE UHD","https://example.org/premier")
        val foreign = sky.copy(name="US: SKY SPORTS MAIN EVENT")
        val replay = sky.copy(name="UK: SKY SPORTS MAIN EVENT REPLAY")
        val listings = listOf(
            EventBroadcast("Great Britain","Sky Sports Main Event",SOCCER,true),
            EventBroadcast("Great Britain","Sky Sports Premier League",SOCCER,true)
        )
        val unrelated = List(3000) { Channel("UK: Entertainment $it","https://example.org/channel/$it") }
        val matches = SportsChannelMatching.listedBroadcasterCandidates(fixture,unrelated+listOf(foreign,replay,sky,premier),listings)
        assertEquals(listOf(sky,premier),matches.map { it.channel })
        assertTrue(matches.all { it.evidence==ChannelEvidence.Broadcaster && it.territory=="UK" })
    }

    @Test fun teamFeedIsSuggestedNotConfirmed() {
        val e=fixture.copy(home="Manchester United",away="Oxford United")
        val feeds=listOf(Channel("EPL Manchester United","https://example.org/manu"),Channel("L1: Oxford United","https://example.org/oxford"),Channel("L1: Oxford United Highlights","https://example.org/replay"))
        val matches=SportsChannelMatching.candidates(e,feeds,emptyList(),emptyList()){emptyList()}
        assertEquals(feeds.take(2),matches.map{it.channel})
        assertTrue(matches.all{it.evidence==ChannelEvidence.ClubChannel})
        assertTrue(SportsChannelMatching.teamChannel(e,feeds.first().copy(name="UK | EPL: Man Utd TV HD (UK)")))
        assertTrue(SportsChannelMatching.teamChannel(e,feeds.first().copy(name="MUTV HD")))
        assertFalse(SportsChannelMatching.teamChannel(e,feeds.first().copy(name="Manchester City TV")))
    }

    @Test fun whereToWatchPromotesUkEventBroadcasterAboveUnknownGuideAndFallbacks() {
        fun match(evidence:ChannelEvidence, region:String) = SportsChannelMatch(uk,evidence,"",region)
        val preferred = match(ChannelEvidence.Broadcaster,"UK")
        val guide = match(ChannelEvidence.Guide,"")
        val link = match(ChannelEvidence.Linked,"UK")
        val club = match(ChannelEvidence.ClubChannel,"UK")
        assertEquals(listOf(preferred,guide,link,club),
            listOf(club,link,guide,preferred).sortedBy(SportsChannelMatching::watchPriority))
        assertTrue(SportsChannelMatching.listingMatch(uk.copy(name="SKY SPORTS MAIN EVENTS (UK)"),
            EventBroadcast("UK","Sky Sports Main Event",DB,true),"UK"))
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

    @Test fun combatMatchesBothFightersAndUkStreamingLabelsAsSuggestions() {
        val bout = UfcBout("First Fighter","Other Boxer",null,null,"Main event",null,"scheduled")
        val event = fixture.copy(id="boxerbook:1",kind="boxing",home=bout.first,away=bout.second,fights=listOf(bout))
        val labelled = uk.copy(name="UK: Fighter vs Boxer")
        val oneName = uk.copy(name="UK: Fighter")
        val service = uk.copy(name="UK: DAZN PPV FHD")
        val listing = EventBroadcast("worldwide","DAZN PPV",BOXER,false,streaming=true)
        val rows = SportsChannelMatching.candidates(event,listOf(labelled,oneName,service),listOf(listing),emptyList()) { emptyList() }
        assertEquals(listOf(labelled,service),rows.map { it.channel })
        assertTrue(rows.all { it.evidence==ChannelEvidence.EventLabel })
        val boxOffice = uk.copy(name="UK: TNT Sports Box Office HD")
        val linear = EventBroadcast("UK & Ireland","TNT Sports Box Office",BOXER,
            SportsChannelMatching.isLinearService("TNT Sports Box Office"))
        val verified = SportsChannelMatching.candidates(event,listOf(boxOffice),listOf(linear),emptyList()) { emptyList() }
        assertEquals(ChannelEvidence.Broadcaster,verified.single().evidence)
        val confirmed = SportsChannelMatching.featuredCoverage(fixture,listOf(uk),listOf(EventBroadcast("GB","TNT Sports 1",ESPN,true)))
        assertEquals(FeaturedCoverage(true,12),confirmed)
    }

    @Test fun ukDaznOneMatchesBoxingListingWithoutSelectingIdlePpvFeeds() {
        val event = fixture.copy(kind="boxing")
        val dazn = uk.copy(name="DAZN 1 HD • (UK)",country="")
        val idle = dazn.copy(name="NO EVENT STREAMING NOW - GB: DAZN PPV")
        val listing = EventBroadcast("worldwide","DAZN PPV",BOXER,false,streaming=true)
        val matches = SportsChannelMatching.candidates(event,listOf(idle,dazn),listOf(listing),emptyList()) { emptyList() }
        assertEquals(dazn,matches.single().channel)
        assertEquals(ChannelEvidence.EventLabel,matches.single().evidence)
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
