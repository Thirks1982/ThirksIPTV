package com.thirks.iptv

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private suspend fun <T> sportRead(fallback:T,read:()->T):T {
    while(HomeDiagnostics.navigating()) delay(350)
    return WorkloadCoordinator.deferred {
        try { withContext(Dispatchers.IO) { refreshing(Refresh.Sports) { HomeDiagnostics.track(read) } } }
        catch(e:CancellationException) { throw e }
        catch(e:Exception) { Terminations.failed(Refresh.Sports); fallback }
    }
}

private val cancelledMatch=Regex("(?i)postpon|cancel|abandon")
internal fun upcomingFootball(rows: List<SportEvent>, now: Long): List<SportEvent> =
    Sports.dedupeFixtures(rows.filter {
        it.kind == "football" && it.home.isNotBlank() && it.away.isNotBlank() &&
            !Sports.finished(it, now) && it.start > now - 3 * 3600000L &&
            !it.liveStatus.contains(cancelledMatch)
    })

internal fun clubColour(raw: String?, fallback: Color): Color {
    val hex = raw.orEmpty().removePrefix("#")
    return if (hex.length == 6 && hex.toIntOrNull(16) != null)
        Color(0xff000000L or hex.toLong(16)) else fallback
}

@Composable
internal fun Crest(name: String, badge: String?, size: Dp) {
    var loaded by remember(name, badge) { mutableStateOf(false) }
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        if (!loaded) Text(name.split(" ").take(3).joinToString("") { it.take(1) }.uppercase(),
            color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
        if (!badge.isNullOrBlank()) AsyncImage(badge, name, Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit, onSuccess = { loaded = true }, onError = { loaded = false })
    }
}

@Composable
internal fun Badges(event: SportEvent, size: Dp) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Crest(event.home, event.homeBadge, size)
        Text("V", color = Color.White.copy(alpha = 0.75f), fontWeight = FontWeight.Bold)
        Crest(event.away, event.awayBadge, size)
    }
}

internal fun kickoff(e: SportEvent, now: Long): String {
    if (e.startTimeKnown==false) return SimpleDateFormat("EEE d MMM",Locale.UK).apply {
        timeZone=java.util.TimeZone.getTimeZone("UTC")
    }.format(Date(e.start)) + " · Time unconfirmed"
    if (e.savedAt != null && e.phase == "in") return "Saved · " + e.score
    if (e.phase == "in") return listOf("LIVE", e.score, e.liveStatus).filter { it.isNotBlank() }.distinct().joinToString("  ")
    return SimpleDateFormat("EEE d MMM  ·  HH:mm", Locale.UK).format(Date(e.start))
}

internal data class HomeSportsSnapshot(
    val fixtures: List<SportEvent> = emptyList(),
    val teams: List<String> = emptyList(),
    val boxing: List<SportEvent> = emptyList()
)

internal fun readHomeSportsCache(ctx: android.content.Context): HomeSportsSnapshot {
    Sports.loadTeams(ctx)
    return HomeSportsSnapshot(Sports.cachedCentre(ctx), Sports.myTeams)
}

internal fun readHomeBoxingCache(ctx: android.content.Context): List<SportEvent> {
    val fromHub = CombatData.cached(ctx).filter { it.kind == "boxing" }
    val fromSchedule = if (SportPolicy.read(ctx).allows(SportField.Boxing, BOXER)) {
        Boxerbook.schedule(ctx, cacheOnly = true)
    } else emptyList()
    return combineBoxingCards((fromHub + fromSchedule).distinctBy { it.id })
}

