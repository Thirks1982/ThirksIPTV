package com.thirks.iptv

import androidx.compose.foundation.*
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

data class SquadMember(val id:String, val name:String, val number:String, val row:Int, val column:Int, val marks:String)
data class Squad(val name:String, val formation:String, val coach:String, val starters:List<SquadMember>, val bench:List<SquadMember>)
data class Comparison(val label:String, val home:String, val away:String)
data class PlayerReport(val id:String, val team:String, val name:String, val photo:String, val rating:Double?, val summary:String)
data class MatchCentreData(val squads:List<Squad>, val stats:List<Comparison>, val reports:List<PlayerReport>, val referee:String)

internal fun parsePlayers(teams:List<JsonObject>) = teams.flatMap { team ->
    team.rows("players").mapNotNull { item ->
        val player = item.child("player")
        val stats = item.rows("statistics").firstOrNull() ?: return@mapNotNull null
        val games = stats.child("games")
        val minutes = games.field("minutes").toIntOrNull() ?: 0
        val rating = games.field("rating").toDoubleOrNull()?.takeIf { minutes > 0 && it > 0 && it <= 10 }
        val summary = buildList {
            add(if (minutes == 0) "Unused" else "$minutes min")
            if (games.field("captain") == "true") add("Captain")
            if (minutes > 0) {
                fun stat(group:String, key:String, label:String) {
                    stats.child(group).field(key).takeIf { it.isNotBlank() }?.let { add("$label $it") }
                }
                stat("goals","total","Goals")
                stat("goals","assists","Assists")
                stat("shots","on","Shots on target")
                stat("passes","total","Passes")
                stat("passes","key","Key passes")
                stat("tackles","total","Tackles")
                stat("duels","won","Duels won")
                stat("goals","saves","Saves")
            }
        }.joinToString("  ·  ")
        PlayerReport(player.field("id"), team.child("team").field("name"), player.field("name"),
            player.field("photo"), rating, summary)
    }
}.sortedByDescending { it.rating }

internal fun parseCentre(root:JsonObject): MatchCentreData {
    val events = root.rows("events")
    fun member(item:JsonObject): SquadMember {
        val p = item.child("player")
        val id = p.field("id")
        val grid = p.field("grid")
        val marks = events.filter { id.isNotBlank() }.mapNotNull { event ->
            val actor = event.child("player").field("id") == id
            when {
                actor && event.field("type") == "Goal" && event.field("detail") != "Missed Penalty" -> "⚽"
                actor && event.field("type") == "Card" -> if (event.field("detail") == "Yellow Card") "🟨" else "🟥"
                event.field("type") != "subst" -> null
                actor -> "↓"
                event.child("assist").field("id") == id -> "↑"
                else -> null
            }
        }.joinToString("")
        return SquadMember(id,p.field("name"),p.field("number"),grid.substringBefore(':').toIntOrNull() ?: 0,
            grid.substringAfter(':').toIntOrNull() ?: 0,marks)
    }
    val squads = root.rows("lineups").map {
        Squad(it.child("team").field("name"),it.field("formation"),it.child("coach").field("name"),
            it.rows("startXI").map(::member),it.rows("substitutes").map(::member))
    }
    fun stats(side:String):Map<String,String> {
        val id = root.child("teams").child(side).field("id")
        return root.rows("statistics").firstOrNull { id.isNotBlank() && it.child("team").field("id")==id }
            ?.rows("statistics")?.associate { it.field("type") to it.field("value") }.orEmpty()
    }
    val home = stats("home")
    val away = stats("away")
    val order = listOf("Ball Possession","expected_goals","Total Shots","Shots on Goal","Corner Kicks")
    val comparisons = (order + home.keys + away.keys).distinct().mapNotNull { key ->
        val a = home[key].orEmpty()
        val b = away[key].orEmpty()
        if (a.isEmpty() && b.isEmpty()) null else Comparison(if (key=="expected_goals") "Expected goals (xG)" else key,a,b)
    }
    return MatchCentreData(squads, comparisons, parsePlayers(root.rows("players")),root.child("fixture").field("referee"))
}

