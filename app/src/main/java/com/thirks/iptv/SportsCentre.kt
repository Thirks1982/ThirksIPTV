package com.thirks.iptv

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SportsSoccer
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
    Dashboard("Overview"), Live("Live now"), MyTeams("My Teams"), Competitions("Football"), Ufc("UFC"), Boxing("Boxing")
}

private enum class MatchStatus { Upcoming, Live, Final }

private fun SportEvent.centreStatus(now: Long): MatchStatus? = when {
    phase=="cancelled" -> null
    phase == "post" || liveStatus == "FT" || (phase.isBlank() && score.isNotBlank() && start < now) -> MatchStatus.Final
    phase == "in" && now < start + 2 * Sports.duration(this) -> MatchStatus.Live
    start >= now || (phase == "pre" && now < Sports.end(this)) -> MatchStatus.Upcoming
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
internal fun SportsCentre(live: List<Channel>, startInMyTeams: Boolean, picker:Boolean, setPicker:(Boolean)->Unit, onFootballFocus: () -> Unit, launcherEvent: SportEvent? = null, consumed: () -> Unit = {}, play: (Channel) -> Unit) {
    val ctx = LocalContext.current
    val tv = isTelevision(ctx)
    val preferences = remember(ctx) { ctx.getSharedPreferences("sports_ui", 0) }
    var section by rememberSaveable(startInMyTeams) {
        mutableStateOf(if (startInMyTeams) SportsSection.MyTeams else SportsSection.Dashboard)
    }
    val selectionPrefs = remember(ctx) { ctx.getSharedPreferences("home_football", 0) }
    var selected by remember { mutableStateOf(SportsCompetitionPrefs.selected(ctx)) }
    var catalogue by remember { mutableStateOf(Sports.catalogue) }
    DisposableEffect(selectionPrefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
            if (key == "competitions" || key == "competition_selection_custom") selected = SportsCompetitionPrefs.selected(ctx)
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
    var combatRows by remember { mutableStateOf(emptyList<SportEvent>()) }
    var combatTab by rememberSaveable { mutableStateOf("Overview") }
    var mainEventsOnly by remember { mutableStateOf(preferences.getBoolean("boxing_main_events_only",false)) }
    var fighter by remember { mutableStateOf<AthleteReference?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var refreshing by remember { mutableStateOf(true) }
    var revision by remember { mutableIntStateOf(0) }
    var manageTeams by remember { mutableStateOf(false) }
    var showFilters by remember { mutableStateOf(false) }
    var showTables by remember { mutableStateOf(false) }
    var standings by remember { mutableStateOf(Sports.tables) }
    LaunchedEffect(showTables) {
        if(!showTables) standings = withContext(Dispatchers.IO) { Sports.cachedTables(ctx) }
    }
    var competition by rememberSaveable { mutableStateOf<String?>(null) }
    var centreTab by rememberSaveable { mutableStateOf("Overview") }
    var myTeamsTab by rememberSaveable { mutableStateOf("Overview") }
    var weekOffset by rememberSaveable { mutableIntStateOf(0) }
    var calendarDay by rememberSaveable { mutableLongStateOf(0L) }
    var featuredIndex by rememberSaveable { mutableIntStateOf(0) }
    var carouselPaused by remember { mutableStateOf(false) }
    var carouselFocused by remember { mutableStateOf(false) }
    val rowNames = listOf("Featured Sport", "Live now", "My Teams", "Coming up", "Your competitions", "Upcoming UFC", "Upcoming Boxing", "Recent results")
    var rowOrder by remember { mutableStateOf(preferences.getString("rowOrder", null)?.split("|")?.filter { it in rowNames }?.let { (it + rowNames).distinct() } ?: rowNames) }
    var hiddenRows by remember { mutableStateOf(preferences.getStringSet("hiddenRows", emptySet()).orEmpty().toSet()) }
    var editRows by remember { mutableStateOf(false) }
    var sportsSettings by remember { mutableStateOf(false) }
    val settingsFocus = remember { FocusRequester() }
    var restoreSettingsFocus by remember { mutableStateOf(false) }
    LaunchedEffect(sportsSettings, showFilters, editRows, manageTeams, restoreSettingsFocus) {
        if (tv && restoreSettingsFocus && !sportsSettings && !showFilters && !editRows && !manageTeams) {
            withFrameNanos { }
            runCatching { settingsFocus.requestFocus() }
            restoreSettingsFocus = false
        }
    }
    var picked by remember { mutableStateOf<SportEvent?>(null) }
    var findChannels by remember { mutableStateOf(false) }

    val combatRefreshes = remember { mutableMapOf<SportsSection,Int>() }
    LaunchedEffect(section,revision) {
        combatRows = withContext(Dispatchers.IO) { CombatData.cached(ctx) }
        val boxing = section in setOf(SportsSection.Dashboard,SportsSection.Live,SportsSection.Boxing)
        val pastUfc = section == SportsSection.Ufc
        if (boxing || pastUfc) {
            val refresh = revision > (combatRefreshes[section] ?: 0)
            val kind = if (boxing) "boxing" else "ufc"
            if (refresh || (boxing && CombatData.boxingSourcesChanged(ctx)) || combatRows.none { it.kind==kind && (boxing || it.phase=="post") }) {
                combatRows = withContext(Dispatchers.IO) { CombatData.load(ctx,boxing,pastUfc,refresh) }
            }
        }
        SportsSection.entries.forEach { combatRefreshes[it] = revision }
    }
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
            val job = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
            rows = withContext(Dispatchers.IO) { Sports.refresh(ctx, force, isActive = { job?.isActive != false }) }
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

    LaunchedEffect(section, carouselPaused, carouselFocused, picked, picker, sportsSettings, editRows) {
        while (section == SportsSection.Dashboard && !carouselPaused && !carouselFocused && picked == null && !picker && !sportsSettings && !editRows) {
            delay(5000L)
            featuredIndex++
        }
    }
    val events by produceState(emptyList<SportEvent>(), rows, teamRows, combatRows) {
        value = withContext(Dispatchers.Default) {
            val time = System.currentTimeMillis()
            Sports.dedupeFixtures(rows + teamRows + combatRows).filter { it.start >= time - (if (it.kind in setOf("ufc","boxing")) 90L else 30L) * 86400000L }
        }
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
    val shown by produceState(emptyList<SportEvent>(),events, selected, section, selectedTeam, favourites, mainEventsOnly, combatTab) {
        value=withContext(Dispatchers.Default) { events.filter { match ->
            (if (section == SportsSection.Ufc || section == SportsSection.Boxing) match.kind == if (section == SportsSection.Ufc) "ufc" else "boxing"
             else (match.kind == "football" || (section == SportsSection.Dashboard || section == SportsSection.Live) && match.kind in setOf("ufc","boxing")) && (match.kind in setOf("ufc","boxing") || section == SportsSection.MyTeams || match.competitionKey() in selected)) &&
                when {
                    section == SportsSection.Boxing && mainEventsOnly && combatTab in setOf("Overview","Upcoming events","Past events") ->
                        match.fights.orEmpty().count { it.group=="Main event" }==1
                    section == SportsSection.MyTeams && selectedTeam == null -> favourites.any { Sports.forTeam(match, it) }
                    selectedTeam != null && (section == SportsSection.MyTeams) -> Sports.forTeam(match, selectedTeam)
                    else -> true
                }
        }.sortedBy { it.start } }
    }
    val rightsEvent = remember(events,competition,centreTab,section) {
        if (section == SportsSection.Competitions && competition != null && centreTab == "TV rights")
            events.firstOrNull { it.kind == "football" && it.competitionKey() == competition && it.start >= now }
        else null
    }
    val rights by produceState<List<CompetitionBroadcastRight>>(emptyList(), competition, centreTab, rightsEvent?.id) {
        value = emptyList()
        rightsEvent?.let { event -> value = withContext(Dispatchers.IO) { SportsMetadata.rights(ctx, event) } }
    }
    val overview = remember(section,shown,now) {
        if(section==SportsSection.Dashboard) shown.filter { it.kind=="football" } else shown
    }
    val combat = remember(section,shown,now) {
        if(section==SportsSection.Dashboard) overviewCombat(shown,now) else emptyList()
    }
    val liveMatches = remember(overview,now) { overview.filter { it.centreStatus(now) == MatchStatus.Live } }
    val fixtures = remember(overview,now) { overview.filter { it.centreStatus(now) == MatchStatus.Upcoming } }
    val results = remember(overview,now) { overview.filter { it.centreStatus(now) == MatchStatus.Final }.asReversed() }
    var liveId by rememberSaveable { mutableStateOf<String?>(null) }
    val liveHero = liveMatches.firstOrNull { it.id==liveId } ?: liveMatches.firstOrNull()
    val featured by produceState(emptyList<SportEvent>(),section,fixtures,liveMatches,favourites,hideScores,standings) {
        value = if (section==SportsSection.Dashboard) withContext(Dispatchers.Default) {
            rankedCentreMatches(liveMatches+fixtures,favourites,if(hideScores) emptyMap() else standings)
        } else emptyList()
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
    LaunchedEffect(launcherEvent) {
        launcherEvent?.let { open(it); consumed() }
    }
    val scrollPositions = SportsSection.entries.map { rememberLazyGridState() }
    val weekControls: @Composable () -> Unit = {
        CentreControl(if (tv) "‹ Week" else "Previous week") { weekOffset-- }
        CentreControl("Today") { weekOffset = 0; calendarDay = 0L }
        CentreControl(if (tv) "Date" else "Choose date") {
            val date = java.util.Calendar.getInstance().apply { timeInMillis = if (calendarDay > 0) calendarDay else now }
            android.app.DatePickerDialog(ctx, { _, year, month, day ->
                calendarDay = java.util.Calendar.getInstance().apply { set(year, month, day, 12, 0, 0) }.timeInMillis
                weekOffset = 0
            }, date.get(java.util.Calendar.YEAR), date.get(java.util.Calendar.MONTH), date.get(java.util.Calendar.DAY_OF_MONTH)).show()
        }
        CentreControl(if (tv) "Week ›" else "Next week") { weekOffset++ }
    }

    val leagueMatches = remember(events,competition) {
        if(competition==null) emptyList() else events.filter { it.kind=="football" && it.competitionKey()==competition }
    }
    val leagueFeature = remember(leagueMatches,now,favourites,hideScores,standings) {
        rankedCentreMatches(leagueMatches.filter { it.centreStatus(now) in listOf(MatchStatus.Live,MatchStatus.Upcoming) },
            favourites,if(hideScores) emptyMap() else standings).firstOrNull()
    }
    val scope = rememberCoroutineScope()
    fun chooseCompetition(key:String) {
        competition=key
        centreTab="Overview"
        section=SportsSection.Competitions
        team=null
        setPicker(false)
        scope.launch { scrollPositions[SportsSection.Competitions.ordinal].scrollToItem(0) }
    }
    Column(
        Modifier.fillMaxSize().background(sportsNight).padding(horizontal = sportsDp(tv,12,6)),
        verticalArrangement = Arrangement.spacedBy(sportsDp(tv,8,4))
    ) {
        val footballControls = section !in setOf(SportsSection.Ufc, SportsSection.Boxing)
        if (tv) {
            Row(Modifier.fillMaxWidth().focusRestorer().focusGroup(),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    SportsSection.entries.forEach { item ->
                        CentreControl(item.label, selected = item == section) {
                            if (item != section) {
                                section = item; combatTab = "Overview"; team = null; competition = null
                            }
                        }
                    }
                }
                if (footballControls) CompactTvControl(onFootballFocus) {
                    Icon(Icons.Filled.SportsSoccer, "Football Focus", Modifier.size(18.dp))
                }
                CompactTvControl({ if (!refreshing) revision++ }, enabled = !refreshing) {
                    Icon(Icons.Filled.Refresh, if (refreshing) "Updating sports" else "Refresh sports", Modifier.size(18.dp))
                }
                CompactTvControl({ restoreSettingsFocus = true; sportsSettings = true }, Modifier.focusRequester(settingsFocus)) {
                    Icon(Icons.Filled.Settings, if (hideScores) "Sports settings, scores hidden" else "Sports settings", Modifier.size(18.dp))
                }
                HeaderClock(true)
            }
        } else {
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
                        combatTab = "Overview"
                        team = null
                        competition = null
                    }
                }
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (footballControls) CentreControl("Competitions · ${selected.size}") { setPicker(true) }
            if (section == SportsSection.MyTeams) CentreControl("Edit teams") { manageTeams = true }
            if (section == SportsSection.Dashboard) CentreControl("Customise rows") { editRows = true }
            if (section == SportsSection.MyTeams && team != null) CentreControl("All my teams") { team = null }
            CentreControl(if (hideScores) "Spoilers hidden" else "Hide scores") {
                hideScores = !hideScores; preferences.edit().putBoolean("hideScores",hideScores).apply()
            }
            if (footballControls) CentreControl("Football Focus") { onFootballFocus() }
            DetailCommand(onClick={ revision++ },enabled=!refreshing) { Icon(Icons.Filled.Refresh,"Refresh sports") }
        }

        }

        if(section in setOf(SportsSection.Ufc,SportsSection.Boxing) && combatTab in setOf("Overview","Upcoming events")) {
            key(section) { UpcomingArtScan(if(section==SportsSection.Ufc) AiTask.UFC else AiTask.BOXING,fixtures) }
        }
        if(tv && section==SportsSection.Live && liveHero!=null) {
            CentreMatchCard(liveHero,MatchStatus.Live,fmt.format(Date(liveHero.start)),hideScores,false,{},true) { open(liveHero) }
        }
        BoxWithConstraints(Modifier.weight(1f)) {
        val boardFits = maxWidth >= 760.dp
        LazyVerticalGrid(
            columns = GridCells.Adaptive(if(tv) 205.dp else 240.dp),
            state = scrollPositions[section.ordinal],
            // Cards can move or disappear on refresh. Keep card restoration by match ID.
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(sportsDp(tv,8,5)),
            verticalArrangement = Arrangement.spacedBy(sportsDp(tv,7,5))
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
                 val focusTarget = restoreCard.takeIf { picked == null }
                val restored = { restoreCard = null }
                when (section) {
                    SportsSection.Dashboard -> rowOrder.filter { it !in hiddenRows }.forEach { row ->
                        when (row) {
                            "Featured Sport" -> {
                                if (featured.isNotEmpty()) {
                                    item("carousel-controls", span = { GridItemSpan(maxLineSpan) }) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (tv) Text("Featured Sport", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                        CentreControl(if (tv) "‹ Previous" else "Previous feature") { featuredIndex--; carouselPaused = true }
                                        CentreControl(if (tv) "Next ›" else "Next feature") { featuredIndex++; carouselPaused = true }
                                        if (carouselPaused) CentreControl("Resume carousel") { carouselPaused = false }
                                    } }
                                    val event = featured[Math.floorMod(featuredIndex, featured.size)]
                                    matchGroup("Featured Sport", listOf(event), event.centreStatus(now) ?: MatchStatus.Upcoming, fmt, hideScores, focusTarget, restored, open, showTitle = !tv, wideFeature = true, onFocus={ carouselFocused=it })
                                }
                            }
                            "Live now" -> if (liveMatches.isNotEmpty()) matchGroup(row, liveMatches.take(6), MatchStatus.Live, fmt, hideScores, focusTarget, restored, open)
                            "My Teams" -> matchGroup(row, (liveMatches + fixtures).filter { e -> favourites.any { Sports.forTeam(e,it) } }.take(6), MatchStatus.Upcoming, fmt, hideScores, focusTarget, restored, open)
                            "Coming up" -> matchGroup(row, fixtures.take(9), MatchStatus.Upcoming, fmt, hideScores, focusTarget, restored, open)
                            "Your competitions" -> item("competition-row", span = { GridItemSpan(maxLineSpan) }) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    competitions.filter { it.key in selected }.forEach { league -> CentreControl(league.name, badge = league.badge) { chooseCompetition(league.key) } }
                                }
                            }
                            "Upcoming UFC" -> matchGroup(row, combat.filter { it.kind=="ufc" }, MatchStatus.Upcoming, fmt, hideScores, focusTarget, restored, open)
                            "Upcoming Boxing" -> matchGroup(row, combat.filter { it.kind=="boxing" }.take(4), MatchStatus.Upcoming, fmt, hideScores, focusTarget, restored, open)
                            "Recent results" -> matchGroup(row, results.take(6), MatchStatus.Final, fmt, hideScores, focusTarget, restored, open)
                        }
                    }
                    SportsSection.MyTeams -> {
                        item("my-tabs", span = { GridItemSpan(maxLineSpan) }) { Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("Overview", "Fixtures & results", "Teams").forEach { name -> CentreControl(name, selected = myTeamsTab == name) { myTeamsTab = name } }
                            if (tv && myTeamsTab == "Fixtures & results") weekControls()
                        } }
                        when (myTeamsTab) {
                            "Teams" -> {
                                favourites.forEach { club -> item("team:$club", span = { GridItemSpan(maxLineSpan) }) {
                                    val clubMatches = events.filter { Sports.forTeam(it,club) }
                                    val next = clubMatches.firstOrNull { it.centreStatus(now) == MatchStatus.Upcoming }
                                    val last = clubMatches.lastOrNull { it.centreStatus(now) == MatchStatus.Final }
                                    val position = standings.values.firstNotNullOfOrNull { clubRow(it,club) }
                                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        CentreControl(club, Modifier.fillMaxWidth(), badge = clubMatches.firstNotNullOfOrNull { if (Sports.teamMatches(it.home,club)) it.homeBadge else if (Sports.teamMatches(it.away,club)) it.awayBadge else null }) { team = club; myTeamsTab = "Fixtures & results" }
                                        position?.takeUnless { hideScores }?.let { Text("League position ${it.pos} · ${it.points} points", color = centreMuted) }
                                        next?.let { Text("Next · ${Sports.display(it)} · ${fmt.format(Date(it.start))}", color = centreMuted) }
                                        last?.let { Text(if (hideScores) "Latest result hidden" else "Latest · ${Sports.display(it)} · ${it.score}", color = centreMuted) }
                                    }
                                } }
                            }
                            "Fixtures & results" -> {
                                if (!tv) item("week-nav", span = { GridItemSpan(maxLineSpan) }) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { weekControls() }
                                }
                                val start = (if (calendarDay > 0) calendarDay else now) + weekOffset * 7L * 86400000L
                                val window = shown.filter { it.start in (start - 7L * 86400000L)..(start + 7L * 86400000L) }
                                matchGroup("Fixtures", window.filter { it.centreStatus(now) != MatchStatus.Final }, MatchStatus.Upcoming, fmt, hideScores, focusTarget, restored, open)
                                matchGroup("Results", window.filter { it.centreStatus(now) == MatchStatus.Final }, MatchStatus.Final, fmt, hideScores, focusTarget, restored, open)
                            }
                            else -> {
                                val lead = liveMatches.firstOrNull() ?: fixtures.firstOrNull()
                                if (lead!=null) matchGroup("My Teams feature",listOf(lead),lead.centreStatus(now) ?: MatchStatus.Upcoming,fmt,hideScores,focusTarget,restored,open,wideFeature=true,showTitle=false)
                                if (liveMatches.size>1) matchGroup("Live now",liveMatches.drop(1),MatchStatus.Live,fmt,hideScores,focusTarget,restored,open)
                                matchGroup("Next fixtures", fixtures.filterNot { it==lead }.take(8), MatchStatus.Upcoming, fmt, hideScores, focusTarget, restored, open)
                                matchGroup("Recent results", results.take(6), MatchStatus.Final, fmt, hideScores, focusTarget, restored, open)
                            }
                        }
                    }
                    SportsSection.Live -> {
                        if(!tv && liveHero!=null) item("live-feature",span={ GridItemSpan(maxLineSpan) }) {
                            CentreMatchCard(liveHero,MatchStatus.Live,fmt.format(Date(liveHero.start)),hideScores,false,restored,true) { open(liveHero) }
                        }
                        matchGroup(null, liveMatches, MatchStatus.Live, fmt, hideScores, focusTarget, restored, open,
                            preview={ liveId=it.id })
                    }
                    SportsSection.Competitions -> {
                        if (competition == null) {
                            item("directory-title", span = { GridItemSpan(maxLineSpan) }) { Text("Browse competitions by country", style = MaterialTheme.typography.titleLarge) }
                            if (competitions.none { it.key in selected }) item("no-competitions", span = { GridItemSpan(maxLineSpan) }) { Text(if (tv) "Choose competitions in sports settings." else "Choose competitions in Manage countries & competitions.") }
                            competitions.filter { it.key in selected }.groupBy { SportsCompetitionPrefs.country(it.key) }.toSortedMap().forEach { (country, leagues) ->
                                item("country:$country", span = { GridItemSpan(maxLineSpan) }) { Text(country, style = MaterialTheme.typography.titleMedium) }
                                leagues.sortedWith(compareByDescending<CentreCompetition> { it.key in selected }.thenBy { it.name }).forEach { league -> item("league:${league.key}") {
                                    CentreControl(league.name, Modifier.fillMaxWidth(), badge = league.badge) { competition = league.key; centreTab = "Overview" }
                                } }
                            }
                        } else {
                            val league = competitions.firstOrNull { it.key == competition }
                            item("competition-head", span = { GridItemSpan(maxLineSpan) }) {
                                if (tv) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                        CentreControl("‹ Competitions") { competition = null }
                                        league?.badge?.let { Crest(league.name, it, 26.dp) }
                                        Text(league?.name.orEmpty(), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                                        listOf("Overview", "Standings", "Fixtures & results", "Teams", "TV rights").forEach { name ->
                                            CentreControl(name, selected = centreTab == name) { centreTab = name }
                                        }
                                    }
                                    if (centreTab == "Fixtures & results") Row(Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)) { weekControls() }
                                } else Column {
                                    CentreControl("← All competitions") { competition = null }
                                    Row(verticalAlignment = Alignment.CenterVertically) { league?.badge?.let { Crest(league.name,it,72.dp) }; Text(league?.name.orEmpty(), style = MaterialTheme.typography.headlineMedium) }
                                    Row(Modifier.horizontalScroll(rememberScrollState())) { listOf("Overview", "Standings", "Fixtures & results", "Teams", "TV rights").forEach { name -> CentreControl(name, selected = centreTab == name) { centreTab = name } } }
                                }
                            }
                            when (centreTab) {
                                "Overview" -> {
                                    val next = leagueFeature
                                    if (next != null) matchGroup("Featured match", listOf(next), next.centreStatus(now) ?: MatchStatus.Upcoming, fmt, hideScores, focusTarget, restored, open, wideFeature=true, showTitle=false)
                                    matchGroup("Upcoming fixtures", leagueMatches.filter { it!=next && it.centreStatus(now) == MatchStatus.Upcoming }.take(6), MatchStatus.Upcoming, fmt, hideScores, focusTarget, restored, open)
                                }
                                "Fixtures & results" -> {
                                    if (!tv) item("week-nav", span = { GridItemSpan(maxLineSpan) }) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { weekControls() }
                                    }
                                    val start = (if (calendarDay > 0) calendarDay else now) + weekOffset * 7L * 86400000L
                                    val window = leagueMatches.filter { it.start in (start - 7L * 86400000L)..(start + 7L * 86400000L) }
                                    matchGroup("Fixtures", window.filter { it.centreStatus(now) != MatchStatus.Final }, MatchStatus.Upcoming, fmt, hideScores, focusTarget, restored, open)
                                    matchGroup("Results", window.filter { it.centreStatus(now) == MatchStatus.Final }, MatchStatus.Final, fmt, hideScores, focusTarget, restored, open)
                                }
                                "Teams" -> leagueMatches.flatMap { listOf(it.home to it.homeBadge, it.away to it.awayBadge) }.distinctBy { it.first }.forEach { (club,badge) -> item("club:$club") { CentreControl(club, Modifier.fillMaxWidth(), badge = badge) { team = club; section = SportsSection.MyTeams; myTeamsTab = "Fixtures & results" } } }
                                "Standings" -> {
                                    val table = standings[league?.name].orEmpty()
                                    if (!hideScores && table.isEmpty()) item("table-empty", span = { GridItemSpan(maxLineSpan) }) { CentreControl("Load available standings") { showTables = true } }
                                    if (table.isNotEmpty() && !hideScores && tv && boardFits) {
                                        item("league-board",span={ GridItemSpan(maxLineSpan) }) {
                                            LeagueBoard(table,leagueMatches,now,fmt,open) { team=it }
                                        }
                                    } else {
                                    if (table.isNotEmpty() && !hideScores) item("standing-headings",span={ GridItemSpan(maxLineSpan) }) { CompactStanding(null) }
                                    if (hideScores) item("standing-spoiler",span={ GridItemSpan(maxLineSpan) }) { Text("Standings hidden by spoiler protection.") }
                                    if (!hideScores) table.forEach { standing -> item("standing:${standing.pos}:${standing.team}", span = { GridItemSpan(maxLineSpan) }) {
                                        CompactStanding(standing) {
                                            team = standing.team; section = SportsSection.MyTeams; myTeamsTab = "Fixtures & results"
                                        }
                                    } }
                                    }
                                }
                                "TV rights" -> {
                                    if (rights.isEmpty()) item("rights-empty", span = { GridItemSpan(maxLineSpan) }) { Text("No verified dated linear TV rights available. Select a match for event broadcaster and channel options.") }
                                    rights.forEach { right -> item("right:${right.listing.territory}:${right.listing.service}") {
                                        Surface(color = Color(0xAA222630), shape = RoundedCornerShape(9.dp)) { Column(Modifier.padding(12.dp)) {
                                            Text(right.listing.service, fontWeight = FontWeight.Bold)
                                            Text("${SportsChannelMatching.territory(right.listing.territory)} · ${right.firstYear}–${right.lastYear} · Competition rights, fixture unconfirmed", color = centreMuted)
                                        } }
                                    } }
                                }
                            }
                        }
                    }
                    SportsSection.Ufc, SportsSection.Boxing -> {
                        item("combat-tabs", span = { GridItemSpan(maxLineSpan) }) { Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            (listOf("Overview","Upcoming events","Past events","Fighters") +
                                if (section==SportsSection.Boxing && Boxerbook.configured(ctx) ||
                                    section==SportsSection.Ufc && UfCalendar.configured(ctx)) listOf("Rankings") else emptyList()).forEach { label -> CentreControl(label,selected=combatTab==label) { combatTab=label } }
                        } }
                        if (section==SportsSection.Boxing && combatTab in setOf("Overview","Upcoming events","Past events")) {
                            item("boxing-main-events",span={ GridItemSpan(maxLineSpan) }) {
                                CentreControl("Main events only",selected=mainEventsOnly) {
                                    mainEventsOnly = !mainEventsOnly
                                    preferences.edit().putBoolean("boxing_main_events_only",mainEventsOnly).apply()
                                }
                            }
                        }
                        when (combatTab) {
                            "Rankings" -> item("combat-rankings",span={ GridItemSpan(maxLineSpan) }) {
                                CombatRankings(section==SportsSection.Boxing)
                            }
                            "Fighters" -> {
                                val names = shown.flatMap { event -> event.fights.orEmpty().filter { it.group=="Main event" || it.billing==1 }.flatMap { listOf(it.first to it.firstImage,it.second to it.secondImage) }.ifEmpty { listOf(event.home to event.homeBadge,event.away to event.awayBadge) } }
                                    .filter { it.first.isNotBlank() && it.first !in setOf("TBC","TBA") }.distinctBy { it.first }
                                if (names.isEmpty()) item("no-fighters", span = { GridItemSpan(maxLineSpan) }) { Text("Verified fighter listings unavailable.") }
                                names.forEach { (name,photo) -> item("fighter:$name") { CentreControl(name,Modifier.fillMaxWidth(),badge=photo) { fighter=AthleteReference("",name,"",sport=if(section==SportsSection.Boxing) "boxing" else "ufc",photo=photo.orEmpty()) } } }
                            }
                            "Upcoming events" -> matchGroup(null, fixtures, MatchStatus.Upcoming, fmt, hideScores, focusTarget, restored, open)
                            "Past events" -> matchGroup(null, results, MatchStatus.Final, fmt, hideScores, focusTarget, restored, open)
                            else -> {
                                val lead = liveMatches.firstOrNull() ?: fixtures.firstOrNull()
                                if(lead!=null) matchGroup("Main event",listOf(lead),lead.centreStatus(now) ?: MatchStatus.Upcoming,fmt,hideScores,focusTarget,restored,open,showTitle=false,wideFeature=true)
                                if(liveMatches.size>1) matchGroup("Live events",liveMatches.drop(1),MatchStatus.Live,fmt,hideScores,focusTarget,restored,open)
                                matchGroup("Coming up",fixtures.filterNot { it==lead }.take(8),MatchStatus.Upcoming,fmt,hideScores,focusTarget,restored,open)
                                if (results.isNotEmpty()) matchGroup("Recent events",results.take(6),MatchStatus.Final,fmt,hideScores,focusTarget,restored,open)
                            }
                        }
                    }
                }
                if (liveMatches.isEmpty() && fixtures.isEmpty() && results.isEmpty() && refreshing) {
                    item("loading", span = { GridItemSpan(maxLineSpan) }) { Text("Updating from sports providers…", color = centreMuted) }
                }
            }
        }
        }
    }

    if (picker) Dialog(onDismissRequest={setPicker(false)},properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Box(Modifier.fillMaxSize().padding(start=if(tv) 62.dp else 8.dp,top=8.dp,bottom=8.dp)) {
            Surface(Modifier.widthIn(max=310.dp).fillMaxHeight(),shape=RoundedCornerShape(14.dp),color=Color(0xFA11253F)) {
                LazyColumn(contentPadding=PaddingValues(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    item { Row(verticalAlignment=Alignment.CenterVertically) {
                        Text("Competitions",Modifier.weight(1f),fontWeight=FontWeight.Bold)
                        CentreControl("Close") { setPicker(false) }
                    } }
                    competitions.filter { it.key in selected }.groupBy { SportsCompetitionPrefs.country(it.key) }.toSortedMap().forEach { (country,list) ->
                        item { Text(country.uppercase(),color=sportsIce,style=MaterialTheme.typography.labelSmall) }
                        items(list,key={it.key}) { league ->
                            CentreControl(league.name,Modifier.fillMaxWidth(),selected=competition==league.key,badge=league.badge) { chooseCompetition(league.key) }
                        }
                    }
                    item { CentreControl("Manage competitions",Modifier.fillMaxWidth()) { setPicker(false);showFilters=true } }
                    item { CentreControl(if(hideScores) "Hide scores · On" else "Hide scores · Off",Modifier.fillMaxWidth()) {
                        hideScores=!hideScores
                        preferences.edit().putBoolean("hideScores",hideScores).apply()
                    } }
                    item { CentreControl("Football Focus",Modifier.fillMaxWidth()) { setPicker(false);onFootballFocus() } }
                }
            }
        }
    }
    if (sportsSettings) AlertDialog(
        onDismissRequest = { sportsSettings = false },
        title = { Text("Sports settings") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (section !in setOf(SportsSection.Ufc, SportsSection.Boxing))
                    CentreControl("Competitions · ${selected.size} selected", Modifier.fillMaxWidth()) { sportsSettings = false; showFilters = true }
                if (section == SportsSection.MyTeams) {
                    CentreControl("Edit teams", Modifier.fillMaxWidth()) { sportsSettings = false; manageTeams = true }
                    if (team != null) CentreControl("All my teams", Modifier.fillMaxWidth()) { team = null }
                }
                if (section == SportsSection.Dashboard)
                    CentreControl("Customise rows", Modifier.fillMaxWidth()) { sportsSettings = false; editRows = true }
                CentreControl(if (hideScores) "Hide scores · On" else "Hide scores · Off", Modifier.fillMaxWidth(), selected = hideScores) {
                    hideScores = !hideScores; preferences.edit().putBoolean("hideScores", hideScores).apply()
                }
            }
        },
        confirmButton = { CentreControl("Close") { sportsSettings = false } }
    )
    if (showFilters) ManageSportsCompetitions(catalogue, selected, { showFilters = false }, { selected = it })
    if (editRows) AlertDialog(onDismissRequest = { editRows = false }, title = { Text("Overview rows") }, text = {
        LazyColumn(Modifier.heightIn(max = 450.dp)) {
            items(rowOrder) { name -> Row(verticalAlignment = Alignment.CenterVertically) {
                CentreControl("↑", Modifier.width(42.dp)) { val index = rowOrder.indexOf(name); if (index > 0) { rowOrder = rowOrder.toMutableList().also { it.add(index - 1, it.removeAt(index)) }; preferences.edit().putString("rowOrder", rowOrder.joinToString("|")).apply() } }
                CentreControl("↓", Modifier.width(42.dp)) { val index = rowOrder.indexOf(name); if (index < rowOrder.lastIndex) { rowOrder = rowOrder.toMutableList().also { it.add(index + 1, it.removeAt(index)) }; preferences.edit().putString("rowOrder", rowOrder.joinToString("|")).apply() } }
                CentreControl(name, Modifier.weight(1f), selected = name !in hiddenRows) { hiddenRows = if (name in hiddenRows) hiddenRows - name else hiddenRows + name; preferences.edit().putStringSet("hiddenRows", hiddenRows).apply() }
            } }
        }
    }, confirmButton = { CentreControl("Done") { editRows = false } })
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
                TablesScreen(initialLeague = competitions.firstOrNull { it.key == competition }?.name ?: "Premier League") { club ->
                    team = club
                    section = SportsSection.MyTeams
                    showTables = false
                }
            }
        }
    }
    team?.let { selectedClub -> TeamDetails(selectedClub, events, close = { team = null },
        openMatch = { match -> team = null; open(match) },
        openCompetition = { key -> competition = key; section = SportsSection.Competitions; team = null },
        favouritesChanged = { favourites = it }) }
    fighter?.let { AthleteProfile(it,{fighter=null}) }
    picked?.let { original ->
        val match = if (original.kind in setOf("ufc","boxing")) events.firstOrNull { it.id == original.id } ?: original else original
        if (findChannels) {
            FixtureChannels(match, live, play) {
                findChannels = false
            }
        } else if (match.kind in setOf("ufc","boxing")) {
            UfcFightDetails(match, find = { findChannels = true }, close = closeMatch)
        } else MatchDetailsDialog(match, find = { findChannels = true },
            onTeam = { club -> picked = null; team = club },
            onCompetition = { key -> picked = null; competition = key; section = SportsSection.Competitions },
            close = closeMatch)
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
    onFocus: (Boolean)->Unit = {},
    showTitle: Boolean = true,
    wideFeature: Boolean = false,
    preview: (SportEvent)->Unit = {}
) {
    if (title != null && showTitle) item(title, span = { GridItemSpan(maxLineSpan) }) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
    if (matches.isEmpty()) item("empty:$title:$status", span = { GridItemSpan(maxLineSpan) }) {
        val message = when (status) {
            MatchStatus.Upcoming -> "No upcoming fixtures."
            MatchStatus.Live -> "No matches live."
            MatchStatus.Final -> "No recent results."
        }
        Text(message, color = centreMuted, style = MaterialTheme.typography.bodyMedium)
    }
    items(matches, key = { "match:$title:$status:${it.id}" }, span = {
        GridItemSpan(if (wideFeature) maxLineSpan else 1)
    }) { match ->
        CentreMatchCard(match,status,if (match.startTimeKnown==false) kickoff(match,System.currentTimeMillis()) else format.format(Date(match.start)),hideScores,
            focusTarget == match.id, restored, wideFeature, { preview(match) },title=="Upcoming Boxing" || title=="Upcoming UFC",onFocus) { open(match) }
    }
}

