package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class PlaybackStartupTest {
    private val link=Channel("Example","local",type="addon",streamId="series:abc:1:5")
    private fun row(text:String)=VodRow(StreamChoice(link,text))
    @Test fun addonUsesActualTitlePolicyAcrossPlaybackRoutes() {
        val policies=mapOf("live" to "Auto","episode" to "Require","movie" to "Ask")
        fun mode(c:Channel)=playbackPolicy(c,policies::getValue)
        assertEquals("Require",mode(link))
        assertEquals("Require",mode(link.copy(streamId="",catalogueEpisode="S01E05")))
        assertEquals("Require",mode(link.copy(streamId="")))
        assertEquals("Require",mode(link.copy(type="episode")))
        assertEquals("Ask",mode(link.copy(streamId="movie:abc")))
        assertEquals("Auto",mode(link.copy(type="catchup")))
        assertTrue(protectionNeeded("Require",true))
        assertTrue(protectionNeeded("Ask",false))
        assertFalse(protectionNeeded("Ask",true))
        assertFalse(protectionNeeded("Optional",false))
    }
    @Test fun fallbackOnlyUsesEligibleKnownResolutions() {
        val f=VodFilters(resolution="2160p",language="English only",hdr="Require",allowUnknownSize=true)
        val good=row("1080p HDR Audio: English")
        val lower=row("720p HDR Audio: English")
        val sd=row("480p HDR Audio: English")
        val choices=listOf(sd,lower,row("2160p HDR Audio: Italian"),good,row("2160p Audio: English"))
        assertEquals(listOf(good),ranked(choices,f,QualityRules()))
        assertTrue(ranked(choices,f.copy(strictResolution=true),QualityRules()).isEmpty())
        assertTrue(ranked(listOf(sd),f,QualityRules()).isEmpty())
        assertEquals(listOf(sd),ranked(listOf(sd),f,QualityRules(minimum=0)))
        assertEquals(listOf(lower),ranked(choices,f.copy(resolution="720p"),QualityRules()))
        assertEquals(f,VodFilters.decode(f.encode().substringBeforeLast('|'),"en"))
        assertTrue(VodFilters.decode(f.copy(strictResolution=true).encode(),"en").strictResolution)
    }
    @Test fun targetAndSavedEpisodeBothLabelPlayback() {
        val n=EpisodeNumber(1,5)
        val t=VodTarget(link,n,emptyList(),emptyList(),emptyList())
        assertEquals("S01E05 · Example",playbackTitle(link,EpisodePlaybackContext(target=t)))
        assertEquals("S01E05 · Example",playbackTitle(t.bind(link),null))
    }
    @Test fun recentChannelsReusePublishedIdentities() {
        val a=Channel("One","1")
        val b=a.copy(url="2")
        val c=Channel("Other","3")
        val keys=mapOf(a to "a",b to "a",c to "c")
        assertEquals(listOf(b),visibleHistory(listOf(link,b,c,a),keys,setOf("c")))
    }
    @Test fun closeOnUiMovesOffCaller() {
        val done=CompletableFuture<Thread>()
        SharedHttp.closeNetwork(Thread.currentThread()) { done.complete(Thread.currentThread()) }
        assertNotSame(Thread.currentThread(),done.get(5,TimeUnit.SECONDS))
    }
}
