package com.thirks.iptv

import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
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
    val time: String? = null, val scorecards: String? = null, val scheduledRounds: String? = null
) {
    fun summary() = listOf("$first v $second", division.orEmpty(), status.orEmpty())
        .filter { it.isNotBlank() }.joinToString(" · ")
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
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SportImage(event,if (header) SportShape.Strip else SportShape.Portrait,hideScores,true,Modifier.fillMaxWidth().height(if(header) 110.dp else 155.dp))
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
internal fun UfcFightDetails(event: SportEvent, find: () -> Unit, close: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val hideScores = ctx.getSharedPreferences("sports_ui",0).getBoolean("hideScores",false)
    var tab by androidx.compose.runtime.saveable.rememberSaveable(event.id) { mutableStateOf("Overview") }
    var selected by remember(event.id) { mutableStateOf<UfcBout?>(null) }
    val fights = event.fights.orEmpty().filter { it.first.isNotBlank() && it.second.isNotBlank() }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().padding(12.dp), color = Color(0xFF17191D),
            contentColor = Color.White, shape = RoundedCornerShape(18.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth().focusRestorer().focusGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvCommand(onClick = close) { Text("Back") }
                    TvCommand(onClick = find) { Text("Where to watch") }
                }
                SportImage(event,SportShape.Landscape,hideScores,true,Modifier.fillMaxWidth().height(190.dp))
                Text(event.title,style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
                Text(listOfNotNull(event.liveStatus.takeIf { it.isNotBlank() },event.venue,event.league.takeIf { it!=event.title }).joinToString(" · "),style=MaterialTheme.typography.labelMedium)
                Row(Modifier.fillMaxWidth().focusRestorer().focusGroup(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    (listOf("Overview","Fight card") + (if (event.phase=="post") listOf("Results") else emptyList()) + listOf("Where to watch")).forEach { name ->
                        FilterChip(selected=tab==name,onClick={tab=name},label={Text(name)})
                    }
                }
                LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    when(tab) {
                        "Overview" -> {
                            item { Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(event.start))) }
                            if (fights.isNotEmpty()) item { Text("${fights.size} verified bouts listed",style=MaterialTheme.typography.titleMedium) }
                            fights.firstOrNull()?.let { bout -> item { Text("Headliner · ${bout.first} v ${bout.second}") } }
                            if (fights.isEmpty()) item { Text("Individual bouts unavailable from this listing.") }
                        }
                        "Where to watch" -> item { TvCommand(onClick=find) { Text("Find channels") } }
                        else -> {
                            val groups = if (event.kind=="boxing") listOf("Main event","Undercard","Fight card") else listOf("Main card","Prelims","Early prelims","Fight card")
                            if (fights.isEmpty()) item { Text("Verified fight card unavailable from this listing.") }
                            groups.forEach { group ->
                                val rows = fights.filter { (it.group ?: "Fight card")==group && (tab!="Results" || event.phase=="post") }
                                if (rows.isNotEmpty()) {
                                    item("group:$group") { Text(group,style=MaterialTheme.typography.titleMedium) }
                                    items(rows,key={"${it.first}:${it.second}"}) { bout ->
                                        var focused by remember { mutableStateOf(false) }
                                        Row(Modifier.fillMaxWidth().onFocusChanged { focused=it.isFocused }
                                            .glass(RoundedCornerShape(10.dp),focused).clickable { selected=bout }.padding(10.dp),
                                            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                            FighterImage(bout.firstImage,44)
                                            Column(Modifier.weight(1f)) { Text("${bout.first} v ${bout.second}",fontWeight=FontWeight.SemiBold)
                                                Text(listOfNotNull(bout.division,bout.scheduledRounds?.let { "$it rounds" },
                                                    if (!hideScores && event.phase=="post") bout.winner else null).filter { it.isNotBlank() }.joinToString(" · "))
                                            }
                                            FighterImage(bout.secondImage,44)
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
    var athlete by remember(bout) { mutableStateOf<AthleteReference?>(null) }
    val fighters by produceState<Pair<com.google.gson.JsonObject?,com.google.gson.JsonObject?>>(null to null,bout) {
        value = withContext(kotlinx.coroutines.Dispatchers.IO) {
            SportsMetadata.fighter(ctx,bout.first,event.kind) to SportsMetadata.fighter(ctx,bout.second,event.kind)
        }
    }
    Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxSize().padding(12.dp),color=Color(0xFF20252B),shape=RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                TvCommand(onClick=close) { Text("← Event") }
                Text("Tale of the tape",style=MaterialTheme.typography.headlineSmall)
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    listOf(bout.first to (bout.firstImage to fighters.first),bout.second to (bout.secondImage to fighters.second)).forEach { (name,pair) ->
                        Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally) {
                            FighterImage(pair.first,104)
                            TextButton(onClick={athlete=AthleteReference(pair.second?.field("idPlayer").orEmpty(),name,"",event.kind,photo=pair.first.orEmpty())}) { Text(name) }
                            listOf("Record" to pair.second?.field("strRecord"),"Age" to combatAge(pair.second?.field("dateBorn"),event.start),
                                "Height" to pair.second?.field("strHeight"),"Reach" to pair.second?.field("strReach"),"Weight" to pair.second?.field("strWeight"),
                                "Honours" to pair.second?.field("strHonours")).filter { !it.second.isNullOrBlank() }.forEach { (label,value) -> Text("$label · $value") }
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
}

internal fun combatAge(birth: String?, eventTime: Long): String? = runCatching {
    val born = java.time.LocalDate.parse(birth?.take(10))
    val date = java.time.Instant.ofEpochMilli(eventTime).atZone(java.time.ZoneOffset.UTC).toLocalDate()
    java.time.Period.between(born,date).years.takeIf { it in 16..90 }?.toString()
}.getOrNull()
