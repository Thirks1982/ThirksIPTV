package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class CatalogueTest {
    private val cat=StCat("local","A","movie","top","Top",false,false,true)
    private val film=Channel("Dune (2021)","original",type="movie",streamId="11")
    private val meta=StMeta("tt1160419","movie","Dune",poster="art",year="2021",imdbId="tt1160419")
    private val addon=Listing(stremioChannel(meta),cat,meta)
    private fun count(vararg rows:Channel)=groupTitles(rows.map { Listing(it) }).size

    @Test fun sharedCardRetainsOriginalPlaybackAndSourceFilters() {
        val group=groupTitles(listOf(Listing(film),addon)).single()
        assertEquals(2,group.listings.count { it.accepts(CatalogueSource.ALL) })
        val iptv=group.listings.single { it.accepts(CatalogueSource.IPTV) }
        assertSame(film,iptv.channel)
        assertEquals("art",group.card(iptv).logo)
        assertEquals("original",group.card(iptv).url)
        assertEquals(Library.id(film),Library.id(group.card(iptv)))
        assertSame(meta,group.listings.single { it.accepts(CatalogueSource.ADDONS) }.meta)
    }

    @Test fun remakesTypesAndDifferentTitles() {
        assertEquals(4,count(film,film.copy(name="Dune (1984)"),film.copy(type="series"),film.copy(name="Dune II (2021)")))
        assertEquals(1,count(film,film.copy(name="HD | DUNE",releaseYear="2021")))
    }

    @Test fun missingEvidenceAndAmbiguousAdaptations() {
        val unknown=film.copy(name="Dune")
        assertEquals(3,count(film,unknown,unknown.copy(streamId="12",tmdbId="0")))
        val a=film.copy(tmdbId="1")
        val b=film.copy(tmdbId="2")
        assertEquals(3,count(film,a,b))
        assertEquals(2,count(a.copy(imdbId="tt1234567"),b.copy(imdbId="tt1234567")))
    }

    @Test fun localizedTitlesAndEpisodeMappings() {
        val s=film.copy(type="series",seriesId="44",tmdbId="3")
        val show=meta.copy(type="series",name="Other",tmdbId="3",videos=listOf(StVideo("custom:7","Pilot",1,1)))
        val rows=groupTitles(listOf(Listing(s),Listing(stremioChannel(show),cat.copy(type="series"),show))).single().listings
        assertEquals("44",rows.first().channel.seriesId)
        assertEquals("custom:7",rows.last().meta!!.videos.single().id)
        assertEquals(1,count(film.copy(imdbId=meta.id),addon.channel.copy(name="Different")))
    }

    @Test fun offsetsCountRawRowsAndRepeatedPageStops() {
        val first=CataloguePage().next(cat) { listOf(meta,meta) }
        assertEquals(1,first.titles.size)
        assertFalse(first.ended)
        assertTrue(first.next(cat) { assertEquals(2,it); listOf(meta) }.ended)
        assertTrue(CataloguePage().next(cat.copy(pagination=false)) { listOf(meta) }.ended)
    }

    @Test fun unavailableSourceKeepsLastPageAndCanRetry() {
        val page=CataloguePage().next(cat) { listOf(meta) }
        val failed=page.next(cat) { throw java.net.SocketTimeoutException() }
        assertTrue(failed.failed)
        assertEquals(page.titles,failed.titles)
        val retry=failed.next(cat) { assertEquals(1,it); listOf(meta.copy(id="local")) }
        assertFalse(retry.failed)
        assertEquals(2,retry.titles.size)
    }
    @Test fun reportedTitlesDeduplicateWithoutMergingSequels() {
        val titles=listOf("Home Alone" to "1990","Home Alone 2: Lost in New York" to "1992",
            "Home Sweet Home Alone" to "2021","Superbad" to "2007")
        val rows=titles.flatMapIndexed { index,(title,year) ->
            val local=film.copy(name="D+ | $title ($year) [4K]",streamId="a$index")
            val variant=local.copy(name="NF: EN - $title ($year) 1080P",streamId="b$index")
            val remote=meta.copy(name=title,year=year,id="tt123456$index",imdbId="tt123456$index")
            listOf(Listing(local),Listing(variant),Listing(stremioChannel(remote),cat,remote))
        }
        val groups=groupTitles(rows)
        assertEquals(titles.map { it.first },groups.map { it.card(it.listings.first()).name })
        assertTrue(groups.all { it.listings.size==3 })
    }
}
