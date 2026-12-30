package com.thirks.iptv

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import java.text.SimpleDateFormat
import java.util.Date

internal val sportsNight = Color(0xFF060F20)
internal val sportsIce = Color(0xFFC2F3FF)

internal fun Modifier.scoreGlass(event: SportEvent): Modifier {
    fun tint(raw: String?, fallback: Long) = clubColour(raw,Color(fallback)).copy(alpha=.37f).compositeOver(sportsNight)
    return clip(RoundedCornerShape(10.dp)).background(Brush.horizontalGradient(listOf(
        tint(event.homeColour,0xFF2160A8),Color(0xFF10284A),tint(event.awayColour,0xFF378EB9))))
}

internal fun overviewCombat(events: List<SportEvent>, now: Long): List<SportEvent> {
    val next = featuredFights(events.filter { it.kind=="ufc" },now)
    return next + events.filter { it.kind=="boxing" && it.phase !in setOf("cancelled","post") &&
        featuredBoxingMain(it)!=null && !Sports.finished(it,now) }.sortedBy { it.mainCardStart ?: it.start }
        .distinctBy { event ->
            val main = featuredBoxingMain(event)!!
            featuredSportsDay(event.start) to setOf(SportIdentity.canonical(main.first), SportIdentity.canonical(main.second))
        }
}

internal fun rankedCentreMatches(matches: List<SportEvent>, favourites: List<String>, tables: Map<String,List<Standing>>): List<SportEvent> {
    val football = matches.filter { it.kind=="football" }
    val positions = football.distinctBy { it.leagueSlug }.associate { match ->
        match.leagueSlug to tables[match.league].orEmpty().associate { SportIdentity.team(it.team) to it.pos }
    }
    return featuredFootball(football,favourites,positions,emptyMap())
}

@Composable
internal fun ScoreHero(match: SportEvent, kickoff: String, hide: Boolean) {
    val ctx = LocalContext.current
    val incidents = remember(match,hide) {
        if (hide) emptyList() else scoreboardSummary(match,null,SportPolicy.read(ctx).allows(SportField.Incidents,if(match.id.startsWith("api:")) FOOT else ESPN))
    }
    BoxWithConstraints(Modifier.fillMaxWidth().scoreGlass(match).padding(10.dp)) {
        val wide = maxWidth >= 560.dp
        val live = match.phase=="in"
        Column(horizontalAlignment=Alignment.CenterHorizontally) {
            Text(match.league,style=MaterialTheme.typography.labelMedium,color=sportsIce)
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                @Composable fun RowScope.side(home: Boolean) {
                    val name = if (home) match.home else match.away
                    val align = if (home) TextAlign.Start else TextAlign.End
                    Column(Modifier.weight(1f), horizontalAlignment=if(home) Alignment.Start else Alignment.End) {
                        if (!wide) Crest(name,if(home) match.homeBadge else match.awayBadge,32.dp)
                        Text(name,Modifier.fillMaxWidth(),textAlign=align,fontWeight=FontWeight.Bold,
                            style=if(wide) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium)
                        ScoreboardIncidentSummary(incidents.filter { it.side==if(home) "home" else "away" },align=align)
                    }
                }
                if(wide) Crest(match.home,match.homeBadge,56.dp)
                side(true)
                Column(horizontalAlignment=Alignment.CenterHorizontally,modifier=Modifier.widthIn(max=if(wide) 180.dp else 98.dp)) {
                    Text(if(hide) "v" else match.score.ifBlank { "v" },style=if(wide) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
                    Text(if(match.phase=="pre") kickoff else match.liveStatus.ifBlank { if(live) "Live" else kickoff },color=if(live) Color(0xFF54EDBD) else sportsIce,
                        style=MaterialTheme.typography.labelMedium,textAlign=TextAlign.Center)
                }
                side(false)
                if(wide) Crest(match.away,match.awayBadge,56.dp)
            }
            ScoreboardIncidentSummary(incidents.filter { it.side==null },Modifier.fillMaxWidth(),TextAlign.Center)
        }
    }
}

