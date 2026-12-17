package com.thirks.iptv

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class SportsSection(val label: String) {
    Dashboard("Overview"), MyTeams("My Teams"), Live("Live"), Fixtures("Fixtures"), Results("Results"), Competitions("Competitions"), Ufc("UFC")
}

private enum class MatchStatus { Upcoming, Live, Final }

private fun SportEvent.centreStatus(now: Long): MatchStatus? = when {
    phase == "post" || liveStatus == "FT" || (phase.isBlank() && score.isNotBlank() && start < now) -> MatchStatus.Final
    phase == "in" && now < start + 2 * Sports.duration(this) -> MatchStatus.Live
    start >= now || (phase == "pre" && now < start + Sports.duration(this)) -> MatchStatus.Upcoming
    else -> null
}

private fun SportEvent.competitionKey() = leagueSlug.ifBlank {
    Sports.homeLeagues.entries.firstOrNull { it.value.equals(league, true) }?.key ?: league
}

private data class CentreCompetition(val key: String, val name: String, val badge: String?)

private val centreMuted = Color(0xFFD1D7DF)
private val centreLive = Color(0xFFFFA6A1)

@OptIn(ExperimentalLayoutApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun SportsCentre(live: List<Channel>, play: (Channel) -> Unit) {
    val ctx = LocalContext.current
    val preferences = remember(ctx) { ctx.getSharedPreferences("sports_ui", 0) }
    var section by rememberSaveable { mutableStateOf(SportsSection.Dashboard) }
    val selectionPrefs = remember(ctx) { ctx.getSharedPreferences("home_football", 0) }
    var selected by remember { mutableStateOf(selectionPrefs.getStringSet("competitions", emptySet()).orEmpty().toSet()) }
    var catalogue by remember { mutableStateOf(Sports.catalogue) }
    var search by rememberSaveable { mutableStateOf("") }
    DisposableEffect(selectionPrefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
            if (key == "competitions") selected = prefs.getStringSet(key, emptySet()).orEmpty().toSet()
        }
        selectionPrefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { selectionPrefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    LaunchedEffect(Unit) {
        catalogue = withContext(Dispatchers.IO) { Sports.loadCatalogue(ctx) }
    }
    var team by rememberSaveable { mutableStateOf<String?>(null) }
    var hideScores by rememberSaveable { mutableStateOf(preferences.getBoolean("hideScores", false)) }
    var favourites by remember { mutableStateOf(Sports.myTeams) }
    var rows by remember { mutableStateOf(Sports.events) }
    var teamRows by remember { mutableStateOf(emptyList<SportEvent>()) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var refreshing by remember { mutableStateOf(true) }
    var revision by remember { mutableIntStateOf(0) }
    var manageTeams by remember { mutableStateOf(false) }
    var showFilters by remember { mutableStateOf(false) }
    var showTables by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<SportEvent?>(null) }
    var findChannels by remember { mutableStateOf(false) }

    LaunchedEffect(favourites, team) {
        teamRows = withContext(Dispatchers.IO) {
            (favourites + listOfNotNull(team)).distinct().flatMap { Sports.cachedFixtures(ctx, it) }
        }
    }
    LaunchedEffect(revision, selected) {
        val (saved, teams) = withContext(Dispatchers.IO) {
            Sports.loadTeams(ctx)
            Sports.cachedCentre(ctx) to Sports.myTeams
        }
        rows = saved
        favourites = teams
        if (Sports.needsUfcArtwork(rows)) {
            rows = withContext(Dispatchers.IO) { Sports.repairUfcArtwork(ctx) }
        }
        var force = revision > 0
        while (true) {
            refreshing = true
            rows = withContext(Dispatchers.IO) { Sports.refresh(ctx, force) }
            refreshing = false
            force = false
            delay(FootballData.interval(ctx))
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30000L)
            now = System.currentTimeMillis()
        }
    }

    val events = remember(rows, teamRows, now) {
        Sports.dedupeFixtures(rows + teamRows).filter { it.start >= now - 30 * 86400000L }
    }
    val competitions = remember(events, catalogue) {
        val supplied = events.filter { it.league.isNotBlank() && it.competitionKey().isNotBlank() }
            .groupBy { it.competitionKey() }
        (catalogue.map { (key, name) ->
            CentreCompetition(key, name, supplied[key]?.firstNotNullOfOrNull { it.leagueBadge })
        } + supplied.filterKeys { it !in catalogue }.map { (key, matches) ->
            CentreCompetition(key, matches.first().league, matches.firstNotNullOfOrNull { it.leagueBadge })
        }).sortedBy { it.name }
    }
    val selectedTeam = team
    val shown = remember(events, selected, section, selectedTeam, favourites) {
        events.filter { match ->
            (if (section == SportsSection.Ufc) match.kind == "ufc"
             else match.kind == "football" && (selected.isEmpty() || match.competitionKey() in selected)) &&
                when {
                    section == SportsSection.MyTeams && selectedTeam == null -> favourites.any { Sports.forTeam(match, it) }
                    selectedTeam != null && (section == SportsSection.MyTeams || section == SportsSection.Fixtures) -> Sports.forTeam(match, selectedTeam)
                    else -> true
                }
        }.sortedBy { it.start }
    }
    val fmt = remember { SimpleDateFormat("EEE d MMM · HH:mm", Locale.UK) }
    var restoreCard by remember { mutableStateOf<String?>(null) }
    val closeMatch: () -> Unit = {
        restoreCard = picked?.id
        picked = null
    }
    val open: (SportEvent) -> Unit = { match ->
        findChannels = false
        picked = match
    }
    val scrollPositions = SportsSection.entries.map { rememberLazyGridState() }

    Column(
        Modifier.fillMaxSize().padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("Sports Centre", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        FlowRow(
            Modifier.fillMaxWidth().selectableGroup().focusRestorer().focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            SportsSection.entries.forEach { item ->
                CentreControl(item.label, selected = item == section) {
                    if (item != section) {
                        section = item
                        team = null
                    }
                }
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            CentreControl(if (selected.isEmpty()) "All competitions" else "${selected.size} competitions", selected = selected.isNotEmpty()) { showFilters = true }
            if (section == SportsSection.MyTeams) CentreControl("Edit teams") { manageTeams = true }
            if (section == SportsSection.Competitions) CentreControl("League tables") { showTables = true }
            if (section == SportsSection.Fixtures && team != null) CentreControl("Clear team filter") { team = null }
            CentreControl("Refresh") { if (!refreshing) revision++ }
        }

        LazyVerticalGrid(
            columns = GridCells.Adaptive(260.dp),
            state = scrollPositions[section.ordinal],
            // Cards can move or disappear on refresh. Keep card restoration by match ID.
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            if (section == SportsSection.MyTeams && favourites.isNotEmpty()) {
                item("teams", span = { GridItemSpan(maxLineSpan) }) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        favourites.forEach { club ->
                            val badge = events.firstNotNullOfOrNull { match ->
                                when {
                                    Sports.teamMatches(match.home, club) -> match.homeBadge?.takeIf { it.isNotBlank() }
                                    Sports.teamMatches(match.away, club) -> match.awayBadge?.takeIf { it.isNotBlank() }
                                    else -> null
                                }
                            }
                            CentreControl(club, selected = team == club, badge = badge) {
                                team = if (team == club) null else club
                            }
                        }
                    }
                }
            }
            run {
                val liveMatches = shown.filter { it.centreStatus(now) == MatchStatus.Live }
                val fixtures = shown.filter { it.centreStatus(now) == MatchStatus.Upcoming }
                val results = shown.filter { it.centreStatus(now) == MatchStatus.Final }.asReversed()
                val focusTarget = restoreCard.takeIf { picked == null }
                val restored = { restoreCard = null }
                when (section) {
                    SportsSection.Dashboard -> {
                        val featured = liveMatches.sortedByDescending { match -> favourites.any { Sports.forTeam(match, it) } }.take(2)
                        matchGroup("Featured live", featured, MatchStatus.Live, fmt, hideScores, focusTarget, restored, open, featured = true)
                        val prioritized = fixtures.sortedByDescending { match -> favourites.any { Sports.forTeam(match, it) } }
                        matchGroup("Upcoming fixtures", prioritized.take(12), MatchStatus.Upcoming, fmt, hideScores, focusTarget, restored, open)
                        matchGroup("Recent results", results.take(9), MatchStatus.Final, fmt, hideScores, focusTarget, restored, open)
                    }
                    SportsSection.MyTeams, SportsSection.Competitions -> {
                        if (liveMatches.isNotEmpty()) matchGroup("Live now", liveMatches, MatchStatus.Live, fmt, hideScores, focusTarget, restored, open)
                        matchGroup("Upcoming fixtures", fixtures, MatchStatus.Upcoming, fmt, hideScores, focusTarget, restored, open)
                        if (section == SportsSection.Competitions || results.isNotEmpty()) {
                            matchGroup("Recent results", results, MatchStatus.Final, fmt, hideScores, focusTarget, restored, open)
                        }
                    }
                    SportsSection.Live -> matchGroup(null, liveMatches, MatchStatus.Live, fmt, hideScores, focusTarget, restored, open)
                    SportsSection.Fixtures -> matchGroup(null, fixtures, MatchStatus.Upcoming, fmt, hideScores, focusTarget, restored, open)
                    SportsSection.Results -> matchGroup(null, results, MatchStatus.Final, fmt, hideScores, focusTarget, restored, open)
                    SportsSection.Ufc -> {
                        if (liveMatches.isNotEmpty()) matchGroup("Live cards", liveMatches, MatchStatus.Live, fmt, hideScores, focusTarget, restored, open, featured = true)
                        matchGroup("Upcoming fight cards", fixtures, MatchStatus.Upcoming, fmt, hideScores, focusTarget, restored, open)
                        if (results.isNotEmpty()) matchGroup("Recent cards", results, MatchStatus.Final, fmt, hideScores, focusTarget, restored, open)
                    }
                }
                if (liveMatches.isEmpty() && fixtures.isEmpty() && results.isEmpty() && refreshing) {
                    item("loading", span = { GridItemSpan(maxLineSpan) }) { Text("Updating from sports providers…", color = centreMuted) }
                }
            }
        }
    }

    var providers by remember { mutableStateOf(false) }
    if (providers) ProviderSettings { changed ->
        providers=false
        if (changed) revision++
    }
    if (showFilters) AlertDialog(
        onDismissRequest = { showFilters = false },
        title = { Text("Competition filter") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Hide scores while browsing", Modifier.weight(1f))
                    Switch(checked = hideScores, onCheckedChange = {
                        hideScores = it
                        preferences.edit().putBoolean("hideScores", it).apply()
                    })
                }
                CentreControl("Sports data providers",Modifier.fillMaxWidth()) {
                    showFilters=false
                    providers=true
                }
                LazyColumn(Modifier.heightIn(max = 280.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    item {
                        CentreControl("All competitions", Modifier.fillMaxWidth(), selected.isEmpty()) {
                            selectionPrefs.edit().putStringSet("competitions", emptySet()).apply()
                        }
                    }
                    item {
                        OutlinedTextField(search, { search = it }, label = { Text("Search competitions") }, singleLine = true)
                    }
                    items(competitions.filter { it.name.contains(search, true) || it.key.contains(search, true) }, key = { it.key }) { league ->
                        CentreControl(league.name, Modifier.fillMaxWidth(), league.key in selected, badge = league.badge) {
                            val next = if (league.key in selected) selected - league.key else selected + league.key
                            selectionPrefs.edit().putStringSet("competitions", next).apply()
                        }
                    }
                }
            }
        },
        confirmButton = { CentreControl("Close") { showFilters = false } }
    )
    if (manageTeams) SportsTeamPicker(favourites, { manageTeams = false }) { next ->
        favourites = next
        if (team != null && !next.contains(team)) team = null
    }
    if (showTables) Dialog(
        onDismissRequest = { showTables = false },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(Modifier.fillMaxSize().padding(12.dp), color = Theme.panel, shape = RoundedCornerShape(12.dp)) {
            Column(Modifier.padding(12.dp)) {
                CentreControl("Back to Competitions") { showTables = false }
                TablesScreen { club ->
                    team = club
                    section = SportsSection.Fixtures
                    showTables = false
                }
            }
        }
    }
    picked?.let { original ->
        val match = if (original.kind == "ufc") rows.firstOrNull { it.id == original.id } ?: original else original
        if (findChannels) {
            FixtureChannels(match, live, play) {
                findChannels = false
            }
        } else if (match.kind == "ufc") {
            UfcFightDetails(match, find = { findChannels = true }, close = closeMatch)
        } else MatchDetailsDialog(match, find = { findChannels = true }, close = closeMatch)
    }
}

