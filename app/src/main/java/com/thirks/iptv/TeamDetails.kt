package com.thirks.iptv

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.ui.focus.onFocusChanged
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
import androidx.compose.ui.text.style.TextOverflow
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
    val tv = isTelevision(ctx)
    var club by rememberSaveable(initial) { mutableStateOf(initial) }
    var tab by rememberSaveable(club) { mutableStateOf("Overview") }
    var athlete by remember { mutableStateOf<AthleteReference?>(null) }
    val cached by produceState(emptyList<SportEvent>(),club) {
        value = withContext(Dispatchers.IO) { Sports.cachedFixtures(ctx,club) }
    }
    val matches = remember(club,events,cached) { Sports.dedupeFixtures(events.filter { Sports.forTeam(it,club) } + cached.filter { Sports.forTeam(it,club) }) }
    val reference = (matches.filter { it.start >= System.currentTimeMillis() } + matches.sortedByDescending { it.start }).firstOrNull { it.kind=="football" && (it.homeId!=null || it.awayId!=null) } ?: matches.lastOrNull()
    val metadata by produceState<JsonObject?>(null, club,reference?.id) {
        value = if (reference == null) null else withContext(Dispatchers.IO) { SportsMetadata.teamPage(ctx,reference,club) }
    }
    val squad by produceState<List<JsonObject>>(emptyList(), club,tab,metadata?.field("idTeam")) {
        value = emptyList()
        if (tab=="Squad") value = withContext(Dispatchers.IO) {
            val policy = SportPolicy.read(ctx)
            val standard = if (policy.allows(SportField.Team,DB)) metadata?.field("idTeam")?.let { SportsMetadata.squad(ctx,it) }.orEmpty()
                else emptyList()
            val enhanced = if (reference!=null && policy.allows(SportField.Team,SOCCER)) SoccersData.squad(ctx,reference,club)
                else emptyList()
            if (enhanced.isEmpty()) standard else enhanced.map { player ->
                val profile = standard.singleOrNull { SportIdentity.canonical(it.field("strPlayer"))==SportIdentity.canonical(player.field("strPlayer")) }
                if (profile==null) player else player.deepCopy().apply {
                    addProperty("strCutout",profile.field("strCutout"))
                    addProperty("strThumb",profile.field("strThumb"))
                }
            }
        }
    }
    val table by produceState<List<Standing>>(emptyList(), club, tab, reference?.league) {
        value = emptyList()
        if (tab=="League table" && reference!=null) {
            value = withContext(Dispatchers.IO) {
                val policy = SportPolicy.read(ctx)
                val enhanced = if (policy.allows(SportField.Competition,SOCCER)) SoccersData.table(ctx,reference) else emptyList()
                enhanced.ifEmpty {
                    Sports.refreshTables(ctx,false)
                    Sports.tables[reference.league].orEmpty()
                }
            }
        }
    }
    val now = System.currentTimeMillis()
    val upcoming = matches.filter { it.start>=now && !Sports.finished(it,now) }
    val recent = matches.filter { Sports.finished(it,now) }.sortedByDescending { it.start }
    val badge = metadata?.field("strBadge").orEmpty().ifBlank { matches.firstNotNullOfOrNull { if (Sports.teamMatches(it.home,club)) it.homeBadge else it.awayBadge }.orEmpty() }
    val banner = metadata?.field("strBanner").orEmpty().ifBlank { metadata?.field("strStadiumThumb").orEmpty() }
    val leagueTable = remember(club, reference?.league, Sports.tables) {
        Sports.tables[reference?.league]?.takeIf { clubRow(it,club)!=null }
            ?: Sports.tables.values.firstOrNull { clubRow(it,club)!=null }.orEmpty()
    }
    val standing = clubRow(leagueTable,club)
    var highlighted by remember(club,tab,squad) { mutableStateOf<JsonObject?>(null) }
    val playerHero = highlighted ?: squad.firstOrNull()
    val wide = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 760
    var favourite by remember(club) { mutableStateOf(club in Sports.myTeams) }
    val fmt = remember { SimpleDateFormat("EEE d MMM · HH:mm",Locale.UK) }
    val hideScores = ctx.getSharedPreferences("sports_ui",0).getBoolean("hideScores",false)
    Dialog(onDismissRequest=close, properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxSize().padding(sportsDp(tv,8,6)),color=sportsNight,shape=RoundedCornerShape(14.dp)) {
            Column(Modifier.fillMaxSize().padding(sportsDp(tv,12,8)),verticalArrangement=Arrangement.spacedBy(sportsDp(tv,8,4))) {
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    DetailCommand(onClick=close) { Text("← Sports Centre") }
                    DetailCommand(onClick={ Sports.setMyTeams(ctx, if (favourite) Sports.myTeams - club else Sports.myTeams + club); favourite = !favourite; favouritesChanged(Sports.myTeams) }) { Text(if (favourite) "★ My Teams" else "☆ Add to My Teams") }
                }
                if(tab=="Squad" && playerHero!=null && wide) {
                    AthleteBanner(playerHero.field("strPlayer"),listOf(club,playerHero.field("strPosition"),
                        playerHero.field("strNumber").ifBlank { playerHero.field("intNumber") }.takeIf { it.isNotBlank() }?.let { "#$it" }.orEmpty())
                        .filter(String::isNotBlank).joinToString("  ·  "),playerHero.field("strCutout").ifBlank { playerHero.field("strThumb") })
                } else Column(Modifier.fillMaxWidth().background(Brush.horizontalGradient(listOf(clubColour(if (reference!=null && Sports.teamMatches(reference.home,club)) reference.homeColour else reference?.awayColour,Color(0xFF184983)),Color(0xFF10233C))),RoundedCornerShape(12.dp))) {
                    if (!tv && banner.startsWith("https://")) AsyncImage(banner,null,Modifier.fillMaxWidth().height(72.dp),contentScale=ContentScale.Fit)
                    Row(Modifier.padding(sportsDp(tv,10,6)),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(sportsDp(tv,12,8))) {
                        Crest(club,badge,sportsDp(tv,42,if(tab=="Overview") 64 else 32))
                        Column(Modifier.weight(1f)) { Text(club,style=if(tv) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
                            standing?.takeUnless { hideScores }?.let { Text("League position ${it.pos} · ${it.points} pts") }
                            metadata?.field("strStadium").orEmpty().takeIf { it.isNotBlank() }?.let { Text(it,style=MaterialTheme.typography.bodySmall) }
                        }
                        if(tv && banner.startsWith("https://")) AsyncImage(banner,null,Modifier.width(220.dp).height(sportsDp(tv,72,54)),contentScale=ContentScale.Fit)
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    listOf("Overview","Fixtures & results","Squad","League table","About").forEach { name -> if(tv) DetailCommand(onClick={tab=name},selected=tab==name){Text(name)} else FilterChip(tab==name,{tab=name},label={Text(name)}) }
                }
                Row(Modifier.weight(1f),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(sportsDp(tv,7,4))) {
                    when(tab) {
                        "Overview" -> {
                            item { VideoFilter(VideoGroup.Football,listOf(club)) }
                            val lead = matches.firstOrNull { Sports.liveNow(it,now) } ?: upcoming.firstOrNull()
                            if (lead!=null) item { Text("Live or next match",style=MaterialTheme.typography.titleMedium); MatchLink(lead,hideScores,fmt) { openMatch(lead) } }
                            if (!hideScores && recent.isNotEmpty()) item { Text("Recent form",style=MaterialTheme.typography.titleMedium) }
                            if(!hideScores) items(recent.take(5),key={"form:${it.id}"}) { event -> MatchLink(event,hideScores,fmt) { openMatch(event) } }
                        }
                        "Fixtures & results" -> items(matches.sortedBy { it.start },key={it.id}) { event -> MatchLink(event,hideScores,fmt) { openMatch(event) } }
                        "Squad" -> {
                            if (squad.isEmpty()) item { Text("Verified squad unavailable.") }
                            squad.groupBy { it.field("strPosition").ifBlank { "Other" } }.toSortedMap().forEach { (position,players) ->
                                item("position:$position") { Text(position,style=MaterialTheme.typography.titleMedium) }
                                item("players:$position") {
                                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                                        val width = (maxWidth - 5.dp * 5) / 6
                                        LazyRow(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                                            items(players) { player ->
                                                val name=player.field("strPlayer")
                                                val photo=player.field("strCutout").ifBlank { player.field("strThumb") }
                                                var focused by remember { mutableStateOf(false) }
                                                Column(Modifier.width(width.coerceAtLeast(100.dp)).onFocusChanged {
                                                    focused=it.isFocused
                                                    if(focused) highlighted=player
                                                }.compactTvFocus(focused).clickable {
                                                    athlete=AthleteReference(player.field("idPlayer"),name,club,photo=photo,soccerSeason=player.field("soccerSeason").takeIf(String::isNotBlank))
                                                }.padding(5.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                                                    Box(Modifier.fillMaxWidth().height(96.dp)) {
                                                        val number=player.field("strNumber").ifBlank { player.field("intNumber") }.toIntOrNull()
                                                        if(number!=null && number>0) Text(number.toString(),style=MaterialTheme.typography.headlineMedium,color=sportsIce.copy(alpha=.5f))
                                                        AsyncImage(photo,null,Modifier.fillMaxSize(),contentScale=ContentScale.Fit,alignment=Alignment.BottomCenter)
                                                    }
                                                    Text(name,maxLines=2,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.labelMedium)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        "League table" -> {
                            if (table.isEmpty()) item { Text("Verified league table unavailable.") }
                            if (table.isNotEmpty() && !hideScores && tv && wide) item {
                                LeagueBoard(table,events.filter { it.league==reference?.league },now,fmt,openMatch) { club=it; tab="Overview" }
                            } else if (table.isNotEmpty() && !hideScores) item { CompactStanding(null) }
                            if (!hideScores && !(tv && wide)) items(table,key={it.team}) { row ->
                                CompactStanding(row,Sports.teamMatches(row.team,club)) { club=row.team;tab="Overview" }
                            }
                            if (hideScores) item { Text("Standings hidden by spoiler protection.") }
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
                if(tab=="Overview" && wide && !hideScores && standing!=null) {
                    Column(Modifier.weight(.72f).verticalScroll(rememberScrollState()).background(Color(0xFF10233C),RoundedCornerShape(10.dp)).padding(8.dp)) {
                        DetailCommand(onClick={tab="League table"}) { Text("League table ›") }
                        StandingLine(null,compact=true)
                        clubStandings(leagueTable,club).forEachIndexed { index,row ->
                            if(index==6) Text("My team",color=sportsIce,style=MaterialTheme.typography.labelSmall)
                            StandingLine(row,row==standing,compact=true) { club=row.team }
                        }
                    }
                }
                }
            }
        }
    }
    athlete?.let { AthleteProfile(it,{athlete=null},openTeam={club=it;tab="Overview"}) }
}

private fun SportEvent.competitionKeyForTeam() = leagueSlug.ifBlank { league }

@Composable
private fun MatchLink(event: SportEvent, hideScores: Boolean, fmt: SimpleDateFormat, open: () -> Unit) {
    val tv = isTelevision(LocalContext.current)
    DetailCommand(onClick=open,modifier=Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
            Crest(event.home,event.homeBadge,sportsDp(tv,30,22))
            Text(event.home + "  v  " + event.away,Modifier.weight(1f))
            Text(if (hideScores || event.score.isBlank()) fmt.format(Date(event.start)) else event.score)
            Crest(event.away,event.awayBadge,sportsDp(tv,30,22))
        }
    }
}

@Composable
internal fun CompactStanding(row: Standing?, selected: Boolean = false, open: () -> Unit = {}) {
    val headings = listOf("P","W","D","L","GF","GA","GD","Pts")
    val cells = row?.let { listOf(it.played,it.win,it.draw,it.loss,it.gf,it.ga,it.gd,it.points).map { value -> value?.toString() ?: "–" } } ?: headings
    val content: @Composable RowScope.() -> Unit = {
        Text(row?.pos?.toString() ?: "#",Modifier.width(24.dp),style=MaterialTheme.typography.labelSmall)
        if (row!=null) Crest(row.team,row.badge,20.dp)
        Text(row?.team ?: "Club",Modifier.weight(1f).padding(horizontal=4.dp),maxLines=1,overflow=TextOverflow.Ellipsis,
            fontWeight=if (selected || row==null) FontWeight.Bold else FontWeight.Normal,style=MaterialTheme.typography.labelSmall)
        cells.forEach { Text(it,Modifier.width(24.dp),style=MaterialTheme.typography.labelSmall,
            textAlign=androidx.compose.ui.text.style.TextAlign.Center) }
    }
    if (row==null) Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),content=content)
    else DetailCommand(onClick=open,modifier=Modifier.fillMaxWidth(),selected=selected.takeIf { it },content=content)
}
