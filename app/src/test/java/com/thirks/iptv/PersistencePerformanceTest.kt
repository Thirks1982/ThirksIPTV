package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class PersistencePerformanceTest {
    private val live = Channel("Live", "one")
    private val movie = Channel("Film", "two", type="movie")
    private val show = Channel("Show", "three", type="series")

    @Test fun vodReplacementDoesNotInvalidateLiveRows() {
        val versions = LiveSources()
        val a = listOf(live,movie)
        val b = listOf(live,show)
        val token = versions.key(a)
        versions.preserve(a,b)
        assertSame(token,versions.key(b))
        assertNotSame(token,versions.key(b.toList()))
    }

    @Test fun replacingOneTypeKeepsOtherRowsAndOrders() {
        val input = listOf(live, movie, show)
        assertSame(input, replaceType(input, "movie", listOf(movie.copy())))
        val replacement = listOf(movie.copy(name="First"), movie.copy(name="Second"))
        val next = replaceType(input,"movie",replacement)
        assertEquals(listOf(live) + replacement + show, next)
        assertEquals(CataloguePatch(1,2,3),cataloguePatch(input,next))
        assertSame(show, next.last())
        assertTrue(cataloguePatch(next,next.toList()).unchanged)
    }

    @Test fun reversePatchRecoversOriginalForInsertDeleteAndDuplicate() {
        val rows = listOf(live,movie,movie,show)
        val choices = listOf(emptyList(),rows,rows.reversed(),rows.drop(1),rows+movie,listOf(show))
        for (a in choices) for (b in choices) {
            val p = cataloguePatch(a,b)
            assertEquals(b,a.take(p.first)+b.subList(p.first,p.newEnd)+a.drop(p.oldEnd))
            assertEquals(a,b.take(p.first)+a.subList(p.first,p.oldEnd)+b.drop(p.newEnd))
        }
    }
}