@Composable
private fun CentreMatchCard(
    match: SportEvent, status: MatchStatus, kickoff: String, hideScores: Boolean,
    restoreFocus: Boolean, restored: () -> Unit, wideFeature: Boolean = false, preview:()->Unit = {}, titleOnlyCombat:Boolean=false, onFocus:(Boolean)->Unit={}, open: () -> Unit
) {
    val tv = isTelevision(LocalContext.current)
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
    DisposableEffect(match.id) { onDispose { if(focused) onFocus(false) } }
    Surface(
        modifier = Modifier.fillMaxWidth().focusRequester(requester).onFocusChanged { focused = it.isFocused; onFocus(focused); if(focused) preview() }.clickable(role = Role.Button, onClick = open),
        shape = shape,
        color = if(focused) Color(0x38284F77) else Color.Transparent,
        contentColor = Color.White,
        border = if(focused) BorderStroke(2.dp,sportsIce) else null
    ) {
        if(wideFeature && match.kind=="football") ScoreHero(match,kickoff,hideScores)
        else if(wideFeature) CombatBanner(match,kickoff,hideScores,compact=false)
        else Row(Modifier.padding(horizontal=6.dp,vertical=5.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(sportsDp(tv,5,3))) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                match.leagueBadge?.takeIf { it.isNotBlank() }?.let { Crest(match.league, it, 18.dp) }
                Text(if (match.kind == "ufc") "UFC" else match.league, Modifier.weight(1f), color = centreMuted, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                val actual = match.centreStatus(System.currentTimeMillis()) ?: status
                val label = when (actual) {
                    MatchStatus.Live -> "Live" + match.liveStatus.takeIf { it.isNotBlank() && !it.equals("live", true) }
                        ?.let { " · $it" }.orEmpty()
                    MatchStatus.Final -> match.liveStatus.ifBlank { "Final" }
                    MatchStatus.Upcoming -> if(match.kind=="football") kickoff else ""
                }
                Text(label, color = if (actual == MatchStatus.Live) centreLive else centreMuted,
                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            }
            if (match.kind == "football") {
                val scores = match.score.split(Regex("""\s*[-–:]\s*""")).takeIf { !hideScores && it.size==2 }
                listOf(match.home to match.homeBadge,match.away to match.awayBadge).forEachIndexed { i,(club,badge) ->
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        Crest(club,badge,21.dp)
                        Text(club,Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodyMedium)
                        if(scores!=null) Text(scores[i],fontWeight=FontWeight.Bold)
                    }
                }
                if(!hideScores && scores==null && match.score.isNotBlank()) Text(match.score)
            } else if(titleOnlyCombat) {
                val headliner = if(match.kind=="boxing") featuredBoxingMain(match) else billedBouts(match).firstOrNull()
                UfcCardContent(match.copy(fights=listOfNotNull(headliner)),hideScores)
            } else UfcCardContent(match,hideScores)
            if (!tv && status == MatchStatus.Final && match.kind == "football" && !hideScores) {
                val keyEvents = match.keyIncidents.orEmpty().ifEmpty { match.scorers.orEmpty() }
                val limit = 4
                keyEvents.take(limit).forEach { incident ->
                    Text(incident, style = MaterialTheme.typography.labelMedium, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                }
                if (keyEvents.size > limit) Text("+${keyEvents.size - limit} more", style = MaterialTheme.typography.labelSmall)
            }
            if(match.kind!="football" || status==MatchStatus.Final) Text(kickoff, color = centreMuted, style = MaterialTheme.typography.labelMedium)
            }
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
    if (isTelevision(LocalContext.current)) {
        CompactTvControl(action,modifier,selected,enabled) {
            badge?.takeIf { it.isNotBlank() }?.let { Crest(label,it,sportsDp(true,23,19)) }
            Text(label,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        return
    }
    var focused by remember { mutableStateOf(false) }
    val interaction = if (selected != null) Modifier.selectable(selected, enabled = enabled, role = Role.Tab, onClick = action)
        else Modifier.clickable(enabled = enabled, role = Role.Button, onClick = action)
    val isSelected = selected == true
    Surface(
        modifier = modifier.heightIn(min = 40.dp).onFocusChanged { focused = it.isFocused }.then(interaction),
        shape = RoundedCornerShape(9.dp),
        color = when {
            focused -> Color(0x50284F77)
            isSelected -> Theme.midnightSelection
            else -> Color.Transparent
        },
        contentColor = if (enabled) Color.White else centreMuted,
        border = BorderStroke(if (focused) 3.dp else 1.dp, when {
            focused -> sportsIce
            else -> Color.Transparent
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
