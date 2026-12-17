package com.thirks.iptv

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

data class UfcBout(
    val first: String, val second: String,
    val firstImage: String?, val secondImage: String?,
    val group: String?, val division: String?, val status: String?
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
internal fun UfcArtwork(event: SportEvent, compact: Boolean = false) {
    val artwork = event.eventArtwork?.takeIf { it.isNotBlank() }
    var failed by remember(artwork) { mutableStateOf(false) }
    if (artwork != null && !failed) {
        AsyncImage(artwork, null, Modifier.fillMaxWidth().height(if (compact) 78.dp else 155.dp)
            .clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Fit, onError = { failed = true })
    } else {
        val main = event.fights?.firstOrNull { bout ->
            fun matches(name: String, opponent: String) =
                name.endsWith(opponent.trim().removeSuffix(" 2"), ignoreCase = true)
            (matches(bout.first, event.home) && matches(bout.second, event.away)) ||
                (matches(bout.first, event.away) && matches(bout.second, event.home))
        }
        val first = main?.firstImage ?: event.homeBadge.takeUnless { event.id.startsWith("ufc-espn:") }
        val second = main?.secondImage ?: event.awayBadge.takeUnless { event.id.startsWith("ufc-espn:") }
        if (!first.isNullOrBlank() || !second.isNullOrBlank()) {
            val size = if (compact) 68 else 94
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                FighterImage(first, size)
                FighterImage(second, size)
            }
        }
    }
}

@Composable
internal fun UfcCardContent(event: SportEvent) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        UfcArtwork(event)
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
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().padding(12.dp), color = Color(0xFF17191D),
            contentColor = Color.White, shape = RoundedCornerShape(18.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth().focusRestorer().focusGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvCommand(onClick = close) { Text("Back") }
                    TvCommand(onClick = find) { Text("Find channels") }
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        UfcCardContent(event)
                    }
                    val fights = event.fights.orEmpty().filterNotNull()
                    if (fights.isNotEmpty()) {
                        val groups = listOf("Main card", "Prelims", "Early prelims", "Fight card")
                        groups.forEach { group ->
                            val rows = fights.filter { (it.group ?: "Fight card") == group }
                            if (rows.isNotEmpty()) {
                                item { Text(group, style = MaterialTheme.typography.titleMedium) }
                                items(rows) { bout ->
                                    var focused by remember { mutableStateOf(false) }
                                    Row(Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
                                        .glass(RoundedCornerShape(10.dp), focused).focusable().padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FighterImage(bout.firstImage, 44)
                                        Column(Modifier.weight(1f)) {
                                            Text("${bout.first} v ${bout.second}", fontWeight = FontWeight.SemiBold)
                                            val meta = listOf(bout.division.orEmpty(), bout.status.orEmpty()).filter { it.isNotBlank() }
                                            if (meta.isNotEmpty()) Text(meta.joinToString(" · "), style = MaterialTheme.typography.labelMedium)
                                        }
                                        FighterImage(bout.secondImage, 44)
                                    }
                                }
                            }
                        }
                    } else if (!event.bouts.isNullOrEmpty()) {
                        item { Text("Fight card", style = MaterialTheme.typography.titleMedium) }
                        items(event.bouts) { line ->
                            var focused by remember { mutableStateOf(false) }
                            Text(line, Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
                                .glass(RoundedCornerShape(10.dp), focused).focusable().padding(8.dp))
                        }
                    } else {
                        item { Text("Individual bouts are unavailable for this event.") }
                    }
                }
            }
        }
    }
}
