package com.thirks.iptv

import kotlin.math.abs

internal val footballFocusIntervals = listOf(15, 30, 60, 120, 300)
internal fun footballFocusInterval(seconds: Int) = seconds.takeIf { it in footballFocusIntervals } ?: 30

internal enum class FocusIncident(val label: String, val enabledByDefault: Boolean = false) {
    Goal("Goal", true), Red("Red card", true), Penalty("Penalty"), Kickoff("Kick-off"),
    HalfTime("Half-time"), FullTime("Full-time"), Correction("Score corrected")
}

internal data class FocusPlay(
    val id: String, val kind: FocusIncident, val minute: String, val team: String, val actor: String
) {
    val signature get() = listOf(kind.name, minute, team, actor.lowercase()).joinToString("|")
}

internal data class FocusMatch(
    val event: SportEvent, val plays: List<FocusPlay>, val halfTime: Boolean, val shootout: Boolean = false
)
internal data class FocusAlert(val event: SportEvent, val kind: FocusIncident, val minute: String, val actor: String = "")

internal fun footballFocusMatchId(event: SportEvent): String = event.matchId
    ?.takeIf { it.startsWith("espn:") } ?: event.id

internal fun sameFocusMatch(a: SportEvent, b: SportEvent): Boolean {
    if (footballFocusMatchId(a) == footballFocusMatchId(b)) return true
    if (abs(a.start - b.start) > 30 * 60_000L) return false
    val league = Sports.focusLeague(a)
    return league != "all" && league == Sports.focusLeague(b) &&
        Sports.teamMatches(a.home, b.home) && Sports.teamMatches(a.away, b.away)
}

internal data class FocusSelection(
    val matches: List<SportEvent> = emptyList(),
    val teams: Set<String> = emptySet(),
    val leagues: Set<String> = emptySet()
) {
    val empty get() = matches.isEmpty() && teams.isEmpty() && leagues.isEmpty()

    fun withMatchAlerts(event: SportEvent, enabled: Boolean): FocusSelection {
        if (event.kind!="football" || (enabled && event.phase in setOf("post","cancelled"))) return this
        if (enabled && matches.any { sameFocusMatch(it,event) }) return this
        val remaining = matches.filterNot { sameFocusMatch(it,event) }
        return copy(matches=if (enabled) remaining + event else remaining)
    }

    fun follows(event: SportEvent): Boolean = event.kind == "football" &&
        (event.leagueSlug in leagues || matches.any { sameFocusMatch(it, event) } ||
            teams.any { Sports.forTeam(event, it) })
}

internal fun restorableFocusFixture(event:SportEvent,now:Long):Boolean =
    event.kind=="football" && event.id.isNotBlank() && event.start>0 &&
        event.start>=now-4*60*60_000L && event.phase !in setOf("post","cancelled","postponed")

internal data class SavedFocus(val active:Boolean,val selection:FocusSelection,val pinned:SportEvent?,val boundSource:String?=null) {
    fun restored(now:Long):SavedFocus {
        val current=selection.copy(matches=selection.matches.filter { restorableFocusFixture(it,now) }
            .distinctBy(::footballFocusMatchId))
        val fixture=pinned?.takeIf { restorableFocusFixture(it,now) }
        return copy(active=active && !current.empty,selection=current,pinned=fixture,boundSource=boundSource?.takeIf { fixture!=null })
    }
}

internal data class FocusPollStatus(val success:Long=0,val next:Long=0,val failure:String="")

private const val MINUTE = 60_000L
internal fun focusLiveWindow(event: SportEvent, now: Long): Boolean =
    event.startTimeKnown != false && event.phase !in setOf("post", "cancelled") &&
        now in event.start - MINUTE..event.start +
            (if (event.phase == "in") 4 * 60 else 20) * MINUTE

internal fun focusPollDelay(seconds: Int, playing: List<FocusMatch>, failures: Int): Long {
    val interval = footballFocusInterval(seconds) * 1000L
    val halfTime = if (playing.isNotEmpty() && playing.all(FocusMatch::halfTime)) 120_000L else interval
    val errorDelay = if (failures == 0) 0 else (30_000L shl failures.coerceIn(1, 5)).coerceAtMost(900_000L)
    return maxOf(interval, halfTime, errorDelay)
}

internal class FocusIncidentLedger {
    private data class PendingGoal(val event:SportEvent,val play:FocusPlay?,val team:String)
    private class Baseline(var match: FocusMatch) {
        var pending:PendingGoal?=null
        val ids = mutableSetOf<String>()
        val signatures = mutableSetOf<String>()
        val scores = mutableSetOf(match.event.score)
        fun unseen(play: FocusPlay): Boolean {
            val newId = play.id.isBlank() || ids.add(play.kind.name + "|" + play.id)
            val newSignature = signatures.add(play.signature)
            return newId && newSignature
        }
    }
    private val matches = LinkedHashMap<String, Baseline>()
    var enrichedGoal:FocusAlert?=null
        private set

