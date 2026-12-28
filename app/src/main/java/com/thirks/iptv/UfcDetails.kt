package com.thirks.iptv

import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import kotlinx.coroutines.withContext

data class UfcBout(
    val first: String, val second: String,
    val firstImage: String?, val secondImage: String?,
    val group: String?, val division: String?, val status: String?, val billing: Int? = null,
    val winner: String? = null, val method: String? = null, val round: String? = null,
    val time: String? = null, val scorecards: String? = null, val scheduledRounds: String? = null,
    val providerId: String? = null, val outcome: String? = null, val title: String? = null,
    val confirmation: String? = null, val sourceUrl: String? = null,
    val firstAthlete: String? = null, val secondAthlete: String? = null
) {
    fun summary() = listOf("$first v $second", division.orEmpty(), status.orEmpty())
        .filter { it.isNotBlank() }.joinToString(" · ")
}

internal fun boutResult(bout: UfcBout): String? {
    val winner = bout.winner?.takeIf { it==bout.first || it==bout.second }
    return listOfNotNull(winner?.let { "$it won" }, when (bout.outcome) { "draw" -> "Draw"; "nc" -> "No contest"; else -> null },
        bout.method?.takeIf(String::isNotBlank),
        bout.round?.takeIf { (it.toIntOrNull() ?: 0)>0 }?.let { "Round $it" },
        bout.time?.takeIf(String::isNotBlank))
        .joinToString(" · ").ifBlank { null }
}

internal fun cardGroup(vararg labels: String): String? {
    for (label in labels) {
        when (label.trim().lowercase().replace(Regex("[_-]+"), " ")) {
            "early prelims", "early preliminary card", "early preliminaries", "early prelim", "ep" -> return "Early prelims"
            "prelims", "preliminary card", "preliminaries", "prelim", "p" -> return "Prelims"
            "main card", "main", "mc" -> return "Main card"
        }
    }
    return null
}

