package com.thirks.iptv

import com.google.gson.Gson
import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class UnifiedDiscoveryTest {
    private val disney=servicesByName.getValue("Disney+")
    private val apple=servicesByName.getValue("Apple TV")

    private fun json(value:String)=JsonParser.parseString(value).asJsonObject
    private fun page(vararg ids:Int)=json("""{"page":1,"total_pages":1,"total_results":${ids.size},"results":[${ids.joinToString(",") { """{"id":$it}""" }}]}""")
    private fun title(id:String,genre:String="")=HubTitle(id,id,"2025-01-01","","",genre,1.0)

    @Test fun pilotUsesBulkFiltersAndMembershipWithNewTitles()=runBlocking {
        val confirmed=setOf("movie/10942","tv/202189","movie/1022787","tv/202180","movie/862")
        val requests=mutableListOf<Pair<String,String>>()
        val scan=scanCollections(disney,mapOf("movie" to disney,"tv" to disney),confirmed) { path,query ->
            requests.add(path to query)
            when {
                path=="collection/10" -> json("""{"id":10,"parts":[{"id":11}]}""")
                "with_companies=420" in query && path.endsWith("movie") -> page(10942,10)
                "with_keywords=180547" in query -> page(10942)
                "with_companies=420" in query -> page(202189)
                "with_companies=3" in query && path.endsWith("movie") -> page(1022787,73)
                "with_companies=3" in query -> page(202180)
                else -> page()
            }
        }
        assertEquals(5,requests.takeWhile { "with_keywords=391469" !in it.second }.size)
        assertTrue(requests.filter { it.first.startsWith("discover/") }.all {
            it.second.contains("watch_region=GB&with_watch_providers=337&with_watch_monetization_types=flatrate")
        })
        assertEquals(setOf("movie/10942","tv/202189"),scan.members[HubRow.Marvel])
        assertEquals(setOf("movie/1022787","tv/202180"),scan.members[HubRow.Pixar])
        val base=hubBuckets(confirmed.map { title(it) }+title("movie/73"),LocalDate.of(2025,2,1),1L)
        val rows=serviceBuckets(disney,base,scan.members)
        assertEquals(setOf("movie/1022787","tv/202180","movie/862"),rows.getValue(HubRow.Pixar).map { it.key }.toSet())
        assertFalse(rows.getValue(HubRow.Marvel).any { it.key=="movie/10" })
        assertEquals(base,serviceBuckets(netflix,base,scan.members))
    }

    @Test fun incompleteResponseCannotReplacePublishedRow()=runBlocking {
        val limited=scanCollections(disney,mapOf("movie" to disney,"tv" to disney),setOf("movie/10942"),1) { _,_ ->
            json("""{"page":1,"total_pages":2,"total_results":21,"results":[{"id":10942}]}""")
        }
        assertEquals(1,limited.requests)
        assertFalse(HubRow.Marvel in limited.members)
        assertFalse(HubRow.Marvel in limited.partial)
        val cached=mapOf(HubRow.Marvel to setOf("movie/10942"))
        val old=hubBuckets(listOf(title("movie/10942"),title("movie/73").copy(unknown=true)),LocalDate.of(2025,2,1),1L)
        assertEquals(listOf("movie/10942"),serviceBuckets(disney,old,cached+limited.members).getValue(HubRow.Marvel).map { it.key })
    }

    @Test fun worldwideCanShowCollectionOnlyMatchesWithoutClaimingUKAvailability()=runBlocking {
        val world=disney.copy(region="WW")
        val match=title("movie/1022787").copy(unknown=true)
        val scan=scanCollections(world,mapOf("movie" to world,"tv" to world),emptySet()) { path,query ->
            assertFalse(query.contains("watch_region"))
            assertFalse(query.contains("with_watch_providers"))
            when {
                path=="collection/10" -> json("""{"id":10,"parts":[{"id":11}]}""")
                path=="discover/movie" && query.endsWith("with_companies=3") -> page(1022787)
                else -> page()
            }
        }
        val base=hubBuckets(listOf(match),LocalDate.of(2025,2,1),1L)
        val worldwide=serviceBuckets(world,base,scan.members).getValue(HubRow.Pixar).single()
        assertTrue(worldwide.title.unknown)
        assertTrue(serviceBuckets(disney,base,scan.members).getValue(HubRow.Pixar).isEmpty())
    }

    @Test fun originalsRequireOriginSeparatelyFromStudioMembership()=runBlocking {
        val original=title("tv/140000","99")
        val theatrical=title("movie/140000","99")
        val known=hubBuckets(listOf(original,theatrical),LocalDate.of(2025,2,1),1L)
        val scan=scanCollections(apple,mapOf("tv" to apple),setOf(original.key,theatrical.key)) { path,query ->
            assertEquals("discover/tv",path)
            assertTrue(query.endsWith("with_networks=2552"))
            page(140000)
        }
        assertEquals(listOf(original.key),serviceBuckets(apple,known,scan.members).getValue(HubRow.OriginalDocs).map { it.key })
        assertTrue(serviceBuckets(apple,known,scan.members).getValue(HubRow.OriginalFilms).isEmpty())
    }

    @Test fun logicalSearchResultRetainsAllListingsAndFiltersByType() {
        val film=Channel("Harbour","","",type="movie",streamId="55",imdbId="tt1234567",releaseYear="2002")
        val vod=groupTitles(listOf(Listing(film))).single()
        val catalogue=StCat("https://example.test/manifest.json","Fixture","movie","featured","Featured",true,false)
        val meta=StMeta("tt1234567","movie","Harbour",year="2002",tmdbId="123")
        val addon=groupTitles(listOf(Listing(stremioChannel(meta),catalogue,meta))).single()
        val hub=title("movie/123").copy(name="Harbour",day="2002-01-01")
        val service=groupTitles(listOf(homeListing(hub.channel()))).single()
        val remake=groupTitles(listOf(Listing(film.copy(streamId="56",imdbId="tt2234567",releaseYear="2025")))).single()
        val results=mergeSearch(listOf(searchTitle(vod),searchTitle(remake)),listOf(searchTitle(addon),searchTitle(service,hub,disney)))
        assertEquals(2,results.count { it.kind==SearchKind.Movie })
        val expected=results.single { it.hub!=null }
        assertEquals(3,expected.group!!.listings.size)
        assertEquals(searchTitle(vod).key,expected.key)
        assertTrue(expected.subtitle.contains("IPTV · Add ons · Disney+"))
        assertTrue(searchMatch("Spirited Away","spirited away"))
        assertFalse(searchMatch("Spirited Away","spirited up"))
    }

    @Test fun slowSearchCannotPublishOverACompletedNewQuery()=runBlocking {
        val generation=SearchGeneration()
        val original=generation.advance()
        val first=CompletableDeferred<Unit>()
        var visible=""
        val old=launch {
            first.await()
            if(generation.current(original)) visible="old"
        }
        val newer=generation.advance()
        if(generation.current(newer)) visible="new"
        first.complete(Unit)
        old.join()
        assertEquals("new",visible)
    }

    @Test fun libraryAliasesKeepExactEpisodesAndShufflePreservesSequence() {
        val first=EpisodeNumber(1,8)
        val next=EpisodeNumber(2,1)
        val iptv=Channel("S01E08","","",type="episode",seriesId="55",streamId="810",tmdbId="123",
            catalogueTitle="Harbour")
        val addon=Channel("Harbour S01E08","","",type="addon",streamId="series:tt1234567:1:8",tmdbId="123",
            catalogueEpisode=first.label())
        assertTrue(sameLibraryItem(iptv,addon,true))
        assertFalse(sameLibraryItem(iptv,addon.copy(streamId="series:tt1234567:2:1",catalogueEpisode=next.label()),true))
        val complete=WatchProgress(iptv,1000,1000,1,next=next.label())
        assertEquals(next,nextLibraryEpisode(complete,emptyList()))
        assertNull(nextLibraryEpisode(complete.copy(randomView=true),listOf(next)))
        assertEquals(next,nextLibraryEpisode(complete.copy(randomView=true,regularPos=1000,regularDuration=1000,regularTime=1),listOf(next)))
        assertNull(nextLibraryEpisode(complete.copy(pos=100),listOf(next)))
    }

    @Test fun legacyFavouritesCanBeResolvedAndRemovedWithoutDeletingLiveNames() {
        val iptv=Channel("Harbour","","",type="movie",streamId="44",tmdbId="112")
        val addon=Channel("Harbour","","movie",type="stremio",streamId="tmdb:112",tmdbId="112")
        val legacy=setOf(iptv.name,"BBC One")
        assertTrue(FavouriteTitles(emptyList(),emptySet(),legacy).isFavourite(addon,listOf(iptv)))
        val removed=FavouriteTitles(emptyList(),setOf(LibraryFavourites.suppression(iptv)),legacy)
        assertFalse(removed.isFavourite(addon,listOf(iptv)))
        assertTrue(FavouriteTitles(listOf(iptv),emptySet(),legacy).isFavourite(addon))
        assertTrue("BBC One" in legacy)
    }

    @Test fun encryptedArchiveRowsKeepLegacyKeysPreferencesAndEpisodeHint() {
        val episode=Channel("S01E08","","",type="episode",streamId="31",seriesId="11")
        val watch=episode.copy(type="series")
        val progress=WatchProgress(episode,150,150,250,next="S02E01")
        val gson=Gson()
        val rows=listOf(
            Entry(Part.WATCH,"library","watch",listOf(gson.toJson(listOf(watch)))),
            Entry(Part.FAV,"favourites","titles",listOf(gson.toJson(watch))),
            Entry(Part.HISTORY,"library","recent",listOf(gson.toJson(listOf(episode)))),
            Entry(Part.PROGRESS,"library","progress",listOf(gson.toJson(listOf(progress)))),
            Entry(Part.UI,"library_ui","History",listOf("Show|Year"))
        )
        val converter=SyncRows { it.part==Part.FAV }
        val split=converter.split(rows)
        assertTrue(syncId("library","progress",Library.id(episode)) in split)
        assertEquals(rows.map { it.store to it.key }.toSet(),converter.join(split).map { it.store to it.key }.toSet())
        val restored=converter.join(split).single { it.part==Part.PROGRESS }
        assertEquals("S02E01",gson.fromJson(restored.values.single(),Array<WatchProgress>::class.java).single().next)
        assertEquals("Show|Year",converter.join(split).single { it.part==Part.UI }.values.single())
    }
}