@Composable
internal fun HomeFootball(
    live: List<Channel>, play: (SportEvent, Channel) -> Unit, layout: HomeLayout, active: Boolean,
    ufcOnly: Boolean, navigation: HomeNavigation, featured: Boolean, cached: HomeSportsSnapshot,
    openMyTeams: () -> Unit, onDialog: (Boolean) -> Unit
) {
    val ctx = LocalContext.current
    val compact = compactHomeTv()
    suspend fun awaitStableScroll() {
        if (compact) snapshotFlow { navigation.vertical.isScrollInProgress }.first { !it }
    }
    var centre by remember { mutableStateOf<SportEvent?>(null) }
    var picked by remember { mutableStateOf<SportEvent?>(null) }
    val dialog = centre != null || picked != null
    val dialogCallback by rememberUpdatedState(onDialog)
    DisposableEffect(dialog) {
        dialogCallback(dialog)
        onDispose { dialogCallback(false) }
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var refreshedRows by remember(layout.competitions, ufcOnly, featured) { mutableStateOf<List<SportEvent>?>(null) }
    val showFeaturedFights = featured && layout.featuredFightsEnabled
    var schedule by remember(showFeaturedFights) { mutableStateOf(emptyList<SportEvent>()) }
    val scheduled=refreshedRows ?: cached.fixtures
    var scores by remember { mutableStateOf(emptyMap<String,SportEvent>()) }
    val rows=remember(scheduled,scores) { scheduled.map { event ->
        val update=scores[event.id]
        if(update==null || update.start!=event.start || Sports.finished(event,System.currentTimeMillis())) event
        else event.copy(score=update.score,phase=update.phase,liveStatus=update.liveStatus)
    } }
    val latest by rememberUpdatedState(scheduled)
    LaunchedEffect(active,dialog,ufcOnly,scheduled.isNotEmpty(),cached.teams) {
        if(!active || dialog || ufcOnly || scheduled.isEmpty()) return@LaunchedEffect
        while(isActive) {
            val at=System.currentTimeMillis()
            val targets=latest.filter { it.kind=="football" && Sports.liveNow(it,at) }
                .sortedByDescending { e -> cached.teams.any { Sports.forTeam(e,it) } }.take(6)
            val fresh=mutableMapOf<String,SportEvent>()
            for(event in targets) {
                val result=sportRead<SportEvent?>(null) { Sports.liveMatch(ctx,event,false).first }
                if(result!=null && result.savedAt==null && result.score.isNotBlank()) fresh[event.id]=result
            }
            awaitStableScroll()
            scores=fresh
            delay(FootballData.interval(ctx))
        }
    }
    val sportsDay = featuredSportsDay(now)
    val boxing = remember(showFeaturedFights, cached.boxing, schedule) {
        if (!showFeaturedFights) emptyList() else combineBoxingCards((cached.boxing.filter { it.phase == "post" } + schedule + cached.boxing).distinctBy { it.id })
    }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(active, showFeaturedFights, sportsDay) {
        if (active && showFeaturedFights && SportPolicy.read(ctx).allows(SportField.Boxing, BOXER)) {
            delay(1500)
            val newer = sportRead(emptyList<SportEvent>()) { Boxerbook.schedule(ctx) }
            awaitStableScroll()
            if (newer.isNotEmpty()) schedule = newer
        }
    }
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        while (true) {
            awaitStableScroll()
            now = System.currentTimeMillis()
            delay(30000)
        }
    }
    LaunchedEffect(layout.competitions, active, dialog, ufcOnly, showFeaturedFights) {
        if (!active || dialog) return@LaunchedEffect
        if (cached.fixtures.isNotEmpty()) HomeDiagnostics.hit()
        while (true) {
            val results = sportRead(emptyList<SportEvent>()) {
                if (ufcOnly) Sports.refreshHomeUfc(ctx, false) { isActive }
                else Sports.homeSchedule(ctx,showFeaturedFights) { isActive }
            }
            awaitStableScroll()
            // The dedicated UFC call returns only UFC. A failed fetch leaves a cached shelf usable.
            if (results.isNotEmpty()) refreshedRows = results
            loaded = true
            delay(FootballData.interval(ctx))
        }
    }
    val hideScores = ctx.getSharedPreferences("sports_ui", 0).getBoolean("hideScores", false)
    var featuredMatches = emptyList<SportEvent>()
    if (featured) {
        val enabled = if (layout.selectionCustom) layout.competitions
            else layout.competitions.ifEmpty { Sports.homeLeagues.keys }
        val eligible = remember(rows, enabled, cached.teams, now) {
            featuredFootballFixtures(rows, enabled, cached.teams, now)
        }
        val leagues = remember(eligible, enabled) { eligible.map { it.leagueSlug }.filter { it in enabled }.toSet() }
        var standings by remember(sportsDay, enabled) { mutableStateOf(emptyMap<String, Map<String, Int>>()) }
        LaunchedEffect(active, leagues, sportsDay) {
            if (active && SportPolicy.read(ctx).allows(SportField.Competition, ESPN)) {
                for (league in leagues - standings.keys) {
                    val positions = sportRead(emptyMap<String,Int>()) { FeaturedStandings.positions(ctx, league, sportsDay) }
                    awaitStableScroll()
                    standings = standings + (league to positions)
                }
            }
        }
        val targets = remember(eligible, cached.teams, standings) {
            // Start with the local ranking, keeping the enrichment work bounded.
            featuredFootball(eligible, cached.teams, standings, emptyMap())
                .map { it.copy(score = "", liveStatus = "", scorers = null, keyIncidents = null) }.sortedBy { it.id }
        }
        var coverage by remember(live, sportsDay) { mutableStateOf(emptyMap<String, FeaturedCoverage>()) }
        LaunchedEffect(active, targets, live) {
            if (active) {
                val matches = sportRead(emptyMap<String,FeaturedCoverage>()) {
                    val policy = SportPolicy.read(ctx)
                    targets.associate { event ->
                        event.id to SportsChannelMatching.featuredCoverage(event, live, SportsMetadata.featuredBroadcasters(ctx, event, policy))
                    }
                }
                awaitStableScroll()
                coverage = matches
            }
        }
        val football = remember(eligible, cached.teams, standings, coverage) {
            featuredFootball(eligible, cached.teams, standings, coverage)
        }
        val fights = remember(showFeaturedFights, rows, boxing, now) {
            if (showFeaturedFights) featuredFights(rows + boxing, now) else emptyList()
        }
        val results = remember(eligible, cached.teams, standings) {
            featuredFootballResults(eligible, cached.teams, standings)
        }
        val current = football + fights
        featuredMatches = current + results
        if (featuredMatches.isNotEmpty()) {
            FeaturedSportRow(current, results, now, active && !dialog, hideScores) { centre = it }
        } else if (!loaded) {
            Text("Loading featured sport…", color = homeMuted, style = MaterialTheme.typography.bodySmall)
        }
    } else {
        val fixtures = remember(rows, cached.teams, now, ufcOnly) {
            if (ufcOnly) rows.filter { it.kind == "ufc" && !Sports.finished(it, now) }
            else homeTeamLiveMatches(rows, cached.teams, now)
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(if (ufcOnly) "Upcoming UFC" else "My Teams · Live now", Modifier.weight(1f),
                    color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (!ufcOnly) HomeCommand(openMyTeams, homeFocus("expand")) { Text("Expand") }
            }
            if (fixtures.isNotEmpty()) {
                LazyRow(state = homeRowState("live-fixtures"), horizontalArrangement = Arrangement.spacedBy(CompactTvLayout.gap),
                    contentPadding = PaddingValues(2.dp)) {
                    items(fixtures, key = { it.id }) { event ->
                        CompactHomeSportCard(event, now, active && !dialog, hideScores, homeFocus("event:${event.id}")) {
                            centre = event
                        }
                    }
                }
            } else {
                Text(when {
                    !loaded && (cached.fixtures.isEmpty() || !ufcOnly && cached.teams.isEmpty()) -> "Checking fixtures…"
                    ufcOnly -> "No upcoming UFC cards"
                    else -> "No games live for My Teams"
                }, color = homeMuted, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    centre?.takeIf { picked == null }?.let { event ->
        val current = (featuredMatches + rows + boxing).firstOrNull { it.id == event.id } ?: event
        val find = { picked = current }
        if (event.kind in setOf("ufc", "boxing")) UfcFightDetails(current, find) { centre = null }
        else MatchDetailsDialog(current, find) { centre = null }
    }
    picked?.let { event -> FixtureChannels(event, live, { channel ->
        picked = null
        centre = null
        play(event, channel)
    }) { picked = null } }
}

/** Keep the selected match alongside playback even when the guide is missing or inaccurate. */
@Composable
internal fun MiniMatchPane(event:SportEvent, live:List<Channel>, play:(SportEvent,Channel)->Unit, home:()->Unit) {
    val ctx=LocalContext.current
    var details by remember { mutableStateOf(false) }
    var channels by remember { mutableStateOf(false) }
    val current by produceState(event,event.id,details,channels) {
        while (event.kind=="football" && !details && !channels && !Sports.finished(value,System.currentTimeMillis())) {
            val updated = withContext(Dispatchers.IO) {
                Sports.liveMatch(ctx,event,false).first
            }
            value=updated
            delay(FootballData.interval(ctx))
        }
    }
    androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                .background(Brush.horizontalGradient(listOf(Color(0xff124469),Color(0xff322b58))))
                .padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text(current.league,color=Color(0xffb2ddff),style=MaterialTheme.typography.labelLarge)
                Badges(current,48.dp)
                Text(current.home+" v "+current.away,fontWeight=FontWeight.Bold,style=MaterialTheme.typography.titleLarge)
                Text(if (current.phase=="post") "Full time  "+current.score else kickoff(current,System.currentTimeMillis()),
                    color=Color(0xff86ffcd),fontWeight=FontWeight.Bold)
            }
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                if (event.kind=="football") RemoteButton(onClick={details=true}) { Text("Match details") }
                RemoteButton(onClick={channels=true}) { Text("Where to watch") }
                RemoteButton(onClick=home) { Text("Back to Home") }
            }
        }
        items(current.bouts ?: current.scorers.orEmpty()) { Text(it,Modifier.focusable()) }
    }
    if (details) MatchDetailsDialog(current) { details=false }
    if (channels) FixtureChannels(current,live,{play(current,it)}) { channels=false }
}
