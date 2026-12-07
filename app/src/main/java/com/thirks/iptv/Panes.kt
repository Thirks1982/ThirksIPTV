package com.thirks.iptv

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale

private val muted = Color(0xFF9FB4CA)
private val blue = Color(0xFF38BDF8)

/** One selectable row in a list pane. Glass, with a bright focus ring for the remote. */
@Composable fun PaneItem(selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Row(modifier.fillMaxWidth().padding(vertical = 2.dp).onFocusChanged { focused = it.isFocused }
        .glass(RoundedCornerShape(14.dp), focused, if (selected) Color(0x4438BDF8) else Color.Transparent)
        .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, content = content)
}

/** Live TV for big screens: groups down the left, channels shown straight away on the right. */
@Composable fun LivePanes(channels: List<Channel>, fav: Set<String>, playing: Channel?, onPlay: (Channel) -> Unit, top: @Composable () -> Unit) {
    var sel by remember { mutableStateOf<String?>(null) }   // null = all channels, "★" = favourites
    val groups = remember(channels) { val present = channels.map { it.group }.toSet(); Store.allGroups("live").filter { it in present } }
    val counts = remember(channels) { channels.groupingBy { it.group }.eachCount() }
    var rev by remember { mutableStateOf(0) }
    val hm = remember { SimpleDateFormat("HH:mm", Locale.UK) }
    LaunchedEffect(playing?.streamId) { val c = playing; if (c != null && c.type == "live" && Epg.now(c) == null && withContext(Dispatchers.IO) { Epg.fetchShort(c) }) rev++ }
    val shown = remember(channels, sel, fav, rev) { when (sel) { null -> channels; "★" -> channels.filter { it.name in fav }; else -> channels.filter { it.group == sel } } }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        top()
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LazyColumn(Modifier.width(210.dp).fillMaxHeight()) {
                item { PaneItem(sel == null, { sel = null }) { Text("All channels", Modifier.weight(1f), color = Color.White); Text("${channels.size}", color = muted, style = MaterialTheme.typography.labelSmall) } }
                item { PaneItem(sel == "★", { sel = "★" }) { Text("★ Favourites", Modifier.weight(1f), color = Color.White) } }
                items(groups) { g ->
                    PaneItem(sel == g, { sel = g }) {
                        Text(g.ifBlank { "Uncategorised" }, Modifier.weight(1f), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${counts[g] ?: 0}", color = muted, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            LazyColumn(Modifier.weight(1f).fillMaxHeight()) {
                if (shown.isEmpty()) item { Text(if (sel == "★") "No favourite channels yet. Favourite a channel from the player." else "No channels here. Check group visibility in Manage groups.", color = muted) }
                items(shown) { c ->
                    PaneItem(playing?.type == "live" && playing.streamId == c.streamId, { onPlay(c) }) {
                        if (c.logo.startsWith("http")) AsyncImage(model = c.logo, contentDescription = null, modifier = Modifier.size(40.dp).padding(end = 10.dp), contentScale = ContentScale.Fit)
                        Column(Modifier.weight(1f)) {
                            Text(c.name, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val nowP = Epg.now(c); val nextP = Epg.next(c)
                            if (nowP == null) Text("No guide data", color = muted, style = MaterialTheme.typography.labelSmall)
                            else {
                                Text("${hm.format(nowP.start)}–${hm.format(nowP.stop)}  ${nowP.title}", color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                                LinearProgressIndicator(progress = { ((System.currentTimeMillis() - nowP.start).toFloat() / (nowP.stop - nowP.start)).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp).height(3.dp), color = blue, trackColor = Color(0x22FFFFFF))
                                if (nextP != null) Text("Next ${hm.format(nextP.start)}  ${nextP.title}", color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                            }
                            if (playing?.type == "live" && playing.streamId == c.streamId)
                                Epg.forChannel(c).filter { it.start > System.currentTimeMillis() }.drop(1).take(5).forEach {
                                    Text("${hm.format(it.start)}  ${it.title}", color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall) }
                        }
                        if (c.archiveDays > 0) Text("⟲ ${c.archiveDays}d", color = blue, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

/** Catch-up: pick a channel that keeps an archive, then pick a programme that has already aired. */
@Composable fun CatchUpScreen(channels: List<Channel>, onPlay: (Channel) -> Unit) {
    val arch = remember(channels) { channels.filter { it.archiveDays > 0 } }
    var sel by remember { mutableStateOf<Channel?>(null) }
    val fmt = remember { SimpleDateFormat("EEE d MMM · HH:mm", Locale.UK) }
    val past = remember(sel) {
        val c = sel; val now = System.currentTimeMillis()
        if (c == null) emptyList() else Epg.forChannel(c).filter { it.stop < now && it.start > now - c.archiveDays * 86400000L }.sortedByDescending { it.start }
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Catch-up", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color.White)
        Text("Rewatch programmes that have already aired. Pick a channel that keeps an archive, then a programme. How far back you can go depends on your provider, and the programme list comes from your guide (up to 3 days kept).", color = muted, style = MaterialTheme.typography.bodySmall)
        if (arch.isEmpty()) Text("None of your visible channels report catch-up.", color = muted)
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LazyColumn(Modifier.weight(1f).fillMaxHeight()) {
                items(arch) { c -> PaneItem(sel?.streamId == c.streamId, { sel = c }) {
                    Text(c.name, Modifier.weight(1f), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${c.archiveDays}d", color = blue, style = MaterialTheme.typography.labelSmall) } }
            }
            LazyColumn(Modifier.weight(1f).fillMaxHeight()) {
                val c = sel
                if (c == null) item { Text("Select a channel", color = muted) }
                else if (past.isEmpty()) item { Text("No past programmes in your guide for this channel. Refresh the guide in Live TV.", color = muted) }
                items(past) { g -> PaneItem(false, { Store.client()?.let { x -> sel?.let { ch -> onPlay(ch.copy(url = x.catchupUrl(ch.streamId, g.start, (g.stop - g.start) / 60000))) } } }) {
                    Column(Modifier.weight(1f)) {
                        Text(g.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(fmt.format(g.start), color = muted, style = MaterialTheme.typography.labelSmall)
                    } } }
            }
        }
    }
}

@Composable private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White); content() }
}
@Composable private fun CardRow(list: List<Channel>, poster: Boolean, width: Int, action: (Channel) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(list) { c -> Box(Modifier.width(width.dp)) { MediaCard(c, poster) { action(c) } } } }
}

/** Home is one vertical list of rows, so the remote can scroll down to every section. */
@Composable fun HomeScreen(count: Int, expiry: String?, recent: List<Channel>, watch: List<Channel>, live: List<Channel>, movies: List<Channel>, series: List<Channel>,
                           onPlay: (Channel) -> Unit, onOpen: (Channel) -> Unit, go: (String) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Box(Modifier.fillMaxWidth().glass(RoundedCornerShape(26.dp), tint = Color(0x2238BDF8)).padding(16.dp)) {
                Column {
                    Text("YOUR ENTERTAINMENT CENTRE", color = blue, style = MaterialTheme.typography.labelSmall)
                    Text("Live. Sport. Cinema.", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color.White)
                    Text("$count items in your library" + (expiry?.let { " · Expires $it" } ?: ""), color = muted)
                    Row { TextButton(onClick = { go("Live TV") }) { Text("Watch live") }; TextButton(onClick = { go("Sports Centre") }) { Text("Sports Centre") }; TextButton(onClick = { go("Movies") }) { Text("Movies") } }
                }
            }
        }
        if (count == 0) item { Tile("Connect your IPTV source") { go("Settings") } }
        if (recent.isNotEmpty()) item { Section("Recently watched") { CardRow(recent, true, 150, onPlay) } }
        if (watch.isNotEmpty()) item { Section("Watchlist") { CardRow(watch, true, 130, onOpen) } }
        if (live.isNotEmpty()) item { Section("Live channels") { CardRow(live.take(40), false, 150, onPlay) } }
        if (movies.isNotEmpty()) item { Section("Movies") { CardRow(movies.take(30), true, 120, onOpen) } }
        if (series.isNotEmpty()) item { Section("Series") { CardRow(series.take(30), true, 120, onOpen) } }
    }
}
