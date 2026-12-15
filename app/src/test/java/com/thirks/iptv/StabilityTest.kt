package com.thirks.iptv

import com.google.gson.Gson
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class StabilityTest {
    @Test fun namedFilmsAndShowsKeepAllVariants() {
        val titles=listOf("Interstellar" to 2014,"Interstellar Wars" to 2016,"Superbad" to 2007,
            "Dune: Part Two" to 2024,"Home Alone" to 1990,"Home Alone 2" to 1992,
            "Home Sweet Home Alone" to 2021,"Game of Thrones" to 2011,"FROM" to 2022)
        val rows=titles.flatMapIndexed { index,(title,year) ->
            val type=if(index>=7) "series" else "movie"
            val meta=StMeta("tt123456$index",type,title,year=year.toString())
            val cat=StCat("local","Fixture",type,"top","Top",true,false)
            val variants=listOf("TOP - 19. ","EN | D+ - ","NF: ","MAX - ","[EN] ").mapIndexed { n,prefix ->
                Listing(Channel("$prefix$title ($year) 4K","variant-$n",type=type,streamId="$index-$n"))
            }
            variants+Listing(stremioChannel(meta),cat,meta)
        }
        val groups=groupTitles(rows)
        assertEquals(titles.map { it.first },groups.map { it.card(it.listings.first()).name })
        groups.forEach { group ->
            assertEquals(5,group.listings.count { it.accepts(CatalogueSource.IPTV) })
            assertEquals(1,group.listings.count { it.accepts(CatalogueSource.ADDONS) })
        }
    }

    @Test fun supersededRequestsCannotOpenWhilePreviousLoaderIsClosing()=runBlocking {
        var time=1000L
        val gate=MediaHandoff { time }
        val first=gate.retire()
        assertTrue(gate.acquire(first))
        val stale=gate.retire()
        val latest=gate.retire()
        assertFalse(gate.acquire(first))
        assertFalse(gate.awaitRelease(stale))
        assertFalse(gate.clear())
        gate.released()
        assertFalse(gate.clear())
        time+=750
        assertTrue(gate.awaitRelease(latest))
    }

    @Test fun repeatedChecksAndCancellationReleaseAfterFailure()=runBlocking {
        val gate=InspectionGate()
        repeat(20) {
            val job=launch(start=CoroutineStart.UNDISPATCHED) {
                gate.inspect<Unit>({true}) { awaitCancellation() }
            }
            job.cancelAndJoin()
            assertFalse(gate.busy)
        }
        runCatching { gate.inspect<Unit>({true}) { throw java.io.IOException() } }
        gate.drain()
        assertFalse(gate.busy)
    }

    @Test fun unknownStatusAndQualityAllowDirectPlayback() {
        val item=Channel("Film","direct",type="movie",streamId="1")
        val source=Variant(item,Observation())
        assertSame(source,recommend(listOf(source),SourceMode.AUTO,null,occupied(null)))
        assertFalse(occupied("Unavailable"))
        assertTrue(occupied("1 of 1 in use"))
        assertSame(source,recommend(listOf(source),SourceMode.ASK,null,false))
    }

    @Test fun busyAccountIsRecheckedBeforePlayback()=runBlocking {
        assertFalse(providerBusy(0) { throw java.io.IOException() })
        assertTrue(providerBusy(0) { "1 of 1 in use" })
        var count=0
        assertFalse(providerBusy(0) { if(count++==0) "1 of 1 in use" else "0 of 1 in use" })
        assertEquals(2,count)
    }

    @Test fun signedLinkRotationAndEpisodeQuality() {
        val item=Channel("Show","https://example.invalid/link?sig=old",type="addon",streamId="series:tt1234567:1:3")
        assertEquals(qualityKey(item),qualityKey(item.copy(url=item.url.replace("old","new"))))
        assertNotEquals(qualityKey(item),qualityKey(item.copy(streamId="series:tt1234567:1:4")))
        assertFalse(reusableLink("https://example.invalid/link?expires=1234",2000000L))
        assertTrue(reusableLink("https://example.invalid/link?expires=3000",2000000L))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",streamKey("abc"))
        val q=Observation(1080,"HEVC",123L,true)
        assertEquals(q,Gson().fromJson(Gson().toJson(q),Observation::class.java))
        assertFalse(streamMatches("Atmos","E-AC3 5.1"))
        assertTrue(streamMatches("Atmos","E-AC3 JOC"))
        assertTrue(streamMatches("Dolby Vision","DV 2160p"))
        assertTrue(streamMatches("720p","720p HDR"))
    }

    @Test fun mixedEpisodeMetadataPreservesPlayableRows() {
        val client=XtreamClient(Xtream("https://example.invalid","fixture","test"))
        val response=com.google.gson.JsonParser.parseString("""{"episodes":{"0":[{"id":1,"episode_num":1}],
            "1":[null,{"id":"bad","episode_num":1},{"id":"2","episode_num":"1"},{"stream_id":"3","episode":2}],
            "other":[{"id":4,"title":"S02E01 First"}]}}""").asJsonObject
        val rows=client.parseEpisodes(response,"77")
        assertEquals(listOf("1","2","3","4"),rows.map { it.streamId })
        assertTrue(rows.all { it.seriesId=="77" })
        assertEquals(EpisodeNumber(1,1),initialEpisode(rows.mapNotNull { episodeNumber(it.name) },null,false))
        assertTrue(rows[2].url.endsWith("/3.mkv"))
        val meta=StMeta("tt1234567","series","FROM",description="Synopsis",background="image",rating="8",trailer="video")
        val merged=mergeEpisodes(meta,StMeta(meta.id,meta.type,"",videos=listOf(StVideo("episode","First",1,1))))
        assertEquals(meta,merged.copy(videos=emptyList()))
    }

    @Test fun maintenanceOnlyClearsCataloguePartitions() {
        val root=Files.createTempDirectory("thirks-test").toFile()
        val dir=root.resolve("catalogue-index").also { it.mkdir() }
        val partition=dir.resolve(streamKey("test")).also { it.writeText("cache") }
        val library=root.resolve("library").also { it.writeText("history") }
        clearCatalogueFiles(dir)
        assertFalse(partition.exists())
        assertEquals("history",library.readText())
        assertTrue(runCatching { clearCatalogueFiles(root) }.isFailure)
        root.deleteRecursively()
    }
}
