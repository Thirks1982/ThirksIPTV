package com.thirks.iptv

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A single process-wide cache and request gate for all Focus subscriptions. */
internal object FootballFocusScores {
    private data class Board(val rows: List<FocusMatch>, val stamp: Long, val retryAt: Long, val failures: Int)
    private val boards = boundedSportsMap<Pair<String, String>, Board>(96)
    private val gate = Mutex()

    fun recent(now: Long): List<SportEvent> = synchronized(boards) {
        boards.values.filter { freshSports(now, it.stamp, 300_000L) }
            .flatMap { it.rows }.map(FocusMatch::event).filter { it.phase in setOf("pre", "in") }
            .distinctBy(::footballFocusMatchId)
    }

    private suspend fun read(slug: String, date: String, seconds: Int): Pair<List<FocusMatch>, Boolean> =
        gate.withLock {
            val key = slug to date
            val now = System.currentTimeMillis()
            val old = synchronized(boards) { boards[key] }
            if (old != null && freshSports(now, old.stamp, seconds * 1000L)) return@withLock old.rows to true
            if (now < (old?.retryAt ?: 0L) || !SportsRequests.ready(ESPN) || !SportsRequests.withinQuota(ESPN))
                return@withLock emptyList<FocusMatch>() to false
            val board = try {
                val rows = withContext(Dispatchers.IO) { Sports.focusScoreboard(slug, date) }
                Board(rows, System.currentTimeMillis(), 0, 0)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                val failures = (old?.failures ?: 0) + 1
                Board(old?.rows.orEmpty(), old?.stamp ?: 0, now + focusPollDelay(seconds, emptyList(), failures), failures)
            }
            synchronized(boards) { boards[key] = board }
            if (board.failures == 0) board.rows to true else emptyList<FocusMatch>() to false
        }

    suspend fun preview(
        ctx: Context, fixtures: List<SportEvent>, update: (List<FocusMatch>) -> Unit
    ) {
        val now = System.currentTimeMillis()
        val formatter = SimpleDateFormat("yyyyMMdd", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val today = formatter.format(Date(now))
        val selected = SportsCompetitionPrefs.selected(ctx)
        val due = fixtures.filter { focusLiveWindow(it,now) }
            .map { Sports.focusLeague(it) to formatter.format(Date(it.start)) }
            .filter { it.first.isNotBlank() && it.first in selected }
        val boardsToRead = (due + selected.map { it to today }).distinct().take(8)
        val rows = mutableListOf<FocusMatch>()
        for ((slug,date) in boardsToRead) {
            val (matches,ok) = read(slug,date,30)
            if (ok) {
                rows += matches.filter { it.event.phase=="in" }
                update(rows.distinctBy { footballFocusMatchId(it.event) })
            }
        }
    }

    suspend fun monitor(
        ctx: Context, selection: FocusSelection, interval: () -> Int,
        status:(FocusPollStatus)->Unit,
        update: (matches: List<FocusMatch>, waiting: Boolean) -> Unit
    ) {
        if (selection.empty) {
            update(emptyList(), false)
            return
        }
        val formatter = SimpleDateFormat("yyyyMMdd", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val schedule = mutableMapOf<String, SportEvent>()
        val discovered = mutableSetOf<Pair<String, String>>()
        var failures = 0
        var nextPoll = 0L
        var previousInterval = interval()
        var lastPoll = 0L
        var lastSuccess=0L
        var lastFailure=""
        var activeMatches = emptyList<FocusMatch>()
        while (currentCoroutineContext().isActive) {
            val now = System.currentTimeMillis()
            val requested = interval()
            if (requested != previousInterval) {
                if (failures == 0) nextPoll = lastPoll + focusPollDelay(requested, activeMatches, 0)
                previousInterval = requested
                status(FocusPollStatus(lastSuccess,nextPoll,lastFailure))
            }
            if (now < nextPoll) {
                delay(minOf(1000L, nextPoll - now))
                continue
            }

            val cached = withContext(Dispatchers.IO) {
                Sports.cachedCentre(ctx) + selection.teams.flatMap { Sports.cachedFixtures(ctx, it) }
            }
            (cached.asSequence() + selection.matches.asSequence()).filter(selection::follows).forEach {
                val resolved = if (it.leagueSlug.isNotBlank()) it else it.copy(leagueSlug = Sports.focusLeague(it))
                schedule.putIfAbsent(footballFocusMatchId(resolved), resolved)
            }
            schedule.entries.removeAll { it.value.start < now - 24 * 60 * 60_000L }
            val today = formatter.format(Date(now))
            discovered.removeAll { it.second != today }
            val completed = schedule.values.filter { it.phase == "post" && it.start >= now - 4 * 60 * 60_000L }
            val due = schedule.values.filter { candidate ->
                focusLiveWindow(candidate, now) && completed.none { sameFocusMatch(it, candidate) }
            }
                .map { it.leagueSlug to formatter.format(Date(it.start)) }
            // One discovery board for explicitly followed leagues with no live fixture in the schedule.
            val discoverLeagues = selection.leagues +
                (if (selection.teams.isNotEmpty()) SportsCompetitionPrefs.selected(ctx) else emptySet())
            val discovery = discoverLeagues.map { it to today }
                .filter { it !in discovered && it !in due }
            val targets = (due + discovery).filter { it.first.isNotBlank() }.distinct()
            if (targets.isEmpty()) {
                activeMatches = emptyList()
                update(emptyList(), false)
                nextPoll = now + 15_000L
                status(FocusPollStatus(lastSuccess,nextPoll,lastFailure))
                continue
            }

            val current = mutableListOf<FocusMatch>()
            var failed = false
            var succeeded = false
            for ((slug, date) in targets) {
                val (matches, ok) = read(slug, date, requested)
                if (ok) {
                    succeeded=true
                    if (date == today) discovered += slug to date
                    val relevant = matches.filter { selection.follows(it.event) }
                    relevant.forEach { row ->
                        schedule.entries.removeAll { sameFocusMatch(row.event, it.value) }
                        schedule[footballFocusMatchId(row.event)] = row.event
                    }
                    current += relevant.filter { row ->
                        row.event.phase == "in" || due.any { it.first == slug && it.second == date } &&
                            row.event.start >= now - 4 * 60 * 60_000L
                    }
                } else failed = true
            }
            failures = if (failed) failures + 1 else 0
            activeMatches = current.filter { it.event.phase == "in" && focusLiveWindow(it.event, now) }
            lastPoll = System.currentTimeMillis()
            update(current.distinctBy { footballFocusMatchId(it.event) }, failed)
            nextPoll = lastPoll + focusPollDelay(requested, activeMatches, failures)
            if(succeeded) lastSuccess=lastPoll
            if(failed) lastFailure="ESPN request unavailable or retry delayed"
            status(FocusPollStatus(lastSuccess,nextPoll,lastFailure))
        }
    }
}
