package com.thirks.iptv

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
import java.text.SimpleDateFormat
import java.util.Locale

private val muted = Color(0xFF9FB4CA)
private val blue: Color get() = Theme.accent

@Composable fun ChannelLogo(c:Channel, modifier:Modifier=Modifier) {
    var loaded by remember(c.logo) { mutableStateOf(false) }
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(Theme.panel.copy(alpha=0.62f)),contentAlignment=Alignment.Center) {
        if(!loaded) Text(c.name.trim().split(" ").filter{it.isNotBlank()}.take(2).joinToString(""){it.take(1)}.uppercase(Locale.ROOT),color=Theme.accent,fontWeight=FontWeight.Bold,style=MaterialTheme.typography.labelMedium)
        if(c.logo.startsWith("http")) AsyncImage(model=c.logo,contentDescription=null,modifier=Modifier.fillMaxSize().padding(3.dp),contentScale=ContentScale.Fit,onSuccess={loaded=true},onError={loaded=false})
    }
}

/** One selectable row in a list pane. Glass, with a bright focus ring for the remote. */
@Composable fun PaneItem(selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, onHold: (() -> Unit)? = null, content: @Composable RowScope.() -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val tv=isTelevision(LocalContext.current)
    Row(modifier.fillMaxWidth().padding(vertical = if(tv) 1.dp else 2.dp).onFocusChanged { focused = it.isFocused }
        .then(if(focused || selected) Modifier.glass(RoundedCornerShape(14.dp),focused,if(selected) Theme.accent.copy(alpha=0.14f) else Color.Transparent) else Modifier.clip(RoundedCornerShape(14.dp)).background(Color(0x08FFFFFF)))
        .then(if (onHold == null) Modifier.clickable(onClick = onClick) else Modifier.selectWithHold(onClick, "Channel quality", onHold)).padding(horizontal = if(tv) 8.dp else 12.dp, vertical = if(tv) Theme.tvRowPadding.dp else 10.dp),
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
                            onFav: (Channel) -> Unit, onPreview: (Channel) -> Unit, onClosePreview: () -> Unit, previewPlaying: Boolean, onTogglePreview: () -> Unit, preview: @Composable (Modifier) -> Unit, channelKey: (Channel) -> String, programmes: (Channel) -> List<Prog>,
                            qualitySources: (Channel) -> List<Channel>, qualityResult: (Channel) -> LiveQuality.Result?,
                            previewCommands: @Composable RowScope.() -> Unit, top: @Composable () -> Unit) {
    val tv=isTelevision(LocalContext.current)
    // grp: null = not chosen yet, "*" = all, "★" = favourites. Hoisted to MainActivity so exiting full-screen playback can reset it to Groups.
    var q by rememberSaveable { mutableStateOf("") }
    var rev by remember { mutableStateOf(0) }
    val hm = remember { SimpleDateFormat("HH:mm", Locale.UK) }
    val dm = remember { SimpleDateFormat("EEE HH:mm", Locale.UK) }
    val groups = remember(channels) { val present = channels.map { it.group }.toSet(); Store.allGroups("live").filter { it in present } }
    val counts = remember(channels) { channels.groupingBy { it.group }.eachCount() }
    val effective = if (wide) (grp ?: "*") else grp
    val list = remember(channels, effective, q, revision, rev) {
        if (q.isNotBlank()) channels.filter { it.name.contains(q, true) }.distinctBy(channelKey)
        else when (effective) { null -> emptyList(); "*" -> channels.distinctBy(channelKey); "★" -> channels.filter { isFavourite(it) }.distinctBy(channelKey); else -> channels.filter { it.group == effective } }
    }
    fun nowFor(c: Channel) = System.currentTimeMillis().let { now -> programmes(c).firstOrNull { it.start <= now && now < it.stop } }
    val title = when (effective) { "*" -> "All channels"; "★" -> "Favourites"; null -> ""; else -> (effective ?: "").ifBlank { "Uncategorised" } }
    BackHandler(enabled = !wide && (chan != null || grp != null || q.isNotBlank())) { if (chan != null) setChan(null) else { setGrp(null); q = "" } }
    LaunchedEffect(chan) { val c = chan; if (c != null && nowFor(c) == null && withContext(Dispatchers.IO) { Epg.fetchShort(c) }) rev++ }

    val selectedFocus = remember { FocusRequester() }
    val channelState = rememberLazyListState()
    LaunchedEffect(wide) { if (wide && chan != null) { val index = list.indexOf(chan); if (index >= 0) { channelState.scrollToItem(index); withFrameNanos { }; runCatching { selectedFocus.requestFocus() } } } }
    @Composable fun GroupList(mod: Modifier) {
        LazyColumn(mod) {
            item { PaneItem(effective == "*", { setGrp("*"); setChan(null) }, Modifier) { Text("All channels", Modifier.weight(1f), color = Color.White); Text("${channels.size}", color = muted, style = MaterialTheme.typography.labelSmall) } }
            item { PaneItem(effective == "★", { setGrp("★"); setChan(null) }) { Text("★ Favourites", Modifier.weight(1f), color = Color.White) } }
            items(groups) { g ->
                PaneItem(effective == g, { setGrp(g); setChan(null) }, Modifier) {
                    Text(g.ifBlank { "Uncategorised" }, Modifier.weight(1f), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${counts[g] ?: 0}", color = muted, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
    var qualityChannel by remember { mutableStateOf<Channel?>(null) }
    qualityChannel?.let { channel ->
        val sources = qualitySources(channel)
        AlertDialog(
            onDismissRequest = { qualityChannel = null },
            title = { Text("Channel quality") },
            text = {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item { Text(channel.name, fontWeight = FontWeight.Bold) }
                    items(sources) { source ->
                        val result = qualityResult(source)
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(source.name, fontWeight = FontWeight.Medium)
                            if (source == sources.first()) Text("Default playback source", color = muted)
                            Text("Advertised · " + LiveIdentity.labels(source).joinToString(" · ").ifBlank { "No quality label" })
                            Text("Confirmed · " + when {
                                result == null -> "Untested"
                                result.format.isBlank() -> "No format confirmed"
                                else -> result.format
                            })
                            if (result.hasRecentFailure()) Text("! Last playback attempt failed within 24 hours")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { qualityChannel = null }) { Text("Done") } }
        )
    }
    @Composable fun ChannelList(mod: Modifier) {
        LazyColumn(mod, state = channelState) {
            if (list.isEmpty()) item { Text(if (effective == "★") "No favourite channels yet. Open a channel and tap Favourite." else "No channels here. Check group visibility in Manage groups.", color = muted) }
            items(list) { c ->
                val sources = qualitySources(c)
                val preferred = sources.firstOrNull()
                val result = preferred?.let(qualityResult)
                PaneItem(chan == c, { if (wide && chan == c) onOpen(c) else { setChan(c); if (wide) onPreview(c) } },
                    if (wide && c == chan) Modifier.focusRequester(selectedFocus) else Modifier,
                    onHold = { qualityChannel = c }) {
                    ChannelLogo(c,Modifier.size(if(tv) Theme.tvLogoSize.dp else 40.dp)); Spacer(Modifier.width(if(tv) 6.dp else 8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.name, color = Color.White, fontWeight = if(tv) FontWeight.Medium else FontWeight.SemiBold, style=MaterialTheme.typography.bodyLarge,maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val resolution = result?.height?.takeIf { it > 0 }?.let { "$it lines confirmed" }
                            ?: preferred?.let { LiveIdentity.labels(it).joinToString(" ").takeIf(String::isNotBlank) }
                                ?.let { "$it advertised" }
                            ?: if (result == null) "Untested" else "Resolution unconfirmed"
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
                    Column { Text(c.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White); Text(c.group.ifBlank { "Uncategorised" }, color = muted, style = MaterialTheme.typography.labelSmall) }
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
                    Row(Modifier.horizontalScroll(rememberScrollState()), content = previewCommands)
                    chan?.let { c ->
                        Text(c.name, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        nowFor(c)?.let { g ->
                            Text(g.title, color = blue, fontWeight = FontWeight.SemiBold)
                            if (g.desc.isNotBlank()) Text(g.desc, color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)) { RemoteButton(onClick={onOpen(c)}) { Text("Full screen") }; RemoteButton(onClick=onTogglePreview) { Text(if(previewPlaying) "Pause" else "Play") }; RemoteButton(onClick=onClosePreview) { Text("Close") } }; TextButton(onClick={onFav(c)}) { Text(if(isFavourite(c)) "★ Favourite" else "☆ Favourite") }
                    }
                }
            }
            if(!tv || Theme.tvDensity=="Large") chan?.let { c ->
                Text("NOW & NEXT · ${c.name}", color = blue, style = MaterialTheme.typography.labelMedium)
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
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Text(title, modifier=Modifier.padding(start=4.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = Color.White); content() }
}
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable internal fun Modifier.homeActions(item:Channel, continuing:Boolean=false, open:()->Unit):Modifier {
    if (!continuing && item.type!="movie") return clickable(onClick=open)
    var menu by remember(item) { mutableStateOf(false) }
    if (menu) AlertDialog(
        onDismissRequest={menu=false},
        title={Text(cleanPosterTitle(item.name),maxLines=2,overflow=TextOverflow.Ellipsis)},
        text={
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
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
private fun Modifier.selectWithHold(open: () -> Unit, holdLabel: String, hold: () -> Unit): Modifier =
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

@Composable private fun CardRow(list: List<Channel>, poster: Boolean, width: Int, action: (Channel) -> Unit, focus: (Channel) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(list) { c -> Box(Modifier.width(width.dp)) { MediaCard(c, poster, onFocused = focus, home=true) { action(c) } } } }
}

@Composable private fun ContinueRow(list: List<WatchProgress>, series:List<Channel>, wide:Boolean, action: (Channel) -> Unit, focus: (Channel) -> Unit) {
    val ctx=androidx.compose.ui.platform.LocalContext.current
    val parents=remember(list,series) { val ids=list.mapNotNull{it.item.seriesId.takeIf{v->v.isNotBlank()}}.toSet();series.filter{it.seriesId in ids}.associateBy{it.seriesId} }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(list, key = { Library.id(it.item) }) { w ->
            Column(Modifier.onFocusChanged { if (it.hasFocus) focus(w.item) }.focusGroup()) {
            var focused by remember { mutableStateOf(false) }
            Column(Modifier.width(if(wide) 244.dp else 208.dp).padding(if(wide) 5.dp else 3.dp).onFocusChanged { focused=it.isFocused }.focusLift(wide && focused).then(if(wide && !focused) Modifier.clip(RoundedCornerShape(14.dp)) else Modifier.glass(RoundedCornerShape(14.dp),focused)).homeActions(w.item,continuing=true) { action(w.item) }.padding(if(wide) 2.dp else 5.dp)) {
                val parent=parents[w.item.seriesId]
                val artKey="resume:"+w.item.type+":"+w.item.url
                var art by remember(artKey) { mutableStateOf(HomeCache.artwork[artKey].orEmpty()) }
                LaunchedEffect(artKey,parent) {
                    if(artKey !in HomeCache.artwork) {
                        art=withContext(Dispatchers.IO) { runCatching {
                            when {
                                w.item.type=="movie" -> Store.client()?.movieInfo(w.item.streamId)?.get("backdrop").orEmpty().ifBlank { Ratings.backdrop(w.item.name) }
                                parent!=null -> Ratings.backdrop(parent.name,true)
                                w.item.type=="addon" && w.item.streamId.startsWith("movie:") -> Ratings.backdrop(w.item.name)
                                w.item.type=="addon" && w.item.streamId.startsWith("series:") -> Ratings.backdrop(w.item.name.substringBefore(" S"),true)
                                else -> ""
                            }
                        }.getOrDefault("") }
                        if(art.isNotBlank()) HomeCache.artwork[artKey]=art
                    }
                }
                if(wide) {
                    Box(Modifier.fillMaxWidth().aspectRatio(16f/9f).clip(RoundedCornerShape(10.dp)).background(Theme.base)) {
                        AsyncImage(model=coil.request.ImageRequest.Builder(ctx).data(art.ifBlank { w.item.logo.ifBlank { parent?.logo.orEmpty() } }).crossfade(180).build(),contentDescription=null,modifier=Modifier.matchParentSize(),contentScale=ContentScale.Crop)
                        Box(Modifier.matchParentSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent,Color(0x30000000),Color(0xEB000000)))))
                        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(10.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                            Text(cleanPosterTitle(w.item.name),color=Color.White,maxLines=2,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.SemiBold,style=MaterialTheme.typography.bodyMedium)
                            LinearProgressIndicator(progress = { (w.pos.toFloat()/w.dur.coerceAtLeast(1L)).coerceIn(0f,1f) },modifier=Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(3.dp)),color=blue,trackColor=Color(0x66FFFFFF))
                            Text("${fmtTime((w.dur-w.pos).coerceAtLeast(0L))} remaining",color=Color(0xFFDEE5EF),style=MaterialTheme.typography.labelSmall)
                        }
                    }
                } else {
                Box(Modifier.fillMaxWidth().aspectRatio(16f/9f).clip(RoundedCornerShape(10.dp)).background(Theme.base), contentAlignment=Alignment.Center) {
                    AsyncImage(model=coil.request.ImageRequest.Builder(ctx).data(art.ifBlank { w.item.logo.ifBlank { parent?.logo.orEmpty() } }).crossfade(180).build(),contentDescription=null,modifier=Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                }
                Text(cleanPosterTitle(w.item.name),modifier=Modifier.padding(top=6.dp),color=Color.White,maxLines=1,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.SemiBold)
                LinearProgressIndicator(progress = { (w.pos.toFloat() / w.dur.coerceAtLeast(1L)).coerceIn(0f, 1f) },
                    modifier=Modifier.fillMaxWidth().padding(vertical=5.dp).height(4.dp),color=blue,trackColor=Color(0x33FFFFFF))
                Text("${fmtTime((w.dur-w.pos).coerceAtLeast(0L))} remaining",color=muted,style=MaterialTheme.typography.labelSmall)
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
    val featured:List<Triple<Channel,String,String>> = emptyList()
)
internal fun trimHomeCache()=HomeCache.trim()
private object HomeCache {
    fun trim() { movieSource=null; seriesSource=null; cached=null; artwork.clear() }
    private var movieSource:java.lang.ref.WeakReference<List<Channel>>?=null
    private var seriesSource:java.lang.ref.WeakReference<List<Channel>>?=null
    private var cached:HomeContent?=null
    private var updated=0L
    val artwork=object:LinkedHashMap<String,String>(32,0.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<String,String>?)=size>32
    }
    fun find(movies:List<Channel>,series:List<Channel>):HomeContent? =
        cached?.takeIf { System.currentTimeMillis()-updated<30*60000L && movieSource?.get()==movies && seriesSource?.get()==series }
    fun store(movies:List<Channel>,series:List<Channel>,content:HomeContent) {
        movieSource=java.lang.ref.WeakReference(movies);seriesSource=java.lang.ref.WeakReference(series);cached=content;updated=System.currentTimeMillis()
    }
    fun build(movies:List<Channel>,trending:List<Pair<Channel,Ratings.TrendingTitle>>,series:List<Pair<Channel,Ratings.TrendingTitle>>,prepared:List<Channel>?=null):HomeContent {
        val added=prepared ?: movies.asSequence().filter { it.addedAt>0 }.sortedByDescending { it.addedAt }.distinctBy { Ratings.clean(it.name) }.take(30).toList()
        val fresh=added.take(4).map { Triple(it,"RECENTLY ADDED","") }
        val trend=trending.take(4).map { Triple(it.first,"TRENDING THIS WEEK",it.second.backdrop) }
        val featured=(trend+fresh).distinctBy { Ratings.clean(it.first.name) }.ifEmpty { movies.asSequence().filter { it.logo.startsWith("http") }.take(4).map { Triple(it,"FEATURED MOVIE","") }.toList() }
        return HomeContent(trending,series,added,featured)
    }
}
@Composable fun HomeScreen(count: Int, expiry: String?, recent: List<Channel>, cont: List<WatchProgress>, watch: List<Channel>, live: List<Channel>, libraryMovies: List<Channel>, series: List<Channel>,
                           onPlay: (Channel) -> Unit, onOpen: (Channel) -> Unit, go: (String) -> Unit, wide:Boolean=false, onHomeArt: (List<String>) -> Unit, onFixturePlay: (SportEvent,Channel) -> Unit) {
    val watched = Library.watchedMovies
    val movies = key(libraryMovies,watched) {
        val discoveries by produceState(if(watched.isEmpty()) libraryMovies else emptyList<Channel>()) {
            if (watched.isNotEmpty()) value=withContext(Dispatchers.Default) {
                libraryMovies.filterNot { Library.movieKey(it) in watched }
            }
        }
        discoveries
    }
    val unfinished = remember(cont,watched) { cont.filterNot { Library.isWatched(it.item) } }
    val snapshot = key(movies,series) {
    val content by produceState<HomeContent>(HomeCache.find(movies,series) ?: HomeContent(),movies,series) {
        val cached=HomeCache.find(movies,series)
        if(cached!=null) { value=cached;return@produceState }
        // Render the local featured row before attempting network metadata.
        val local=withContext(Dispatchers.Default) { HomeCache.build(movies,emptyList(),emptyList()) }
        value=local
        val hits=withContext(Dispatchers.IO) { Ratings.trending(false) to Ratings.trending(true) }
        val result=withContext(Dispatchers.Default) {
            HomeCache.build(movies,Ratings.matchTrending(movies,hits.first),Ratings.matchTrending(series,hits.second),local.added)
        }
        HomeCache.store(movies,series,result)
        value=result
    }
    content
    }
    val trendingMovies=snapshot.movies
    val trendingSeries=snapshot.series
    val added=snapshot.added
    val featuredList=snapshot.featured
    var heroIndex by remember(featuredList) { mutableStateOf(0) }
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
    val featuredScroll=rememberLazyListState()
    val scroll=rememberLazyListState()
    LaunchedEffect(featuredList,heroFocused,sportsFocused,rowSelection,scroll.firstVisibleItemIndex,scroll.isScrollInProgress,wide) {
        if(!sportsFocused && rowSelection == null && !heroFocused && scroll.firstVisibleItemIndex<=1 && !scroll.isScrollInProgress && featuredList.size>1) {
            while(true) { kotlinx.coroutines.delay(5000); heroIndex=(heroIndex+1)%featuredList.size }
        }
    }
    LaunchedEffect(heroIndex,wide,heroFocused) { if(wide && !heroFocused && featuredList.isNotEmpty() && featuredScroll.layoutInfo.visibleItemsInfo.none{it.index==heroIndex}) featuredScroll.animateScrollToItem(heroIndex) }
    val selected=featuredList.getOrNull(heroIndex)
    val featured=selected?.first
    val knownId=remember(featured,trendingMovies) { trendingMovies.firstOrNull{it.first==featured}?.second?.id }
    var cinematic by remember(featured,knownId,wide) { mutableStateOf(Ratings.CinematicArt()) }
    LaunchedEffect(featured,knownId,wide) {
        if(wide && featured!=null) {
            kotlinx.coroutines.delay(90)
            cinematic=withContext(Dispatchers.IO) { Ratings.cinematic(featured.name,knownId=knownId) }
        }
    }
    var backdrop by remember(featured) { mutableStateOf(selected?.third.orEmpty().ifBlank { featured?.let { HomeCache.artwork[it.url] }.orEmpty() }) }
    LaunchedEffect(featured) {
        if(featured!=null && backdrop.isBlank()) {
            kotlinx.coroutines.delay(100)
            backdrop=withContext(Dispatchers.IO) { runCatching { Store.client()?.movieInfo(featured.streamId)?.get("backdrop").orEmpty().ifBlank { Ratings.backdrop(featured.name) } }.getOrDefault("") }
            if(backdrop.isNotBlank()) HomeCache.artwork[featured.url]=backdrop
        }
    }
    val tileArt=backdrop.ifBlank { cinematic.backdrop.ifBlank { featured?.logo.orEmpty() } }
    val heroArt=cinematic.backgroundFor(tileArt).ifBlank { backdrop }
    val context=androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(featured,heroArt,Theme.mode) {
        if(Theme.mode=="adaptive" && featured!=null) {
            val url=heroArt.ifBlank { featured.logo }
            if(url.startsWith("http")) {
                val accent=withContext(Dispatchers.IO) { runCatching {
                    val request=coil.request.ImageRequest.Builder(context).data(url).size(64).allowHardware(false).build()
                    val drawable=(coil.Coil.imageLoader(context).execute(request) as? coil.request.SuccessResult)?.drawable as? android.graphics.drawable.BitmapDrawable
                    val bmp=drawable?.bitmap ?: return@runCatching null
                    var best=0f; var result: Color?=null
                    val hsv=FloatArray(3)
                    for(y in 0 until bmp.height step 3) for(x in 0 until bmp.width step 3) {
                        android.graphics.Color.colorToHSV(bmp.getPixel(x,y),hsv)
                        val score=hsv[1]*hsv[2]
                        if(score>best) { best=score; result=Color(android.graphics.Color.HSVToColor(floatArrayOf(hsv[0],0.55f,1f))) }
                    }
                    result
                }.getOrNull() }
                Theme.updateArtworkAccent(accent)
            }
        }
    }
    DisposableEffect(Unit) { onDispose { Theme.updateArtworkAccent(null) } }
    Box(Modifier.fillMaxSize()) {
    val row = rowSelection
    val hit=remember(row,trendingMovies,trendingSeries) {
        if(row==null) null else (trendingMovies+trendingSeries).firstOrNull { it.first==row }?.second
    }
    val cacheKey=row?.let { "home:"+Library.id(it)+":"+it.name }
    var rowArt by remember(cacheKey,hit) { mutableStateOf(HomeCache.artwork[cacheKey] ?: hit?.backdrop.orEmpty()) }
    LaunchedEffect(row,hit) {
        if(row==null || cacheKey==null || !wide || HomeCache.artwork.containsKey(cacheKey)) return@LaunchedEffect
        kotlinx.coroutines.delay(100)
        val result=withContext(Dispatchers.IO) {
            val show=row.type=="series" || row.type=="episode" || row.streamId.startsWith("series:")
            val art=Ratings.cinematic(row.name,show,hit?.id)
            art.backgroundFor(hit?.backdrop.orEmpty()).ifBlank {
                hit?.backdrop.orEmpty().ifBlank { Ratings.backdrop(row.name,show) }
            }.ifBlank {
                if(row.type=="movie") runCatching { Store.client()?.movieInfo(row.streamId)?.get("backdrop") }.getOrNull().orEmpty() else ""
            }
        }
        if(result.isNotBlank()) {
            rowArt=result
            HomeCache.artwork[cacheKey]=result
        }
    }
    if(wide) {
        val candidates=if(row!=null) listOf(rowArt,hit?.backdrop.orEmpty(),row.logo)
            else listOf(heroArt,cinematic.backdrop,tileArt,featured?.logo.orEmpty())
        SideEffect { onHomeArt(candidates.filter { it.startsWith("http") }.distinct()) }
    }
    var layout by remember { mutableStateOf(HomeLayout.load(context)) }
    DisposableEffect(context) {
        val prefs = context.getSharedPreferences("home_football", 0)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "competitions") layout = HomeLayout.load(context)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    var customise by remember { mutableStateOf(false) }
    if (customise) CustomiseHome(layout,{ customise=false }) {
        layout=it
        scroll.requestScrollToItem(0)
        customise=false
    }
    val football: androidx.compose.foundation.lazy.LazyListScope.() -> Unit = {
        item("football") {
            DisposableEffect(Unit) { onDispose { sportsFocused=false } }
            Box(Modifier.onFocusChanged {
                sportsFocused=it.hasFocus
                if (it.hasFocus) rowSelection = null
            }.focusGroup()) {
                key(layout) { HomeFootball(live, onFixturePlay, layout, wide) }
            }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), state=scroll, verticalArrangement = Arrangement.spacedBy(if(wide) 12.dp else 14.dp)) {
        if (layout.position=="Top") football()
        item {
            Column(Modifier.fillMaxWidth().onFocusChanged { heroFocused=it.hasFocus; if (it.hasFocus) rowSelection = null }.focusGroup().then(if(wide) Modifier.clip(RoundedCornerShape(22.dp)).padding(4.dp) else Modifier),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Box(Modifier.fillMaxWidth().heightIn(min=if(wide) 192.dp else 220.dp).then(if(wide) Modifier.clip(RoundedCornerShape(20.dp)) else Modifier.glass(RoundedCornerShape(20.dp)))) {
                if(!wide && featured!=null) AsyncImage(model=coil.request.ImageRequest.Builder(context).data(heroArt.ifBlank { featured.logo }).crossfade(260).build(),contentDescription=null,modifier=Modifier.matchParentSize(),contentScale=if(heroArt.isNotBlank()) ContentScale.Crop else ContentScale.Fit,alignment=Alignment.CenterEnd)
                if (!wide) Box(Modifier.matchParentSize().background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Theme.base,Theme.base.copy(alpha=0.85f),Theme.base.copy(alpha=0.08f)))))
                Column(Modifier.fillMaxWidth(if(wide) 0.60f else 0.72f).padding(horizontal=if(wide) 12.dp else 20.dp, vertical=if(wide) 4.dp else 20.dp),verticalArrangement=Arrangement.spacedBy(if(wide) 3.dp else 8.dp)) {
                    Text(if(featured!=null) selected?.second.orEmpty() else "YOUR ENTERTAINMENT CENTRE",color=if(wide) Color.White else blue,style=MaterialTheme.typography.labelSmall)
                    val title=featured?.let { cleanPosterTitle(it.name) } ?: "Live. Sport. Cinema."
                    var logoLoaded by remember(cinematic.logo) { mutableStateOf(false) }
                    if(wide && cinematic.logo.isNotBlank()) {
                        Box(Modifier.fillMaxWidth(0.84f).height(52.dp),contentAlignment=Alignment.CenterStart) {
                            if(!logoLoaded) Text(title,style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold,color=Color.White,maxLines=2,overflow=TextOverflow.Ellipsis)
                            AsyncImage(model=coil.request.ImageRequest.Builder(context).data(cinematic.logo).crossfade(180).build(),contentDescription=title,modifier=Modifier.fillMaxSize(),contentScale=ContentScale.Fit,alignment=Alignment.CenterStart,onSuccess={logoLoaded=true},onError={logoLoaded=false})
                        }
                    } else Text(title,style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold,color=Color.White,maxLines=2,overflow=TextOverflow.Ellipsis)
                    val featureRating=featured?.rating?.takeIf { it.toDoubleOrNull()?.let { v -> v>0 } == true }.orEmpty()
                    if(featured==null) Text("$count items in your library",color=muted,maxLines=1)
                    else if(featureRating.isNotBlank()) Text("★ $featureRating",color=Color(0xFFFFDC87),style=MaterialTheme.typography.labelLarge,maxLines=1)
                    val synopsis=cinematic.overview.ifBlank { featured?.plot.orEmpty() }
                    if(wide && synopsis.isNotBlank()) Text(synopsis,color=Color(0xFFDEE5EF),style=MaterialTheme.typography.bodyMedium,maxLines=2,overflow=TextOverflow.Ellipsis)
                    if(featured!=null) Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        RemoteButton(onClick={onPlay(featured)}) { Text("▶ Watch now") }
                        RemoteButton(onClick={onOpen(featured)}) { Text("Details") }
                        RemoteButton(onClick={customise=true}) { Text("Customise Home") }
                    } else RemoteButton(onClick={go("Live TV")}) { Text("Watch live") }
                    if(!wide && featuredList.size>1) Row(verticalAlignment=Alignment.CenterVertically) { RemoteButton(onClick={heroIndex=(heroIndex+featuredList.size-1)%featuredList.size}) { Text("‹") }; Text("  ${heroIndex+1} / ${featuredList.size}  ",color=muted); RemoteButton(onClick={heroIndex=(heroIndex+1)%featuredList.size}) { Text("›") } }
                }
            }
        if(wide && featuredList.isNotEmpty()) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
            val tileWidth=((maxWidth-44.dp)/4).coerceIn(145.dp,245.dp)
            LazyRow(state=featuredScroll,horizontalArrangement=Arrangement.spacedBy(12.dp),contentPadding=PaddingValues(4.dp)) {
                items(featuredList.size) { i ->
                    val tile=featuredList[i];var focused by remember { mutableStateOf(false) }
                    val shape=RoundedCornerShape(11.dp)
                    Box(Modifier.width(tileWidth).aspectRatio(2.15f)
                        .onFocusChanged { focused=it.isFocused; if(focused) heroIndex=i }
                        .focusLift(focused).clip(shape).background(Color(0xDC172334))
                        .border(if(focused) 3.dp else 1.dp, when {
                            focused -> Color.White
                            heroIndex==i -> Color(0xDBFFFFFF)
                            else -> Color(0x26FFFFFF)
                        }, shape)
                        .homeActions(tile.first) { heroIndex=i;onOpen(tile.first) }) {
                        AsyncImage(model=tile.third.ifBlank { if(heroIndex==i) tileArt else HomeCache.artwork[tile.first.url].orEmpty().ifBlank { tile.first.logo } },contentDescription=null,modifier=Modifier.matchParentSize(),contentScale=ContentScale.Crop)
                        Box(Modifier.matchParentSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent,Color(0xDD000000)))))
                        Text(cleanPosterTitle(tile.first.name),Modifier.align(Alignment.BottomStart).padding(10.dp),color=Color.White,style=MaterialTheme.typography.titleSmall,maxLines=2,fontWeight=FontWeight.SemiBold)
                    }
                }
            }
            }
        }
            }
        }
        if (layout.position=="Below featured") football()
        if (count == 0) item { Tile("Connect your IPTV source") { go("Settings") } }
        if (unfinished.isNotEmpty()) item { Section("Continue watching") { ContinueRow(unfinished, series, wide, onOpen, focusRow) } }
        if (layout.position=="Below Continue watching") football()
        val recentMovies=recent.filter{it.type=="movie" || (it.type=="addon" && it.streamId.startsWith("movie:"))}
        val recentSeries=recent.filter{it.type!="live" && it !in recentMovies}
        val recentLive=recent.filter{it.type=="live"}
        if(recentMovies.isNotEmpty()) item { Section("Recently watched movies") { CardRow(recentMovies,true,if(wide) 160 else 130,onOpen, focusRow) } }
        if(recentSeries.isNotEmpty()) item { Section("Recently watched TV shows & add-ons") { CardRow(recentSeries,true,if(wide) 160 else 130,onOpen, focusRow) } }
        if(recentLive.isNotEmpty()) item { Section("Recently watched channels") { CardRow(recentLive,false,if(wide) 200 else 150,onPlay, focusRow) } }
        if (watch.isNotEmpty()) item { Section("Watchlist") { CardRow(watch, true, 130, onOpen, focusRow) } }
        if (trendingMovies.isNotEmpty()) item { Section("Trending movies") { CardRow(trendingMovies.map { it.first },true,130,onOpen, focusRow) } }
        if (trendingSeries.isNotEmpty()) item { Section("Trending TV shows") { CardRow(trendingSeries.map { it.first },true,130,onOpen, focusRow) } }
        if (added.isNotEmpty()) item { Section("Recently added") { CardRow(added.take(20),true,130,onOpen, focusRow) } }
        if (movies.isNotEmpty()) item { Section("Movies") { CardRow(movies.take(30), true, 120, onOpen, focusRow) } }
        if (series.isNotEmpty()) item { Section("TV shows") { CardRow(series.take(30), true, 120, onOpen, focusRow) } }
        if (layout.position=="Bottom") football()
        item("customise") {
            Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center) {
                RemoteButton(onClick={customise=true}) { Text("Customise Home") }
            }
        }
    }
}
}
