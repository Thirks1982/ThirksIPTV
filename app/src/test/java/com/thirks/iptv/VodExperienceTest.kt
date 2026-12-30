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

    @Test fun inferredFlagsNeverOverrideAudioEvidence() {
        assertEquals(setOf("English"),audioEvidence("","🇬🇧 🇺🇸",null).languages)
        assertEquals(setOf("English","Italian"),audioEvidence("","🇬🇧 🇮🇹 MULTi",null).languages)
        assertEquals(AudioEvidenceLevel.Unknown,audioEvidence("","MULTi · Subs: 🇬🇧 English",null).level)
        assertEquals(AudioEvidenceLevel.Unknown,audioEvidence("","Release region: 🇺🇸",null).level)
        assertEquals(setOf("Italian"),audioEvidence("ita","🇬🇧 English",null).languages)
        assertEquals(setOf("French"),audioEvidence("en","🇬🇧",setOf("French")).languages)
        assertEquals(AudioEvidenceLevel.Advertised,audioEvidence("","English Audio",null).level)
    }

    @Test fun sizeLimitsUseDecimalGbAndKeepPackSizesUnknown() {
        val defaults=VodFilters.decode(null,"en")
        assertEquals(30.0,defaults.movieMaxGb,0.0)
        assertEquals(10.0,defaults.episodeMaxGb,0.0)
        assertEquals(500_000_000L,releaseBytes("500 MB"))
        assertEquals(524_288_000L,releaseBytes("500 MiB"))
        assertEquals(1_073_741_824L,releaseBytes("1,024 MiB"))
        assertEquals(1_500_000_000L,releaseBytes("1,5 GB"))
        assertNull(row("S01 Complete season 40 GB").bytes)
        assertNull(row("S01E03-E06 20 GB").bytes)
        assertEquals(8_000_000_000L,row("S01E03 8 GB").bytes)
        val likely=row("1080p HDR 🇬🇧 8 GB")
        val advertised=row("1080p HDR 9 GB | Audio: en")
        val oversized=row("1080p HDR 10 GiB | Audio: en")
        val noSize=row("1080p HDR Audio: en")
        val rows=listOf(likely,advertised,oversized,noSize)
        val strict=defaults.copy(language="English only",hdr="Require",resolution="1080p")
        assertEquals(listOf(advertised),ranked(rows,strict,rules))
        assertEquals(listOf(advertised,likely),ranked(rows,strict.copy(includeInferredEnglish=true),rules))
        assertEquals(listOf(advertised,noSize),ranked(rows,strict.copy(allowUnknownSize=true),rules))
        assertEquals(listOf(oversized,advertised,noSize),ranked(rows,strict.copy(episodeMaxGb=0.0,sort="Largest"),rules))
        assertNull(autoChoice(listOf(oversized,likely),strict,null,null,SourceMode.AUTO))
        val custom=strict.copy(movieMaxGb=7.25,episodeMaxGb=0.0,allowUnknownSize=true)
        assertEquals(custom,VodFilters.decode(custom.encode(),"en"))
    }

    @Test fun savedAddOnIdentityAndProgressSurviveSerialization() {
        val saved=addon.copy(url="https://cdn.example/episode",catalogueAliases=listOf("canonical"),
            catalogueEpisode=episode.label(),playedAt=50)
        val progress=WatchProgress(saved,65_000,1_000_000,60)
        val gson=com.google.gson.Gson()
        val restored=gson.fromJson(gson.toJson(progress),WatchProgress::class.java)
        assertEquals(progress,restored)
        assertTrue(matchesSavedAddon(restored.item,"series",episode,emptyList(),setOf("tt1234567")))
        assertTrue(matchesSavedAddon(restored.item,"series",episode,listOf("canonical"),emptySet()))
        assertFalse(matchesSavedAddon(restored.item,"series",EpisodeNumber(1,4),listOf("canonical"),emptySet()))
        val movie=saved.copy(streamId="movie:tt1234567",catalogueEpisode=null)
        assertTrue(matchesSavedAddon(movie,"movie",null,emptyList(),setOf("tt1234567")))
        assertTrue(reusableLink(movie.url))
        assertFalse(reusableLink(movie.url+"?expires=1"))
        assertEquals(65_000L,restored.pos)
    }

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
        assertEquals(setOf("English","French"),v.languages)
        assertEquals(8589934592L,v.bytes)
    }
    @Test fun mandatoryFiltersAndSizeOrderRoundTrip() {
        val f=VodFilters("Add ons","1080p","English only","Any","Any","Require","AAC","Smallest",false,allowUnknownSize=true)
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
