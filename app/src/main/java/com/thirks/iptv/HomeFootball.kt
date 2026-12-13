package com.thirks.iptv

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun upcomingFootball(rows: List<SportEvent>, now: Long): List<SportEvent> =
    Sports.dedupeFixtures(rows.filter {
        it.kind == "football" && it.home.isNotBlank() && it.away.isNotBlank() &&
            !Sports.finished(it, now) && it.start > now - 3 * 3600000L &&
            !it.liveStatus.contains(Regex("(?i)postpon|cancel|abandon"))
    })

private fun clubColour(raw: String?, fallback: Color): Color {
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
private fun Badges(event: SportEvent, size: Dp) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Crest(event.home, event.homeBadge, size)
        Text("V", color = Color.White.copy(alpha = 0.75f), fontWeight = FontWeight.Bold)
        Crest(event.away, event.awayBadge, size)
    }
}

private fun kickoff(e: SportEvent, now: Long): String {
    if (e.savedAt != null && e.phase == "in") return "Saved · " + e.score
    if (e.phase == "in") return listOf("LIVE", e.score, e.liveStatus).filter { it.isNotBlank() }.distinct().joinToString("  ")
    return SimpleDateFormat("EEE d MMM  ·  HH:mm", Locale.UK).format(Date(e.start))
}

