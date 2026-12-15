package com.thirks.iptv

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class MilestoneTest {
    private fun row(name:String,id:String,year:String?=null,type:String="movie",rating:String="8.3")=
        Listing(Channel(name,"link$id",type=type,streamId=id,rating=rating,releaseYear=year))

    @Test fun fireTvExamplesRetainEverySource() {
        val rows=listOf(row("Interstellar (2014)","1"),row("Interstellar","2"),
            row("TOP - 19. Interstellar","3","2014"),row("Interstellar Wars","4",rating="3"),
            row("Interstellar Wars (2016)","5",rating="3"),row("The Science of Interstellar","6","2014"))
        val groups=groupTitles(rows)
        assertEquals(listOf(3,2,1),groups.map { it.listings.size })
        assertEquals(rows.map { it.channel.url },groups.flatMap { it.listings }.map { it.channel.url })
        assertEquals("Interstellar",groups.first().card(rows[2]).name)
        assertEquals(3,groupTitles(listOf(row("Interstellar","a"),row("Interstellar (2014)","b"),row("Interstellar (2025)","c"))).size)
    }

    @Test fun regionsAndEpisodes() {
        val show=listOf("Game of Thrones (2011)","Game of Thrones (2011) (US)","Game of Thrones (US)",
            "Game of Thrones (2011) (UK)","Game of Thrones Podcast (2011)")
        val groups=groupTitles(show.mapIndexed { i,name -> row(name,"$i",type="series") })
        assertEquals(3,groups.size)
        val first=EpisodeNumber(1,1)
        val next=EpisodeNumber(1,2)
        val all=listOf(EpisodeNumber(0,1),first,next)
        assertEquals(first,initialEpisode(all,null,false))
        assertEquals(next,initialEpisode(all,first,true))
        val meta=StMeta("tt1234567","series","Game of Thrones",videos=listOf(StVideo("id","Pilot",1,1)))
        assertEquals(meta.videos,mergeEpisodes(meta,meta.copy(videos=emptyList())).videos)
        assertEquals(2,mergeEpisodes(meta,meta.copy(videos=listOf(StVideo("id2","Next",1,2)))).videos.size)
    }

    @Test fun selectionHonoursEvidenceLimitsAndPreferences() {
        val hd=Variant(row("HD","1").channel,Observation(1080,verified=true,success=4),"one")
        val uhd=Variant(row("UHD","2").channel.copy(type="addon"),Observation(2160,detected=1),"two")
        val options=listOf(hd,uhd)
        assertEquals(uhd,recommend(options,SourceMode.QUALITY,null,false))
        assertEquals(hd,recommend(options,SourceMode.STABLE,null,false))
        assertEquals(hd,recommend(options,SourceMode.HD,"two",false))
        assertEquals(hd,recommend(options,SourceMode.ADDONS,"one",false))
        assertEquals(uhd,recommend(options,SourceMode.IPTV,null,true))
        assertNull(recommend(options,SourceMode.ASK,null,false))
        assertEquals(hd,recommend(listOf(hd,uhd.copy(quality=uhd.quality.copy(supported=false))),SourceMode.QUALITY,null,false))
        assertNotNull(recommend(listOf(hd.copy(quality=Observation())),SourceMode.AUTO,null,false))
    }

    @Test fun scanCancellationReleasesBeforePlayback()=runBlocking {
        val gate=InspectionGate()
        var closed=false
        val request=launch(start=CoroutineStart.UNDISPATCHED) {
            gate.inspect({ true }) {
                try { awaitCancellation() } finally { closed=true }
            }
        }
        assertTrue(gate.busy)
        request.cancel()
        gate.drain()
        assertTrue(closed)
        assertFalse(gate.busy)
        assertNull(gate.inspect({false}) { true })
        gate.blocked=true
        assertNull(gate.inspect({true}) { true })
        assertTrue(occupied("1 of 1 in use"))
        assertFalse(occupied("0 of 1 in use"))
        assertTrue(stale(10,21,10))
        assertFalse(stale(10,19,10))
    }
}
