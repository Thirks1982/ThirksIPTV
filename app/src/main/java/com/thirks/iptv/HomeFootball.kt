package com.thirks.iptv

import androidx.compose.animation.animateColorAsState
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
import kotlinx.coroutines.flow.first
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun upcomingFootball(rows: List<SportEvent>, now: Long): List<SportEvent> =
    Sports.dedupeFixtures(rows.filter {
        it.kind == "football" && it.home.isNotBlank() && it.away.isNotBlank() &&
            !Sports.finished(it, now) && it.start > now - 3 * 3600000L &&
            !it.liveStatus.contains(Regex("(?i)postpon|cancel|abandon"))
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
                RemoteButton(onClick = find) { Text("Where to watch") }
                if (e.kind == "ufc") RemoteButton(onClick = details) { Text("Fight card") }
                if (e.kind=="football") {
                    RemoteButton(onClick = details) { Text("Match details") }
                    RemoteButton(onClick = follow) { Text("Follow teams") }
                }
            }
        }
    }
}

@Composable
internal fun HomeFootball(live: List<Channel>, play: (SportEvent,Channel) -> Unit, layout:HomeLayout, wide:Boolean, active:Boolean, ufcOnly: Boolean, navigation: HomeNavigation, featured:Boolean, onDialog: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val compact=compactHomeTv()
    suspend fun awaitStableScroll() {
        if (compact) snapshotFlow { navigation.vertical.isScrollInProgress }.first { !it }
    }
    var catalogue by remember { mutableStateOf(Sports.catalogue) }
    LaunchedEffect(active) {
        if (!active || ufcOnly || featured) return@LaunchedEffect
        catalogue = withContext(Dispatchers.IO) { Sports.cachedCatalogue(ctx) }
        delay(250)
        catalogue = withContext(Dispatchers.IO) { HomeDiagnostics.track { Sports.loadCatalogue(ctx) } }
    }
    val schedules = remember(catalogue, layout.competitions) {
        catalogue.filterKeys { layout.includes(it) && (layout.selectionCustom || layout.competitions.isNotEmpty() || it in Sports.homeLeagues) }
    }
    val options = remember(schedules) { mapOf("selected" to "Fixtures", "live" to "Live now") + schedules }
    var slug by remember(layout.competitions) {
        mutableStateOf(if (ufcOnly) "ufc" else navigation.footballFilter)
    }
    var teams by remember { mutableStateOf(Sports.myTeams) }
    var editing by remember { mutableStateOf(false) }
    var centre by remember { mutableStateOf<SportEvent?>(null) }
    var picked by remember { mutableStateOf<SportEvent?>(null) }
    var selectedId by remember(slug) { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var handledRetry by remember { mutableIntStateOf(0) }
    val dialog = selectedId != null || picked != null || centre != null || editing
    val dialogCallback by rememberUpdatedState(onDialog)
    DisposableEffect(dialog) {
        dialogCallback(dialog)
        onDispose { dialogCallback(false) }
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val mine = slug == "mine"
    var rows by remember { mutableStateOf(Sports.events) }
    var boxingRows by remember { mutableStateOf(emptyList<SportEvent>()) }
    val sportsDay = featuredSportsDay(now)
    LaunchedEffect(active,featured,sportsDay) {
        if (active && featured) {
            val refreshed = withContext(Dispatchers.IO) {
                if (SportPolicy.read(ctx).allows(SportField.Boxing,BOXER)) Boxerbook.schedule(ctx) else emptyList()
            }
            awaitStableScroll()
            boxingRows = refreshed
        }
    }
    var loading by remember { mutableStateOf(true) }
    var incomplete by remember { mutableStateOf(emptySet<String>()) }
    val leagues = schedules.keys + layout.competitions
    val failures = incomplete.filter {
        if (ufcOnly) it=="ufc" else it!="ufc" && (it==slug || (slug in setOf("selected","mine","live") && it in leagues))
    }

    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        if (!ufcOnly) teams = withContext(Dispatchers.IO) { Sports.loadTeams(ctx); Sports.myTeams }
        while (true) {
            awaitStableScroll()
            now = System.currentTimeMillis()
            delay(30000)
        }
    }
    LaunchedEffect(layout.competitions, retry, active, dialog) {
        if (!active || dialog) return@LaunchedEffect
        val cached = withContext(Dispatchers.IO) { Sports.cachedCentre(ctx) }
        awaitStableScroll()
        rows = cached
        if (Sports.updated > 0) HomeDiagnostics.hit()
        incomplete = Sports.incompleteCompetitions
        loading = rows.isEmpty()
        delay(250)
        suspend fun refresh(force: Boolean) = withContext(Dispatchers.IO) {
            HomeDiagnostics.track {
                if (ufcOnly) Sports.refreshHomeUfc(ctx, force) { isActive }
                else Sports.refresh(ctx, force, includeUfc = featured) { isActive }
            }
        }
        val force = retry != handledRetry
        handledRetry = retry
        if (force) loading = true
        var refreshNow = force
        while (true) {
            val refreshed = refresh(refreshNow)
            awaitStableScroll()
            rows = refreshed
            incomplete = Sports.incompleteCompetitions
            loading = false
            refreshNow = false
            delay(FootballData.interval(ctx))
        }
    }
    val all = remember(rows, leagues, teams) {
        if (featured) emptyList() else rows.filter { if (ufcOnly) it.kind == "ufc" else it.kind == "football" && (it.leagueSlug in leagues || teams.any { team -> Sports.forTeam(it, team) }) }
    }
    val fixtures = remember(all, teams, now, slug) {
        when (slug) {
            "ufc" -> all.filter { it.kind == "ufc" && !Sports.finished(it, now) }
            "mine" -> upcomingFootball(all.filter { it.kind == "football" && teams.any { team -> Sports.forTeam(it, team) } }, now)
            "live" -> all.filter { it.kind == "football" && Sports.liveNow(it, now) }.sortedBy { it.start }
            "selected" -> upcomingFootball(all.filter { it.leagueSlug in leagues }, now)
            else -> upcomingFootball(all.filter { it.leagueSlug == slug }, now)
        }
    }
    val hideScores = ctx.getSharedPreferences("sports_ui",0).getBoolean("hideScores",false)
    val selectedMatch = fixtures.firstOrNull { it.id==selectedId }
    if(selectedMatch!=null && picked==null && centre==null && !editing) {
        androidx.compose.ui.window.Dialog(onDismissRequest={selectedId=null},
            properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)) {
            Column(Modifier.fillMaxWidth(if(wide) 0.90f else 0.96f).verticalScroll(rememberScrollState())) {
                MatchHero(if (hideScores) selectedMatch.copy(score="",scorers=null) else selectedMatch,now,{picked=selectedMatch},{centre=selectedMatch},{editing=true})
                RemoteButton(onClick={selectedId=null}) { Text("Close") }
            }
        }
    }
    val filters: @Composable () -> Unit = {
        LazyRow(state = homeRowState("filters"), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items((mapOf("mine" to "My Teams") + options).toList(), key = { it.first }) { (id, label) ->
                val choose = {
                    slug = id
                    navigation.footballFilter = id
                    selectedId = null
                }
                if(compact) CompactTvControl(onClick=choose,modifier=homeFocus("filter:$id"),selected=slug==id) {
                    Text(label)
                } else TvCommand(choose, homeFocus("filter:$id")) {
                    Text(if (slug == id) "✓ $label" else label)
                }
            }
        }
    }
    if (featured) {
        val enabled = if (layout.selectionCustom) layout.competitions else layout.competitions.ifEmpty { Sports.homeLeagues.keys }
        val today = remember(rows,enabled,teams,now) { featuredFootballFixtures(rows,enabled,teams,now) }
        val competitions = today.map { it.leagueSlug }.filter { it in enabled }.toSet()
        var standings by remember(sportsDay,enabled) { mutableStateOf(emptyMap<String,Map<String,Int>>()) }
        LaunchedEffect(active,sportsDay,competitions) {
            if (active && SportPolicy.read(ctx).allows(SportField.Competition,ESPN)) {
                for (competition in competitions - standings.keys) {
                    val positions = withContext(Dispatchers.IO) { FeaturedStandings.positions(ctx,competition,sportsDay) }
                    awaitStableScroll()
                    standings = standings + (competition to positions)
                }
            }
        }
        // Score and clock changes don't require another channel lookup.
        val targets = remember(today) { today.map { it.copy(score="",liveStatus="",scorers=null,keyIncidents=null) }.sortedBy { it.id } }
        var coverage by remember(live) { mutableStateOf(emptyMap<String,FeaturedCoverage>()) }
        LaunchedEffect(active,targets,live) {
            if (active) {
                val matches = withContext(Dispatchers.IO) {
                    val policy = SportPolicy.read(ctx)
                    targets.associate { event ->
                        event.id to SportsChannelMatching.featuredCoverage(event,live,SportsMetadata.featuredBroadcasters(ctx,event,policy))
                    }
                }
                awaitStableScroll()
                coverage = matches
            }
        }
        val football = remember(today,teams,standings,coverage) { featuredFootball(today,teams,standings,coverage) }
        val fights = remember(rows,boxingRows,now) { featuredFights(rows+boxingRows,now) }
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(5.dp)) {
            SportBanner(football,now,active && !dialog,hideScores) { centre=it }
            SportBanner(fights,now,active && !dialog,hideScores,fights=true) { centre=it }
        }
    } else Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (!wide && !ufcOnly) filters()
        Text(if (ufcOnly) "Upcoming UFC" else "My Teams",Modifier.padding(start=4.dp),
            color=Color.White, style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
        Column(Modifier.fillMaxWidth(), verticalArrangement=Arrangement.spacedBy(6.dp)) {
            if (fixtures.isNotEmpty()) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val cardWidth = if(compact) homeTvLandscapeWidth else (if(wide) ((maxWidth-30.dp)/4).coerceIn(166.dp,270.dp) else 182.dp)*LocalHomeSize.current.scale
                    key(slug) {
                        LazyRow(state = homeRowState("fixtures:$slug"), horizontalArrangement = Arrangement.spacedBy(if(compact) CompactTvLayout.gap else 10.dp),
                            contentPadding = PaddingValues(if(compact) 2.dp else 3.dp)) {
                            items(fixtures, key = { it.id }) { e ->
                                if(compact) {
                                    CompactHomeSportCard(e,now,active && !dialog,hideScores,homeFocus("event:${e.id}")) { selectedId=e.id }
                                } else {
                                var focused by remember { mutableStateOf(false) }
                                val shape = RoundedCornerShape(14.dp)
                                Column(Modifier.width(cardWidth).then(homeFocus("event:${e.id}")).onFocusChanged {
                                    focused = it.isFocused
                                }.focusLift(focused).clip(shape).background(if (focused) Color(0xFF34343B) else Color(0xDB232329))
                                    .border(if (focused) 3.dp else 1.dp, if (focused) Color.White else Color(0x26FFFFFF), shape)
                                    .clickable { selectedId = e.id }.padding(horizontal=8.dp,vertical=if(wide) 7.dp else 10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    SportImage(e, SportShape.Landscape, hideScores, active && !dialog, Modifier.fillMaxWidth().height(84.dp*LocalHomeSize.current.scale))
                                    Text(if (ufcOnly) e.title else e.home + " v " + e.away, color = Color.White, style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(kickoff(if (hideScores) e.copy(score="") else e, now), color = if(e.phase=="in" && e.savedAt==null) Color(0xFF77FFBE) else Color(0xFFCFEAFF), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                }
                                }
                            }
                        }
                    }
                }
            } else if (!loading) Text(when {
                mine && teams.isEmpty() -> "Follow a team to see its fixtures"
                slug=="ufc" && failures.isNotEmpty() -> "UFC unavailable · Check Diagnostics → API-MMA"
                slug=="ufc" -> "No upcoming UFC cards returned"
                failures.isNotEmpty() && failures.size == leagues.size -> "Couldn’t reach the fixture services"
                slug == "live" && layout.competitions.isNotEmpty() -> "No live games in your selected competitions"
                slug == "live" -> "No matches live right now"
                mine -> "No upcoming matches found for your teams"
                else -> "No fixtures in the next 14 days"
            }, color = Color.LightGray)
        }
        if (wide && !ufcOnly) filters()
        if (loading) {
            Text(if (retry > 0) "Refreshing fixtures…" else "Checking fixtures…", color = Color.LightGray)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        val failed = failures.isNotEmpty()
        if (failed && !loading) Text("Incomplete schedule · " + failures.joinToString { options[it] ?: it },
            color = Color.LightGray, style = MaterialTheme.typography.labelSmall)
        if (failed || fixtures.isEmpty() && !loading) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (failed || fixtures.isEmpty()) HomeCommand(onClick = { if (!loading) retry++ }, modifier = homeFocus("retry")) { Text(if (loading) "Refreshing…" else "Retry") }
            if (fixtures.isEmpty() && slug!="ufc") TvCommand(onClick = { editing = true }, modifier = homeFocus("teams")) { Text("Follow teams") }
        }
    }
    centre?.takeIf { picked==null }?.let { event ->
        val find = { picked = event }
        if (event.kind in setOf("ufc","boxing")) UfcFightDetails((rows+boxingRows).firstOrNull { it.id == event.id } ?: event, find) { centre = null }
        else MatchDetailsDialog(event, find) { centre = null }
    }
    picked?.let { event -> FixtureChannels(event, live, { selectedId=null; centre=null; play(event,it) }) { picked = null } }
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
