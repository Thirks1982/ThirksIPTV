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
    val apiFootballId: Boolean = false
)

@Composable
internal fun AthleteProfile(reference: AthleteReference, close: () -> Unit, openTeam: (String) -> Unit = {}) {
    val ctx = LocalContext.current
    var tab by rememberSaveable(reference.id) { mutableStateOf("Overview") }
    val profile by produceState<JsonObject?>(null, reference.id) {
        value = withContext(Dispatchers.IO) {
            if (reference.apiFootballId) SportsMetadata.player(ctx,PlayerReport(reference.id,reference.team,reference.name,reference.photo,reference.rating,reference.summary))
            else SportsMetadata.playerByTsdbId(ctx,reference.id)
        }
    }
    val portrait = profile?.field("strCutout").orEmpty().ifBlank { profile?.field("strThumb").orEmpty() }.ifBlank { reference.photo }
    val biography = profile?.field("strDescriptionEN").orEmpty()
    val facts = listOf("Nationality" to profile?.field("strNationality").orEmpty(),
        "Born" to profile?.field("dateBorn").orEmpty(), "Position" to profile?.field("strPosition").orEmpty(),
        "Height" to profile?.field("strHeight").orEmpty())
    val tabs = if (reference.sport=="football") listOf("Overview","Statistics","Career","Recent matches","Biography")
        else listOf("Overview","Statistics","Fight history","Upcoming fights","Biography")
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().padding(10.dp), shape = RoundedCornerShape(14.dp), color = Color(0xFF20262C)) {
            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                TextButton(onClick = close) { Text("← Back") }
                Row(Modifier.fillMaxWidth().background(Brush.horizontalGradient(listOf(Color(0xFF30424A),Color(0xFF20262C))),RoundedCornerShape(12.dp)).padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AsyncImage(portrait, reference.name, Modifier.size(96.dp).clip(CircleShape), contentScale = ContentScale.Crop)
                    Column { Text(reference.name,style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
                        Text(reference.team)
                        facts.filter { it.second.isNotBlank() }.take(2).forEach { (key,value) -> Text("$key · $value") }
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    tabs.forEach { name -> FilterChip(tab==name,{tab=name},label={Text(name)}) }
                }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (tab) {
                        "Overview" -> {
                            if (reference.rating!=null) item { Text("Match rating · ${reference.rating}") }
                            if (reference.summary.isNotBlank()) item { Text(reference.summary) }
                            facts.filter { it.second.isNotBlank() }.forEach { (key,value) -> item(key) { Text("$key · $value") } }
                            if (biography.isNotBlank()) item { Text(biography.take(480)) }
                            item { TextButton(onClick = { openTeam(reference.team); close() }) { Text(reference.team) } }
                        }
                        "Statistics" -> {
                            if (reference.rating!=null) item { Column { Text("Match rating · ${reference.rating}"); LinearProgressIndicator(progress = { (reference.rating.toFloat()/10f).coerceIn(0f,1f) }, modifier=Modifier.fillMaxWidth()) } }
                            if (reference.summary.isNotBlank()) item { Text(reference.summary) }
                            if (reference.rating==null && reference.summary.isBlank()) item { Text("Verified statistics unavailable.") }
                        }
                        "Career" -> {
                            val clubs = profile?.field("strTeam").orEmpty().ifBlank { reference.team }
                            item { TextButton(onClick = { openTeam(clubs); close() }) { Text(clubs) } }
                            profile?.field("strFormerTeam").orEmpty().takeIf { it.isNotBlank() }?.let { former -> item { Text("Former team · $former") } }
                            profile?.field("dateSigned").orEmpty().takeIf { it.isNotBlank() }?.let { item { Text("Signed · $it") } }
                        }
                        "Recent matches" -> item { Text("Verified player match history unavailable.") }
                        "Biography" -> item { Text(biography.ifBlank { "Verified biography unavailable." }) }
                        else -> item { Text("Verified data unavailable.") }
                    }
                }
            }
        }
    }
}
