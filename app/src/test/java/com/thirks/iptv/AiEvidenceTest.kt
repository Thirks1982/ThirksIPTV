package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class AiEvidenceTest {
    @Test fun localPagePreviewUsesOnlyTheMatchingEvent() {
        val url="https://www.ufc.com/event/ufc-fight-night-january-16-2027"
        val event=SportEvent("a","Rodriguez","Garcia","Rodriguez vs Garcia","UFC","ufc",1800057600000L)
        val answer="""{"title":"UFC Rodriguez vs Garcia","date":"${aiDate(event)}"}"""
        val row=AiActivity(1,AiTask.UFC,"test",true,"Find artwork","Source only",1,AiModel.SEARCH,null,null,url,
            AiExchange("test","LOW",AiRates(),1,response=answer))
        assertEquals(url,priorCombatPage(listOf(row),AiTask.UFC,event))
        assertNull(priorCombatPage(listOf(row),AiTask.UFC,event.copy(start=event.start+DAY_MS)))
        assertNull(priorCombatPage(listOf(row),AiTask.UFC,event.copy(away="Other")))
        val html="""<meta property="og:image" content="/banner.jpg">
            <meta name="twitter:image" content="https://private.example/key">
            <img alt="event poster" src="https://dmxg5wxfqgb4u.cloudfront.net/art.jpg">
            <img alt="poster" src="/poster.jpg?token=secret">"""
        assertEquals(listOf("https://dmxg5wxfqgb4u.cloudfront.net/art.jpg","https://www.ufc.com/banner.jpg"),
            pagePictures(org.jsoup.Jsoup.parse(html,url)))
    }
    private val title="Blue v Red"
    private val date="2027-02-12"
    private fun channel(text:String)=verifiedFact(AiTask.CHANNEL,title,date,text,"TNT Sports 1","UK","main card","TV")
    @Test fun exactEvidenceRequired() {
        val proof="$title $date UK main card TV TNT Sports 1"
        assertNotNull(channel(proof))
        assertNull(channel(proof.replace(title,"Blue v Green")))
        assertNull(channel(proof.replace(date,"2027-03-12")))
        assertNull(channel(proof.replace("UK","Australia")))
        assertNull(channel(proof.replace("main card","prelims")))
        assertNull(channel(proof.replace("TV","streaming")))
        assertNull(channel("$proof rights"))
        assertNull(channel("$proof not confirmed"))
        assertNull(channel("Generic UK rights TV TNT Sports 1"))
    }
    @Test fun combatDiscoveryAndReuseAreSeparate() {
        val event=SportEvent("a","Rodriguez","Garcia","UFC Fight Night: Rodriguez vs. Garcia","UFC","ufc",1800057600000L)
        val prompt=combatPrompt(event)
        assertTrue(prompt.contains("UFC Rodriguez vs Garcia official poster"))
        assertEquals(prompt,safePrompt(prompt))
        assertFalse(listOf("Fight Night","CC0","landscape").any { prompt.contains(it) })
        assertTrue(combatPrompt(event.copy(kind="boxing")).contains("Boxing Rodriguez vs Garcia"))
        assertTrue(matchesCombatFigure(event,"Garcia v Rodriguez "+aiDate(event)))
        assertFalse(matchesCombatFigure(event,"Garcia v Smith "+aiDate(event)))
        assertFalse(matchesCombatFigure(event,"Garcia v Rodriguez 2020-01-01"))
        assertTrue(combatShape(800,1000))
        assertTrue(combatShape(1280,720))
        assertTrue(combatShape(1280,853))
        assertTrue(combatShape(1200,800))
        assertTrue(combatShape(1000,1000))
        assertTrue(combatShape(1200,900))
        assertFalse(combatShape(3000,480))
        assertTrue(combatShape(1280,854))
        assertFalse(validAiShape(1280,853,false))
        assertFalse(combatShape(300,200))
        assertFalse(combatShape(4800,3200))
        assertFalse(combatShape(100,125))
        assertTrue(ufcPost("https://x.com/ufc/status/123456789123"))
        assertFalse(ufcPost("https://x.com/fan/status/123456789123"))
    }
    @Test fun uncitedCombatArtStillRequiresIndependentChecks() = kotlinx.coroutines.runBlocking {
        for(task in listOf(AiTask.UFC,AiTask.BOXING)) {
            val event=SportEvent("a","Rodriguez","Garcia","Rodriguez vs Garcia","Test",task.name.lowercase(),1800057600000L)
            val url=if(task==AiTask.UFC) "https://www.ufc.com/event/test" else "https://www.matchroomboxing.com/events/test"
            val data=com.google.gson.JsonObject().apply {
                addProperty("title",combatSearchTitle(event))
                addProperty("date",aiDate(event))
                addProperty("source",url)
            }
            val reply=AiReply(AiMeter(124,67,0,null),data,emptyList(),null,"STOP")
            val candidate=aiResult("poster",url)
            assertSame(candidate,checkEventReply(event,task,reply) { _,_,source,_ -> assertEquals(url,source); candidate })
            val link=checkEventReply(event,task,reply) { _,_,_,_ -> null }
            assertEquals(url,link?.source)
            assertNull(link?.value)
            assertTrue(lookupOutcome(reply,link,null,task).startsWith("Source only"))
            data.addProperty("date","2000-01-01")
            assertNull(checkEventReply(event,task,reply) { _,_,_,_ -> error("wrong date") })
            data.addProperty("date",aiDate(event))
            data.addProperty("title",aiEventTitle(event))
            assertNull(checkEventReply(event,AiTask.CHANNEL,reply) { _,_,_,_ -> error("uncited broadcaster") })
            data.addProperty("title",combatSearchTitle(event))
            data.addProperty("source","https://private.example/key")
            assertNull(checkEventReply(event,task,reply) { _,_,_,_ -> error("unsafe URL") })
        }
    }
    @Test fun previewAndSaveUseTheSameCropWindow() {
        val original=PosterFrame().window(1280,853)
        val wide=PosterFrame(wide=true).window(1280,853)
        val moved=PosterFrame(zoom=200,wide=true).move(2,-2).window(1280,853)
        assertEquals(1280,wide[2]-wide[0])
        assertEquals(720,wide[3]-wide[1])
        assertEquals(640,moved[2]-moved[0])
        assertEquals(360,moved[3]-moved[1])
        assertNotEquals(original,moved)
        assertEquals(original,PosterFrame().window(1280,853))
    }
    @Test fun posterFramingPreservesBoundsAndDirection() {
        assertEquals(listOf(0,0,1280,853),PosterFrame().window(1280,853))
        assertEquals(listOf(0,66,1280,786),PosterFrame(wide=true).window(1280,853))
        val frame=PosterFrame(200)
        assertTrue(frame.move(1,0).window(1280,853)[0]<frame.window(1280,853)[0])
        for(x in -5..5) for(y in -5..5) {
            val (l,t,r,b)=PosterFrame(300,x,y,true).window(800,1200)
            assertTrue(l>=0 && t>=0 && r<=800 && b<=1200 && l<r && t<b)
        }
    }
    @Test fun kinoshitaNewsIsScopedToBoxing() {
        val url="https://www.kinoshita-group.co.jp/news/2026/12/14_11000010996.html"
        assertTrue(combatPageUrl(AiTask.BOXING,url))
        assertFalse(combatPageUrl(AiTask.CHANNEL,url))
        assertFalse(combatPageUrl(AiTask.UFC,url))
        assertFalse(combatPageUrl(AiTask.BOXING,url+"?token=private"))
        assertFalse(combatPageUrl(AiTask.BOXING,"https://www.kinoshita-group.co.jp/account/"))
    }
    @Test fun rejectedBoxingPageCanBeRecoveredFromCurrentSession() {
        val event=SportEvent("boxing:1","Antonio Vargas","Tenshin Nasukawa","Vargas vs Nasukawa","Boxing","boxing",1800057600000L)
        val url="https://www.kinoshita-group.co.jp/news/2026/12/14_11000010996.html"
        val answer=com.google.gson.JsonObject().apply {
            addProperty("title",combatSearchTitle(event))
            addProperty("date",aiDate(event))
            addProperty("source",url)
        }
        val body=aiJson.toJson(mapOf("candidates" to listOf(mapOf("finishReason" to "STOP",
            "content" to mapOf("parts" to listOf(mapOf("text" to answer.toString())))))))
        SessionReplies.keep("boxing-recovery",body,"dummy-credential")
        try {
            val row=AiActivity(1,AiTask.BOXING,"test",true,"Find artwork","Rejected",1,AiModel.SEARCH,null,null,null,
                AiExchange("test","LOW",AiRates(),1,sessionId="boxing-recovery"))
            assertEquals(url,priorCombatPage(listOf(row),AiTask.BOXING,event))
            assertNull(priorCombatPage(listOf(row),AiTask.BOXING,event.copy(start=event.start+DAY_MS)))
        } finally { SessionReplies.clear() }
    }

    @Test fun provenanceAndShape() {
        assertTrue(publicAiUrl("https://www.ufc.com/event/fight"))
        for(url in listOf("http://www.ufc.com/event","https://www.ufc.com.evil.test/event","https://www.ufc.com/event?key=test",
            "https://example@www.ufc.com/event","https://127.0.0.1/art","https://i.ytimg.com/vi/example.jpg")) assertFalse(publicAiUrl(url))
        assertTrue(validAiShape(1280,720,false))
        assertTrue(validAiShape(500,750,true))
        assertFalse(validAiShape(250,375,true))
        assertFalse(validAiShape(720,1280,false))
        assertFalse(validAiShape(10000,6000,false))
        assertFalse(safeAiText("https://private.example/test"))
    }
    @Test fun hiddenSectionsAndPriority() {
        val fight=SportEvent("1","Blue","Red",title,"Test","boxing",100)
        val team=fight.copy(id="2",kind="football",start=200)
        val rows=listOf(fight,team)
        val hidden=HomeLayout(hidden=setOf(HomeRow.Sport,HomeRow.Teams,HomeRow.Ufc))
        assertTrue(scheduledEvents(rows,emptyList(),hidden,AiTask.BOXING,0).isEmpty())
        assertTrue(scheduledEvents(rows,emptyList(),HomeLayout(featuredFightsEnabled=false),AiTask.BOXING,0).isEmpty())
        assertEquals(team,scheduledEvents(rows,listOf("Blue"),HomeLayout(),AiTask.CHANNEL,0).first())
        assertTrue(scheduledEvents(listOf(fight.copy(banner="present")),emptyList(),HomeLayout(),AiTask.BOXING,0).isEmpty())
    }
    @Test fun freeSourceAndDisabledFeatureGates()=kotlinx.coroutines.runBlocking {
        var attempts=0
        val item=AiCached(1,100,"test","Schedule")
        val lookup=AiLookup(AiTask.VENUE,"abc","unused",AiModel.SEARCH,{ attempts++; item },{ error("unexpected generation") })
        try { resolveLocal(false,lookup,null); fail() } catch(expected:AiBlocked) { }
        assertEquals(0,attempts)
        assertEquals("Local cache",resolveLocal(true,lookup,item)?.status)
        assertEquals(0,attempts)
        assertEquals("Free source",resolveLocal(true,lookup,null)?.status)
        assertEquals(1,attempts)
        assertNull(resolveLocal(true,lookup.copy(free={ null }),null))
    }
    @Test fun combatLookupAcceptsMidnightAndCommonVersusPunctuation() {
        val card=SportEvent("1","Rodríguez","Garcia","UFC Fight Night: Rodríguez vs. Garcia","UFC","ufc",DAY_MS)
        checkEventInput(card)
        assertEquals("UFC Fight Night: Rodríguez vs Garcia",aiEventTitle(card))
        assertThrows(AiBlocked::class.java) { checkEventInput(card.copy(start=0)) }
        assertThrows(AiBlocked::class.java) { checkEventInput(card.copy(title="https://private.example")) }
    }
    @Test fun scanCoversFullUpcomingListWithoutReplacingExistingBanners() {
        val cards=(1..15).map { SportEvent("$it","A","B","Fight $it","UFC","ufc",it*DAY_MS) }
        val rows=cards+cards.first()+cards.first().copy(title="Already covered",banner="existing")
        assertEquals(cards,upcomingArt(rows,AiTask.UFC,1))
        assertEquals(cards.last(),upcomingArt(listOf(cards.first().copy(homeBadge="portrait"),cards.last()),AiTask.UFC,1).first())
        assertTrue(upcomingArt(rows,AiTask.BOXING,1).isEmpty())
    }
}
