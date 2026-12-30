package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class VodExperienceTest {
    private val episode=EpisodeNumber(1,3)
    private val addon=Channel("Example","local",type="addon",streamId="series:tt1234567:1:3",addonProvider="a")
    private val rules=QualityRules()
    private fun row(description:String,provider:String="a")=VodRow(StreamChoice(addon.copy(addonProvider=provider),"Provider",description))

    @Test fun tagsRequireEvidenceAndNeverTreatSubtitlesAsAudio() {
        val r=row("1080p HEVC E-AC3 5.1 · Subtitles: English")
        assertEquals("Unknown",r.language)
        assertEquals("English",r.subs)
        assertFalse(r.atmos || r.dv)
        assertTrue(r.hdr.isEmpty())
        val v=row("2160p DV HDR10+ HEVC 23.976 fps 8 GiB WEB-DL E-AC3 JOC 5.1 · Audio: ENG, French")
        assertEquals("E-AC-3",v.codec)
        assertEquals("23.976 fps",v.fps)
        assertEquals("WEB-DL",v.release)
        assertEquals("HDR10+",v.hdr)
        assertTrue(v.dv && v.atmos)
        assertEquals(listOf("English","French"),v.languages)
        assertEquals(8589934592L,v.bytes)
    }
    @Test fun mandatoryFiltersAndSizeOrderRoundTrip() {
        val f=VodFilters("Add ons","1080p","English only","Any","Any","Require","AAC","Smallest",false)
        assertEquals(f,VodFilters.decode(f.encode(),"it"))
        val a=row("1080p AAC Atmos · Audio: English")
        val b=row("1080p AAC Atmos 1 GB · Audio: English")
        val c=row("1080p AAC Atmos 4 GB")
        val rows=listOf(a,c,b,row("720p AAC Atmos · Audio: English"))
        assertEquals(listOf(b,a),ranked(rows,f,rules))
        assertEquals(listOf(b,a,c),ranked(rows,f.copy(language="Prefer English"),rules))
        assertTrue(ranked(rows,f.copy(dv="Require"),rules).isEmpty())
    }
    @Test fun providerRetentionNeverCrossesFamily() {
        val a=row("1080p")
        val b=row("2160p","b")
        val local=VodRow(StreamChoice(Channel("S01E04","other",type="episode"),"IPTV"))
        assertEquals(listOf(a),preferredRows(listOf(b,local,a),addon))
        assertTrue(preferredRows(listOf(local),addon).isEmpty())
        assertEquals(listOf(local),preferredRows(listOf(a,local),local.item))
    }
    @Test fun sameFileDuplicatesAndConflictingReleases() {
        val file="Example.S01E03.1080p.mkv"
        val first=StreamChoice(addon,"A","1080p",ReleaseInfo(file=file,description="full description"))
        val second=first.copy(item=addon.copy(url="other"))
        val other=first.copy(item=addon.copy(url="third"),advertised="1080p extended")
        assertEquals(listOf(first,other),deduplicateChoices(listOf(first,second,other)))
        assertTrue(consistentRelease(file,episode))
        assertFalse(consistentRelease(file,null))
        assertFalse(consistentRelease(file,EpisodeNumber(2,3)))
        assertFalse(consistentRelease("S01E03 S01E04",episode))
    }
    @Test fun sessionHistoryIsSeparateAndPoolExhausts() {
        val next=EpisodeNumber(2,1)
        val options=listOf(episode,episode,next,EpisodeNumber(0,2),EpisodeNumber(1,0))
        assertEquals(listOf(next),shufflePool(options,setOf(episode)))
        assertTrue(shufflePool(options,setOf(episode,next)).isEmpty())
        assertFalse(releasedEpisode("2999-05-01"))
        val row=WatchProgress(addon,45000,1200000,1,randomView=true)
        assertFalse(row.showOnHome())
        assertTrue(row.copy(randomView=false).showOnHome())
        assertEquals(next,nextEpisodeNumber(episode,options))
    }
    @Test fun exactTargetAndPositionSurviveSwitch() {
        val target=fallbackTarget(addon,null,emptyList())!!
        assertEquals(episode,target.number)
        assertEquals("S01E03",target.bind(addon).catalogueEpisode)
        assertEquals(65500L,replacementPosition(65500,null,false))
        assertEquals(65500L,replacementPosition(0,65500,true))
        assertEquals(0L,replacementPosition(0,65500,false))
    }
    @Test fun manualStopDismissAndVpnLossBlockTransitions() {
        assertTrue(canAdvanceEpisode(true,true,true,false))
        assertFalse(canAdvanceEpisode(true,true,true,true))
        assertFalse(canAdvanceEpisode(false,true,true,false))
        assertFalse(canAdvanceEpisode(true,false,true,false))
        assertFalse(canAdvanceEpisode(true,true,false,false))
        assertFalse(canPrepareReplacement(true,true,false))
        assertFalse(canPrepareReplacement(false,false,true))
        assertTrue(canPrepareReplacement(true,true,true))
    }
    @Test fun nativeCleanupRunsOffCallerAndHoldsGate() {
        val gate=MediaHandoff()
        val finished=CountDownLatch(1)
        val caller=Thread.currentThread()
        var worker:Thread?=null
        gate.releaseNative { worker=Thread.currentThread();finished.countDown() }
        assertTrue(finished.await(3,TimeUnit.SECONDS))
        assertNotSame(caller,worker)
        assertFalse(gate.clear())
    }

    @Test fun datedReleasesRejectRemakesAndWrongTitles() {
        val film=Channel("Dune (2021)","",type="movie")
        fun matches(file:String)=matchesRelease(film,null,StSource("A","A","","",true,"",info=ReleaseInfo(file=file)))
        assertTrue(matches("Dune.2021.2160p.mkv"))
        assertFalse(matches("Dune.1984.2160p.mkv"))
        assertFalse(matches("Another.Movie.2021.2160p.mkv"))
    }
    @Test fun selectedCardScrollsOnlyWhenOffscreen() {
        val items=(1..12).map { EpisodeNumber(1,it) }
        assertNull(restoreEpisodeIndex(items,episode,listOf(1,2,3)))
        assertEquals(2,restoreEpisodeIndex(items,episode,listOf(4,5)))
        assertNull(restoreEpisodeIndex(items,null,emptyList()))
    }
    @Test fun shuffleDoesNotOverwriteRegularPositionForSameEpisode() {
        val random=WatchProgress(addon,1200000,1200000,4,randomView=true,
            regularPos=45000,regularDuration=1200000,regularTime=1)
        assertEquals(45000L,random.sequential()?.pos)
        assertTrue(random.sequential()!!.showOnHome())
        assertEquals(1200000L,random.pos)
    }
}
