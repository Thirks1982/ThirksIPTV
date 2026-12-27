package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class HomeRowStateTest {
    private val movies = "pin:movies"
    private val sports = "sport"

    private fun populated(): HomeRows<String> {
        val loading = HomeRows<String>().begin(setOf(movies, sports))
        return loading.complete(loading.generation, mapOf(
            movies to HomeRowUpdate.ready(listOf("a", "b")),
            sports to HomeRowUpdate.ready(listOf("fixture"))))
    }

    @Test fun cachedContentSurvivesRefreshAndTemporaryMissingPage() {
        val initial = populated()
        val refreshing = initial.begin(setOf(movies, sports))
        assertEquals(HomeRowStatus.Refreshing, refreshing.rows[movies]?.status)
        assertSame(initial.rows[movies]?.items, refreshing.rows[movies]?.items)
        val missing = refreshing.complete(refreshing.generation,
            mapOf(movies to HomeRowUpdate(HomeRowStatus.InitialLoading)))
        assertEquals(listOf("a", "b"), missing.rows[movies]?.items)
        assertEquals(HomeRowStatus.Refreshing, missing.rows[movies]?.status)
        assertEquals(listOf("fixture"), missing.rows[sports]?.items)
    }

    @Test fun failureRetainsCacheButConfirmedEmptyMayRemoveContent() {
        val refreshing = populated().begin(setOf(movies, sports))
        val failed = refreshing.complete(refreshing.generation, mapOf(
            movies to HomeRowUpdate(HomeRowStatus.Failed)))
        assertEquals(HomeRowStatus.Failed, failed.rows[movies]?.status)
        assertEquals(listOf("a", "b"), failed.rows[movies]?.items)
        val next = failed.begin(setOf(movies, sports))
        val confirmedEmpty = next.complete(next.generation, mapOf(movies to HomeRowUpdate.ready(emptyList())))
        assertEquals(HomeRowStatus.Empty, confirmedEmpty.rows[movies]?.status)
        assertTrue(confirmedEmpty.rows.getValue(movies).items.isEmpty())
    }

    @Test fun staleRefreshCannotOverwriteNewerUpdateOrReinsertHiddenRows() {
        val first = populated().begin(setOf(movies, sports))
        val second = first.begin(setOf(movies))
        val later = second.complete(second.generation,
            mapOf(movies to HomeRowUpdate.ready(listOf("new")), sports to HomeRowUpdate.ready(listOf("hidden"))))
        assertEquals(setOf(movies), later.rows.keys)
        assertEquals(listOf("new"), later.rows[movies]?.items)
        assertSame(later, later.complete(first.generation, mapOf(
            movies to HomeRowUpdate.ready(emptyList()), sports to HomeRowUpdate.ready(listOf("old")))))
    }

    @Test fun firstLaunchWithoutCacheIsLoadingNotEmpty() {
        val initial = HomeRows<String>().begin(setOf(movies))
        assertEquals(HomeRowStatus.InitialLoading, initial.rows[movies]?.status)
        assertTrue(initial.rows.getValue(movies).items.isEmpty())
        val success = initial.complete(initial.generation, mapOf(movies to HomeRowUpdate.ready(listOf("first"))))
        assertEquals(HomeRowStatus.Ready, success.rows[movies]?.status)
        assertEquals(listOf("first"), success.rows[movies]?.items)
    }

    @Test fun pinnedCatalogueManifestIsNotProofOfAnEmptyPage() {
        val cat = StCat("https://example.invalid/manifest.json", "Test", "movie", "featured",
            "Featured movies", false, false)
        val pin = homeCataloguePin(cat)
        val pending = HomeSources(emptyList(), emptyList(), emptyList(), mapOf(cat to null))
        assertEquals(HomeRowStatus.InitialLoading, pending.pinUpdate(pin, emptySet(), false).status)
        val failure = HomeSources(emptyList(), emptyList(), emptyList(), mapOf(cat to CataloguePage(failed = true)))
        assertEquals(HomeRowStatus.Failed, failure.pinUpdate(pin, emptySet(), false).status)
        val empty = HomeSources(emptyList(), emptyList(), emptyList(), mapOf(cat to CataloguePage(ended = true)))
        assertEquals(HomeRowStatus.Empty, empty.pinUpdate(pin, emptySet(), false).status)
    }
}
