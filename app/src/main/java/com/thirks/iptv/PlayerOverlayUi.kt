package com.thirks.iptv

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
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

private enum class PlaybackOptionsSection(val title: String) {
    Playback("Playback"), Channels("Channels"), VpnAndLayout("VPN & layout")
}

@Composable
internal fun PlaybackOptionsRail(
    close: () -> Unit,
    minimise: () -> Unit,
    playback: @Composable ColumnScope.() -> Unit,
    channels: @Composable ColumnScope.() -> Unit,
    vpnAndLayout: @Composable ColumnScope.() -> Unit
) {
    val tv = isTelevision(LocalContext.current)
    val initial = remember { FocusRequester() }
    val latestClose by rememberUpdatedState(close)
    var expanded by remember { mutableStateOf<PlaybackOptionsSection?>(PlaybackOptionsSection.Playback) }
    Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(0f) }
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(9.dp)) {
            val railWidth = (maxWidth * if (tv) .30f else .86f).coerceIn(270.dp,390.dp).coerceAtMost(maxWidth)
            Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { latestClose() } })
            Surface(Modifier.align(Alignment.CenterEnd).width(railWidth).fillMaxHeight(.92f),
                shape=RoundedCornerShape(13.dp),color=Color(0xF20B1829),
                border=androidx.compose.foundation.BorderStroke(1.dp,Color(0x647590A9)),
                contentColor=Color.White) {
                Column(Modifier.padding(horizontal=10.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(5.dp)) {
                    Text("Playback options",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        for (section in PlaybackOptionsSection.entries) {
                            val open = expanded==section
                            PlaybackRailAction(section.title,if (open) "⌃" else "⌄",
                                modifier=if (section==PlaybackOptionsSection.Playback) Modifier.focusRequester(initial) else Modifier,
                                selected=open,onClick={expanded=if(open) null else section})
                            if (open) Column(Modifier.padding(start=6.dp),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                                when (section) {
                                    PlaybackOptionsSection.Playback -> playback()
                                    PlaybackOptionsSection.Channels -> channels()
                                    PlaybackOptionsSection.VpnAndLayout -> vpnAndLayout()
                                }
                            }
                        }
                    }
                    HorizontalDivider(color=Color(0x406F8499))
                    Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                        DetailCommand(minimise,Modifier.weight(1f)) { Text("Minimise") }
                        DetailCommand(close,Modifier.weight(1f)) { Text("Done") }
                    }
                }
            }
        }
        LaunchedEffect(Unit) { withFrameNanos {}; runCatching { initial.requestFocus() } }
    }
}

@Composable
internal fun PlaybackRailAction(
    label: String, value: String? = null, modifier: Modifier = Modifier,
    selected: Boolean? = null, enabled: Boolean = true, onClick: () -> Unit
) {
    DetailCommand(onClick,modifier.fillMaxWidth(),selected,enabled) {
        Text(label,Modifier.weight(1f),maxLines=2,overflow=TextOverflow.Ellipsis,
            color=if (selected==true) Theme.accent else LocalContentColor.current)
        value?.let {
            Spacer(Modifier.width(6.dp))
            Text(it,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
    }
}

/** Channel browsing alongside the current mini-player surface. */
@Composable internal fun PlayerChannelPicker(
    index: LiveChannelIndex, playing: Channel, quality: LiveQuality, initialMode:String,
    sources: (Channel) -> List<Channel>, select: (Channel) -> Unit, close: () -> Unit,
    modifier: Modifier = Modifier,
    guide: @Composable (List<Channel>, @Composable () -> Unit) -> Unit
) {
    var mode by remember { mutableStateOf(initialMode) }
    var group by remember { mutableStateOf<String?>(null) }
    val groups=index.groups
    var epgGroup by remember { mutableStateOf(playing.group.takeIf { it in groups } ?: groups.firstOrNull()) }
    var epgGroupsOpen by remember { mutableStateOf(false) }
    val epgChannels=index.filterGroup(epgGroup)
    val epgGroupFocus = remember { FocusRequester() }
    val backToGuideFocus = remember { FocusRequester() }
    var restoreGuideFocus by remember { mutableStateOf(false) }
    val rows=when(mode) {
        "Favourites" -> index.favourites
        "Groups" -> index.byGroup[group].orEmpty()
        else -> emptyList()
    }
    val state=rememberLazyListState()
    val first by remember { derivedStateOf { state.firstVisibleItemIndex/8*8 } }
    val window=remember(HomeInputKey(rows),first) { channelWindow(rows,first) }
    val schedules=guideWindow(window,Unit,sources)
    val now=guideClock()
    val focus = remember { FocusRequester() }
    Column(modifier.glass(RoundedCornerShape(14.dp),tint=Theme.panel.copy(alpha=1f)).padding(10.dp),
        verticalArrangement=Arrangement.spacedBy(5.dp)) {
        Text("Channel Lists",style=MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
            DetailCommand({mode="EPG";epgGroupsOpen=false},modifier=if(initialMode=="EPG") Modifier.focusRequester(focus) else Modifier,selected=mode=="EPG") { Text("EPG") }
            DetailCommand({mode="Favourites"},selected=mode=="Favourites") { Text("Favourites") }
            DetailCommand({mode="Groups"; group=null},modifier=if(initialMode!="EPG") Modifier.focusRequester(focus) else Modifier,selected=mode=="Groups") { Text("Groups") }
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
                                Text(schedules[c]?.firstOrNull { now in it.start until it.stop }?.title.orEmpty().ifBlank{"No guide data"},style=MaterialTheme.typography.labelSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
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

/** Observe only while a seekable VOD with IntroDB metadata is ready and visible. */
@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun IntroDbCommands(
    transport: PlaybackTransport,
    segments: List<IntroDbSegment>,
    generation: Int,
    modifier: Modifier = Modifier,
    onFocus: () -> Unit,
    onSkip: (IntroDbAction) -> Unit
) {
    val actions by produceState(emptyList<IntroDbAction>(), transport, segments, generation) {
        while (true) {
            value = introDbActions(segments, transport.currentPosition, transport.duration)
            kotlinx.coroutines.delay(150)
        }
    }
    if (actions.isEmpty()) return
    FlowRow(modifier.glass(RoundedCornerShape(10.dp), tint = Theme.base.copy(alpha = .85f)).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        actions.forEach { action ->
            key(action.segment) {
                DetailCommand({ onSkip(action) }, Modifier.onFocusChanged { if (it.isFocused) onFocus() },
                    enabled = action.target != null) {
                    // Keep overlapping opportunities identifiable when they target the same scene.
                    Text(if (action.label == "Skip to post-credit scene" && actions.count { it.label == action.label } > 1)
                        "${action.label} · ${action.segment.kind.name}" else action.label,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
