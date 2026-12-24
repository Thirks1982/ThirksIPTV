package com.thirks.iptv

import android.app.ApplicationExitInfo
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class TerminationDiagnosticsTest {

    @Test fun suspendedCacheReadCannotDisplaceNetworkWork() {
        val cat = StCat("local", "Fixture", "movie", "top", "Top", false, false)
        val visible = listOf(cat)
        val loading = mutableSetOf<StCat>()
        val loaded = mutableSetOf<StCat>()
        assertTrue(canRestorePage(cat, visible, loading, loaded))
        loading.add(cat)
        assertFalse(canRestorePage(cat, visible, loading, loaded))
        loaded.add(cat)
        loading.clear()
        assertFalse(canRestorePage(cat, visible, loading, loaded))
        assertFalse(canRestorePage(cat, emptyList(), loading, emptySet()))
    }
    @Test fun fallbackDoesNotTreatMissingShutdownAsACrash() {
        assertEquals("Suspected unexpected termination", exitLabel(false, null, "Resumed"))
        assertTrue(exitLabel(false, null, "Stopped").startsWith("Possible normal"))
        assertEquals("Activity finished", exitLabel(false, null, "Finished"))
        assertEquals("Unknown exit", exitLabel(false, null, "Paused"))
        assertTrue(exitLabel(true, null, "Stopped").startsWith("Confirmed crash"))
    }

    @Test fun osEvidenceOverridesLifecycleGuess() {
        assertEquals("Confirmed crash (native)", exitLabel(false, ApplicationExitInfo.REASON_CRASH_NATIVE, "Stopped"))
        assertEquals("Confirmed crash (JVM)", exitLabel(false, ApplicationExitInfo.REASON_CRASH, "Resumed"))
        assertEquals("ANR", exitLabel(false, ApplicationExitInfo.REASON_ANR, "Stopped"))
        assertEquals("Low-memory termination", exitLabel(false, ApplicationExitInfo.REASON_LOW_MEMORY, "Resumed"))
        assertTrue(exitLabel(false, ApplicationExitInfo.REASON_LOW_MEMORY, "Stopped").startsWith("Background"))
        assertEquals("User stop", exitLabel(false, ApplicationExitInfo.REASON_USER_REQUESTED, "Resumed"))
        assertTrue(exitLabel(false, ApplicationExitInfo.REASON_SIGNALED, "Resumed").contains("unknown"))
    }

    @Test fun rejectReusedPidsOtherProcessesAndClockSkew() {
        fun matches(time: Long, pid: Int = 7, name: String = "app") =
            matchesExit(pid, name, time, 7, "app", 10, 30)
        assertTrue(matches(25))
        assertFalse(matches(9))
        assertFalse(matches(31))
        assertFalse(matches(20, 8))
        assertFalse(matches(20, name = "app:service"))
    }

    @Test fun boundedNewestFirstAndNoDynamicScreenLabels() {
        val history = (1..9).fold("") { old, n -> retainReports("$n", old) }
        assertEquals(listOf("9","8","7","6","5"), history.split("\n---\n"))
        assertEquals(2048, retainReports("a".repeat(3000), "").length)
        assertEquals("Home", safeScreen("Home"))
        assertEquals("Other", safeScreen("https://example.invalid/?token=private"))
    }

    @Test fun guardIsolatesOnlyRecoverableFailures() {
        assertEquals(42, homeRow(Refresh.Sports, 42) { error("bad row") })
        for (failure in listOf(CancellationException(), AssertionError())) {
            try {
                homeRow(Refresh.Sports, Unit) { throw failure }
                fail("Failure was swallowed")
            } catch (caught: Throwable) { assertSame(failure, caught) }
        }
    }

    @Test fun boundedWorkersProcessEachItemOnce() = runBlocking {
        var active = 0
        var peak = 0
        val seen = mutableListOf<Int>()
        val items = (1..100).toList()
        boundedForEach(items, 2) {
            peak = maxOf(peak, ++active)
            yield()
            seen.add(it)
            active--
        }
        assertEquals(2, peak)
        assertEquals(items, seen.sorted())
    }

    @Test fun runtimeBudgetHonoursLowRamAndNeverRaisesExistingCeilings() {
        assertEquals(1, runtimeBudget(384, true, 4096).workers)
        for (heap in listOf(96, 192, 384, 1024)) {
            val budget = runtimeBudget(heap, false, 4096)
            assertTrue(budget.artMiB <= (heap / 10).coerceIn(16, 32))
            assertTrue(budget.pages <= 48 && budget.channels <= 128)
        }
    }
}
