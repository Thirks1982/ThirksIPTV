package com.thirks.iptv

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape

@Composable internal fun PlayerIconCommand(
    icon:ImageVector,label:String,onClick:()->Unit,modifier:Modifier=Modifier,
    selected:Boolean=false,onFocus:(String)->Unit={}
) {
    val tv=isTelevision(LocalContext.current)
    var focused by remember{mutableStateOf(false)}
    val size=if(tv) (34*Theme.tvScale).dp else 48.dp
    Box(modifier.size(size).onFocusChanged {
        focused=it.isFocused
        if(focused)onFocus(label)
    }.compactTvFocus(focused,selected,control=true).clickable(role=Role.Button,onClick=onClick),
        contentAlignment=Alignment.Center) {
        Icon(icon,contentDescription=label,tint=if(selected) Theme.accent else Color.White,modifier=Modifier.size(if(tv) 18.dp else 23.dp))
    }
}

/** Channel browsing alongside the current mini-player surface. */
@Composable internal fun PlayerChannelPicker(
    channels: List<Channel>, playing: Channel, quality: LiveQuality, favourite: (Channel) -> Boolean,
    currentProgramme: (Channel) -> String?, select: (Channel) -> Unit, close: () -> Unit,
    modifier: Modifier = Modifier,
    guide: @Composable (List<Channel>, @Composable () -> Unit) -> Unit
) {
    var mode by remember { mutableStateOf("Groups") }
    var group by remember { mutableStateOf<String?>(null) }
    val groups = remember(channels) { channels.map { it.group }.distinct() }
    var epgGroup by remember { mutableStateOf(playing.group.takeIf { it in groups } ?: groups.firstOrNull()) }
    var epgGroupsOpen by remember { mutableStateOf(false) }
    val epgChannels = remember(channels,epgGroup) { channels.filter { it.group==epgGroup } }
    val epgGroupFocus = remember { FocusRequester() }
    val backToGuideFocus = remember { FocusRequester() }
    var restoreGuideFocus by remember { mutableStateOf(false) }
    val rows = remember(channels,mode,group,favourite) {
        when (mode) {
            "Favourites" -> channels.filter(favourite).distinctBy(quality::key)
            "Groups" -> channels.filter { it.group==group }.distinctBy(quality::key)
            else -> emptyList()
        }
    }
    val state = rememberLazyListState()
    val focus = remember { FocusRequester() }
    Column(modifier.glass(RoundedCornerShape(14.dp),tint=Theme.panel.copy(alpha=1f)).padding(10.dp),
        verticalArrangement=Arrangement.spacedBy(5.dp)) {
        Text("Channel Lists",style=MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
            DetailCommand({mode="EPG";epgGroupsOpen=false},selected=mode=="EPG") { Text("EPG") }
            DetailCommand({mode="Favourites"},selected=mode=="Favourites") { Text("Favourites") }
            DetailCommand({mode="Groups"; group=null},modifier=Modifier.focusRequester(focus),selected=mode=="Groups") { Text("Groups") }
        }
        when {
            mode=="EPG" && epgGroupsOpen -> {
                DetailCommand({
                    epgGroupsOpen=false
                    restoreGuideFocus=true
                },modifier=Modifier.focusRequester(backToGuideFocus)) { Text("Back to EPG") }
                LazyColumn(Modifier.weight(1f)) {
                    items(groups) { name ->
                        PaneItem(epgGroup==name,{
                            epgGroup=name
                            epgGroupsOpen=false
                            restoreGuideFocus=true
                        }) { Text(name.ifBlank{"Uncategorised"}) }
                    }
                    if (groups.isEmpty()) item { Text("No channel groups") }
                }
                LaunchedEffect(Unit) { withFrameNanos {}; runCatching { backToGuideFocus.requestFocus() } }
            }
            mode=="EPG" -> Box(Modifier.weight(1f)) {
                guide(epgChannels) {
                    DetailCommand({epgGroupsOpen=true},modifier=Modifier.focusRequester(epgGroupFocus)) {
                        Text("Groups · "+epgGroup?.ifBlank { "Uncategorised" }.orEmpty(),
                            modifier=Modifier.widthIn(max=170.dp),maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                }
                LaunchedEffect(restoreGuideFocus) {
                    if (restoreGuideFocus) {
                        withFrameNanos {}
                        runCatching { epgGroupFocus.requestFocus() }
                        restoreGuideFocus=false
                    }
                }
            }
            mode=="Groups" && group==null -> LazyColumn(Modifier.weight(1f)) {
                items(groups) { name ->
                    PaneItem(false,{group=name}) { Text(name.ifBlank{"Uncategorised"}) }
                }
                if (groups.isEmpty()) item { Text("No channel groups") }
            }
            else -> {
                group?.takeIf { mode=="Groups" }?.let { name ->
                    Text(name.ifBlank{"Uncategorised"},style=MaterialTheme.typography.labelSmall)
                }
                LazyColumn(Modifier.weight(1f),state=state,verticalArrangement=Arrangement.spacedBy(2.dp)) {
                    items(rows,key=quality::key) { c ->
                        val current = quality.key(c)==quality.key(playing)
                        PaneItem(current,{select(c)}) {
                            ChannelLogo(c,Modifier.size(31.dp))
                            Column(Modifier.weight(1f).padding(start=6.dp)) {
                                Text(LiveIdentity.displayName(c),fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
                                Text(currentProgramme(c).orEmpty().ifBlank{"No guide data"},style=MaterialTheme.typography.labelSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
                            }
                            if (current) Text("Playing",color=Theme.accent,style=MaterialTheme.typography.labelSmall)
                        }
                    }
                    if (rows.isEmpty()) item { Text("No channels") }
                }
            }
        }
        DetailCommand(close) { Text("Close") }
    }
    LaunchedEffect(Unit) { withFrameNanos {}; runCatching { focus.requestFocus() } }
    LaunchedEffect(mode,group) {
        val index = rows.indexOfFirst { quality.key(it)==quality.key(playing) }
        if (rows.isNotEmpty()) state.scrollToItem(index.coerceAtLeast(0))
    }
}
