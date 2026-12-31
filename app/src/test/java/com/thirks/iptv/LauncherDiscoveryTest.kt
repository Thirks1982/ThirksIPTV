package com.thirks.iptv

import org.junit.Assert.assertEquals
import org.junit.Test

class LauncherDiscoveryTest {
    @Test fun exportsOnlyVisiblePublicRowsWithoutDuplicateOrUncertainTitles() {
        fun entry(id: Int, unknown: Boolean = false) =
            HubEntry(HubTitle("movie/$id", "Title $id", "", "", "", "", 0.0, unknown = unknown))
        val rows = mapOf(
            HubRow.Movies to listOf(entry(1), entry(2, unknown = true)),
            HubRow.Added to listOf(entry(1), entry(3)),
            HubRow.Films to listOf(entry(4)),
            HubRow.Shows to listOf(entry(5)),
            HubRow.Continue to listOf(entry(6))
        )
        assertEquals(
            listOf("new" to "movie/1", "new" to "movie/3", "trending" to "movie/4"),
            launcherCards(listOf(HubRow.Movies, HubRow.Added, HubRow.Films, HubRow.Continue), rows)
                .map { it.row to it.id }
        )
    }

    @Test fun capsEachRowIndependently() {
        val entries = (1..9).map { HubEntry(HubTitle("movie/$it", "Title $it", "", "", "", "", 0.0)) }
        val rows = mapOf(HubRow.Movies to entries, HubRow.Films to entries)
        assertEquals(mapOf("new" to 6, "trending" to 6),
            launcherCards(rows.keys.toList(), rows).groupingBy { it.row }.eachCount())
    }
}
