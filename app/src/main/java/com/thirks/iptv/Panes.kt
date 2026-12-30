package com.thirks.iptv

import kotlinx.coroutines.launch

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Locale

private val muted = Color(0xFF9FB4CA)
private val blue: Color get() = Theme.accent

@Composable fun ChannelLogo(c:Channel, modifier:Modifier=Modifier) {
    var loaded by remember(c.logo) { mutableStateOf(false) }
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(Theme.panel.copy(alpha=0.62f)),contentAlignment=Alignment.Center) {
        if(!loaded) Text(LiveIdentity.displayName(c).trim().split(" ").filter{it.isNotBlank()}.take(2).joinToString(""){it.take(1)}.uppercase(Locale.ROOT),color=Theme.accent,fontWeight=FontWeight.Bold,style=MaterialTheme.typography.labelMedium)
        if(c.logo.startsWith("http")) AsyncImage(model=c.logo,contentDescription=null,modifier=Modifier.fillMaxSize().padding(3.dp),contentScale=ContentScale.Fit,onSuccess={loaded=true},onError={loaded=false})
    }
}

/** One selectable row in a list pane. Glass, with a bright focus ring for the remote. */
@Composable fun PaneItem(selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, onHold: (() -> Unit)? = null, content: @Composable RowScope.() -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val tv=isTelevision(LocalContext.current)
    Row(modifier.fillMaxWidth().padding(vertical = if(tv) 1.dp else 2.dp).onFocusChanged { focused = it.isFocused }
        .then(when {
            tv -> Modifier.compactTvFocus(focused, selected, quiet = true)
            focused || selected -> Modifier.glass(RoundedCornerShape(14.dp),focused,if(selected) Theme.accent.copy(alpha=0.14f) else Color.Transparent)
            else -> Modifier.clip(RoundedCornerShape(14.dp)).background(Color(0x08FFFFFF))
        })
        .then(if (onHold == null) Modifier.clickable(onClick = onClick) else Modifier.selectWithHold(onClick, "Channel options", onHold)).padding(horizontal = if(tv) 8.dp else 12.dp, vertical = if(tv) Theme.tvRowPadding.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically, content = content)
}

/**
 * Live TV: groups, then channels, then that channel's guide, then full screen.
 * Phones step through these one at a time. Big screens show all three side by side.
 * Programmes that already aired play from the provider's archive when the channel has one, so no separate catch-up screen is needed.
 */
@Composable internal fun LiveBrowser(channels: List<Channel>, isFavourite: (Channel) -> Boolean, revision: Int, wide: Boolean,
                            grp: String?, setGrp: (String?) -> Unit, chan: Channel?, setChan: (Channel?) -> Unit,
                            onOpen: (Channel) -> Unit, onCatchUp: (Channel, Prog) -> Unit,
                            onFav: (Channel) -> Unit, onChannelSelect: (Channel) -> Unit, onChannelActions: (Channel) -> Unit, onClosePreview: () -> Unit, previewPlaying: Boolean, onTogglePreview: () -> Unit, preview: @Composable (Modifier) -> Unit, channelKey: (Channel) -> String, programmes: (Channel) -> List<Prog>,
                            qualitySources: (Channel) -> List<Channel>, qualityResult: (Channel) -> LiveQuality.Result?, isPlayingSource: (Channel) -> Boolean,
                            returnFocus: String?, onFocusRestored: () -> Unit,
                            previewAlert: @Composable () -> Unit, previewCommands: @Composable RowScope.() -> Unit, top: @Composable () -> Unit) {
    val tv=isTelevision(LocalContext.current)
    // grp: null = not chosen yet, "*" = all, "★" = favourites. Hoisted to MainActivity so exiting full-screen playback can reset it to Groups.
    var q by rememberSaveable { mutableStateOf("") }
    val hm = remember { SimpleDateFormat("HH:mm", Locale.UK) }
    val dm = remember { SimpleDateFormat("EEE HH:mm", Locale.UK) }
    val groups = remember(channels) { val present = channels.map { it.group }.toSet(); Store.allGroups("live").filter { it in present } }
    val counts = remember(channels) { channels.groupingBy { it.group }.eachCount() }
    val effective = if (wide) (grp ?: "*") else grp
    val list = remember(channels, effective, q, revision) {
        if (q.isNotBlank()) channels.filter { it.name.contains(q, true) || LiveIdentity.displayName(it).contains(q, true) }.distinctBy(channelKey)
        else when (effective) { null -> emptyList(); "*" -> channels.distinctBy(channelKey); "★" -> channels.filter { isFavourite(it) }.distinctBy(channelKey); else -> channels.filter { it.group == effective } }
    }
    fun nowFor(c: Channel) = System.currentTimeMillis().let { now -> programmes(c).firstOrNull { it.start <= now && now < it.stop } }
    val title = when (effective) { "*" -> "All channels"; "★" -> "Favourites"; null -> ""; else -> (effective ?: "").ifBlank { "Uncategorised" } }
    BackHandler(enabled = !wide && (chan != null || grp != null || q.isNotBlank())) { if (chan != null) setChan(null) else { setGrp(null); q = "" } }
    val selectedFocus = remember { FocusRequester() }
    val channelState = rememberLazyListState()
    val focusedKey = returnFocus ?: chan?.let(channelKey)?.takeIf { wide }
    LaunchedEffect(wide, returnFocus) {
        if (focusedKey != null) {
            val index = list.indexOfFirst { channelKey(it) == focusedKey }
            if (index >= 0) {
                channelState.scrollToItem(index)
                withFrameNanos { }
                runCatching { selectedFocus.requestFocus() }
            }
        }
        if (returnFocus != null) onFocusRestored()
    }
    @Composable fun GroupList(mod: Modifier) {
        LazyColumn(mod) {
            item { PaneItem(effective == "*", { setGrp("*"); setChan(null) }, Modifier) { Text("All channels", Modifier.weight(1f), color = Color.White); Text("${channels.size}", color = muted, style = MaterialTheme.typography.labelSmall) } }
            item { PaneItem(effective == "★", { setGrp("★"); setChan(null) }) { Text("★ Favourites", Modifier.weight(1f), color = Color.White) } }
            items(groups,key={it},contentType={"group"}) { g ->
                PaneItem(effective == g, { setGrp(g); setChan(null) }, Modifier) {
                    Text(g.ifBlank { "Uncategorised" }, Modifier.weight(1f), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${counts[g] ?: 0}", color = muted, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
    @Composable fun ChannelList(mod: Modifier) {
        LazyColumn(mod, state = channelState) {
            if (list.isEmpty()) item { Text(if (effective == "★") "No favourite channels yet. Open a channel and tap Favourite." else "No channels here. Check group visibility in Manage groups.", color = muted) }
            items(list, key = channelKey, contentType={"channel"}) { c ->
                val sources = qualitySources(c)
                val preferred = sources.firstOrNull()
                val result = preferred?.let(qualityResult)
                PaneItem(chan?.let(channelKey) == channelKey(c), { onChannelSelect(c) },
                    if (focusedKey == channelKey(c)) Modifier.focusRequester(selectedFocus) else Modifier,
                    onHold = { onChannelActions(c) }) {
                    ChannelLogo(c,Modifier.size(if(tv) Theme.tvLogoSize.dp else 40.dp)); Spacer(Modifier.width(if(tv) 6.dp else 8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(LiveIdentity.displayName(c), color = Color.White, fontWeight = if(tv) FontWeight.Medium else FontWeight.SemiBold, style=MaterialTheme.typography.bodyLarge,maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val resolution = preferred?.let { liveQualityLabel(it, result, isPlayingSource(it)) }
                            ?: "Quality unknown"
                        Text("$resolution · ${sources.size} ${if (sources.size == 1) "source" else "sources"}",
                            color = muted, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val nowP = nowFor(c)
                        if (nowP == null) Text("No guide data", color = muted, style = MaterialTheme.typography.labelSmall)
                        else {
                            Text("${hm.format(nowP.start)}–${hm.format(nowP.stop)}  ${nowP.title}", color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                            if(!tv || Theme.tvDensity=="Large") LinearProgressIndicator(progress = { ((System.currentTimeMillis() - nowP.start).toFloat() / (nowP.stop - nowP.start).coerceAtLeast(1L)).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp).height(3.dp), color = blue, trackColor = Color(0x22FFFFFF))
                        }
                    }
                    if (result.hasRecentFailure()) Text("!", Modifier.padding(horizontal = 6.dp).semantics {
                        contentDescription = "Recent playback failure on the default source"
                    }, color = Color(0xFFFFB490), fontWeight = FontWeight.Bold)
                    if (c.archiveDays > 0) Text("⟲ ${c.archiveDays}d", color = blue, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
    @Composable fun GuidePane(c: Channel, mod: Modifier) {
        val now = System.currentTimeMillis(); val progs = programmes(c)
        val nowP = progs.firstOrNull { it.start <= now && now < it.stop }
        val later = progs.filter { it.start >= now }.take(10)
        val earlier = if (c.archiveDays > 0) progs.filter { it.stop <= now && it.start > now - 24 * 3600000L }.takeLast(10).reversed() else emptyList()
        LazyColumn(mod, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ChannelLogo(c,Modifier.size(48.dp)); Spacer(Modifier.width(8.dp))
                    Column { Text(LiveIdentity.displayName(c), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White); Text(c.group.ifBlank { "Uncategorised" }, color = muted, style = MaterialTheme.typography.labelSmall) }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onOpen(c) }) { Text("▶ Watch full screen") }
                    OutlinedButton(onClick = { onFav(c) }) { Text(if (isFavourite(c)) "★ Favourite" else "☆ Favourite") }
                }
            }
            if (nowP == null && later.isEmpty()) item { Text("No guide data for this channel yet. Refresh the guide under Live TV > Guide.", color = muted) }
            if (nowP != null) {
                item { Text("ON NOW", color = blue, style = MaterialTheme.typography.labelSmall) }
                item {
                    PaneItem(true, { onOpen(c) }) {
                        Column(Modifier.weight(1f)) {
                            Text("${hm.format(nowP.start)}–${hm.format(nowP.stop)}  ${nowP.title}", color = Color.White, fontWeight = FontWeight.SemiBold)
                            LinearProgressIndicator(progress = { ((now - nowP.start).toFloat() / (nowP.stop - nowP.start)).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).height(3.dp), color = blue, trackColor = Color(0x22FFFFFF))
                            if (nowP.desc.isNotBlank()) Text(nowP.desc, color = muted, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if (later.isNotEmpty()) {
                item { Text("COMING UP", color = blue, style = MaterialTheme.typography.labelSmall) }
                items(later) { g -> PaneItem(false, { onOpen(c) }) { Column(Modifier.weight(1f)) {
                    Text("${hm.format(g.start)}  ${g.title}", color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (g.desc.isNotBlank()) Text(g.desc, color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall) } } }
            }
            if (earlier.isNotEmpty()) {
                item { Text("EARLIER · WATCH FROM THE START", color = blue, style = MaterialTheme.typography.labelSmall) }
                items(earlier) { g -> PaneItem(false, { onCatchUp(c, g) }) { Text("${dm.format(g.start)}  ${g.title}", Modifier.weight(1f), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis); Text("▶", color = blue) } }
            }
        }
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (wide || (grp == null && chan == null)) top()
        if (wide) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(if(tv) 0.85f else 0.75f).fillMaxHeight()) {
                    Text("CATEGORIES", color = blue, style = MaterialTheme.typography.labelMedium)
                    GroupList(Modifier.weight(1f))
                }
                Column(Modifier.weight(if(tv) 1.5f else 1.2f).fillMaxHeight()) {
                    ProviderField(q, { q = it }, "Search channels",compact=tv)
                    Text("$title · ${list.size}", color = blue, style = MaterialTheme.typography.labelMedium)
                    ChannelList(Modifier.weight(1f))
                }
                Column(Modifier.weight(if(tv) 1.35f else 1.65f).fillMaxHeight(),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    if(tv) Box(Modifier.fillMaxWidth().aspectRatio(16f/9f).clip(RoundedCornerShape(10.dp)).background(Color(0xAA000000))) { preview(Modifier.matchParentSize()) }
                    else preview(Modifier.weight(1f).fillMaxWidth())
                    previewAlert()
                    Row(Modifier.horizontalScroll(rememberScrollState()), content = previewCommands)
                    chan?.let { c ->
                        Text(LiveIdentity.displayName(c), color = Color.White, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        nowFor(c)?.let { g ->
                            Text(g.title, color = blue, fontWeight = FontWeight.SemiBold)
                            if (g.desc.isNotBlank()) Text(g.desc, color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)) { RemoteButton(onClick={onOpen(c)}) { Text("Full screen") }; RemoteButton(onClick=onTogglePreview) { Text(if(previewPlaying) "Pause" else "Play") }; RemoteButton(onClick=onClosePreview) { Text("Close") } }; TextButton(onClick={onFav(c)}) { Text(if(isFavourite(c)) "★ Favourite" else "☆ Favourite") }
                    }
                }
            }
            if(!tv || Theme.tvDensity=="Large") chan?.let { c ->
                Text("NOW & NEXT · ${LiveIdentity.displayName(c)}", color = blue, style = MaterialTheme.typography.labelMedium)
                val upcoming = programmes(c).filter { it.stop > System.currentTimeMillis() }.take(6)
                if (upcoming.isEmpty()) Text("No guide data", color = muted)
                else LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(upcoming) { g ->
                        Column(Modifier.width(155.dp).glass(RoundedCornerShape(8.dp), tint = if (g.start <= System.currentTimeMillis()) Theme.accent.copy(alpha=0.25f) else Color.Transparent).padding(8.dp)) {
                            Text("${hm.format(g.start)}–${hm.format(g.stop)}", color = muted, style = MaterialTheme.typography.labelSmall)
                            Text(g.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        } else if (chan != null) {
            Column(Modifier.fillMaxSize()) { TextButton(onClick = { setChan(null) }) { Text("‹ Channels") }; GuidePane(chan, Modifier.weight(1f)) }
        } else Column(Modifier.fillMaxSize()) {
            // Keep the editor at the same composition position as results change.
            ProviderField(q, { q = it }, "Search channels")
            if (effective != null || q.isNotBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically) { TextButton(onClick = { setGrp(null); q = "" }) { Text("‹ Groups") }; Text(if (q.isNotBlank()) "Search results" else title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White) }
                ChannelList(Modifier.weight(1f))
            } else {
                Text("Choose a group", color = muted, style = MaterialTheme.typography.labelMedium)
                GroupList(Modifier.weight(1f))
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
                    Text(LiveIdentity.displayName(c), Modifier.weight(1f), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    val compact=compactHomeTv()
    Column(verticalArrangement = Arrangement.spacedBy(if(compact) 3.dp else 8.dp)) {
        Text(title, modifier=Modifier.padding(start=4.dp), style = if(compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold, color = Color.White)
        content()
    }
}
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable internal fun Modifier.homeActions(item:Channel, continuing:Boolean=false, notInterested:(()->Unit)?=null, open:()->Unit):Modifier {
    if (notInterested==null && !continuing && item.type!="movie") return clickable(onClick=open)
    var menu by remember(item) { mutableStateOf(false) }
    if (menu) AlertDialog(
        onDismissRequest={menu=false},
        title={Text(cleanPosterTitle(item.name),maxLines=2,overflow=TextOverflow.Ellipsis)},
        text={
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                if (notInterested != null) {
                    val show = item.type=="series" || item.type=="stremio" && item.group=="series"
                    Tile(if (show) "Not interested · Hide entire show" else "Not interested · Hide movie") {
                        menu=false
                        notInterested()
                    }
                }
                if (continuing) Tile("Remove from Continue watching") {
                    menu=false
                    Library.hideFromContinue(item)
                }
                if (item.type=="movie") {
                    val watched=Library.isWatched(item)
                    Tile(if(watched) "Mark as unwatched" else "Already watched") {
                        menu=false
                        Library.setWatched(item,!watched)
                    }
                }
            }
        }, confirmButton={TextButton(onClick={menu=false}) { Text("Cancel") }}
    )
    return selectWithHold(open, "More options", { menu = true })
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
internal fun Modifier.selectWithHold(open: () -> Unit, holdLabel: String, hold: () -> Unit): Modifier =
    onPreviewKeyEvent { event ->
        // Resolve on release so the key cannot also activate an action in the dialog.
        val key = event.nativeKeyEvent
        when (key.keyCode) {
            android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER,
            android.view.KeyEvent.KEYCODE_NUMPAD_ENTER, android.view.KeyEvent.KEYCODE_BUTTON_A -> {
                if (key.action == android.view.KeyEvent.ACTION_UP && !key.isCanceled) {
                    if (key.eventTime - key.downTime >= android.view.ViewConfiguration.getLongPressTimeout()) hold()
                    else open()
                }
                true
            }
            else -> false
        }
    }.combinedClickable(onClick = open, onLongClickLabel = holdLabel, onLongClick = hold)

// Stable across insertions. Providers may reuse an ID for several variants.
internal fun homeCardKeys(cards:List<Channel>):List<String> {
    val counts=HashMap<String,Int>()
    return cards.map { card ->
        val id=Library.id(card)
        val occurrence=counts[id] ?: 0
        counts[id]=occurrence+1
        "$occurrence:$id"
    }
}

@Composable private fun CardRow(list: List<Channel>, poster: Boolean, width: Int, action: (Channel) -> Unit, focus: (Channel) -> Unit) {
    val compact=compactHomeTv()
    val keys=remember(list) { homeCardKeys(list) }
    LazyRow(state = homeRowState(), contentPadding = PaddingValues(horizontal = if(compact) 2.dp else 4.dp),
        horizontalArrangement = Arrangement.spacedBy(if(compact) CompactTvLayout.gap else 8.dp)) {
        itemsIndexed(list,key={ i,_ -> keys[i] }, contentType = { _,_ -> if (poster) "poster" else "live" }) { i,c ->
            Box(Modifier.width(if(compact && poster) homeTvPosterWidth else if(compact && !poster) homeTvLandscapeWidth else (width * LocalHomeSize.current.scale).dp)) {
                MediaCard(c, poster, onFocused = focus, home = true, modifier = homeFocus(keys[i]),compactCatalogue=compact) { action(c) }
            }
        }
    }
}

@Composable private fun HomeRowPlaceholder(poster: Boolean) {
    val compact = compactHomeTv()
    val width = if (compact) {
        if (poster) homeTvPosterWidth else homeTvLandscapeWidth
    } else ((if (poster) 146 else 170) * LocalHomeSize.current.scale).dp
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(2) {
            if(compact && poster) Column(Modifier.width(width).padding(5.dp)) {
                Box(Modifier.fillMaxWidth().aspectRatio(2f/3f).background(Theme.panel,RoundedCornerShape(10.dp)))
                Text(" ",style=MaterialTheme.typography.labelLarge,minLines=2,modifier=Modifier.padding(top=3.dp))
                Text(" ",style=MaterialTheme.typography.labelSmall,minLines=2)
            } else Column(Modifier.width(width).padding(3.dp).clip(RoundedCornerShape(12.dp))
                .background(homeGlass).padding(6.dp)) {
                Box(Modifier.fillMaxWidth().then(if (poster) Modifier.aspectRatio(2f / 3f) else Modifier.height(48.dp))
                    .clip(RoundedCornerShape(10.dp)).background(Theme.panel))
                Text(" ", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
                Text(" ", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable private fun ContinueRow(list: List<WatchProgress>, series:List<Channel>, wide:Boolean, active:Boolean, action: (Channel) -> Unit, focus: (Channel) -> Unit) {
    val compact=compactHomeTv()
    val parents=remember(list,series) { val ids=list.mapNotNull{it.item.seriesId.takeIf{v->v.isNotBlank()}}.toSet();series.filter{it.seriesId in ids}.associateBy{it.seriesId} }
    HomeShelf { cardWidth ->
        LazyRow(state = homeRowState(), contentPadding = PaddingValues(if(compact) 2.dp else 4.dp), horizontalArrangement = Arrangement.spacedBy(if(compact) CompactTvLayout.gap else 12.dp)) {
            items(list, key = { Library.id(it.item) },contentType={"progress"}) { w ->
                var focused by remember { mutableStateOf(false) }
                val shape = RoundedCornerShape(12.dp)
                Column(Modifier.width(if(compact) cardWidth else (if (wide) 252.dp else 208.dp)*LocalHomeSize.current.scale)
                    .then(homeFocus(Library.id(w.item))).onFocusChanged {
                        focused = it.isFocused
                        if (focused) focus(w.item)
                    }.then(if(compact) Modifier.compactTvFocus(focused,quiet=true)
                        else Modifier.focusLift(wide && focused).clip(shape)
                            .border(if (focused) 3.dp else 1.dp, if (focused) Color.White else Color(0x24FFFFFF), shape))
                    .homeActions(w.item, continuing = true) { action(w.item) }) {
                    val parent=parents[w.item.seriesId]
                    val source = Store.state.xtream
                    val key = remember(w.item, source, parent, Ratings.tmdbKey) {
                        "backdrop:" + homeArtKey(w.item) + if (parent == null) "" else ":${parent.name}"
                    }
                    val art = rememberHomeArt(key, active) {
                        Ratings.CinematicArt(backdrop = when {
                            w.item.type=="movie" -> homeMovieBackdrop(w.item, source).ifBlank { Ratings.backdrop(w.item.name) }
                            parent!=null -> Ratings.backdrop(parent.name,true)
                            w.item.type=="addon" && w.item.streamId.startsWith("movie:") -> Ratings.backdrop(w.item.name)
                            w.item.type=="addon" && w.item.streamId.startsWith("series:") -> Ratings.backdrop(w.item.name.substringBefore(" S"),true)
                            else -> ""
                        })
                    }.backdrop
                    val url = art.ifBlank { w.item.logo.ifBlank { parent?.logo.orEmpty() } }
                    Box(Modifier.fillMaxWidth().aspectRatio(if (compact) 2.55f else 16f / 9f).background(if (compact) Color.Transparent else homeGlass)) {
                        HomeCardArtwork(url, Modifier.matchParentSize(), ContentScale.Crop, backdropWidth = 780)
                        Box(Modifier.matchParentSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(
                            listOf(Color.Transparent, Color(0x42191920), Color(0xF0191920)))))
                        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(if(compact) 6.dp else 12.dp),
                            verticalArrangement = Arrangement.spacedBy(if(compact) 3.dp else 5.dp)) {
                            Text(cleanPosterTitle(w.item.name), color = Color.White, maxLines = 2,
                                style=if(compact) MaterialTheme.typography.labelLarge else LocalTextStyle.current,
                                overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                            if (!compact || w.dur > 0) Text("${fmtTime((w.dur - w.pos).coerceAtLeast(0L))} remaining",
                                color = homeMuted, style = MaterialTheme.typography.labelSmall)
                            if (!compact || w.dur > 0) HomeProgress({ (w.pos.toFloat() / w.dur.coerceAtLeast(1L)).coerceIn(0f, 1f) })
                        }
                    }
                }
            }
        }
    }
}

/** Home is one vertical list of rows, so the remote can scroll down to every section. */
private data class HomeContent(
    val movies:List<Pair<Channel,Ratings.TrendingTitle>> = emptyList(),
    val series:List<Pair<Channel,Ratings.TrendingTitle>> = emptyList(),
    val added:List<Channel> = emptyList(),
    val featured:List<Triple<Channel,String,String>> = emptyList(),
    val movieCards:List<Channel> = emptyList()
)
// Reuse the derived colour without retaining another bitmap.
private val accentColors by lazy { android.util.LruCache<String, Color>(32) }
internal fun trimHomeCache() { accentColors.evictAll(); HomeCache.trim(); trimHomeArtwork() }
private object HomeCache {
    fun trim() { movieSource=null; seriesSource=null; cached=null }
    private var movieSource:java.lang.ref.WeakReference<List<Channel>>?=null
    private var seriesSource:java.lang.ref.WeakReference<List<Channel>>?=null
    private var cached:HomeContent?=null
    private var metadataKey = ""
    private var watchedMovies = emptySet<String>()
    fun find(movies:List<Channel>,series:List<Channel>,key:String,watched:Set<String>):HomeContent? =
        cached?.takeIf { metadataKey == key && watchedMovies == watched && movieSource?.get() === movies && seriesSource?.get() === series }
    fun store(movies:List<Channel>,series:List<Channel>,key:String,watched:Set<String>,content:HomeContent) {
        movieSource=java.lang.ref.WeakReference(movies)
        seriesSource=java.lang.ref.WeakReference(series)
        metadataKey=key
        watchedMovies=watched
        cached=content
    }
    fun build(movies:List<Channel>,trending:List<Pair<Channel,Ratings.TrendingTitle>>,series:List<Pair<Channel,Ratings.TrendingTitle>>,
        prepared:List<Channel>?=null, needAdded:Boolean, needAutomatic:Boolean, needMovies:Boolean):HomeContent {
        val added = if (needAdded) prepared ?: movies.asSequence().filter { it.addedAt>0 }.sortedByDescending { it.addedAt }.distinctBy { Ratings.clean(it.name) }.take(30).toList()
            else emptyList()
        val featured = if (needAutomatic) {
            val fresh=added.take(4).map { Triple(it,"RECENTLY ADDED","") }
            val trend=trending.take(4).map { Triple(it.first,"TRENDING THIS WEEK",it.second.backdrop) }
            (trend+fresh).distinctBy { Ratings.clean(it.first.name) }.ifEmpty { movies.asSequence().filter { it.logo.startsWith("http") }.take(4).map { Triple(it,"FEATURED MOVIE","") }.toList() }
        } else emptyList()
        return HomeContent(trending,series,added,featured,if (needMovies) movies.take(30) else emptyList())
    }
}
@Composable internal fun HomeScreen(count: Int, recent: List<Channel>, cont: List<WatchProgress>, watch: List<Channel>, live: List<Channel>, libraryMovies: List<Channel>, series: List<Channel>,
                           onPlay: (Channel) -> Unit, onOpen: (Channel) -> Unit, go: (String) -> Unit, wide:Boolean=false, onHomeArt: (List<String>) -> Unit, onFixturePlay: (SportEvent,Channel) -> Unit, active: Boolean, navigationFocused: Boolean, catalogueLoading: Boolean,
    navigation: HomeNavigation, liveQuality: LiveQuality, playing: Channel?, guideRevision: Int, releaseRowsFor: @Composable (HomeLayout) -> CachedRows<ReleaseCard>,
    openRelease: (ReleaseCard) -> Unit, hideRelease: (Release) -> Unit,
    guideSources: (Channel) -> List<Channel>, onGuideVisible: (Boolean) -> Unit,
    homeSources:HomeSources, favouriteLive:List<Channel>, onPinOpen:(HomePin)->Unit, openMyTeams: () -> Unit
) {
    val context = LocalContext.current
    val compact=compactHomeTv()
    var layout by remember(context) { mutableStateOf(HomeLayout.load(context)) }
    DisposableEffect(context) {
        val prefs = context.getSharedPreferences("home_football", 0)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key in setOf("competitions", "competition_selection_custom", "rows", "hidden_rows", "position","default_size","row_sizes","pinned_rows","slot_order","hidden_pins","carousel_source","carousel_catalogue",HomeLayout.FEATURED_FIGHTS_ENABLED)) {
                layout = HomeLayout.load(context)
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val (releaseRows,releasesPrepared) = releaseRowsFor(layout)
    val showFeatured = layout.visible(HomeRow.Featured)
    val showFeaturedSport = layout.visible(HomeRow.Sport)
    val showSports = showFeaturedSport || layout.visible(HomeRow.Teams) || layout.visible(HomeRow.Ufc)
    val showFeaturedFights = showFeaturedSport && layout.featuredFightsEnabled
    var sportsPrepared by remember(showSports,showFeaturedFights) { mutableStateOf(!showSports) }
    val sportsCache by produceState(HomeSportsSnapshot(Sports.events, Sports.myTeams), showSports, showFeaturedFights) {
        if (showSports) {
            val cached = homeRow(Refresh.Sports, value) { withContext(Dispatchers.IO) { readHomeSportsCache(context) } }
            value = cached
            if (showFeaturedFights) value = cached.copy(boxing = homeRow(Refresh.Sports, cached.boxing) { withContext(Dispatchers.IO) { readHomeBoxingCache(context) } })
            sportsPrepared=true
        }
    }
    val needMovieTrending = layout.visible(HomeRow.TrendingMovies) ||
        showFeatured && layout.carousel in listOf(HomeCarousel.Automatic, HomeCarousel.Trending)
    val needShowTrending = layout.visible(HomeRow.TrendingShows)
    val needAutomatic = showFeatured && layout.carousel == HomeCarousel.Automatic
    val needAdded = layout.visible(HomeRow.AddedMovies) || needAutomatic ||
        showFeatured && layout.carousel == HomeCarousel.Recent
    val needMovies = layout.visible(HomeRow.Movies)
    val watched = Library.watchedMovies
    // Intentional identity/eligibility changes invalidate old actions as well as artwork.
    val homeScope = remember(Store.state.xtream, Store.state.playlistUrl, Store.state.active,
        Store.hidden("movie"), Store.hidden("series"), Store.hidden("live"), MovieQuality.rules,
        Addons.saved(), context.getSharedPreferences("stremio_hidden_cats", 0).getStringSet("hidden", emptySet()).orEmpty().toSet(), watched) { Any() }
    val unfinished = remember(cont, watched, layout.visible(HomeRow.Continue)) { if (layout.visible(HomeRow.Continue)) cont.filterNot { hideWatchedHomeMovie(it.item, watched) } else emptyList() }
    val homeWatchlist = remember(watch, watched, layout.visible(HomeRow.Watchlist)) { if (layout.visible(HomeRow.Watchlist)) watch.filterNot { hideWatchedHomeMovie(it, watched) } else emptyList() }
    val start = remember { android.os.SystemClock.elapsedRealtime() }
    val tmdbKey = Ratings.tmdbKey
    val metadataKey = remember(tmdbKey, needMovieTrending, needShowTrending, needAdded, needAutomatic, needMovies) {
        streamKey(tmdbKey) + ":$needMovieTrending:$needShowTrending:$needAdded:$needAutomatic:$needMovies"
    }
    val cachedContent = remember(HomeInputKey(libraryMovies), HomeInputKey(series), metadataKey, homeScope, catalogueLoading) {
        mutableStateOf(HomeCache.find(libraryMovies, series, metadataKey, watched))
    }
    LaunchedEffect(cachedContent, active) {
        with(cachedContent) {
            var eligible: List<Channel>? = null
            suspend fun match(movieHits: List<Ratings.TrendingTitle>, seriesHits: List<Ratings.TrendingTitle>): HomeContent {
                val added = value?.added
                return withContext(Dispatchers.Default) {
                    val movies = eligible ?: if (!needMovies && !needAdded && !needMovieTrending) emptyList()
                        else if (watched.isEmpty()) libraryMovies
                        else libraryMovies.filterNot { hideWatchedHomeMovie(it, watched) }
                    eligible = movies
                    HomeCache.build(movies, homeRow(Refresh.Trending, emptyList()) { Ratings.matchTrending(movies, movieHits) },
                        homeRow(Refresh.Trending, emptyList()) { Ratings.matchTrending(series, seriesHits) }, added,
                        needAdded, needAutomatic, needMovies)
                }
            }
            val cached = withContext(Dispatchers.IO) {
                (if (needMovieTrending) homeRow(Refresh.Trending, emptyList()) { Ratings.cachedTrending(false) } else emptyList()) to
                    (if (needShowTrending) homeRow(Refresh.Trending, emptyList()) { Ratings.cachedTrending(true) } else emptyList())
            }
            if (value == null) value = match(cached.first, cached.second)
            else HomeDiagnostics.hit()
            value?.let { HomeCache.store(libraryMovies, series, metadataKey, watched, it) }
            if (active && !catalogueLoading && (libraryMovies.isNotEmpty() || series.isNotEmpty())) {
                WorkloadCoordinator.awaitIdle()
                val refreshed = withContext(Dispatchers.IO) {
                    refreshing(Refresh.Trending) { HomeDiagnostics.track {
                        (if (libraryMovies.isEmpty() || !needMovieTrending) cached.first else homeRow(Refresh.Trending, cached.first) { Ratings.trending(false) }) to
                            (if (series.isEmpty() || !needShowTrending) cached.second else homeRow(Refresh.Trending, cached.second) { Ratings.trending(true) })
                    } }
                }
                if (refreshed != cached) {
                    while(HomeDiagnostics.navigating()) kotlinx.coroutines.delay(250)
                    value = match(refreshed.first, refreshed.second).also {
                        HomeCache.store(libraryMovies, series, metadataKey, watched, it)
                    }
                }
            }
        }
    }
    // Keep the displayed cards mounted while the same source is being matched.
    // A source, profile, quality or visibility change invalidates the fallback.
    val lastContent=remember(homeScope,metadataKey) {
        mutableStateOf<HomeContent?>(null)
    }
    val preparedContent = cachedContent.value?.let { next ->
        val old = lastContent.value
        if (catalogueLoading && old != null) next.copy(
            movies = next.movies.ifEmpty { old.movies }, series = next.series.ifEmpty { old.series },
            added = next.added.ifEmpty { old.added }, featured = next.featured.ifEmpty { old.featured },
            movieCards = next.movieCards.ifEmpty { old.movieCards })
        else next
    }
    val snapshot = preparedContent ?: lastContent.value
    preparedContent?.let { ready -> SideEffect { lastContent.value=ready } }
    var measured by remember { mutableStateOf(false) }
    val content = snapshot ?: HomeContent()
    val trendingMovies=content.movies
    val trendingSeries=content.series
    val added=content.added
    val mode = layout.carousel
    val sourceId = layout.carouselCatalogue.takeIf { mode == HomeCarousel.Featured }.orEmpty()
    val catalogueTitles = remember(showFeatured, mode, sourceId, homeScope) {
        mutableStateOf<List<Channel>?>(null)
    }
    var titlesPrepared by remember(catalogueTitles) { mutableStateOf(!showFeatured || mode!=HomeCarousel.Featured) }
    LaunchedEffect(catalogueTitles, HomeInputKey(homeSources.catalogues), HomeInputKey(homeSources.movies), catalogueLoading) {
        if (showFeatured && mode == HomeCarousel.Featured) {
            val update = withContext(Dispatchers.Default) {
                homeRow(Refresh.Catalogue, HomeRowUpdate<Channel>(HomeRowStatus.Failed)) {
                    homeSources.featuredUpdate(sourceId, watched, catalogueLoading)
                }
            }
            ensureActive()
            update.items?.let { catalogueTitles.value = it }
            titlesPrepared=true
        }
    }
    val currentFeatured = remember(mode, content, catalogueTitles.value) {
        when (mode) {
            HomeCarousel.Automatic -> content.featured
            HomeCarousel.Trending -> trendingMovies.take(8).map { (movie, hit) ->
                Triple(movie, "TRENDING THIS WEEK", hit.backdrop)
            }
            HomeCarousel.Featured -> catalogueTitles.value.orEmpty().distinctBy(Library::movieKey).take(8).map {
                Triple(it, "FEATURED MOVIE", "")
            }
            HomeCarousel.Recent -> added.take(8).map { Triple(it, "RECENTLY ADDED", "") }
        }
    }
    val candidates=if(mode==HomeCarousel.Featured) catalogueTitles.value.orEmpty() else homeSources.movies
    val cachedFeaturedState=remember(showFeatured,mode,sourceId,homeScope,metadataKey,
        Store.state.active,Store.state.xtream,Store.state.playlistUrl,Store.hidden("movie"),MovieQuality.rules) {
        mutableStateOf(emptyList<Triple<Channel,String,String>>())
    }
    val carouselLoading = catalogueLoading || if (mode == HomeCarousel.Featured) catalogueTitles.value == null else snapshot == null
    var held by remember(cachedFeaturedState) { mutableStateOf(true) }
    var featuredPrepared by remember(cachedFeaturedState,HomeInputKey(candidates)) { mutableStateOf(!showFeatured) }
    LaunchedEffect(cachedFeaturedState,HomeInputKey(candidates),carouselLoading) {
        if(!showFeatured) return@LaunchedEffect
        val restored=withContext(Dispatchers.Default) {
            homeRow(Refresh.Catalogue, emptyList()) { FeaturedLineup.restore(context,mode,sourceId,candidates,watched) }
        }
        if(restored.isNotEmpty()) HomeDiagnostics.hit()
        if (restored.isNotEmpty()) cachedFeaturedState.value=restored
        featuredPrepared=true
        if(!carouselLoading) {
            kotlinx.coroutines.delay(1200)
            while(HomeDiagnostics.navigating()) kotlinx.coroutines.delay(300)
            held=false
        }
    }
    val cachedFeatured = cachedFeaturedState.value
    val featuredList = remember(held,cachedFeatured,currentFeatured) { (if (held && cachedFeatured.isNotEmpty()) cachedFeatured else currentFeatured)
        .distinctBy { Library.id(it.first) } }
    LaunchedEffect(showFeatured,mode,sourceId,currentFeatured,carouselLoading,held) {
        if (showFeatured && !held && !carouselLoading && currentFeatured.isNotEmpty()) {
            kotlinx.coroutines.delay(500)
            withContext(Dispatchers.IO) { homeRow(Refresh.Catalogue, Unit) { FeaturedLineup.save(context, mode, sourceId, currentFeatured) } }
        }
    }
    val emptyCarouselMessage = when {
        carouselLoading -> "Loading ${mode.label.lowercase()}…"
        mode == HomeCarousel.Trending && tmdbKey.isBlank() -> "Add a TMDB key in Settings → API settings"
        mode == HomeCarousel.Trending -> "No unwatched trending movies match your library"
        mode == HomeCarousel.Featured -> "No unwatched movies in this featured source"
        mode == HomeCarousel.Recent -> "No unwatched recently added movies"
        else -> "$count items in your library"
    }
    val savedFeatured = navigation.featuredItem
    val savedIndex = remember(featuredList, savedFeatured) {
        featuredList.indexOfFirst { Library.id(it.first) == savedFeatured }
    }
    val heroIndex = if (savedIndex >= 0) savedIndex
        else navigation.featuredIndex.coerceIn(0, (featuredList.size - 1).coerceAtLeast(0))
    fun selectHero(index: Int) {
        navigation.featuredIndex = index
        navigation.featuredItem = featuredList.getOrNull(index)?.first?.let(Library::id)
    }
    var rowSelection by remember { mutableStateOf<Channel?>(null) }
    val focusRow: (Channel) -> Unit = { item ->
        if (wide) rowSelection = when (item.type) {
            "live" -> null
            "episode" -> series.firstOrNull { item.seriesId.isNotEmpty() && it.seriesId == item.seriesId } ?: item
            else -> item
        }
    }
    var heroFocused by remember { mutableStateOf(false) }
    var sportsFocused by remember { mutableStateOf(false) }
    var recentLiveFocused by remember { mutableStateOf(false) }
    val featuredScroll = navigation.list(HomeRow.Featured.name, "cards:${mode.name}:$sourceId")
    val scroll = navigation.vertical
    var customise by remember { mutableStateOf(false) }
    val featuredVisible by remember(scroll) {
        derivedStateOf { scroll.layoutInfo.visibleItemsInfo.any { it.key == HomeRow.Featured.name } }
    }
    val recentLiveVisible by remember(scroll) {
        derivedStateOf { scroll.layoutInfo.visibleItemsInfo.any { it.key == HomeRow.RecentLive.name } }
    }
    val scrolling by remember { derivedStateOf { scroll.isScrollInProgress || featuredScroll.isScrollInProgress } }
    var footballDialog by remember { mutableStateOf(false) }
    var ufcDialog by remember { mutableStateOf(false) }
    var sportDialog by remember { mutableStateOf(false) }
    val fixtureDialog = footballDialog || ufcDialog || sportDialog
    val guideCallback by rememberUpdatedState(onGuideVisible)
    DisposableEffect(active, recentLiveVisible, customise, fixtureDialog) {
        guideCallback(active && recentLiveVisible && !customise && !fixtureDialog)
        onDispose { guideCallback(false) }
    }
    val canRotate = active && showFeatured && featuredVisible && rowSelection == null && !fixtureDialog && !navigationFocused &&
        !customise && !sportsFocused && !heroFocused && !recentLiveFocused && !scrolling
    LaunchedEffect(featuredList, canRotate) {
        if (canRotate && featuredList.size > 1) {
            while (true) {
                kotlinx.coroutines.delay(5000)
                val current = featuredList.indexOfFirst { Library.id(it.first) == navigation.featuredItem }
                    selectHero(((if (current >= 0) current else navigation.featuredIndex.coerceAtMost(featuredList.lastIndex)) + 1) %
                        featuredList.size)
            }
        }
    }
    LaunchedEffect(heroIndex, wide, heroFocused, active, featuredVisible, navigation.browsingFeatured) {
        if (active && featuredVisible && wide && (!compact || navigation.browsingFeatured) && !heroFocused && featuredList.isNotEmpty() &&
            featuredScroll.layoutInfo.visibleItemsInfo.none { it.index == heroIndex }) {
            featuredScroll.animateScrollToItem(heroIndex)
        }
    }
    val selected=featuredList.getOrNull(heroIndex)
    val featured=selected?.first
    val catalogueArt = remember(featured, mode, sourceId, HomeInputKey(homeSources.catalogues), compact) {
        if (compact && mode == HomeCarousel.Featured && featured != null)
            homeSources.featuredBackground(sourceId, featured) else ""
    }
    val knownId = remember(featured, trendingMovies, compact) {
        trendingMovies.firstOrNull { it.first == featured }?.second?.id
            ?: featured?.tmdbId?.toIntOrNull()?.takeIf { compact && it > 0 }
    }
    val heroActive = active && showFeatured && featuredVisible && !fixtureDialog && !customise && !scrolling
    val source = Store.state.xtream
    val featuredKey = remember(featured, metadataKey, source) { featured?.let(::homeArtKey) }
    val cinematic = rememberHomeArt(featuredKey?.let { "cinematic:$it:$knownId" }, heroActive && wide) {
        featured?.let { Ratings.cinematic(it.name, knownId=knownId) } ?: Ratings.CinematicArt()
    }
    val providerArt = rememberHomeArt(featuredKey?.let { "backdrop:$it" },
        heroActive && selected?.third.isNullOrBlank()) {
        Ratings.CinematicArt(backdrop = featured?.let {
            (if (it.type == "movie") homeMovieBackdrop(it, source) else "").ifBlank { Ratings.backdrop(it.name) }
        }.orEmpty())
    }
    val backdrop = selected?.third.orEmpty().ifBlank { providerArt.backdrop }
    val tileArt=backdrop.ifBlank { catalogueArt }.ifBlank { cinematic.backdrop.ifBlank { featured?.logo.orEmpty() } }
    val heroArt=cinematic.backgroundFor(tileArt).ifBlank { backdrop }.ifBlank { catalogueArt }
    LaunchedEffect(featured,heroArt,Theme.mode,heroActive) {
        if(heroActive && Theme.mode=="adaptive" && featured!=null) {
            val url=heroArt.ifBlank { featured.logo }
            if(url.startsWith("http")) {
                val accent=withContext(Dispatchers.IO) {
                    val key = streamKey(url)
                    accentColors.get(key)?.let { return@withContext it }
                    homeRow<Color?>(Refresh.Artwork, null) {
                        val request=homeImageRequest(context,url).size(64).allowHardware(false).memoryCachePolicy(coil.request.CachePolicy.DISABLED).build()
                        val drawable=(coil.Coil.imageLoader(context).execute(request) as? coil.request.SuccessResult)?.drawable as? android.graphics.drawable.BitmapDrawable
                        val bmp=drawable?.bitmap ?: return@homeRow null
                        var best=0f; var result: Color?=null
                        val hsv=FloatArray(3)
                        for(y in 0 until bmp.height step 3) for(x in 0 until bmp.width step 3) {
                            android.graphics.Color.colorToHSV(bmp.getPixel(x,y),hsv)
                            val score=hsv[1]*hsv[2]
                            if(score>best) { best=score; result=Color(android.graphics.Color.HSVToColor(floatArrayOf(hsv[0],0.55f,1f))) }
                        }
                        result?.also { accentColors.put(key,it) }
                    }
                }
                Theme.updateArtworkAccent(accent)
            }
        }
    }
    DisposableEffect(Unit) { onDispose { Theme.updateArtworkAccent(null) } }
    Box(Modifier.fillMaxSize()) {
    var settledRow by remember { mutableStateOf<Channel?>(null) }
    LaunchedEffect(rowSelection, scrolling) {
        if (!scrolling) {
            if (compact) kotlinx.coroutines.delay(220)
            settledRow = rowSelection
        }
    }
    val row = if (compact) settledRow else rowSelection
    val hit=remember(row,trendingMovies,trendingSeries) {
        if(row==null) null else (trendingMovies+trendingSeries).firstOrNull { it.first==row }?.second
    }
    val rowKey = remember(row, metadataKey, source) { row?.let(::homeArtKey) }
    val rowActive = active && showFeatured && !featuredVisible && !fixtureDialog && wide && !customise && !scrolling && row != null
    val show = row?.let { it.type=="series" || it.type=="episode" || it.streamId.startsWith("series:") } == true
    val rowCinematic = rememberHomeArt(rowKey?.let { "cinematic:$it:${hit?.id}" }, rowActive) {
        row?.let { Ratings.cinematic(it.name, show, hit?.id) } ?: Ratings.CinematicArt()
    }
    val rowBackdrop = rememberHomeArt(rowKey?.let { "backdrop:$it" },
        rowActive && rowCinematic.backdrop.isBlank() && hit?.backdrop.isNullOrBlank()) {
        Ratings.CinematicArt(backdrop = row?.let {
            if (it.type=="movie") homeMovieBackdrop(it, source).ifBlank { Ratings.backdrop(it.name) }
            else Ratings.backdrop(it.name, show)
        }.orEmpty())
    }
    val rowArt = rowCinematic.backgroundFor(hit?.backdrop.orEmpty()).ifBlank { rowBackdrop.backdrop }
    if (wide) {
        val urls = remember(rowArt, hit, row, showFeatured, featuredVisible) {
            if (!showFeatured || featuredVisible || row == null) emptyList()
            else listOf(rowArt, hit?.backdrop.orEmpty(), row.logo).filter { it.startsWith("http") }.distinct()
        }
        LaunchedEffect(urls, active) { if (active) onHomeArt(urls) }
    }
    val pinChoices by produceState(emptyList<HomePin>(),customise,homeSources) {
        if(customise) value=withContext(Dispatchers.Default){homeSources.choices()}
    }
    val carouselChoices by produceState(emptyList<HomePin>(), customise, homeSources) {
        if (customise) value = withContext(Dispatchers.Default) { homeSources.carouselChoices() }
    }
    val visiblePins = remember(layout) {
        val pins=layout.pins.associateBy { it.id }
        layout.displaySlots(emptySet()).mapNotNull(pins::get)
    }
    val visiblePinIds = remember(visiblePins) { visiblePins.mapTo(hashSetOf()) { it.id } }
    val pinCardsState = remember(homeScope) { mutableStateOf(HomeRows<Channel>()) }
    val pinInputs = remember(visiblePins, homeSources) { visiblePins.map(homeSources::pinInputKey) }
    LaunchedEffect(pinCardsState, visiblePins, pinInputs, catalogueLoading) {
        val started = pinCardsState.value.begin(visiblePinIds)
        pinCardsState.value = started
        if (visiblePins.isEmpty()) return@LaunchedEffect
        val remaining=visiblePins.toMutableList()
        while(remaining.isNotEmpty()) {
            val visible=scroll.layoutInfo.visibleItemsInfo.map { it.key }
            val pin=remaining.firstOrNull { it.id in visible } ?: remaining.first()
            remaining.remove(pin)
            val update=WorkloadCoordinator.interactive { withContext(Dispatchers.Default) {
                homeRow(Refresh.Catalogue, HomeRowUpdate<Channel>(HomeRowStatus.Failed)) {
                    homeSources.pinUpdate(pin, watched, catalogueLoading)
                }
            } }
            ensureActive()
            pinCardsState.value=pinCardsState.value.complete(started.generation,mapOf(pin.id to update))
        }
    }
    val pinRows = pinCardsState.value.rows
    val pinCards = remember(pinRows, visiblePinIds) {
        pinRows.filterKeys { it in visiblePinIds }.mapValues { it.value.items }
    }
    if (customise) CustomiseHome(layout,pinChoices,carouselChoices, { customise = false }) {
        if (layout.carousel != it.carousel || layout.carouselCatalogue != it.carouselCatalogue) {
            navigation.featuredItem = null
            navigation.featuredIndex = 0
        }
        layout = it
        customise = false
    }
    val recentMovies = remember(recent, layout.visible(HomeRow.RecentMovies)) {
        if (layout.visible(HomeRow.RecentMovies)) recent.filter(::isHomeMovie) else emptyList()
    }
    val recentSeries = remember(recent, layout.visible(HomeRow.RecentShows)) {
        if (layout.visible(HomeRow.RecentShows)) recent.filter { it.type != "live" && !isHomeMovie(it) } else emptyList()
    }
    val recentLive = remember(recent, layout.visible(HomeRow.RecentLive)) {
        if (layout.visible(HomeRow.RecentLive)) recent.filter { it.type == "live" } else emptyList()
    }
    val movieCards = if(needMovies && snapshot==null && watched.isEmpty()) libraryMovies.take(30) else content.movieCards
    val showSeries = layout.visible(HomeRow.Shows)
    val seriesCards = remember(HomeInputKey(series), showSeries) { if (showSeries) series.take(30) else emptyList() }
    val addedCards = remember(added) { added.take(20) }
    val trendingMovieCards = remember(trendingMovies) { trendingMovies.map { it.first } }
    val trendingSeriesCards = remember(trendingSeries) { trendingSeries.map { it.first } }
    val addedShows = remember(homeScope, layout.visible(HomeRow.AddedShows)) {
        mutableStateOf(emptyList<Channel>())
    }
    var showsPrepared by remember(addedShows,HomeInputKey(series)) { mutableStateOf(!layout.visible(HomeRow.AddedShows)) }
    LaunchedEffect(addedShows, HomeInputKey(series), catalogueLoading) {
        if (layout.visible(HomeRow.AddedShows)) {
            val prepared = withContext(Dispatchers.Default) {
                series.asSequence().filter { it.addedAt > 0 }.sortedByDescending { it.addedAt }
                    .distinctBy { Ratings.clean(it.name) }.take(20).toList()
            }
            ensureActive()
            if (prepared.isNotEmpty() || !catalogueLoading) addedShows.value = prepared
            showsPrepared=true
        }
    }
    val (videoRows,videosPrepared) = rememberVideoRows(layout)
    val rowsWithContent = remember(videoRows.keys, releaseRows.keys, unfinished.isNotEmpty(), recentLive.isNotEmpty(), favouriteLive.isNotEmpty(), homeWatchlist.isNotEmpty(),
        trendingMovieCards.isNotEmpty(), trendingSeriesCards.isNotEmpty(), addedCards.isNotEmpty(),
        addedShows.value.isNotEmpty(), recentMovies.isNotEmpty(), recentSeries.isNotEmpty(),
        movieCards.isNotEmpty(), seriesCards.isNotEmpty()) {
        HomeRow.entries.filter { section ->
            when (section) {
                HomeRow.Featured, HomeRow.Sport, HomeRow.Teams, HomeRow.Ufc -> true
                HomeRow.Continue -> unfinished.isNotEmpty()
                HomeRow.RecentLive -> recentLive.isNotEmpty()
                HomeRow.FavouriteLive -> favouriteLive.isNotEmpty()
                HomeRow.Watchlist -> homeWatchlist.isNotEmpty()
                HomeRow.TrendingMovies -> trendingMovieCards.isNotEmpty()
                HomeRow.TrendingShows -> trendingSeriesCards.isNotEmpty()
                HomeRow.AddedMovies -> addedCards.isNotEmpty()
                HomeRow.AddedShows -> addedShows.value.isNotEmpty()
                HomeRow.RecentMovies -> recentMovies.isNotEmpty()
                HomeRow.RecentShows -> recentSeries.isNotEmpty()
                HomeRow.Movies -> movieCards.isNotEmpty()
                HomeRow.Shows -> seriesCards.isNotEmpty()
                else -> section in releaseRows || section in videoRows
            }
        }.toSet()
    }
    val displaySlots = remember(layout, rowsWithContent) { layout.displaySlots(rowsWithContent) }
    val previewFeatured = remember(showFeatured, featuredList) {
        if (showFeatured) featuredList.map { it.first } else emptyList()
    }
    val previewRows = remember(pinCards, movieCards, seriesCards, addedCards, addedShows.value,
        trendingMovieCards, trendingSeriesCards, favouriteLive, recentLive) {
        pinCards + mapOf(
            HomeRow.Movies.name to movieCards, HomeRow.Shows.name to seriesCards,
            HomeRow.AddedMovies.name to addedCards, HomeRow.AddedShows.name to addedShows.value,
            HomeRow.TrendingMovies.name to trendingMovieCards, HomeRow.TrendingShows.name to trendingSeriesCards,
            HomeRow.FavouriteLive.name to favouriteLive, HomeRow.RecentLive.name to recentLive
        )
    }
    val hasContent=hasDisplayedCache(displaySlots,previewFeatured.isNotEmpty(),previewRows,
        rowsWithContent,releaseRows.keys+videoRows.keys)
    val activity=context as? MainActivity
    HomePreview.RememberRows(active && !catalogueLoading && cachedContent.value!=null,
        previewFeatured, previewRows, displaySlots)
    val rowKeys by rememberUpdatedState(
        displaySlots + (if (count == 0) listOf("connect") else emptyList()) + "customise"
    )
    val indexed=activity?.indexReady!=false
    // Give small catalogues a chance to populate live rows, without gating navigation on a full index.
    var backgroundLive by remember { mutableStateOf(false) }
    LaunchedEffect(indexed,catalogueLoading) {
        if(!indexed && !catalogueLoading) {
            kotlinx.coroutines.delay(6000)
            backgroundLive=true
        }
    }
    val usable=(indexed || backgroundLive) && !catalogueLoading && snapshot!=null &&
        titlesPrepared && featuredPrepared && showsPrepared && sportsPrepared && releasesPrepared && videosPrepared
    LaunchedEffect(indexed,backgroundLive,catalogueLoading,usable) {
        if(activity!=null && !activity.homeReady && (indexed || backgroundLive)) activity.launchStage=when {
            usable -> LaunchStage.Layout
            catalogueLoading -> LaunchStage.Titles
            else -> LaunchStage.Home
        }
    }
    LaunchedEffect(usable,rowKeys) {
        if (!usable || measured) return@LaunchedEffect
        var previous=emptyList<MeasuredHomeRow>()
        while(true) {
            withFrameNanos { }
            val info=scroll.layoutInfo
            val current=info.visibleItemsInfo.map { MeasuredHomeRow(it.index,it.key,it.offset,it.size) }
            if(homeFrameReady(rowKeys,info.totalItemsCount,previous,current)) {
                if(activity?.homeReady==false && isTelevision(context) && !navigationFocused &&
                    navigation.lastFocus==null && active) {
                    val targets=navigation.requesters
                    val first=current.firstNotNullOfOrNull { row ->
                        targets.entries.firstOrNull { it.key.row==row.key }?.value
                    }
                    if(first!=null) runCatching { first.requestFocus() }
                }
                break
            }
            previous=current
        }
        activity?.homeReady=true
        measured=true
        HomeDiagnostics.interactive(hasContent)
        withFrameNanos { HomeDiagnostics.rendered(start,context) }
    }
    val focusScope = rememberCoroutineScope()
    val restoreTarget = remember { navigation.lastFocus }
    LaunchedEffect(restoreTarget) {
        if (restoreTarget == null || !isTelevision(context)) return@LaunchedEffect
        val index = withTimeoutOrNull(1800) {
            snapshotFlow { rowKeys.indexOf(restoreTarget.row) }.first { it >= 0 }
        }
        if (index != null) {
            withFrameNanos { }
            if (restoreTarget !in navigation.requesters &&
                scroll.layoutInfo.visibleItemsInfo.none { it.key == restoreTarget.row }) {
                scroll.scrollToItem(index)
            }
            navigation.restore(restoreTarget)
        }
    }
    LazyColumn(Modifier.fillMaxSize(), state = scroll,
        contentPadding = PaddingValues(start = if(compact) 6.dp else if (wide) 16.dp else 4.dp,
            end = if(compact) 6.dp else if (wide) 16.dp else 4.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(if(compact) 7.dp else if (wide) 18.dp else 16.dp)) {
        for (slot in displaySlots) item(slot, contentType = HomeRow.entries.firstOrNull { it.name == slot }?.name ?: "pin") {
            val section=HomeRow.entries.firstOrNull{it.name==slot}
            HomeRowScope(navigation, slot, layout.sizeFor(slot)) {
                when (section) {
                    null -> {
                        val pin=layout.pins.firstOrNull{it.id==slot}
                        if(pin!=null) Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
                            val cards=pinCards[slot].orEmpty()
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                                Text(pin.label,Modifier.weight(1f),style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                                if(cards.isNotEmpty()) HomeCommand(onClick={onPinOpen(pin)},modifier=homeFocus("view-all")){Text("View all")}
                            }
                            val status = pinRows[slot]?.status ?: HomeRowStatus.InitialLoading
                            if (cards.isEmpty() && status in setOf(HomeRowStatus.InitialLoading, HomeRowStatus.Refreshing)) {
                                HomeRowPlaceholder(pin.kind != "live")
                            } else if(cards.isEmpty()) Text(
                                if (status == HomeRowStatus.Failed) "Unable to load items" else "No items available",
                                color=homeMuted,style=MaterialTheme.typography.bodySmall)
                            else if(pin.kind=="live") CardRow(cards,false,170,onPlay,focusRow)
                            else CardRow(cards,true,146,onOpen,focusRow)
                        }
                    }
                    HomeRow.TeamVideos -> Section(section.label) {
                        VideoFilter(VideoGroup.Football,Sports.myTeams,teams=true)
                    }
                    HomeRow.FootballVideos, HomeRow.FightVideos, HomeRow.FightPreviews,
                    HomeRow.MovieTrailers, HomeRow.TvTrailers -> Section(section.label+" · YouTube") {
                        VideoRow(videoRows[section].orEmpty(),section != HomeRow.MovieTrailers && section != HomeRow.TvTrailers)
                    }
                    HomeRow.NewMovies, HomeRow.NewShows, HomeRow.Returning, HomeRow.ComingSoon, HomeRow.NewEpisodes ->
                        Section(section.label) {
                            val cards = releaseRows[section].orEmpty()
                            ReleaseRow(cards, openRelease, { title ->
                                val index = cards.indexOfFirst { it.item == title }
                                val neighbour = cards.getOrNull(index + 1) ?: cards.getOrNull(index - 1)
                                hideRelease(title)
                                if (isTelevision(context)) focusScope.launch {
                                    withFrameNanos { }
                                    val target = neighbour?.let { HomeNavigation.Target(slot, it.item.canonical) }
                                        ?: navigation.requesters.keys.firstOrNull { it.row != slot && it.row in rowKeys }
                                    if (target != null) navigation.restore(target)
                                }
                            }, focusRow)
                        }
                    HomeRow.FavouriteLive -> Section(section.label) {
                        CardRow(favouriteLive,false,170,onPlay,focusRow)
                    }
                    HomeRow.Featured -> HomeFeatured(
                        emptyCarouselMessage, featuredList, heroIndex, featuredScroll, navigation,
                        cinematic, heroArt, tileArt, catalogueArt, wide, heroActive, ::selectHero,
                        { hasFocus ->
                            heroFocused = hasFocus
                            if (hasFocus) rowSelection = null
                        }, onPlay, onOpen, { customise = true }, { go("Live TV") }
                    )
                    HomeRow.Continue -> Section(section.label) {
                        ContinueRow(unfinished, series, wide, active && !customise && !fixtureDialog && !scrolling, onOpen, focusRow)
                    }
                    HomeRow.RecentLive -> {
                        DisposableEffect(Unit) { onDispose { recentLiveFocused = false } }
                        Box(Modifier.onFocusChanged {
                            recentLiveFocused = it.hasFocus
                            if (it.hasFocus) rowSelection = null
                        }.focusGroup()) {
                            Section(section.label) {
                                HomeRecentChannels(recentLive, wide,
                                    active && recentLiveVisible && !customise && !fixtureDialog,
                                    liveQuality, playing, guideRevision, guideSources, onPlay)
                            }
                        }
                    }
                    HomeRow.Sport, HomeRow.Teams, HomeRow.Ufc -> {
                        val ufc = section == HomeRow.Ufc
                        val visible by remember(section, scroll) {
                            derivedStateOf { scroll.layoutInfo.visibleItemsInfo.any { it.key == section.name } }
                        }
                        var sportsActive by remember(section) { mutableStateOf(false) }
                        LaunchedEffect(active, visible, customise) {
                            if (!active || !visible || customise) sportsActive = false
                            else if (!sportsActive) {
                                // Crossing a row on a D-pad press need not start a sports refresh.
                                kotlinx.coroutines.delay(1200)
                                while(!HomeDiagnostics.sportsReady() || scroll.isScrollInProgress) kotlinx.coroutines.delay(350)
                                WorkloadCoordinator.awaitIdle()
                                sportsActive = true
                            }
                        }
                        DisposableEffect(section) { onDispose { sportsFocused = false } }
                        Box(Modifier.onFocusChanged {
                            sportsFocused = it.hasFocus
                            if (it.hasFocus) rowSelection = null
                        }.focusGroup()) {
                            HomeFootball(live, onFixturePlay, layout, sportsActive && visible && active && !customise,
                                ufc, navigation, section == HomeRow.Sport, sportsCache, openMyTeams) {
                                if (section == HomeRow.Sport) sportDialog = it else if (ufc) ufcDialog = it else footballDialog = it
                            }
                        }
                    }
                    else -> {
                        val items = when (section) {
                            HomeRow.Watchlist -> homeWatchlist
                            HomeRow.TrendingMovies -> trendingMovieCards
                            HomeRow.TrendingShows -> trendingSeriesCards
                            HomeRow.AddedMovies -> addedCards
                            HomeRow.AddedShows -> addedShows.value
                            HomeRow.RecentMovies -> recentMovies
                            HomeRow.RecentShows -> recentSeries
                            HomeRow.Movies -> movieCards
                            HomeRow.Shows -> seriesCards
                            else -> emptyList()
                        }
                        Section(section.label) { CardRow(items, true, if (wide) 146 else 116, onOpen, focusRow) }
                    }
                }
            }
        }
        if (count == 0) item("connect") { Tile("Connect your IPTV source") { go("Settings") } }
        item("customise") {
            HomeRowScope(navigation, "customise") {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    HomeCommand(onClick = { customise = true }, modifier = homeFocus("edit")) { Text("Customise Home") }
                }
            }
        }
    }
}
}