    fun update(next: FocusMatch, enabled: Set<FocusIncident>): List<FocusAlert> {
        enrichedGoal=null
        val event = next.event
        val id = footballFocusMatchId(event)
        val baseline = matches[id]
        if (baseline == null) {
            if (matches.size >= 256) matches.remove(matches.keys.first())
            matches[id] = Baseline(next).also { first -> next.plays.forEach { first.unseen(it) } }
            return emptyList()
        }
        val previous = baseline.match
        // The board can omit score or roll back status during updates. Keep the last usable score.
        if ((previous.event.phase == "post" && event.phase != "post") ||
            (previous.event.phase == "in" && event.phase == "pre")) return emptyList()
        val oldScore = focusScore(previous.event.score)
            ?: if (previous.event.phase == "pre") 0 to 0 else null
        val score = focusScore(event.score)
        val fresh = next.plays.filter { baseline.unseen(it) }
        // ESPN may publish the score before details or revise a name in place.
        baseline.pending?.let { pending ->
            if(event.score.isNotBlank() && pending.event.score!=event.score) baseline.pending=null
            else if(event.score==pending.event.score && !next.shootout) {
                val named=next.plays.filter { play ->
                    play.kind==FocusIncident.Goal && play.actor.isNotBlank() &&
                        (pending.team.isBlank() || play.team==pending.team) &&
                        (if(pending.play!=null) {
                            (pending.play.id.isNotBlank() && play.id==pending.play.id) ||
                                (pending.play.minute.isNotBlank() && play.minute==pending.play.minute && play.team==pending.play.team)
                        } else previous.plays.none { old ->
                            old.kind==FocusIncident.Goal && (old.id.isNotBlank() && old.id==play.id ||
                                old.minute==play.minute && old.team==play.team && old.actor.isNotBlank())
                        })
                }.distinctBy{it.signature}.singleOrNull()
                if(named!=null) {
                    enrichedGoal=FocusAlert(event,FocusIncident.Goal,named.minute.ifBlank{event.liveStatus},named.actor)
                    baseline.pending=null
                }
            }
        }
        baseline.match = next.copy(event = event.copy(score = event.score.ifBlank { previous.event.score }))
        val newScoreline = event.score.isNotBlank() && baseline.scores.add(event.score)
        val decrease = oldScore != null && score != null &&
            (score.first < oldScore.first || score.second < oldScore.second)
        val goals = if (!decrease && !next.shootout && previous.event.phase != "post" && score != null && oldScore != null)
            (score.first - oldScore.first) + (score.second - oldScore.second) else 0

        return buildList {
            fun alert(kind: FocusIncident, play: FocusPlay? = null) {
                val option = if (kind == FocusIncident.Correction) FocusIncident.Goal else kind
                if (option in enabled) add(FocusAlert(event, kind, play?.minute.orEmpty().ifBlank { event.liveStatus }, play?.actor.orEmpty()))
            }
            if (decrease || fresh.any { it.kind == FocusIncident.Correction }) alert(FocusIncident.Correction)
            if (previous.event.phase == "pre" && event.phase == "in") alert(FocusIncident.Kickoff)
            if (!previous.halfTime && next.halfTime) alert(FocusIncident.HalfTime)
            val goalPlays = fresh.filter { it.kind == FocusIncident.Goal }.takeLast(goals)
            goalPlays.forEach { alert(FocusIncident.Goal, it) }
            if (goals > goalPlays.size && newScoreline) alert(FocusIncident.Goal)
            if(goals==1 && newScoreline && FocusIncident.Goal in enabled) {
                val play=goalPlays.singleOrNull()
                if(play==null || play.actor.isBlank()) {
                    val team=if(score!=null && oldScore!=null) {
                        if(score.first>oldScore.first) event.homeId.orEmpty() else event.awayId.orEmpty()
                    } else ""
                    baseline.pending=PendingGoal(event,play,team)
                }
            }
            fresh.filter { it.kind == FocusIncident.Red || it.kind == FocusIncident.Penalty }
                .forEach { alert(it.kind, it) }
            if (event.phase == "post" && previous.event.phase == "in") alert(FocusIncident.FullTime)
        }
    }
}

private fun focusScore(score: String): Pair<Int, Int>? {
    val fields = score.split(" - ", limit = 2)
    return (fields.firstOrNull()?.toIntOrNull() ?: return null) to
        (fields.getOrNull(1)?.toIntOrNull() ?: return null)
}

internal data class FocusPlaybackConfig(val engine: String, val format: String, val texture: Boolean)
internal data class FocusMainGame(
    val event: SportEvent,
    val channel: Channel? = null,
    val config: FocusPlaybackConfig? = null
)
