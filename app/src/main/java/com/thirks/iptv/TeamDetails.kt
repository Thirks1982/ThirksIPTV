package com.thirks.iptv

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun TeamDetails(initial: String, events: List<SportEvent>, close: () -> Unit,
                         openMatch: (SportEvent) -> Unit, openCompetition: (String) -> Unit, favouritesChanged: (List<String>) -> Unit = {}) {
    val ctx = LocalContext.current
    var club by rememberSaveable(initial) { mutableStateOf(initial) }
    var tab by rememberSaveable(club) { mutableStateOf("Overview") }
    var athlete by remember { mutableStateOf<AthleteReference?>(null) }
    val matches = remember(club,events) { Sports.dedupeFixtures(events.filter { Sports.forTeam(it,club) } + Sports.cachedFixtures(ctx,club)) }
    val reference = (matches.filter { it.start >= System.currentTimeMillis() } + matches.sortedByDescending { it.start }).firstOrNull { it.kind=="football" && (it.homeId!=null || it.awayId!=null) } ?: matches.lastOrNull()
    val metadata by produceState<JsonObject?>(null, club,reference?.id) {
        value = if (reference == null) null else withContext(Dispatchers.IO) { SportsMetadata.teamPage(ctx,reference,club) }
    }
    val squad by produceState<List<JsonObject>>(emptyList(), club,tab,metadata?.field("idTeam")) {
        value = emptyList()
        if (tab=="Squad") metadata?.field("idTeam")?.let { id -> value = withContext(Dispatchers.IO) { SportsMetadata.squad(ctx,id) } }
    }
    val table by produceState<List<Standing>>(emptyList(), club, tab, reference?.league) {
        value = emptyList()
        if (tab=="League table" && reference!=null) {
            withContext(Dispatchers.IO) { Sports.refreshTables(ctx,false) }
            value = Sports.tables[reference.league].orEmpty()
        }
    }
    val now = System.currentTimeMillis()
    val upcoming = matches.filter { it.start>=now && !Sports.finished(it,now) }
    val recent = matches.filter { Sports.finished(it,now) }.sortedByDescending { it.start }
    val badge = metadata?.field("strBadge").orEmpty().ifBlank { matches.firstNotNullOfOrNull { if (Sports.teamMatches(it.home,club)) it.homeBadge else it.awayBadge }.orEmpty() }
    val banner = metadata?.field("strBanner").orEmpty().ifBlank { metadata?.field("strStadiumThumb").orEmpty() }
    val standing = Sports.tables.values.flatten().firstOrNull { Sports.teamMatches(it.team,club) }
    var favourite by remember(club) { mutableStateOf(club in Sports.myTeams) }
    val fmt = remember { SimpleDateFormat("EEE d MMM · HH:mm",Locale.UK) }
    val hideScores = ctx.getSharedPreferences("sports_ui",0).getBoolean("hideScores",false)
    Dialog(onDismissRequest=close, properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxSize().padding(8.dp),color=Color(0xFF1E252B),shape=RoundedCornerShape(14.dp)) {
            Column(Modifier.fillMaxSize().padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick=close) { Text("← Sports Centre") }
                    TextButton(onClick={ Sports.setMyTeams(ctx, if (favourite) Sports.myTeams - club else Sports.myTeams + club); favourite = !favourite; favouritesChanged(Sports.myTeams) }) { Text(if (favourite) "★ My Teams" else "☆ Add to My Teams") }
                }
                Box(Modifier.fillMaxWidth().heightIn(min=130.dp).background(Brush.horizontalGradient(listOf(clubColour(if (reference!=null && Sports.teamMatches(reference.home,club)) reference.homeColour else reference?.awayColour,Color(0xFF294653)),Color(0xFF202830))),RoundedCornerShape(12.dp))) {
                    if (banner.isNotBlank()) AsyncImage(banner,club,Modifier.fillMaxWidth().height(160.dp),contentScale=ContentScale.Crop)
                    Row(Modifier.align(Alignment.BottomStart).padding(14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        Crest(club,badge,64.dp)
                        Column { Text(club,style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
                            standing?.let { Text("League position ${it.pos} · ${it.points} pts") }
                            metadata?.field("strStadium").orEmpty().takeIf { it.isNotBlank() }?.let { Text(it) }
                        }
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    listOf("Overview","Fixtures & results","Squad","League table","About").forEach { name -> FilterChip(tab==name,{tab=name},label={Text(name)}) }
                }
                LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                    when(tab) {
                        "Overview" -> {
                            val lead = matches.firstOrNull { Sports.liveNow(it,now) } ?: upcoming.firstOrNull()
                            if (lead!=null) item { Text("Live or next match",style=MaterialTheme.typography.titleMedium); MatchLink(lead,hideScores,fmt) { openMatch(lead) } }
                            if (recent.isNotEmpty()) item { Text("Recent form",style=MaterialTheme.typography.titleMedium) }
                            items(recent.take(5),key={"form:${it.id}"}) { event -> MatchLink(event,hideScores,fmt) { openMatch(event) } }
                        }
                        "Fixtures & results" -> items(matches.sortedBy { it.start },key={it.id}) { event -> MatchLink(event,hideScores,fmt) { openMatch(event) } }
                        "Squad" -> {
                            if (squad.isEmpty()) item { Text("Verified squad unavailable.") }
                            squad.groupBy { it.field("strPosition").ifBlank { "Other" } }.toSortedMap().forEach { (position,players) ->
                                item("position:$position") { Text(position,style=MaterialTheme.typography.titleMedium) }
                                items(players,key={it.field("idPlayer")}) { player ->
                                    val name=player.field("strPlayer")
                                    val photo=player.field("strCutout").ifBlank { player.field("strThumb") }
                                    TextButton(onClick={ athlete=AthleteReference(player.field("idPlayer"),name,club,photo=photo) }) {
                                        AsyncImage(photo,name,Modifier.size(46.dp)); Spacer(Modifier.width(8.dp)); Text(name)
                                    }
                                }
                            }
                        }
                        "League table" -> {
                            if (table.isEmpty()) item { Text("Verified league table unavailable.") }
                            items(table,key={it.team}) { row -> TextButton(onClick={club=row.team;tab="Overview"}) {
                                Text("${row.pos}. ${row.team} · ${row.points} pts" + if (Sports.teamMatches(row.team,club)) " ★" else "")
                            } }
                        }
                        "About" -> {
                            listOf("Stadium" to metadata?.field("strStadium"),"Manager" to metadata?.field("strManager"),"Founded" to metadata?.field("intFormedYear"),"Honours" to metadata?.field("strHonours"),"History" to metadata?.field("strDescriptionEN"))
                                .filter { !it.second.isNullOrBlank() }.forEach { (label,value) -> item(label) { Column { Text(label,style=MaterialTheme.typography.titleMedium); Text(value.orEmpty()) } } }
                        }
                    }
                    if (reference!=null) item("competition") { TextButton(onClick={openCompetition(reference.competitionKeyForTeam());close()}) { Text(reference.league) } }
                    if (reference!=null) item("opponents") { Row(Modifier.horizontalScroll(rememberScrollState())) {
                        matches.map { if (Sports.teamMatches(it.home,club)) it.away else it.home }.distinct().take(12).forEach { opponent ->
                            TextButton(onClick={club=opponent;tab="Overview"}) { Text(opponent) }
                        }
                    } }
                }
            }
        }
    }
    athlete?.let { AthleteProfile(it,{athlete=null},openTeam={club=it;tab="Overview"}) }
}

private fun SportEvent.competitionKeyForTeam() = leagueSlug.ifBlank { league }

@Composable
private fun MatchLink(event: SportEvent, hideScores: Boolean, fmt: SimpleDateFormat, open: () -> Unit) {
    TextButton(onClick=open,modifier=Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
            Crest(event.home,event.homeBadge,30.dp)
            Text(event.home + "  v  " + event.away,Modifier.weight(1f))
            Text(if (hideScores) "–" else event.score.ifBlank { fmt.format(Date(event.start)) })
            Crest(event.away,event.awayBadge,30.dp)
        }
    }
}