private fun LazyGridScope.matchGroup(
    title: String?,
    matches: List<SportEvent>,
    status: MatchStatus,
    format: SimpleDateFormat,
    hideScores: Boolean,
    focusTarget: String?,
    restored: () -> Unit,
    open: (SportEvent) -> Unit,
    featured: Boolean = false
) {
    if (title != null) item(title, span = { GridItemSpan(maxLineSpan) }) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
    if (matches.isEmpty()) item("empty:$status", span = { GridItemSpan(maxLineSpan) }) {
        val message = when (status) {
            MatchStatus.Upcoming -> "No upcoming fixtures."
            MatchStatus.Live -> "No matches live."
            MatchStatus.Final -> "No recent results."
        }
        Text(message, color = centreMuted, style = MaterialTheme.typography.bodyMedium)
    }
    items(matches, key = { "match:${it.id}" }, span = {
        GridItemSpan(if (featured) (maxLineSpan + 1) / 2 else 1)
    }) { match ->
        CentreMatchCard(match, status, format.format(Date(match.start)), hideScores,
            featured, focusTarget == match.id, restored) { open(match) }
    }
}

@Composable
private fun CentreMatchCard(
    match: SportEvent, status: MatchStatus, kickoff: String, hideScores: Boolean,
    featured: Boolean, restoreFocus: Boolean, restored: () -> Unit, open: () -> Unit
) {
    val requester = remember { FocusRequester() }
    LaunchedEffect(restoreFocus) {
        if (restoreFocus) {
            withFrameNanos { }
            runCatching { requester.requestFocus() }
            restored()
        }
    }
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    Surface(
        modifier = Modifier.fillMaxWidth().focusRequester(requester).onFocusChanged { focused = it.isFocused }.clickable(role = Role.Button, onClick = open),
        shape = shape,
        color = if (focused) Color(0xFF343D49) else if (featured) Color(0xEB29343C) else Color(0xCA202328),
        contentColor = Color.White,
        border = BorderStroke(if (focused) 3.dp else 1.dp, if (focused) Color.White else Color(0x33FFFFFF))
    ) {
        Column(Modifier.padding(horizontal = 11.dp, vertical = if (featured) 14.dp else 7.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                match.leagueBadge?.takeIf { it.isNotBlank() }?.let { Crest(match.league, it, 18.dp) }
                Text(if (match.kind == "ufc") "UFC" else match.league, Modifier.weight(1f), color = centreMuted, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                val label = when (status) {
                    MatchStatus.Live -> "Live" + match.liveStatus.takeIf { it.isNotBlank() && !it.equals("live", true) }
                        ?.let { " · $it" }.orEmpty()
                    MatchStatus.Final -> match.liveStatus.ifBlank { "Final" }
                    MatchStatus.Upcoming -> "Scheduled"
                }
                Text(label, color = if (status == MatchStatus.Live) centreLive else centreMuted,
                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            }
            if (match.kind == "football") {
                SportImage(match,if (featured) SportShape.Landscape else SportShape.Strip,hideScores,true,
                    Modifier.fillMaxWidth().height(if (featured) 126.dp else 54.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Crest(match.home, match.homeBadge, if (featured) 42.dp else 22.dp)
                    Text(match.home, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text(if (hideScores) "–" else match.score.ifBlank { "–" }, style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold)
                    Text(match.away, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Crest(match.away, match.awayBadge, if (featured) 42.dp else 22.dp)
                }
            } else {
                UfcCardContent(match,hideScores)
            }
            if (status == MatchStatus.Final && match.kind == "football" && !hideScores) {
                val keyEvents = match.keyIncidents.orEmpty().ifEmpty { match.scorers.orEmpty() }
                keyEvents.take(4).forEach { incident ->
                    Text(incident, style = MaterialTheme.typography.labelMedium, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                }
                if (keyEvents.size > 4) Text("+${keyEvents.size - 4} more", style = MaterialTheme.typography.labelSmall)
            }
            Text(kickoff, color = centreMuted, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun CentreControl(
    label: String,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
    enabled: Boolean = true,
    badge: String? = null,
    action: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val interaction = if (selected != null) Modifier.selectable(selected, enabled = enabled, role = Role.Tab, onClick = action)
        else Modifier.clickable(enabled = enabled, role = Role.Button, onClick = action)
    val isSelected = selected == true
    Surface(
        modifier = modifier.heightIn(min = 40.dp).onFocusChanged { focused = it.isFocused }.then(interaction),
        shape = RoundedCornerShape(9.dp),
        color = when {
            focused -> Color(0xFF343D49)
            isSelected -> Color(0xFF444B56)
            else -> Color(0xAA222630)
        },
        contentColor = if (enabled) Color.White else centreMuted,
        border = BorderStroke(if (focused) 3.dp else 1.dp, when {
            focused -> Color.White
            isSelected -> Color(0xFFD1D7DF)
            else -> Color(0x33FFFFFF)
        })
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            badge?.takeIf { it.isNotBlank() }?.let { Crest(label, it, 23.dp) }
            Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SportsTeamPicker(favourites: List<String>, close: () -> Unit, changed: (List<String>) -> Unit) {
    val ctx = LocalContext.current
    var custom by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Edit My Teams") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(custom, { custom = it }, Modifier.weight(1f), label = { Text("Team name") }, singleLine = true)
                    CentreControl("Add", enabled = custom.isNotBlank()) {
                        if (favourites.none { it.equals(custom.trim(), true) }) {
                            Sports.setMyTeams(ctx, favourites + custom)
                            changed(Sports.myTeams)
                        }
                        custom = ""
                    }
                }
                LazyColumn(Modifier.heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    items((favourites + Sports.presetTeams).distinct(), key = { it }) { name ->
                        CentreControl(name, Modifier.fillMaxWidth(), selected = favourites.any { it.equals(name, true) }) {
                            Sports.toggleTeam(ctx, name)
                            changed(Sports.myTeams)
                        }
                    }
                }
            }
        },
        confirmButton = { CentreControl("Done", action = close) }
    )
}

@Composable
private fun ProviderSettings(close: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val current = remember { SportPolicy.read(ctx) }
    val choices = remember { mutableStateMapOf<SportField,String>() }
    var fallback by remember { mutableStateOf(current.fallback) }
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest={ if (!saving) close(false) },
        title={ Text("Sports data providers") },
        text={
            LazyColumn(Modifier.heightIn(max=380.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                item { CentreControl("Automatic fallback · " + if (fallback) "On" else "Off") { fallback=!fallback } }
                item { Text("Select a field to cycle sources. More info uses API-Football when enabled in Settings. Later stages only save preferences.") }
                items(SportField.values().toList()) { field ->
                    val value = choices[field] ?: current.first(field)
                    val options = if (field.sources.size==1) field.sources.toList()+"Off" else field.sources.toList()
                    CentreControl("${field.label} · $value",Modifier.fillMaxWidth()) {
                        choices[field] = options[(options.indexOf(value)+1)%options.size]
                    }
                }
                item { Text(SportsRequests.report(),style=MaterialTheme.typography.bodySmall) }
                item { Text(FootballData.quotaNotice(ctx)) }
            }
        },
        dismissButton={ TextButton(onClick={ close(false) }, enabled=!saving) { Text("Cancel") } },
        confirmButton={ TextButton(enabled=!saving,onClick={
            saving=true
            val editor=FootballData.prefs(ctx).edit().putBoolean("fallback",fallback)
            choices.forEach { (field,value) -> editor.putString(field.key,value) }
            editor.apply()
            CloudSync.changed(Part.SPORTS)
            scope.launch {
                withContext(Dispatchers.IO) { UfcData.clear(); Sports.resetSchedules() }
                close(true)
            }
        }) { Text("Save") } })
}
