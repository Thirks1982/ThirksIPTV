package com.thirks.iptv

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FootballFocusSetup(
    active: Boolean, selection: FocusSelection, fixtures: List<SportEvent>, competitions: Map<String, String>,
    main: FocusMainGame?, canBind: Boolean, seconds: Int, incidents: Set<FocusIncident>,
    showScorer: Boolean, rememberLeagues: Boolean, providerWaiting: Boolean, liveCount: Int,
    scores:List<FocusMatch>,autoFlip:Boolean, setAutoFlip:(Boolean)->Unit,
    linked:(SportEvent)->Boolean, link:(SportEvent)->Unit, watch:(SportEvent)->Unit, flip:(SportEvent)->Unit, returnMain:()->Unit,
    setSeconds: (Int) -> Unit, setIncidents: (Set<FocusIncident>) -> Unit,
    setShowScorer: (Boolean) -> Unit, setRemember: (Boolean) -> Unit,
    save: (FocusSelection) -> Unit, pin: (SportEvent?) -> Unit, bind: () -> Unit,
    pinCurrentChannel: (SportEvent) -> String?, findMain: () -> Unit, stop: () -> Unit, close: () -> Unit
) {
    var draft by remember { mutableStateOf(selection) }
    var page by remember { mutableStateOf(if(active) "Live scores" else "Matches") }
    var savedChannel by remember { mutableStateOf<Pair<String,String>?>(null) }
    var query by remember(page) { mutableStateOf("") }
    val kickoff = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    val firstAction = remember { FocusRequester() }
    val pages = listOf("Live scores","Matches", "Teams", "Competitions", "Alerts")
    val teams = remember(fixtures) {
        (Sports.myTeams + Sports.presetTeams + fixtures.flatMap { listOf(it.home, it.away) }).distinct().sorted()
    }

    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxHeight(0.92f).widthIn(max = 900.dp).fillMaxWidth(0.94f),
            color = Theme.panel, contentColor = Color.White, shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Football Focus", style = MaterialTheme.typography.titleLarge)
                Text(if (!active) "Start to allow score and incident spoilers for your selection."
                else if (providerWaiting) "ESPN updates paused · Retrying when available"
                else if (liveCount == 0) "Waiting for followed matches to go live"
                else "$liveCount followed matches live",
                    style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
                Text(main?.let { "Main game · " + it.event.title } ?: "No main game pinned",
                    maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                if (main != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (canBind) TvCommand(onClick = bind) { Text("Use current channel for main game") }
                    TvCommand(onClick = findMain) { Text("Where to watch main game") }
                    if(main.channel!=null) TvCommand(onClick=returnMain){Text("Return to main game")}
                    TvCommand(onClick = { pin(null) }) { Text("Unpin") }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    pages.forEachIndexed { index, label ->
                        TvCommand(onClick = { page = label },
                            modifier = if (index == 0) Modifier.focusRequester(firstAction) else Modifier) {
                            Text(if (page == label) "✓ $label" else label)
                        }
                    }
                }
                if (page !in listOf("Alerts","Live scores")) ProviderField(query, { query = it }, "Find " + page.lowercase(), compact = true)
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    when (page) {
                        "Live scores" -> {
                            if(!active) item {Text("Start Football Focus to see scores and incidents for followed matches.")}
                            else {
                                val followed=(scores.map{it.event}+selection.matches+fixtures.filter(selection::follows))
                                    .distinctBy(::footballFocusMatchId).sortedWith(compareBy<SportEvent>{it.phase!="in"}.thenBy{it.phase=="post"}.thenBy{it.start})
                                if(followed.isEmpty()) item{Text("No followed fixtures available yet.")}
                                items(followed,key=::footballFocusMatchId){event->
                                    val match=scores.firstOrNull{sameFocusMatch(it.event,event)}
                                    val e=match?.event ?: event
                                    Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(8.dp),tint=Theme.base.copy(alpha=.8f)).padding(7.dp),
                                        verticalArrangement=Arrangement.spacedBy(3.dp)) {
                                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                                            Crest(e.home,e.homeBadge,23.dp)
                                            Text(e.home+"  "+e.score.ifBlank{"v"}+"  "+e.away,modifier=Modifier.weight(1f),fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
                                            Crest(e.away,e.awayBadge,23.dp)
                                            Text(e.liveStatus.ifBlank{if(e.phase=="post")"FT" else kickoff.format(Date(e.start))},style=MaterialTheme.typography.labelSmall,color=Theme.accent)
                                        }
                                        Text(e.league,style=MaterialTheme.typography.labelSmall,color=Color.LightGray)
                                        if(showScorer) {
                                            val goals=match?.plays.orEmpty().filter{it.kind==FocusIncident.Goal && it.actor.isNotBlank()}
                                            if(goals.isNotEmpty()) Text(goals.joinToString(" · "){listOf(it.minute,it.actor).filter(String::isNotBlank).joinToString(" ")},style=MaterialTheme.typography.labelSmall,maxLines=3,overflow=TextOverflow.Ellipsis)
                                            else if(e.scorers.orEmpty().isNotEmpty())Text(e.scorers.orEmpty().joinToString(" · "),style=MaterialTheme.typography.labelSmall,maxLines=3,overflow=TextOverflow.Ellipsis)
                                        }
                                        val other=match?.plays.orEmpty().filter{it.kind==FocusIncident.Red || it.kind==FocusIncident.Penalty}
                                        if(other.isNotEmpty()) Text(other.takeLast(4).joinToString(" · "){listOf(it.minute,it.kind.label,it.actor).filter(String::isNotBlank).joinToString(" ")},style=MaterialTheme.typography.labelSmall)
                                        if(e.phase!="post") FlowRow(horizontalArrangement=Arrangement.spacedBy(5.dp),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                                            DetailCommand({link(e)}){Text(if(linked(e))"Edit channel link" else "Link channel")}
                                            DetailCommand({watch(e)}){Text("Where to watch")}
                                            if(e.phase=="in")DetailCommand({flip(e)}){Text("Flip to game")}
                                            if(e.phase=="in" && canBind) DetailCommand({
                                                pinCurrentChannel(e)?.let { savedChannel=footballFocusMatchId(e) to it }
                                            }) { Text("Pin current channel") }
                                        }
                                        savedChannel?.takeIf { it.first==footballFocusMatchId(e) }?.let { (_,name) ->
                                            Text("Pinned channel · $name",style=MaterialTheme.typography.labelSmall,
                                                color=Theme.accent,maxLines=1,overflow=TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        }
                        "Matches" -> {
                            val matches = (draft.matches + listOfNotNull(main?.event) + fixtures)
                                .distinctBy(::footballFocusMatchId).filter {
                                    it.title.contains(query, true) || it.league.contains(query, true)
                                }.sortedWith(compareBy<SportEvent> { it.phase != "in" }.thenBy(SportEvent::start))
                            if (matches.isEmpty()) item { Text("No cached fixtures match your search.") }
                            items(matches, key = ::footballFocusMatchId) { event ->
                                val followed = draft.matches.any { sameFocusMatch(it, event) }
                                val pinned = main?.event?.let { sameFocusMatch(it, event) } == true
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    PaneItem(followed, {
                                        draft = draft.copy(matches = if (followed) draft.matches.filterNot { sameFocusMatch(it, event) }
                                            else draft.matches + event)
                                    }, Modifier.weight(1f)) {
                                        Column {
                                            Text((if (followed) "✓ " else "") + event.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(event.league + " · " + kickoff.format(Date(event.start)), style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                    if(draft.follows(event)) DetailCommand({link(event)}){Text(if(linked(event))"Linked" else "Link")}
                                    TvCommand(onClick = { pin(event) }, enabled = !pinned) { Text(if (pinned) "Pinned" else "Pin main") }
                                }
                            }
                        }
                        "Teams" -> {
                            val shown = (draft.teams + teams).filter { it.contains(query, true) }
                            if (query.isNotBlank() && shown.none { it.equals(query.trim(), true) }) {
                                item { PaneItem(false, { draft = draft.copy(teams = draft.teams + query.trim()); query = "" }) {
                                    Text("Follow " + query.trim())
                                } }
                            }
                            items(shown, key = { it }) { team ->
                                val followed = team in draft.teams
                                PaneItem(followed, { draft = draft.copy(teams = if (followed) draft.teams - team else draft.teams + team) }) {
                                    Text((if (followed) "✓ " else "") + team)
                                }
                            }
                        }
                        "Competitions" -> {
                            val leagues = (competitions + draft.leagues.filterNot { it in competitions }.associateWith { it })
                                .entries.filter { it.value.contains(query, true) }.sortedBy { it.value }
                            items(leagues, key = { it.key }) { (slug, name) ->
                                val followed = slug in draft.leagues
                                PaneItem(followed, { draft = draft.copy(leagues = if (followed) draft.leagues - slug else draft.leagues + slug) }) {
                                    Text((if (followed) "✓ " else "") + name)
                                }
                            }
                        }
                        else -> {
                            item {
                                Text("Live score and incident polling", style = MaterialTheme.typography.titleSmall)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    footballFocusIntervals.forEach { choice ->
                                        TvCommand(onClick = { setSeconds(choice) }) {
                                            Text((if (seconds == choice) "✓ " else "") + "$choice s")
                                        }
                                    }
                                }
                                Text("Alerts stay up for 10 seconds. Automatic return is off.",
                                    style = MaterialTheme.typography.labelSmall)
                            }
                            items(FocusIncident.entries.filterNot { it == FocusIncident.Correction }) { option ->
                                val on = option in incidents
                                PaneItem(on, { setIncidents(if (on) incidents - option else incidents + option) }) {
                                    Text(option.label + if (on) " · On" else " · Off")
                                }
                            }
                            item {
                                PaneItem(autoFlip,{setAutoFlip(!autoFlip)}){Text("Auto-flip on followed goals · "+if(autoFlip)"On" else "Off")}
                                Text("Only while watching the pinned main game; confirmed guide/broadcaster or linked channels only.",style=MaterialTheme.typography.labelSmall)
                                PaneItem(showScorer, { setShowScorer(!showScorer) }) {
                                    Text("Show goalscorer" + if (showScorer) " · On" else " · Off")
                                }
                                PaneItem(rememberLeagues, { setRemember(!rememberLeagues) }) {
                                    Text("Remember followed competitions" + if (rememberLeagues) " · On" else " · Off")
                                }
                            }
                        }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TvCommand(onClick = { save(draft) }, enabled = !draft.empty || main != null) {
                        Text(if (active) "Save and close" else "Start Football Focus")
                    }
                    if (active) TvCommand(onClick = stop) { Text("End session") }
                    TvCommand(onClick = close) { Text("Close") }
                }
            }
            LaunchedEffect(Unit) {
                withFrameNanos { }
                firstAction.requestFocus()
            }
        }
    }
}

@Composable
internal fun FootballFocusBanner(alert: FocusAlert, showScorer: Boolean, modifier: Modifier = Modifier) {
    val match = alert.event
    Row(modifier.fillMaxWidth().glass(RoundedCornerShape(12.dp), tint = Color(0xEB161A20))
        .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Crest(match.home, match.homeBadge, 28.dp)
        Column(Modifier.weight(1f)) {
            val score = match.score.ifBlank { "v" }
            Text(match.home + "  $score  " + match.away, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            val actor = alert.actor.takeIf { showScorer || alert.kind != FocusIncident.Goal }.orEmpty()
            Text(listOf(alert.minute, alert.kind.label, actor).filter(String::isNotBlank).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium, color = Color.LightGray,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Crest(match.away, match.awayBadge, 28.dp)
    }
}
