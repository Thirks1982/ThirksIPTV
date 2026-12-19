package com.thirks.iptv

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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

/** Sport-neutral shell reused by football now and combat sports when their verified data is available. */
internal data class AthleteReference(
    val id: String, val name: String, val team: String, val sport: String = "football",
    val photo: String = "", val rating: Double? = null, val summary: String = "",
    val apiFootballId: Boolean = false, val soccerSeason: String? = null
)

@Composable
internal fun AthleteProfile(reference: AthleteReference, close: () -> Unit, openTeam: (String) -> Unit = {}) {
    val ctx = LocalContext.current
    val tv = isTelevision(ctx)
    var tab by rememberSaveable(reference.name,reference.sport) { mutableStateOf("Overview") }
    val profile by produceState<JsonObject?>(null, reference.id,reference.name,reference.sport) {
        value = withContext(Dispatchers.IO) {
            if (reference.soccerSeason!=null) SoccersData.player(ctx,reference)
            else if (reference.apiFootballId) SportsMetadata.player(ctx,PlayerReport(reference.id,reference.team,reference.name,reference.photo,reference.rating,reference.summary))
            else if (reference.sport in setOf("ufc","boxing") && reference.id.isBlank()) SportsMetadata.fighter(ctx,reference.name,reference.sport)
            else SportsMetadata.playerByTsdbId(ctx,reference.id)
        }
    }
    val seasonStats by produceState<List<String>>(emptyList(),reference,tab) {
        if (reference.soccerSeason!=null && tab=="Statistics") value = withContext(Dispatchers.IO) { SoccersData.playerStats(ctx,reference) }
    }
    val portrait = profile?.field("strCutout").orEmpty().ifBlank { profile?.field("strThumb").orEmpty() }.ifBlank { reference.photo }
    val biography = profile?.field("strDescriptionEN").orEmpty()
    val facts = listOf("Nationality" to profile?.field("strNationality").orEmpty(),
        "Born" to profile?.field("dateBorn").orEmpty(), "Shirt number" to profile?.field("strNumber").orEmpty(), "Position" to profile?.field("strPosition").orEmpty(),
        "Height" to profile?.field("strHeight").orEmpty(), "Weight" to profile?.field("strWeight").orEmpty(),
        "Reach" to profile?.field("strReach").orEmpty(), "Record" to profile?.field("strRecord").orEmpty(),
        "Honours" to profile?.field("strHonours").orEmpty())
    val tabs = if (reference.sport=="football") listOf("Overview","Statistics","Career","Recent matches","Biography")
        else listOf("Overview","Statistics","Fight history","Upcoming fights","Biography")
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().padding(10.dp), shape = RoundedCornerShape(14.dp), color = if(tv) Theme.panel else Color(0xFF20262C)) {
            Column(Modifier.fillMaxSize().padding(sportsDp(tv,12,8)), verticalArrangement = Arrangement.spacedBy(sportsDp(tv,10,5))) {
                DetailCommand(onClick = close) { Text("← Back") }
                Row(Modifier.fillMaxWidth().background(Brush.horizontalGradient(listOf(Color(0xFF30424A),Color(0xFF20262C))),RoundedCornerShape(12.dp)).padding(sportsDp(tv,16,8)),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AsyncImage(portrait, reference.name, Modifier.size(sportsDp(tv,96,64)).clip(CircleShape), contentScale = ContentScale.Crop)
                    Column { Text(reference.name,style=if(tv) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
                        Text(reference.team)
                        facts.filter { it.second.isNotBlank() }.take(2).forEach { (key,value) -> Text("$key · $value") }
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    tabs.forEach { name -> if(tv) DetailCommand(onClick={tab=name},selected=tab==name){Text(name)} else FilterChip(tab==name,{tab=name},label={Text(name)}) }
                }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(sportsDp(tv,8,4))) {
                    when (tab) {
                        "Overview" -> {
                            if (reference.rating!=null) item { Text("Match rating · ${reference.rating}") }
                            if (reference.summary.isNotBlank()) item { Text(reference.summary) }
                            if(tv) {
                                items(facts.filter { it.second.isNotBlank() }.chunked(3)) { group ->
                                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                                        group.forEach { (key,value) -> Column(Modifier.weight(1f)) {
                                            Text(key,style=MaterialTheme.typography.labelSmall)
                                            Text(value,style=MaterialTheme.typography.bodyMedium)
                                        } }
                                        repeat(3-group.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                }
                            } else facts.filter { it.second.isNotBlank() }.forEach { (key,value) -> item(key) { Text("$key · $value") } }
                            if (biography.isNotBlank()) item { Text(biography.take(480)) }
                            item { TextButton(onClick = { openTeam(reference.team); close() }) { Text(reference.team) } }
                        }
                        "Statistics" -> {
                            if (reference.rating!=null) item { Column { Text("Match rating · ${reference.rating}"); LinearProgressIndicator(progress = { (reference.rating.toFloat()/10f).coerceIn(0f,1f) }, modifier=Modifier.fillMaxWidth()) } }
                            if (reference.summary.isNotBlank()) item { Text(reference.summary) }
                            if (reference.sport!="football") facts.filter { it.first in setOf("Record","Height","Weight","Reach") && it.second.isNotBlank() }.forEach { (label,value) -> item(label) { Text("$label · $value") } }
                            if (seasonStats.isNotEmpty()) item { Text("Season statistics · SoccersAPI") }
                            items(seasonStats) { Text(it) }
                            if (seasonStats.isEmpty() && reference.rating==null && reference.summary.isBlank() && facts.none { it.first=="Record" && it.second.isNotBlank() }) item { Text("Verified statistics unavailable.") }
                        }
                        "Career" -> {
                            val clubs = profile?.field("strTeam").orEmpty().ifBlank { reference.team }
                            item { TextButton(onClick = { openTeam(clubs); close() }) { Text(clubs) } }
                            if (reference.soccerSeason!=null) items(profile?.rows("career").orEmpty()) { role ->
                                val team = role.child("team").field("name")
                                if (team.isNotBlank()) Text(listOf(team,role.field("start"),role.field("end")).filter(String::isNotBlank).joinToString(" · "))
                            }
                            profile?.field("strFormerTeam").orEmpty().takeIf { it.isNotBlank() }?.let { former -> item { Text("Former team · $former") } }
                            profile?.field("dateSigned").orEmpty().takeIf { it.isNotBlank() }?.let { item { Text("Signed · $it") } }
                        }
                        "Recent matches" -> item { Text("Verified player match history unavailable.") }
                        "Fight history", "Upcoming fights" -> {
                            val now = System.currentTimeMillis()
                            val events = CombatData.cached(ctx).filter { event -> event.kind==reference.sport &&
                                (event.fights.orEmpty().any { it.first.equals(reference.name,true) || it.second.equals(reference.name,true) } || event.home.equals(reference.name,true) || event.away.equals(reference.name,true)) &&
                                (if (tab=="Upcoming fights") event.start>=now else event.start<now) }.sortedBy { it.start }
                            if (events.isEmpty()) item { Text("Verified ${tab.lowercase()} unavailable.") }
                            items(events) { event -> Text(event.title) }
                        }
                        "Biography" -> item { Text(biography.ifBlank { "Verified biography unavailable." }) }
                        else -> item { Text("Verified data unavailable.") }
                    }
                }
            }
        }
    }
}