@Composable
internal fun UfcCardContent(event: SportEvent, hideScores:Boolean=false, header:Boolean=false) {
    val tv=isTelevision(androidx.compose.ui.platform.LocalContext.current)
    val hasArtwork = listOf(event.eventArtwork, event.banner, event.thumbnail, event.poster, event.homeBadge, event.awayBadge).any { !it.isNullOrBlank() } ||
        event.fights.orEmpty().any { !it.firstImage.isNullOrBlank() || !it.secondImage.isNullOrBlank() }
    Column(verticalArrangement = Arrangement.spacedBy(sportsDp(tv,6,3))) {
        val selected=selectedArtwork(combatKey(event)).value
        if(selected!=null && (!hideScores || event.start>System.currentTimeMillis()))
            AsyncImage(posterImageRequest(selected),event.title,Modifier.fillMaxWidth().height(sportsDp(tv,155,86)),contentScale=ContentScale.Fit)
        else SportImage(event,if (header || tv) SportShape.Strip else SportShape.Portrait,hideScores,true,Modifier.fillMaxWidth().height(if(header) sportsDp(tv,110,80) else sportsDp(tv,155,if (event.kind=="boxing" && boxingBannerBouts(event).isNotEmpty()) 112 else if (hasArtwork) 86 else 44)))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(event.title, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun FighterImage(url: String?, size: Int) {
    if (!url.isNullOrBlank()) {
        AsyncImage(url, null, Modifier.size(size.dp).clip(RoundedCornerShape(7.dp)),
            contentScale = ContentScale.Fit)
    }
}

@Composable
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
internal fun UfcFightDetails(entry: SportEvent, find: () -> Unit, close: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val tv=isTelevision(ctx)
    val event by produceState(entry,entry) {
        value = withContext(kotlinx.coroutines.Dispatchers.IO) {
            when {
                entry.id.startsWith("boxerbook:") -> Boxerbook.detail(ctx,entry)
                entry.kind=="ufc" -> UfCalendar.detail(ctx,entry)
                else -> entry
            }
        }
    }
    val artKey=combatKey(entry)
    val choice=selectedArtwork(artKey)
    @Composable fun artwork(modifier:Modifier) {
        val local=choice.value
        if(local!=null) FlexibleFightImage(posterImageRequest(local),event.title,modifier,if(tv) 112 else 240)
        else SportImage(event,SportShape.Landscape,hideScores=ctx.getSharedPreferences("sports_ui",0).getBoolean("hideScores",false),active=true,modifier=modifier.height(if(tv) 100.dp else 190.dp))
    }
    val browser = androidx.compose.ui.platform.LocalUriHandler.current
    val hideScores = ctx.getSharedPreferences("sports_ui",0).getBoolean("hideScores",false)
    var tab by androidx.compose.runtime.saveable.rememberSaveable(event.id) { mutableStateOf("Overview") }
    var selected by remember(event.id) { mutableStateOf<UfcBout?>(null) }
    val fights = event.fights.orEmpty().filter { it.first.isNotBlank() && it.second.isNotBlank() }.distinct()
    val completed = event.phase=="post"
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().padding(sportsDp(tv,12,6)), color = if(tv) Theme.panel else Color(0xFF17191D),
            contentColor = Color.White, shape = RoundedCornerShape(18.dp)) {
            Column(Modifier.padding(sportsDp(tv,14,8)), verticalArrangement = Arrangement.spacedBy(sportsDp(tv,10,4))) {
                Row(Modifier.fillMaxWidth().focusRestorer().focusGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    DetailCommand(onClick = close) { Text("Back") }
                    DetailCommand(onClick = find) { Text("Where to watch") }
                }
                if(tv) Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    artwork(Modifier.width(sportsDp(tv,220,210)))
                    Column(Modifier.weight(1f)) {
                        Text(event.title,style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
                        Text(listOfNotNull(event.liveStatus.takeIf { it.isNotBlank() },event.venue,event.league.takeIf { it!=event.title }).joinToString(" · "),style=MaterialTheme.typography.labelMedium)
                    }
                } else {
                    artwork(Modifier.fillMaxWidth())
                    Text(event.title,style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
                    Text(listOfNotNull(event.liveStatus.takeIf { it.isNotBlank() },event.venue,event.league.takeIf { it!=event.title }).joinToString(" · "),style=MaterialTheme.typography.labelMedium)
                }
                Row(Modifier.fillMaxWidth().focusRestorer().focusGroup(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    (listOf("Overview",(if (completed && !hideScores) "Card & results" else "Fight card")) + listOf("Where to watch")).forEach { name ->
                        if(tv) DetailCommand(onClick={tab=name},selected=tab==name){Text(name)} else FilterChip(selected=tab==name,onClick={tab=name},label={Text(name)})
                    }
                }
                LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(sportsDp(tv,8,4))) {
                    item("artwork-lookup") {
                        val task=if(event.kind=="boxing") AiTask.BOXING else AiTask.UFC
                        AiAction(task,artKey,event,choice) { eventLookup(ctx,event,task) }
                    }
                    if(event.venue.isNullOrBlank()) item("venue-lookup") {
                        AiAction(AiTask.VENUE,artKey,event) { eventLookup(ctx,event,AiTask.VENUE) }
                    }
                    event.sourceUrl?.let { url -> item("event-source") {
                        DetailCommand(onClick={ browser.openUri(url) }) { Text("Data from Boxerbook") }
                    } }
                    when(tab) {
                        "Overview" -> {
                            item { Text(if (event.startTimeKnown!=false) java.text.DateFormat.getDateTimeInstance().format(java.util.Date(event.start))
                                else java.time.Instant.ofEpochMilli(event.start).atZone(java.time.ZoneOffset.UTC).toLocalDate().toString()+" · Start time unconfirmed") }
                            if (fights.isNotEmpty()) item { Text("${fights.size} verified bouts listed",style=MaterialTheme.typography.titleMedium) }
                            fights.firstOrNull()?.let { bout -> item { Text("Headliner · ${bout.first} v ${bout.second}") } }
                            item {
                                val bout = fights.firstOrNull()
                                val names = if (bout == null) {
                                    UfcData.cardKey(event.title).split('/').takeIf { it.size == 2 } ?: listOf(event.title)
                                } else listOf(bout.first.trim().substringAfterLast(' '),bout.second.trim().substringAfterLast(' '))
                                VideoFilter(VideoGroup.Combat,names,eventTime=event.start,
                                    ufcTitle=event.title.takeIf { event.kind=="ufc" })
                            }
                            if (fights.isEmpty()) item { Text("Individual bouts unavailable from this listing.") }
                        }
                        "Where to watch" -> item { DetailCommand(onClick=find) { Text("Find channels") } }
                        else -> {
                            val groups = fights.groupBy { it.group ?: "Fight card" }
                            if (completed && !hideScores) event.resultReport?.let { report ->
                                item("result-report") { Text("Event report · TheSportsDB",fontWeight=FontWeight.Bold); Text(report) }
                            }
                            if (fights.isEmpty()) item { Text("Individual bouts unavailable from this listing.") }
                            groups.forEach { (group,rows) ->
                                if (rows.isNotEmpty()) {
                                    item("group:$group") { Text(group,style=MaterialTheme.typography.titleMedium) }
                                    items(rows) { bout ->
                                        var focused by remember { mutableStateOf(false) }
                                        Row(Modifier.fillMaxWidth().onFocusChanged { focused=it.isFocused }
                                            .glass(RoundedCornerShape(10.dp),focused).clickable { selected=bout }.padding(sportsDp(tv,10,5)),
                                            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                            FighterImage(bout.firstImage,if(tv) 32 else 44)
                                            Column(Modifier.weight(1f)) { Text("${bout.first} v ${bout.second}",fontWeight=FontWeight.SemiBold)
                                                Text(listOfNotNull(bout.title,bout.division,bout.status?.takeIf { it in setOf("cancelled","canceled","postponed") },bout.scheduledRounds?.let { "$it rounds" },
                                                    if (!hideScores && completed) boutResult(bout) else null).filter { it.isNotBlank() }.joinToString(" · "))
                                            }
                                            FighterImage(bout.secondImage,if(tv) 32 else 44)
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
    selected?.let { bout -> CombatBoutDetails(event,bout,hideScores) { selected=null } }
}

@Composable
private fun CombatBoutDetails(event: SportEvent, bout: UfcBout, hideScores: Boolean, close: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val tv=isTelevision(ctx)
    var nativeAthlete by remember(bout) { mutableStateOf<Pair<String,String>?>(null) }
    var more by remember(bout) { mutableStateOf<String?>(null) }
    var athlete by remember(bout) { mutableStateOf<AthleteReference?>(null) }
    val browser = androidx.compose.ui.platform.LocalUriHandler.current
    val fighters by produceState<Pair<com.google.gson.JsonObject?,com.google.gson.JsonObject?>>(null to null,bout) {
        value = withContext(kotlinx.coroutines.Dispatchers.IO) {
            SportsMetadata.fighter(ctx,bout.first,event.kind) to SportsMetadata.fighter(ctx,bout.second,event.kind)
        }
    }
    Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxSize().padding(sportsDp(tv,12,6)),color=if(tv) Theme.panel else Color(0xFF20252B),shape=RoundedCornerShape(16.dp)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(sportsDp(tv,16,8)),verticalArrangement=Arrangement.spacedBy(sportsDp(tv,12,5))) {
                DetailCommand(onClick=close) { Text("← Event") }
                Text("Tale of the tape",style=MaterialTheme.typography.headlineSmall)
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    listOf(bout.first to (bout.firstImage to fighters.first),bout.second to (bout.secondImage to fighters.second)).forEach { (name,pair) ->
                        Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally) {
                            FighterImage(pair.first,if(tv) 72 else 104)
                            DetailCommand(onClick={
                                val id = if (name==bout.first) bout.firstAthlete else bout.secondAthlete
                                if (id!=null) nativeAthlete = name to id
                                else athlete=AthleteReference(pair.second?.field("idPlayer").orEmpty(),name,"",event.kind,photo=pair.first.orEmpty())
                            }) { Text(name) }
                            listOf("Record" to pair.second?.field("strRecord"),"Age" to combatAge(pair.second?.field("dateBorn"),event.start),
                                "Height" to pair.second?.field("strHeight"),"Reach" to pair.second?.field("strReach"),"Weight" to pair.second?.field("strWeight"),
                                "Honours" to pair.second?.field("strHonours")).filter { !it.second.isNullOrBlank() }.forEach { (label,value) -> Text("$label · $value") }
                        }
                    }
                }
                bout.sourceUrl?.let { url -> DetailCommand(onClick={ browser.openUri(url) }) { Text("Data from Boxerbook") } }
                if (!hideScores && event.phase=="post") bout.confirmation?.let { Text("Source confirmation · $it") }
                if (bout.providerId?.startsWith("ufc:")==true && !hideScores) {
                    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        DetailCommand(onClick={more="compare"}) { Text("Compare fighters") }
                        if (event.phase=="post") for ((key,label) in listOf("stats" to "Fight stats","rounds" to "Rounds","scorecards" to "Scorecards")) {
                            DetailCommand(onClick={more=key}) { Text(label) }
                        }
                    }
                }
                bout.division?.takeIf { it.isNotBlank() }?.let { Text(it) }
                bout.scheduledRounds?.takeIf { it.isNotBlank() }?.let { Text("Scheduled rounds · $it") }
                if (!hideScores && event.phase=="post") listOf("Winner" to bout.winner,"Method" to bout.method,"Round" to bout.round,
                    "Time" to bout.time,"Scorecards" to bout.scorecards).filter { !it.second.isNullOrBlank() }.forEach { (label,value) -> Text("$label · $value") }
            }
        }
    }
    athlete?.let { AthleteProfile(it,{athlete=null}) }
    nativeAthlete?.let { (name,id) -> NativeCombatProfile(if (event.kind=="boxing") BOXER else UFCAL,id,name,hideScores) { nativeAthlete=null } }
    more?.let { section ->
        val rows by produceState<List<String>?>(null,bout,section) {
            value = withContext(kotlinx.coroutines.Dispatchers.IO) {
                (if (section=="compare") UfCalendar.comparison(ctx,bout) else UfCalendar.stats(ctx,bout,section))
                    ?.let { ufcFactRows(it,section,bout) }.orEmpty()
            }
        }
        CombatProviderFacts(section.replaceFirstChar(Char::uppercase),UFCAL,null,{more=null},rows)
    }
}

internal fun combatAge(birth: String?, eventTime: Long): String? = runCatching {
    val born = java.time.LocalDate.parse(birth?.take(10))
    val date = java.time.Instant.ofEpochMilli(eventTime).atZone(java.time.ZoneOffset.UTC).toLocalDate()
    java.time.Period.between(born,date).years.takeIf { it in 16..90 }?.toString()
}.getOrNull()
