package com.thirks.iptv

import org.junit.Assert.*
import org.junit.Test

class ContinueWatchingTest {
    @Test fun tenMinuteBoundaryAndDismissal() {
        val entry = WatchProgress(Channel("Film", "local"), 900000L, 1500000L, 0L)
        assertTrue(entry.showOnHome())
        assertFalse(entry.copy(pos = entry.pos + 1).showOnHome())
        assertFalse(entry.copy(hidden = true).showOnHome())
        assertTrue(entry.copy(dur = 0).showOnHome())
    }

    @Test fun watchedMoviesUseKnownProgressAndKeepRemakesSeparate() {
        val film=Channel("Dune (2021)","local",type="movie")
        assertFalse(Library.completedMovie(film,900000L,1500000L))
        assertTrue(Library.completedMovie(film,900001L,1500000L))
        assertTrue(Library.completedMovie(film,1500000L,1500000L))
        assertFalse(Library.completedMovie(film,900001L,0L))
        assertFalse(Library.completedMovie(film.copy(type="episode"),900001L,1500000L))
        assertNotEquals(Library.movieKey(film),Library.movieKey(film.copy(name="Dune (1984)")))
        assertEquals(Library.movieKey(film),Library.movieKey(film.copy(streamId="HD")))
    }
}