@Composable
internal fun AthleteBanner(name:String, subtitle:String, photo:String?, combat:Boolean=false) {
    Row(Modifier.fillMaxWidth().background(Brush.horizontalGradient(listOf(sportsNight,Color(0xFF133465),
        if(combat) Color(0xFF762337) else Color(0xFF21568C))),RoundedCornerShape(12.dp)).padding(start=16.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical=12.dp)) {
            Text(name.uppercase(),fontWeight=FontWeight.Black,style=MaterialTheme.typography.headlineSmall,
                fontStyle=androidx.compose.ui.text.font.FontStyle.Italic)
            if(subtitle.isNotBlank()) Text(subtitle,color=sportsIce)
        }
        AsyncImage(photo,null,Modifier.fillMaxWidth(.33f).height(126.dp),contentScale=ContentScale.Fit,alignment=Alignment.BottomCenter)
    }
}

internal fun clubRow(rows:List<Standing>, club:String):Standing? =
    rows.firstOrNull { it.team.equals(club,true) }
        ?: rows.singleOrNull { Sports.exactTeamName(it.team,club) }

internal fun clubStandings(rows:List<Standing>,club:String):List<Standing> {
    val sorted=rows.sortedBy { it.pos }
    val leaders = sorted.take(6)
    return leaders + listOfNotNull(clubRow(sorted,club)?.takeUnless { it in leaders })
}

@Composable
internal fun StandingLine(row:Standing?, selected:Boolean=false, compact:Boolean=false, focus:()->Unit={}, open:()->Unit={}) {
    var focused by remember { mutableStateOf(false) }
    val cells = row?.let { listOf(it.played,it.win,it.draw,it.loss,it.gf,it.ga,it.gd,it.points).map { value -> value?.toString() ?: "–" } }
        ?: listOf("P","W","D","L","GF","GA","GD","Pts")
    val modifier = if(row==null) Modifier else Modifier.onFocusChanged { focused=it.isFocused; if(focused) focus() }
        .compactTvFocus(focused,selected,quiet=true,cornerRadius=4.dp).clickable(onClick=open)
    Row(Modifier.fillMaxWidth().then(modifier).heightIn(min=if(compact) 24.dp else 18.dp).padding(horizontal=4.dp),
        verticalAlignment=Alignment.CenterVertically) {
        ProvideTextStyle(MaterialTheme.typography.labelSmall) {
            Text(row?.pos?.toString() ?: "#", Modifier.width(20.dp))
            if(row!=null) Crest(row.team,row.badge,14.dp) else Spacer(Modifier.width(14.dp))
            Text(row?.team ?: "Club",Modifier.weight(1f).padding(start=5.dp),maxLines=1,overflow=TextOverflow.Ellipsis)
            cells.forEachIndexed { index,value ->
                if(!compact || index in listOf(0,6,7)) Text(value,Modifier.width(if(compact) 29.dp else 32.dp),
                    textAlign=TextAlign.Center,fontWeight=if(index==7) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}

@Composable
internal fun LeagueBoard(table:List<Standing>,matches:List<SportEvent>,now:Long,fmt:SimpleDateFormat,open:(SportEvent)->Unit,club:(String)->Unit) {
    var selected by remember(table) { mutableStateOf(table.first()) }
    val games = remember(matches,selected) {
        matches.filter { it.kind=="football" && (Sports.exactTeamName(it.home,selected.team) || Sports.exactTeamName(it.away,selected.team)) }
            .sortedBy { it.start }
    }
    Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1.65f)) {
            StandingLine(null)
            table.forEach { row ->
                StandingLine(row,row==selected,focus={selected=row}) { club(row.team) }
            }
        }
        Column(Modifier.weight(1f).background(Color(0xFF10233C),RoundedCornerShape(10.dp)).padding(10.dp),
            verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Crest(selected.team,selected.badge,32.dp)
                Text(selected.team,fontWeight=FontWeight.Bold)
            }
            val upcoming=games.filter { it.start>=now && !Sports.finished(it,now) }.take(3)
            val recent=games.filter { Sports.finished(it,now) }.takeLast(3).asReversed()
            for ((title,fixtures) in listOf("Next fixtures" to upcoming,"Recent results" to recent)) {
                Text(title,color=sportsIce,fontWeight=FontWeight.Bold)
                if(fixtures.isEmpty()) Text("No fixtures available",style=MaterialTheme.typography.labelSmall)
                fixtures.forEach { game ->
                    val home=Sports.exactTeamName(selected.team,game.home)
                    DetailCommand(onClick={open(game)},modifier=Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text(if(home) game.away else game.home,maxLines=1,overflow=TextOverflow.Ellipsis)
                            Text(fmt.format(Date(game.start)) + if(home) " · Home" else " · Away",style=MaterialTheme.typography.labelSmall)
                        }
                        Text(game.score)
                    }
                }
            }
        }
    }
}
