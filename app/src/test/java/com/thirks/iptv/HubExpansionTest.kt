package com.thirks.iptv

import com.google.gson.JsonParser
import java.time.LocalDate
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.*
import org.junit.Assert.*
import org.junit.Test

class HubExpansionTest {
    private val disney=servicesByName.getValue("Disney+")
    private val apple=servicesByName.getValue("Apple TV")
    private val film=HubTitle("movie/862","Toy Story","1995-11-22","poster","backdrop","10751",8.0)
    private fun json(raw:String)=JsonParser.parseString(raw).asJsonObject

    @Test fun exactDirectDirectoryOnly() {
        val data=json("""{"results":[
          {"provider_id":8,"provider_name":"Netflix"},
          {"provider_id":1796,"provider_name":"Netflix Standard with Ads"},
          {"provider_id":1899,"provider_name":"HBO Max"},
          {"provider_id":384,"provider_name":"HBO Max Amazon Channel"},
          {"provider_id":337,"provider_name":"Disney Plus"},
          {"provider_id":350,"provider_name":"Apple TV"},
          {"provider_id":2,"provider_name":"Apple TV Store"},
          {"provider_id":531,"provider_name":"Paramount Plus"},
          {"provider_id":582,"provider_name":"Paramount+ Amazon Channel"}]}""")
        val ids=servicesByName.mapValues { it.value.directoryIds(data) }
        assertEquals(setOf(8,1796),ids["Netflix"])
        assertEquals(setOf(1899),ids["HBO Max"])
        assertEquals(setOf(337),ids["Disney+"])
        assertEquals(setOf(350),ids["Apple TV"])
        assertEquals(setOf(531),ids["Paramount+"])
        assertNull(apple.subscription(json("""{"results":{"GB":{"buy":[{"provider_id":350}]}}}""")))
        assertTrue(apple.directoryIds(json("""{"results":[{"provider_id":350,"provider_name":"Apple TV Store"}]}""")).isEmpty())
        for(service in servicesByName.values) {
            val query=service.discover(1)
            assertTrue(query.contains("watch_region=GB") && query.contains("monetization_types=flatrate"))
        }
    }

    @Test fun collectionRequiresMembershipAndUsesCanonicalObject() {
        val base=hubBuckets(listOf(film),LocalDate.parse("2026-12-01"),123L)
        val rows=serviceBuckets(disney,base)
        assertSame(film,rows.getValue(HubRow.Pixar).single().title)
        assertSame(film,rows.getValue(HubRow.Family).single().title)
        assertSame(film,serviceBuckets(apple,base).getValue(HubRow.PopularMovies).single().title)
        assertTrue(serviceBuckets(apple,base).getValue(HubRow.Apple).isEmpty())
        assertTrue(serviceBuckets(disney,emptyMap()).getValue(HubRow.Pixar).isEmpty())
        val unknown=hubBuckets(listOf(film.copy(unknown=true)),LocalDate.now(),123L)
        assertTrue(serviceBuckets(disney,unknown).getValue(HubRow.Pixar).isEmpty())
        assertFalse(HubRow.Films in disney.rows())
        assertTrue(HubRow.Films in netflix.rows())
    }

    @Test fun marvelIncludesSequelsAndOtherFranchisesOnlyFromKnownDisneyMembers() {
        val ids=listOf("movie/1726","movie/10138","movie/99861","movie/284053","movie/447365",
            "movie/533535","movie/36657","movie/557","movie/617126","tv/84958")
        val known=ids.map { film.copy(key=it,name=it) }
        val catalogue=known+listOf(film,film.copy(key="tv/10138"),film.copy(key="movie/1771",unknown=true))
        val rows=serviceBuckets(disney,hubBuckets(catalogue,LocalDate.now(),123L))
        val marvel=rows.getValue(HubRow.Marvel)
        assertEquals(ids.sorted(),marvel.map { it.title.key }.sorted())
        known.forEach { item -> assertTrue(marvel.any { it.title===item }) }
    }

    @Test fun independentOrdersAndAvailabilityTimestamps() {
        assertEquals(5,servicesByName.values.map { it.pref }.distinct().size)
        val a=HubPrefs.decode(true,"-Pixar|Marvel|Drama",disney.rows())
        val b=HubPrefs.decode(false,a.encode(),apple.rows())
        assertTrue(HubRow.Pixar in a.hidden)
        assertFalse(HubRow.Pixar in b.order)
        assertEquals(HubRow.Drama,b.order.first())
        assertFalse(b.enabled)
        assertEquals(0L,hubAdded(null,true,500))
        assertEquals(500L,hubAdded(null,false,500))
        assertEquals(300L,hubAdded(300,false,500))
    }

    @Test fun libraryDeduplicatesListingsAndKeepsEpisode() {
        val c=Channel("Test","",type="series",seriesId="44")
        val group=groupTitles(listOf(Listing(c))).single()
        val p=WatchProgress(c.copy(name="S01E03",type="episode"),20000,2000000,1)
        val rows=libraryCards(listOf(c),listOf(p),emptyMap(),mapOf("series:44" to group))
        assertSame(group,rows.single().group)
        assertEquals(EpisodeNumber(1,3),rows.single().episode)
    }

    @Test fun fixedPaneAndSeparateFocus() {
        assertEquals(174,paneHeight(540,960,true))
        assertTrue(paneHeight(390,844,false)<paneHeight(844,390,false))
        val a=HubNavigation()
        val b=HubNavigation()
        a.tab=3
        a.releaseCatalogue()
        assertEquals(3,a.tab)
        assertEquals(0,b.tab)
        assertEquals(0,catalogueRestoreIndex(film.key,4,1) { film.key })
        assertEquals(WorkMode.Fullscreen,workMode(true,true,true,true,6000))
    }

    @Test fun sharedRequestsJoinWhileMembershipRequestsRemainDistinct()=runBlocking {
        val gate=CompletableDeferred<Unit>()
        val flights=HubFlights()
        var calls=0
        val jobs=servicesByName.values.map { launch(start=CoroutineStart.UNDISPATCHED) {
            flights.join(film.key) { calls++;gate.await() }
        } }
        gate.complete(Unit)
        jobs.joinAll()
        assertEquals(1,calls)
        assertEquals(5,servicesByName.values.map { it.discover(1) }.distinct().size)
    }

    @Test fun responseCloseOffUi() {
        val closed=CompletableFuture<Thread>()
        val body=object:ResponseBody() {
            override fun source()=okio.Buffer()
            override fun contentLength()=0L
            override fun contentType():MediaType?=null
            override fun close() { closed.complete(Thread.currentThread()) }
        }
        val response=Response.Builder().request(Request.Builder().url("https://example.org/").build())
            .protocol(Protocol.HTTP_1_1).code(200).message("ok").body(body).build()
        SharedHttp.closeResponse(response,Thread.currentThread())
        assertNotSame(Thread.currentThread(),closed.get(5,TimeUnit.SECONDS))
    }
}