@Composable
private fun MatchHero(e: SportEvent, now: Long, find: () -> Unit, details: () -> Unit, follow: () -> Unit) {
    val home by animateColorAsState(clubColour(e.homeColour, Color(0xFF12587B)), label = "Home kit")
    val away by animateColorAsState(clubColour(e.awayColour, Color(0xFF643D78)), label = "Away kit")
    BoxWithConstraints(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
        .background(Brush.horizontalGradient(listOf(Color(0xFF081425), home, away)))
        .background(Brush.verticalGradient(listOf(Color(0x33000000), Color(0xB307101F))))) {
        val compact = maxWidth < 560.dp
        if (!compact) Box(Modifier.align(Alignment.CenterEnd).padding(end = 28.dp)) {
            Badges(e, (this@BoxWithConstraints.maxWidth * 0.14f).coerceAtMost(132.dp))
        }
        Column(Modifier.fillMaxWidth(if (compact) 1f else 0.58f).padding(if (compact) 14.dp else 22.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (compact) Badges(e, 52.dp)
            Text(e.league.uppercase(Locale.UK), color = Color.White, style = MaterialTheme.typography.labelMedium)
            Text(e.home + " v " + e.away, color = Color.White, fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(kickoff(e, now), color = if (e.phase == "in") Color(0xFF77FFBE) else Color.White,
                fontWeight = FontWeight.SemiBold)
            e.scorers?.lastOrNull()?.let { Text(it, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            if (!e.venue.isNullOrBlank()) Text(e.venue, color = Color(0xFFE0E6F0),
                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RemoteButton(onClick = find) { Text("Find channels") }
                RemoteButton(onClick = details) { Text("Match details") }
                RemoteButton(onClick = follow) { Text("Follow teams") }
            }
        }
    }
}

@Composable
internal fun HomeFootball(live: List<Channel>, play: (Channel) -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("home_football", 0) }
    val options = if (FootballData.usesApi(ctx)) mapOf("live" to "Live now") + Sports.homeLeagues else Sports.homeLeagues
    var slug by remember { mutableStateOf(prefs.getString("league", null)?.takeIf { it == "mine" || it in options } ?: options.keys.first()) }
    var teams by remember { mutableStateOf(Sports.myTeams) }
    var editing by remember { mutableStateOf(false) }
    var centre by remember { mutableStateOf<SportEvent?>(null) }
    var picked by remember { mutableStateOf<SportEvent?>(null) }
    var focusId by rememberSaveable(slug) { mutableStateOf("") }
    var retry by remember { mutableIntStateOf(0) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val mine = slug == "mine"
    val leagues = remember(slug) { if (mine) options.keys.toList() else listOf(slug) }
    val feeds = remember(slug) { mutableStateMapOf<String, List<SportEvent>>() }
    var loading by remember(slug) { mutableStateOf(true) }
    val failures = remember(slug) { mutableStateListOf<String>() }

    LaunchedEffect(Unit) {
        teams = withContext(Dispatchers.IO) { Sports.loadTeams(ctx); Sports.myTeams }
        while (true) { delay(30000); now = System.currentTimeMillis() }
    }
    LaunchedEffect(slug, retry) {
        if (feeds.isEmpty()) leagues.forEach { feeds[it] = Sports.savedHomeFixtures(it) }
        var force = retry > 0
        while (true) {
            loading = true
            val targets = if (force && failures.isNotEmpty()) failures.toList() else leagues
            val stamp = System.currentTimeMillis()
            for (batch in targets.chunked(3)) coroutineScope {
                batch.forEach { league ->
                    launch {
                        val rows = withContext(Dispatchers.IO) {
                            runCatching {
                                if (league == "live") FootballData.live(ctx,force)?.let { it to true }
                                else Sports.homeFixtures(ctx, league, stamp, force)
                            }.onFailure {
                                FixtureLog.add(FixtureTrace(options.getValue(league), "Home refresh", FixtureLog.failure(it), true))
                            }.getOrNull()
                        }
                        if (rows != null && (rows.second || rows.first.isNotEmpty())) feeds[league] = rows.first
                        if (mine && rows != null) {
                            val matches = rows.first.count { event -> teams.any { Sports.forTeam(event, it) } }
                            FixtureLog.add(FixtureTrace(options.getValue(league), "My teams filter", "$matches matching fixtures · ${teams.size} teams followed", false))
                        }
                        if (rows?.second == true) failures.remove(league)
                        else if (league !in failures) failures.add(league)
                    }
                }
            }
            loading = false
            force = false
            delay(FootballData.interval(ctx))
        }
    }
    val apiLive = feeds["live"].orEmpty()
    val all = remember(apiLive, feeds.toMap()) { apiLive + feeds.filterKeys { it!="live" }.values.flatten().filterNot { other ->
        apiLive.any { match -> kotlin.math.abs(match.start-other.start)<3600000L &&
            Sports.forTeam(match,other.home) && Sports.forTeam(match,other.away) }
    } }
    val fixtures = remember(all, teams, now, slug) {
        upcomingFootball(if (mine) all.filter { e -> teams.any { Sports.forTeam(e, it) } } else all, now)
    }
    val current = fixtures.firstOrNull { it.id == focusId } ?: fixtures.firstOrNull()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (current != null) MatchHero(current, now, { picked = current }, { centre = current }, { editing = true })
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items((mapOf("mine" to "★ My teams") + options).toList()) { (id, label) ->
                FilterChip(selected = slug == id, onClick = {
                    slug = id
                    focusId = ""
                    retry = 0
                    prefs.edit().putString("league", id).apply()
                }, label = { Text(label) })
            }
        }
        if (fixtures.isNotEmpty()) {
            key(slug) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(3.dp)) {
                    items(fixtures, key = { it.id }) { e ->
                        var focused by remember { mutableStateOf(false) }
                        val shape = RoundedCornerShape(14.dp)
                        val selected = e.id == current?.id
                        Column(Modifier.width(182.dp).onFocusChanged {
                            focused = it.isFocused
                            if (focused) focusId = e.id
                        }.focusLift(focused).clip(shape).background(if (selected) Color(0xFF294362) else Color(0xF0162234))
                            .border(if (focused) 3.dp else 1.dp, if (focused) Color.White else if (selected) Theme.accent else Color(0x26FFFFFF), shape)
                            .clickable { focusId = e.id; picked = e }.padding(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Badges(e, 46.dp)
                            Text(e.home + " v " + e.away, color = Color.White, style = MaterialTheme.typography.labelMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(kickoff(e, now), color = Color(0xFFCFEAFF), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                    }
                }
            }
        } else if (!loading) Text(when {
            mine && teams.isEmpty() -> "Follow a team to see its fixtures"
            failures.size == leagues.size -> "Couldn’t reach the fixture services"
            slug == "live" -> "No matches live right now"
            mine -> "No upcoming matches found for your teams"
            else -> "No fixtures in the next 14 days"
        }, color = Color.LightGray)
        if (loading) {
            Text(if (retry > 0) "Refreshing fixtures…" else "Checking fixtures…", color = Color.LightGray)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        val failed = failures.isNotEmpty()
        if (failed && !loading) Text("Incomplete schedule · " + failures.joinToString { options.getValue(it) },
            color = Color.LightGray, style = MaterialTheme.typography.labelSmall)
        if (failed || current == null && !loading) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (failed || current == null) RemoteButton(onClick = { if (!loading) retry++ }) { Text(if (loading) "Refreshing…" else "Retry") }
            if (current == null) TvCommand(onClick = { editing = true }) { Text("Follow teams") }
        }
    }
    centre?.let { e -> MatchDetailsDialog(e, { centre=null; picked=e }) { centre=null } }
    picked?.let { FixtureChannels(it, live, play) { picked = null } }
    if (editing) AlertDialog(onDismissRequest = { editing = false }, title = { Text("Follow teams") },
        text = {
            val options = (teams + all.flatMap { listOf(it.home, it.away) } + Sports.presetTeams).distinct().sorted()
            androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 340.dp)) {
                items(options, key = { it }) { name ->
                    FilterChip(selected = name in teams, onClick = {
                        Sports.toggleTeam(ctx, name)
                        teams = Sports.myTeams
                    }, label = { Text(name) })
                }
            }
        }, confirmButton = { TextButton(onClick = { editing = false }) { Text("Done") } })
}
