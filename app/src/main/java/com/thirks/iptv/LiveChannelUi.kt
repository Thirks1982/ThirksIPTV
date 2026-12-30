package com.thirks.iptv

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Locale

internal enum class LiveChannelPage { Actions, Quality, Merging, MergeTarget }
internal data class LiveChannelMenu(
    val channel: Channel, val page: LiveChannelPage, val fullScreen: Boolean = false,
    val channelGuide: Boolean = false
)

@Composable
internal fun LiveChannelDialog(title: String, onDismiss: () -> Unit,
                               content: @Composable ColumnScope.(Modifier) -> Unit) {
    val firstAction = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss, properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)) {
        Column(Modifier.widthIn(max=620.dp).fillMaxWidth(.94f).heightIn(max = 480.dp)
            .glass(RoundedCornerShape(14.dp), tint = Theme.panel.copy(alpha = 1f)).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = Color.White)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                content(Modifier.focusRequester(firstAction))
            }
            PaneItem(false, onDismiss) { Text("Close") }
        }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            firstAction.requestFocus()
        }
    }
}

@Composable
internal fun RecentLiveGuide(
    channels: List<Channel>, modifier: Modifier, playing: Channel?, quality: LiveQuality,
    sources: (Channel) -> List<Channel>, onSelect: (Channel) -> Unit, onHold: (Channel) -> Unit,
    returnFocus: String?, onFocusRestored: () -> Unit
) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000)
            now = System.currentTimeMillis()
        }
    }
    val schedules=guideWindow(channels,now/60000,sources)
    val listState = rememberLazyListState()
    val rowFocus = remember { FocusRequester() }
    LaunchedEffect(returnFocus) {
        if (returnFocus != null) {
            val index = channels.indexOfFirst { quality.key(it) == returnFocus }
            if (index >= 0) {
                listState.scrollToItem(index)
                withFrameNanos { }
                runCatching { rowFocus.requestFocus() }
            }
            onFocusRestored()
        }
    }
    val time = remember { SimpleDateFormat("HH:mm", Locale.UK) }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val columns = maxWidth >= 520.dp
        Column {
            if (columns && channels.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf("Channel", "Now", "Next").forEach {
                        Text(it, Modifier.weight(1f), color = Color.LightGray, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            LazyColumn(Modifier.weight(1f), state = listState, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(channels, key = quality::key) { c ->
                    val isPlaying = playing?.let(quality::key) == quality.key(c)
                    val source = playing?.takeIf { isPlaying } ?: c
                    val schedule = schedules[c].orEmpty()
                    val current = schedule.firstOrNull { now in it.start until it.stop }
                    val next = schedule.filter { it.start >= (current?.stop ?: now) }.minByOrNull(Prog::start)
                    val focus = if (returnFocus == quality.key(c)) Modifier.focusRequester(rowFocus) else Modifier
                    PaneItem(isPlaying, { onSelect(c) }, focus, onHold = { onHold(c) }) {
                        val identity: @Composable (Modifier) -> Unit = { mod ->
                            Row(mod, horizontalArrangement = Arrangement.spacedBy(7.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                ChannelLogo(c, Modifier.size(32.dp))
                                Column {
                                    Text(LiveIdentity.displayName(c), fontWeight = FontWeight.SemiBold,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(liveQualityLabel(source, quality.result(source), quality.hasCurrentFormat(source)),
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        color = Color.LightGray, style = MaterialTheme.typography.labelSmall)
                                    if (isPlaying) Text("Playing", color = Theme.accent, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                        val programme: @Composable (Prog?, Boolean, Modifier) -> Unit = { p, isCurrent, mod ->
                            Column(mod) {
                                Text(p?.title ?: if (isCurrent) "No current programme" else "No upcoming programme",
                                    style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (p != null) {
                                    val times = time.format(p.start) + "–" + time.format(p.stop)
                                    Text(if (columns) times else (if (isCurrent) "Now · " else "Next · ") + times,
                                        color = Color.LightGray, style = MaterialTheme.typography.labelSmall)
                                    if (isCurrent) LinearProgressIndicator(
                                        progress = { ((now - p.start).toFloat() / (p.stop - p.start)).coerceIn(0f, 1f) },
                                        modifier = Modifier.fillMaxWidth().padding(top = 2.dp).height(2.dp),
                                        color = Theme.accent, trackColor = Color(0x22FFFFFF))
                                }
                            }
                        }
                        if (columns) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                identity(Modifier.weight(1f))
                                programme(current, true, Modifier.weight(1f))
                                programme(next, false, Modifier.weight(1f))
                            }
                        } else {
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                identity(Modifier.fillMaxWidth())
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    programme(current, true, Modifier.weight(1f))
                                    programme(next, false, Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