@Composable
internal fun ComparisonRow(stat:Comparison) {
    val tv = isTelevision(LocalContext.current)
    var focus by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().onFocusChanged { focus=it.isFocused }.glass(RoundedCornerShape(10.dp),focus)
        .focusable().padding(sportsDp(tv,10,5)), verticalArrangement=Arrangement.spacedBy(sportsDp(tv,6,3))) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
            Text(stat.home.ifBlank { "—" },fontWeight=FontWeight.Bold)
            Text(stat.label)
            Text(stat.away.ifBlank { "—" },fontWeight=FontWeight.Bold)
        }
        val a = stat.home.removeSuffix("%").toFloatOrNull()
        val b = stat.away.removeSuffix("%").toFloatOrNull()
        if (a!=null && b!=null && a>=0 && b>=0 && (a+b).isFinite() && a+b>0) {
            Row(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),horizontalArrangement=Arrangement.spacedBy(3.dp)) {
                if (a>0) Spacer(Modifier.weight(a).fillMaxHeight().background(Color(0xff62e1dd)))
                if (b>0) Spacer(Modifier.weight(b).fillMaxHeight().background(Color(0xffb49aff)))
            }
        }
    }
}

@Composable
private fun Pitch(side:Squad, select:(SquadMember)->Unit, reports:List<PlayerReport> = emptyList(), preview:(SquadMember)->Unit = {}) {
    Text(listOf(side.name,side.formation,side.coach).filter { it.isNotBlank() }.joinToString("  ·  "),fontWeight=FontWeight.Bold)
    val lines = side.starters.groupBy { it.row }.toSortedMap()
    if (lines.containsKey(0)) {
        side.starters.forEach { TextButton(onClick={select(it)}) { Text("#${it.number}  ${it.name}  ${it.marks}") } }
    } else Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
        .background(Brush.verticalGradient(listOf(Color(0xff10594f),Color(0xff103d40))))
        .drawPitch().padding(vertical=10.dp)) {
        lines.values.forEach { line ->
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
                line.sortedBy { it.column }.forEach { member ->
                    var focus by remember { mutableStateOf(false) }
                    Column(Modifier.weight(1f).onFocusChanged { focus=it.isFocused; if(focus) preview(member) }.compactTvFocus(focus).clip(RoundedCornerShape(10.dp))
                        .background(if(focus) Color(0xff256ba3) else Color.Transparent)
                        .clickable { select(member) }.padding(vertical=2.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                        Box(Modifier.size(29.dp).background(Color.White,CircleShape),contentAlignment=Alignment.Center) {
                            val photo=reports.firstOrNull { it.id.isNotBlank() && it.id==member.id }?.photo
                            if(!photo.isNullOrBlank()) AsyncImage(photo,member.name,Modifier.fillMaxSize().clip(CircleShape))
                            else Text(member.number,color=Color(0xff0a2439),fontWeight=FontWeight.Bold)
                        }
                        Text(member.number + " " + member.marks + member.name.substringAfter(' '),style=MaterialTheme.typography.labelMedium,
                            color=Color.White,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

private fun Modifier.drawPitch() = drawBehind {
    val ink = Color.White.copy(alpha=.22f)
    val stroke = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx())
    drawLine(ink, androidx.compose.ui.geometry.Offset(0f,center.y),androidx.compose.ui.geometry.Offset(size.width,center.y),stroke.width)
    drawCircle(ink,size.minDimension*.14f,style=stroke)
    for (y in listOf(0f,size.height*.84f)) drawRect(ink,androidx.compose.ui.geometry.Offset(size.width*.29f,y),
        androidx.compose.ui.geometry.Size(size.width*.42f,size.height*.16f),style=stroke)
}

@Composable
internal fun MatchOverview(
    centre: MatchCentreData?, incidents: List<String>, emptyIncidents: String,
    modifier: Modifier = Modifier, event: SportEvent? = null
) {
    val tv = isTelevision(LocalContext.current)
    val stats = centre?.stats.orEmpty()
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(sportsDp(tv,10,5))) {
        if (event != null) item {
            VideoFilter(VideoGroup.Football,listOf(event.home,event.away),eventTime=event.start)
        }
        item {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val statistics: @Composable (Modifier) -> Unit = { columnModifier ->
                    Column(columnModifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("Statistics", style = MaterialTheme.typography.titleMedium)
                        if (stats.isEmpty()) Text("Statistics are unavailable for this match.")
                        val preferred = listOf("possession", "shots", "on goal", "on target", "corner")
                        stats.sortedBy { stat ->
                            preferred.indexOfFirst { stat.label.contains(it, true) }.let { if (it < 0) preferred.size else it }
                        }.take(5).forEach { ComparisonRow(it) }
                    }
                }
                val timeline: @Composable (Modifier) -> Unit = { columnModifier ->
                    Column(columnModifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("Incidents", style = MaterialTheme.typography.titleMedium)
                        if (incidents.isEmpty()) Text(emptyIncidents)
                        incidents.take(5).forEach { MatchIncidentRow(it, compact = true) }
                    }
                }
                if (maxWidth >= (if(tv) 540.dp else 680.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        statistics(Modifier.weight(1f))
                        timeline(Modifier.weight(1f))
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        statistics(Modifier.fillMaxWidth())
                        timeline(Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

@Composable
internal fun MatchLineups(event: SportEvent, centre: MatchCentreData?, fallback: List<String>, modifier: Modifier) {
    val tv = isTelevision(LocalContext.current)
    val ctx = LocalContext.current
    val hide = ctx.getSharedPreferences("sports_ui",0).getBoolean("hideScores",false)
    val squads = remember(centre, fallback, hide) {
        val sides = centre?.squads.orEmpty().ifEmpty { espnSquads(fallback) }
        if(!hide) sides else sides.map { side ->
            side.copy(starters=side.starters.map { it.copy(marks="") },bench=side.bench.map { it.copy(marks="") })
        }
    }
    val home = squads.firstOrNull { Sports.teamMatches(it.name, event.home) }
    val away = squads.firstOrNull { Sports.teamMatches(it.name, event.away) }
    val ordered = if (home != null && away != null && home != away) listOf(home, away) else squads
    var preview by remember(event.id) { mutableStateOf<SquadMember?>(null) }
    var profile by remember(event.id) { mutableStateOf<AthleteReference?>(null) }
    val reports = remember(centre,hide) {
        val faces = SportPolicy.read(ctx).allows(SportField.Faces,FOOT)
        centre?.reports.orEmpty().map { report -> report.copy(
            photo=if(faces) report.photo else "", rating=report.rating.takeUnless { hide },
            summary=if(hide) "" else report.summary)
        }
    }
    val report = reports.firstOrNull { it.id.isNotBlank() && it.id==preview?.id }
    val ready = ordered.size >= 2 && ordered.take(2).all { squad -> squad.starters.isNotEmpty() && squad.starters.all { it.row > 0 } }
    var page by remember(event.id) { mutableIntStateOf(0) }
    var paused by remember(event.id) { mutableStateOf(!tv) }
    var browsing by remember { mutableStateOf(false) }
    val scroll = androidx.compose.foundation.lazy.rememberLazyListState()
    val visible by remember { derivedStateOf { scroll.firstVisibleItemIndex==0 } }
    LaunchedEffect(ready,paused,browsing,profile,visible) {
        while(ready && !paused && !browsing && profile==null && visible) {
            delay(10000L)
            page=(page+1)%4
            preview=null
        }
    }
    fun select(member:SquadMember) {
        val match=reports.firstOrNull { it.id.isNotBlank() && it.id==member.id }
        profile=AthleteReference(member.id,member.name,ordered.firstOrNull { member in it.starters || member in it.bench }?.name.orEmpty(),
            photo=match?.photo.orEmpty(),rating=match?.rating,summary=match?.summary.orEmpty(),apiFootballId=true)
    }
    LazyColumn(modifier,state=scroll,verticalArrangement=Arrangement.spacedBy(sportsDp(tv,8,4))) {
        if (ready) {
            item { Row(Modifier.horizontalScroll(rememberScrollState())) {
                listOf("Line-ups",ordered[0].name,ordered[1].name,"Formation").forEachIndexed { index,label ->
                    DetailCommand(onClick={page=index;preview=null;paused=true},selected=page==index) { Text(label) }
                }
                DetailCommand(onClick={paused=!paused}) { Text(if(paused) "Rotate" else "Pause") }
            } }
            item { BoxWithConstraints(Modifier.onFocusChanged { browsing=it.hasFocus }.focusGroup()) {
                val wide=maxWidth >= 650.dp
                if(maxWidth<480.dp && page!=1 && page!=2) {
                    Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        ordered.take(2).forEach { side -> Pitch(side,::select,reports) { preview=it } }
                    }
                } else if(page==1 || page==2) {
                    val side=ordered[page-1]
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) { Pitch(side,::select,reports) { preview=it } }
                        if(wide) Column(Modifier.width(174.dp)) {
                            Text("Substitutes",fontWeight=FontWeight.Bold,color=sportsIce)
                            side.bench.forEach { member ->
                                var focused by remember(member) { mutableStateOf(false) }
                                Text(member.number+"  "+member.name,Modifier.fillMaxWidth().onFocusChanged { focused=it.isFocused }
                                    .compactTvFocus(focused).clickable { select(member) }.padding(3.dp),
                                    maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                } else {
                    val pitch: @Composable (Modifier)->Unit = { area ->
                        OpposingPitch(ordered[0],ordered[1],reports,area,{preview=it},::select)
                    }
                    if(wide && page==0) Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        pitch(Modifier.weight(1f))
                        PlayerPitchPreview(preview,report,Modifier.width(150.dp))
                    } else Column {
                        pitch(Modifier.fillMaxWidth())
                        if(page==0) PlayerPitchPreview(preview,report,Modifier.fillMaxWidth())
                    }
                }
            } }
        } else if (fallback.isNotEmpty()) items(fallback) { Text(it, Modifier.focusable().padding(5.dp)) }
        else item { Text("Line-ups are unavailable for this match.") }
        ordered.forEach { squad ->
            if (squad.bench.isNotEmpty()) {
                item { Text("${squad.name} substitutes", fontWeight = FontWeight.SemiBold) }
                items(squad.bench.chunked(if(tv) 3 else 1)) { group ->
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                        group.forEach { player ->
                            DetailCommand(modifier=Modifier.weight(1f),onClick={ select(player) }) {
                                Text("${player.number}  ${player.name}",maxLines=2,overflow=TextOverflow.Ellipsis)
                            }
                        }
                        if(tv) repeat(3-group.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
    profile?.let { AthleteProfile(it,{profile=null}) }
}

@Composable
private fun PlayerPitchPreview(member: SquadMember?, report: PlayerReport?, modifier: Modifier) {
    Column(modifier.glass(RoundedCornerShape(10.dp),false).padding(8.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)) {
        AsyncImage(report?.photo,member?.name,Modifier.size(80.dp).clip(CircleShape))
        Column { Text(member?.name ?: "Focus a player",fontWeight=FontWeight.SemiBold)
            report?.rating?.let { Text("Rating $it") }
            report?.summary?.takeIf { it.isNotBlank() }?.let { Text(it,style=MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun OpposingPitch(home: Squad, away: Squad, reports: List<PlayerReport>, modifier: Modifier, onPreview: (SquadMember) -> Unit, onOpen: (SquadMember) -> Unit) {
    val tv=isTelevision(LocalContext.current)
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    Column(modifier.onFocusChanged { focused = it.isFocused }
        .glass(shape, focused).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${home.name}  ${home.formation}", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            Text("${away.name}  ${away.formation}", Modifier.weight(1f), fontWeight = FontWeight.SemiBold,
                textAlign = androidx.compose.ui.text.style.TextAlign.End)
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 600.dp
            Row(Modifier.fillMaxWidth().height(if(wide) sportsDp(tv,272,244) else 220.dp).clip(shape)
                .background(Color(0xFF173A31)).drawBehind {
                    val ink = Color.White.copy(alpha = 0.28f)
                    val stroke = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx())
                    drawRect(ink, style = stroke)
                    drawLine(ink, androidx.compose.ui.geometry.Offset(center.x, 0f),
                        androidx.compose.ui.geometry.Offset(center.x, size.height), stroke.width)
                    drawCircle(ink, size.height * .15f, style = stroke)
                    for (x in listOf(0f, size.width * .86f)) {
                        drawRect(ink, androidx.compose.ui.geometry.Offset(x, size.height * .25f),
                            androidx.compose.ui.geometry.Size(size.width * .14f, size.height * .5f), style = stroke)
                    }
                }.padding(horizontal = 3.dp)) {
                listOf(home, away).forEachIndexed { index, squad ->
                    val lines = squad.starters.groupBy { it.row }.toSortedMap().values.toList()
                    val positions = if (index == 0) lines else lines.asReversed()
                    Row(Modifier.weight(1f).fillMaxHeight()) {
                        positions.forEach { line ->
                            Column(Modifier.weight(1f).fillMaxHeight(),
                                verticalArrangement = Arrangement.SpaceEvenly,
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                line.sortedBy { it.column }.forEach { player ->
                                    val light = index == 0
                                    var playerFocused by remember(player.id,player.name) { mutableStateOf(false) }
                                    Column(Modifier.onFocusChanged { playerFocused=it.isFocused; if (it.isFocused) onPreview(player) }.compactTvFocus(playerFocused).clickable { onOpen(player) }, horizontalAlignment = Alignment.CenterHorizontally) {
                                        val report = reports.firstOrNull { it.id.isNotBlank() && it.id==player.id }
                                        Box(Modifier.size(if (wide) sportsDp(tv,28,24) else 22.dp)
                                            .background(if (light) Color(0xFFF3F2EF) else Color(0xFF344359), CircleShape)
                                            .border(2.dp, if (light) Color.White else Color(0xFF8499B8), CircleShape),
                                            contentAlignment = Alignment.Center) {
                                            if (!report?.photo.isNullOrBlank()) AsyncImage(report?.photo,player.name,Modifier.fillMaxSize().clip(CircleShape))
                                            else Text(player.number, color = if (light) Color(0xFF152824) else Color.White,
                                                style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                        }
                                        report?.rating?.let { Text(it.toString(), style=MaterialTheme.typography.labelSmall) }
                                        Text(player.name.substringAfter(' '), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                            style = MaterialTheme.typography.labelSmall, modifier = Modifier.fillMaxWidth())
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CentreSection(centre:MatchCentreData, event:SportEvent, section:String, revision:Int, openPlayers:()->Unit) {
    val ctx = LocalContext.current
    var selected by remember(event.id) { mutableStateOf<SquadMember?>(null) }
    var side by remember(event.id) { mutableIntStateOf(0) }
    var reports by remember(event.id) { mutableStateOf<List<PlayerReport>?>(null) }
    var failed by remember(event.id) { mutableStateOf(false) }
    LaunchedEffect(section,event.id,centre,revision) {
        if (section=="Players") {
            failed=false
            reports=centre.reports
            failed=reports==null
        }
    }
    when(section) {
        "Statistics" -> LazyColumn(verticalArrangement=Arrangement.spacedBy(5.dp)) {
            if (centre.stats.isEmpty()) item { Text("Statistics haven’t been supplied for this match.") }
            items(centre.stats) { ComparisonRow(it) }
        }
        "Line-ups" -> {
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                centre.squads.forEachIndexed { index, squad ->
                    FilterChip(selected=side==index,onClick={side=index},label={Text(squad.name)})
                }
            }
            val squad = centre.squads.getOrNull(side) ?: centre.squads.firstOrNull() ?: return
            val show:(SquadMember)->Unit = { selected=it; openPlayers() }
            key(squad.name) {
                LazyColumn(verticalArrangement=Arrangement.spacedBy(5.dp)) {
                    item { Pitch(squad,show) }
                    item { Text("Substitutes",color=Theme.accent) }
                    items(squad.bench) { member ->
                        TextButton(onClick={show(member)}) { Text("#${member.number}  ${member.name}  ${member.marks}") }
                    }
                }
            }
        }
        "Players" -> {
            val chosen = selected
            val all = reports.orEmpty()
            val profile = all.firstOrNull { chosen!=null && chosen.id.isNotBlank() && it.id==chosen.id }
            if (chosen!=null) TextButton(onClick={selected=null}) { Text("← All players  ·  ${chosen.name}") }
            LazyColumn(verticalArrangement=Arrangement.spacedBy(6.dp)) {
                if (profile==null && (chosen!=null || all.isEmpty())) item {
                    Text(when {
                        failed -> "Couldn’t load player data. Select Refresh to retry."
                        reports==null -> "Loading player ratings…"
                        else -> "No player statistics supplied."
                    })
                }
                items(if (chosen==null) all else listOfNotNull(profile)) { player ->
                    val policy = remember { SportPolicy.read(ctx) }
                    val scope = rememberCoroutineScope()
                    var bio by remember(player.id) { mutableStateOf("") }
                    var portrait by remember(player.id) { mutableStateOf("") }
                    val photo = policy.order(SportField.Faces).firstNotNullOfOrNull {
                        (if (it==DB) portrait else player.photo).takeIf(String::isNotBlank)
                    }
                    var focus by remember { mutableStateOf(false) }
                    Row(Modifier.fillMaxWidth().onFocusChanged { focus=it.isFocused }.glass(RoundedCornerShape(12.dp),focus)
                        .focusable().padding(10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        AsyncImage(photo,null,Modifier.size(50.dp).clip(CircleShape))
                        Column(Modifier.weight(1f)) {
                            Text(player.name+" · "+player.team,fontWeight=FontWeight.Bold)
                            Text(player.summary,style=MaterialTheme.typography.bodySmall)
                            if (policy.allows(SportField.Bio,DB) || policy.allows(SportField.Faces,DB)) {
                                TextButton(enabled=bio!="Loading…",onClick={
                                    bio="Loading…"
                                    scope.launch {
                                        val row=withContext(Dispatchers.IO) { SportsMetadata.player(ctx,player) }
                                        portrait=row?.field("strCutout").orEmpty().ifBlank { row?.field("strThumb").orEmpty() }
                                        bio=if (policy.allows(SportField.Bio,DB)) row?.field("strDescriptionEN").orEmpty()
                                            .ifBlank { "No verified biography" } else if (portrait.isBlank()) "No verified portrait" else ""
                                    }
                                }) { Text("Player info") }
                                if (bio.isNotBlank()) Text(bio,style=MaterialTheme.typography.bodySmall)
                            }
                        }
                        val rating=player.rating
                        if (rating!=null) Text(rating.toString(),fontWeight=FontWeight.Bold,color=when {
                            rating>=9 -> Color(0xff82cbff)
                            rating>=7 -> Color(0xff75efb4)
                            rating>=6 -> Color(0xffffd477)
                            else -> Color(0xffff948f)
                        })
                    }
                }
            }
        }
    }
}
