package com.thirks.iptv

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun CombatProviderFacts(
    title: String, provider: String, source: String?, close: () -> Unit,
    rows: List<String>?, empty: String = "Verified details unavailable."
) {
    val uri = LocalUriHandler.current
    Dialog(onDismissRequest=close) {
        Surface(color=Color(0xff20252b),shape=MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                Text(title,style=MaterialTheme.typography.titleMedium)
                if (source!=null) DetailCommand(onClick={uri.openUri(source)}) { Text("Data from $provider") }
                else Text("Data from $provider",style=MaterialTheme.typography.labelSmall)
                when {
                    rows==null -> Text("Loading…")
                    rows.isEmpty() -> Text(empty)
                    else -> LazyColumn(Modifier.heightIn(max=320.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                        items(rows) { Text(it,style=MaterialTheme.typography.bodySmall) }
                    }
                }
                DetailCommand(onClick=close) { Text("Back") }
            }
        }
    }
}

@Composable
internal fun NativeCombatProfile(provider: String, id: String, name: String, hideScores: Boolean, photo:String?, close: () -> Unit) {
    val ctx = LocalContext.current
    val isWide = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 700
    var history by remember(id) { mutableStateOf(false) }
    val root by produceState<JsonObject?>(null,provider,id,history) {
        value = withContext(Dispatchers.IO) {
            if (provider==BOXER) Boxerbook.fighter(ctx,id,history) else UfCalendar.fighter(ctx,id,history)
        } ?: JsonObject()
    }
    val payload = root?.let { if (provider==BOXER) it else it.child("data") }
    val identity = payload?.field("name").orEmpty()
    val verified = SportIdentity.canonical(identity)==SportIdentity.canonical(name)
    val uri = LocalUriHandler.current
    Dialog(onDismissRequest=close,properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxSize(),color=sportsNight) {
            Column(Modifier.fillMaxSize().padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                DetailCommand(onClick=close) { Text("← Back") }
                AthleteBanner(name,provider,photo,true)
                val source = if (provider==BOXER) root?.field("url")?.let(Boxerbook::sourceLink) else null
                if (source!=null) DetailCommand(onClick={uri.openUri(source)}) { Text("Data from $provider") }
                else Text("Data from $provider",style=MaterialTheme.typography.labelSmall)
                if (!hideScores) DetailCommand(onClick={history=!history}) {
                    Text(if(history) "Overview" else "Career history")
                }
                if (root==null) Text("Loading…") else {
                    val facts = if (history) {
                        val rows = root?.rows(if(provider==BOXER) "bouts" else "data").orEmpty()
                        rows.mapNotNull { bout ->
                            val opponent = bout.field("opponent_name").ifBlank { bout.child("opponent").field("name") }
                            if (opponent.isBlank()) null else listOf(bout.field("date"),opponent,
                                bout.field("result"),bout.field("method")).filter(String::isNotBlank).joinToString(" · ")
                        }
                    } else if (!verified || payload==null) emptyList() else buildList {
                        fun fact(label:String,value:String) { if (value.isNotBlank()) add("$label · $value") }
                        fact("Stance",payload.field("stance"))
                        fact("Nationality",payload.field("nationality").ifBlank { payload.field("country") })
                        fact("Born",payload.field("dob").ifBlank { payload.field("birth_date") })
                        fact("Height",payload.field("height_inches").takeIf(String::isNotBlank)?.let { "$it in" }
                            ?: payload.field("height_cm").takeIf(String::isNotBlank)?.let { "$it cm" }.orEmpty())
                        fact("Reach",payload.field("reach_inches").takeIf(String::isNotBlank)?.let { "$it in" }
                            ?: payload.field("reach_cm").takeIf(String::isNotBlank)?.let { "$it cm" }.orEmpty())
                        if (!hideScores && provider==BOXER) {
                            val record = payload.child("record")
                            val counts = listOf("w","l","d").map { record.field(it).toIntOrNull() }
                            if (counts.none { it==null }) fact("Record",counts.joinToString("–"))
                        }
                        if (!hideScores && provider==UFCAL) {
                            payload.child("records").entrySet().forEach { (scope,value) ->
                                if (value.isJsonObject) fact(scope.replace('_',' '),value.asJsonObject.field("value"))
                            }
                            val stats = payload.child("stats")
                            fact("Significant strikes landed per minute",stats.field("slpm"))
                            fact("Takedowns per 15 minutes",stats.field("td_avg"))
                        }
                    }
                    if (facts.isEmpty()) Text("Verified details unavailable.")
                    else LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                        items(facts.chunked(if(history || !isWide) 1 else 3)) { group ->
                            Row(Modifier.fillMaxWidth()) {
                                group.forEach { fact -> Column(Modifier.weight(1f)) {
                                    if(history) Text(fact) else {
                                        Text(fact.substringBefore(" · "),color=sportsIce)
                                        Text(fact.substringAfter(" · "),style=MaterialTheme.typography.headlineSmall)
                                    }
                                } }
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun ufcFactRows(root: JsonObject, section: String, bout: UfcBout): List<String> = when(section) {
    "stats","rounds" -> root.rows("data").mapNotNull { row ->
        val side = when (row.field("corner").ifBlank { row.field("fighter_position") }.lowercase()) {
            "a","red","1" -> bout.first
            "b","blue","2" -> bout.second
            else -> row.field("fighter_id").takeIf(String::isNotBlank)?.let { "Fighter $it" }.orEmpty()
        }
        val fields = listOf("round_number" to "Round","sig_strikes_landed" to "Significant strikes",
            "takedowns_landed" to "Takedowns","control_time_sec" to "Control in seconds").mapNotNull { (key,label) ->
            row.field(key).takeIf(String::isNotBlank)?.let { "$label $it" }
        }
        if (fields.isEmpty()) null else (listOf(side)+fields).filter(String::isNotBlank).joinToString(" · ")
    }
    "scorecards" -> root.child("data").rows("cards").mapNotNull { judge ->
        val name = judge.field("judge_name")
        if (name.isBlank()) null else {
            val total = listOf(judge.field("total_a"),judge.field("total_b"))
            val rounds = judge.rows("rounds").mapNotNull { score ->
                if (listOf("round","a","b").any { score.field(it).isBlank() }) null
                else "R${score.field("round")} ${score.field("a")}–${score.field("b")}"
            }
            listOfNotNull(name,total.takeIf { it.none(String::isBlank) }?.joinToString("–")) .plus(rounds).joinToString(" · ")
        }
    }
    "compare" -> listOf("a","b").mapNotNull { key ->
        val data = root.child(key)
        val name = data.field("name")
        val record = data.child("records").child("pro_mma").field("value")
        if (name.isBlank()) null else listOf(name,record,data.field("height_inches").takeIf(String::isNotBlank)?.let { "Height $it in" }.orEmpty(),
            data.field("reach_inches").takeIf(String::isNotBlank)?.let { "Reach $it in" }.orEmpty())
            .filter(String::isNotBlank).joinToString(" · ")
    }
    else -> emptyList()
}

@Composable
internal fun CombatRankings(boxing: Boolean) {
    val ctx = LocalContext.current
    val uri = LocalUriHandler.current
    var publisher by remember(boxing) { mutableStateOf(if (boxing) "wbc" else "ufc") }
    val root by produceState<JsonObject?>(null,boxing,publisher) {
        value = withContext(Dispatchers.IO) {
            if (boxing) Boxerbook.rankings(ctx,publisher) else UfCalendar.rankings(ctx)
        }
    }
    if (boxing) Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        for (body in listOf("wbc","wba","ibf","wbo"))
            FilterChip(body==publisher,{publisher=body},label={Text(body.uppercase())})
    }
    val rows = if (boxing) root?.rows("items").orEmpty()
    else root?.rows("divisions").orEmpty().flatMap { division ->
        division.rows("entries").map { entry -> entry.deepCopy().apply {
            val label = division.child("division").field("name").ifBlank { division.field("division") }
            addProperty("displayDivision",label)
        } }
    }
    if (boxing) root?.field("url")?.let(Boxerbook::sourceLink)?.let { url ->
        DetailCommand(onClick={uri.openUri(url)}) { Text("Heavyweight rankings · Data from Boxerbook") }
    } else Text("Official UFC rankings snapshot · UFCalendar")
    for (row in rows.take(70)) {
        val name = row.field("name").ifBlank { row.child("boxer").field("name") }.ifBlank { row.child("fighter").field("name") }
        if (name.isNotBlank()) {
            val rank = row.field("champion_flag").ifBlank {
                if (row.field("is_champion")=="true") "Champion" else row.field("rank").ifBlank { row.field("position") }
            }
            Text(listOf(row.field("displayDivision"),rank,name).filter(String::isNotBlank).joinToString(" · "))
        }
    }
    if (rows.isEmpty()) Text("Verified rankings unavailable.")
}
