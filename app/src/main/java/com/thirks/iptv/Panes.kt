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
        if(!loaded) Text(LiveIdentity.displayName(c).trim().split(" ").filter{it.isNotBlank()}.take(2).joinToString(""){it.take(1)}.uppercase(Locale.ROOT),color=Theme.accent,fontWeight=FontWeight.Bold,style=MaterialTheme.typography.labelMedium)
        if(c.logo.startsWith("http")) AsyncImage(model=c.logo,contentDescription=null,modifier=Modifier.fillMaxSize().padding(3.dp),contentScale=ContentScale.Fit,onSuccess={loaded=true},onError={loaded=false})
    }
}

/** One selectable row in a list pane. Glass, with a bright focus ring for the remote. */
@Composable fun PaneItem(selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, onHold: (() -> Unit)? = null, content: @Composable RowScope.() -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val tv=isTelevision(LocalContext.current)
    Row(modifier.fillMaxWidth().padding(vertical = if(tv) 1.dp else 2.dp).onFocusChanged { focused = it.isFocused }
        .then(if(focused || selected) Modifier.glass(RoundedCornerShape(14.dp),focused,if(selected) Theme.accent.copy(alpha=0.14f) else Color.Transparent) else Modifier.clip(RoundedCornerShape(14.dp)).background(Color(0x08FFFFFF)))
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
                            previewCommands: @Composable RowScope.() -> Unit, top: @Composable () -> Unit) {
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
            items(groups) { g ->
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
            items(list, key = channelKey) { c ->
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

@Composable private fun CardRow(list: List<Channel>, poster: Boolean, width: Int, action: (Channel) -> Unit, focus: (Channel) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(list) { c -> Box(Modifier.width(width.dp)) { MediaCard(c, poster, onFocused = focus, home=true) { action(c) } } } }
}

@Composable private fun ContinueRow(list: List<WatchProgress>, series:List<Channel>, wide:Boolean, active:Boolean, action: (Channel) -> Unit, focus: (Channel) -> Unit) {
    val ctx=androidx.compose.ui.platform.LocalContext.current
    val parents=remember(list,series) { val ids=list.mapNotNull{it.item.seriesId.takeIf{v->v.isNotBlank()}}.toSet();series.filter{it.seriesId in ids}.associateBy{it.seriesId} }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(list, key = { Library.id(it.item) }) { w ->
            Column(Modifier.onFocusChanged { if (it.hasFocus) focus(w.item) }.focusGroup()) {
            var focused by remember { mutableStateOf(false) }
            Column(Modifier.width(if(wide) 244.dp else 208.dp).padding(if(wide) 5.dp else 3.dp).onFocusChanged { focused=it.isFocused }.focusLift(wide && focused).then(if(wide && !focused) Modifier.clip(RoundedCornerShape(14.dp)) else Modifier.glass(RoundedCornerShape(14.dp),focused)).homeActions(w.item,continuing=true) { action(w.item) }.padding(if(wide) 2.dp else 5.dp)) {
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
                val image = remember(ctx, url) { homeImageRequest(ctx, url, 180, backdropWidth = 780).build() }
                if(wide) {
                    Box(Modifier.fillMaxWidth().aspectRatio(16f/9f).clip(RoundedCornerShape(10.dp)).background(Theme.base)) {
                        AsyncImage(model=image,contentDescription=null,modifier=Modifier.matchParentSize(),contentScale=ContentScale.Crop)
                        Box(Modifier.matchParentSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent,Color(0x30000000),Color(0xEB000000)))))
                        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(10.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                            Text(cleanPosterTitle(w.item.name),color=Color.White,maxLines=2,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.SemiBold,style=MaterialTheme.typography.bodyMedium)
                            LinearProgressIndicator(progress = { (w.pos.toFloat()/w.dur.coerceAtLeast(1L)).coerceIn(0f,1f) },modifier=Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(3.dp)),color=blue,trackColor=Color(0x66FFFFFF))
                            Text("${fmtTime((w.dur-w.pos).coerceAtLeast(0L))} remaining",color=Color(0xFFDEE5EF),style=MaterialTheme.typography.labelSmall)
                        }
                    }
                } else {
                Box(Modifier.fillMaxWidth().aspectRatio(16f/9f).clip(RoundedCornerShape(10.dp)).background(Theme.base), contentAlignment=Alignment.Center) {
                    AsyncImage(model=image,contentDescription=null,modifier=Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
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
    val featured:List<Triple<Channel,String,String>> = emptyList(),
    val movieCards:List<Channel> = emptyList()
)
internal fun trimHomeCache() { HomeCache.trim(); trimHomeArtwork() }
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
    fun build(movies:List<Channel>,trending:List<Pair<Channel,Ratings.TrendingTitle>>,series:List<Pair<Channel,Ratings.TrendingTitle>>,prepared:List<Channel>?=null):HomeContent {
        val added=prepared ?: movies.asSequence().filter { it.addedAt>0 }.sortedByDescending { it.addedAt }.distinctBy { Ratings.clean(it.name) }.take(30).toList()
        val fresh=added.take(4).map { Triple(it,"RECENTLY ADDED","") }
        val trend=trending.take(4).map { Triple(it.first,"TRENDING THIS WEEK",it.second.backdrop) }
        val featured=(trend+fresh).distinctBy { Ratings.clean(it.first.name) }.ifEmpty { movies.asSequence().filter { it.logo.startsWith("http") }.take(4).map { Triple(it,"FEATURED MOVIE","") }.toList() }
        return HomeContent(trending,series,added,featured,movies.take(30))
    }
}
@Composable fun HomeScreen(count: Int, recent: List<Channel>, cont: List<WatchProgress>, watch: List<Channel>, live: List<Channel>, libraryMovies: List<Channel>, series: List<Channel>,
                           onPlay: (Channel) -> Unit, onOpen: (Channel) -> Unit, go: (String) -> Unit, wide:Boolean=false, onHomeArt: (List<String>) -> Unit, onFixturePlay: (SportEvent,Channel) -> Unit, active: Boolean, navigationFocused: Boolean, catalogueLoading: Boolean) {
    val watched = Library.watchedMovies
    val unfinished = remember(cont,watched) { cont.filterNot { Library.isWatched(it.item) } }
    val start = remember { android.os.SystemClock.elapsedRealtime() }
    val tmdbKey = Ratings.tmdbKey
    val metadataKey = remember(tmdbKey) { streamKey(tmdbKey) }
    val cachedContent = remember(libraryMovies, series, metadataKey, watched, catalogueLoading) {
        mutableStateOf(HomeCache.find(libraryMovies, series, metadataKey, watched))
    }
    LaunchedEffect(cachedContent, active) {
        with(cachedContent) {
            var eligible: List<Channel>? = null
            suspend fun match(movieHits: List<Ratings.TrendingTitle>, seriesHits: List<Ratings.TrendingTitle>): HomeContent {
                val added = value?.added
                return withContext(Dispatchers.Default) {
                    val movies = eligible ?: if (watched.isEmpty()) libraryMovies
                        else libraryMovies.filterNot { Library.movieKey(it) in watched }
                    eligible = movies
                    HomeCache.build(movies, Ratings.matchTrending(movies, movieHits),
                        Ratings.matchTrending(series, seriesHits), added)
                }
            }
            val cached = withContext(Dispatchers.IO) {
                Ratings.cachedTrending(false) to Ratings.cachedTrending(true)
            }
            if (value == null) value = match(cached.first, cached.second)
            else HomeDiagnostics.hit()
            value?.let { HomeCache.store(libraryMovies, series, metadataKey, watched, it) }
            if (active && !catalogueLoading && (libraryMovies.isNotEmpty() || series.isNotEmpty())) {
                val refreshed = withContext(Dispatchers.IO) {
                    HomeDiagnostics.track {
                        (if (libraryMovies.isEmpty()) cached.first else Ratings.trending(false)) to
                            (if (series.isEmpty()) cached.second else Ratings.trending(true))
                    }
                }
                if (refreshed != cached) {
                    value = match(refreshed.first, refreshed.second).also {
                        HomeCache.store(libraryMovies, series, metadataKey, watched, it)
                    }
                }
            }
        }
    }
    val snapshot = cachedContent.value
    var measured by remember { mutableStateOf(false) }
    val hasContent = snapshot?.featured?.isNotEmpty() == true || series.isNotEmpty() ||
        recent.isNotEmpty() || unfinished.isNotEmpty() || watch.isNotEmpty()
    LaunchedEffect(hasContent || !catalogueLoading && snapshot != null) {
        if ((hasContent || !catalogueLoading && snapshot != null) && !measured) {
            withFrameNanos { HomeDiagnostics.rendered(start) }
            measured = true
        }
    }
    val content = snapshot ?: HomeContent()
    val trendingMovies=content.movies
    val trendingSeries=content.series
    val added=content.added
    val featuredList=content.featured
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
    var customise by remember { mutableStateOf(false) }
    val nearTop by remember { derivedStateOf { scroll.firstVisibleItemIndex <= 1 } }
    val scrolling by remember { derivedStateOf { scroll.isScrollInProgress || featuredScroll.isScrollInProgress } }
    var fixtureDialog by remember { mutableStateOf(false) }
    val canRotate = active && !fixtureDialog && !navigationFocused && !customise && !sportsFocused &&
        rowSelection == null && !heroFocused && nearTop && !scrolling
    LaunchedEffect(featuredList, canRotate) {
        if (canRotate && featuredList.size > 1) {
            while (true) {
                kotlinx.coroutines.delay(5000)
                heroIndex = (heroIndex + 1) % featuredList.size
            }
        }
    }
    LaunchedEffect(heroIndex, wide, heroFocused, active, nearTop) {
        if (active && nearTop && wide && !heroFocused && featuredList.isNotEmpty() &&
            featuredScroll.layoutInfo.visibleItemsInfo.none { it.index == heroIndex }) {
            featuredScroll.animateScrollToItem(heroIndex)
        }
    }
    val selected=featuredList.getOrNull(heroIndex)
    val featured=selected?.first
    val knownId=remember(featured,trendingMovies) { trendingMovies.firstOrNull{it.first==featured}?.second?.id }
    val heroActive = active && !fixtureDialog && !customise && nearTop && rowSelection == null
    val source = Store.state.xtream
    val featuredKey = remember(featured, metadataKey, source) { featured?.let(::homeArtKey) }
    val cinematic = rememberHomeArt(featuredKey?.let { "cinematic:$it:$knownId" }, heroActive && wide) {
        featured?.let { Ratings.cinematic(it.name, knownId=knownId) } ?: Ratings.CinematicArt()
    }
    val providerArt = rememberHomeArt(featuredKey?.let { "backdrop:$it" },
        heroActive && selected?.third.isNullOrBlank()) {
        Ratings.CinematicArt(backdrop = featured?.let { homeMovieBackdrop(it, source).ifBlank { Ratings.backdrop(it.name) } }.orEmpty())
    }
    val backdrop = selected?.third.orEmpty().ifBlank { providerArt.backdrop }
    val tileArt=backdrop.ifBlank { cinematic.backdrop.ifBlank { featured?.logo.orEmpty() } }
    val heroArt=cinematic.backgroundFor(tileArt).ifBlank { backdrop }
    val context=androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(featured,heroArt,Theme.mode,heroActive) {
        if(heroActive && Theme.mode=="adaptive" && featured!=null) {
            val url=heroArt.ifBlank { featured.logo }
            if(url.startsWith("http")) {
                val accent=withContext(Dispatchers.IO) { runCatching {
                    val request=homeImageRequest(context,url).size(64).allowHardware(false).memoryCachePolicy(coil.request.CachePolicy.DISABLED).build()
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
    val rowKey = remember(row, metadataKey, source) { row?.let(::homeArtKey) }
    val rowActive = active && !fixtureDialog && wide && !customise && !scrolling && row != null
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
    if(wide) {
        val candidates=if(row!=null) listOf(rowArt,hit?.backdrop.orEmpty(),row.logo)
            else listOf(heroArt,cinematic.backdrop,tileArt,featured?.logo.orEmpty())
        val urls = remember(rowArt, hit, row, heroArt, cinematic.backdrop, tileArt, featured) {
            candidates.filter { it.startsWith("http") }.distinct()
        }
        LaunchedEffect(urls, active) { if (active) onHomeArt(urls) }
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
                HomeFootball(live, onFixturePlay, layout, wide, active && !customise) { fixtureDialog = it }
            }
        }
    }
    val recentMovies = remember(recent) { recent.filter { it.type=="movie" || it.type=="addon" && it.streamId.startsWith("movie:") } }
    val recentSeries = remember(recent, recentMovies) { recent.filter { it.type!="live" && it !in recentMovies } }
    val recentLive = remember(recent) { recent.filter { it.type=="live" } }
    val movieCards = content.movieCards
    val seriesCards = remember(series) { series.take(30) }
    val addedCards = remember(added) { added.take(20) }
    val trendingMovieCards = remember(trendingMovies) { trendingMovies.map { it.first } }
    val trendingSeriesCards = remember(trendingSeries) { trendingSeries.map { it.first } }
    LazyColumn(Modifier.fillMaxSize(), state=scroll, verticalArrangement = Arrangement.spacedBy(if(wide) 12.dp else 14.dp)) {
        if (layout.position=="Top") football()
        item("featured") {
            Column(Modifier.fillMaxWidth().onFocusChanged { heroFocused=it.hasFocus; if (it.hasFocus) rowSelection = null }.focusGroup().then(if(wide) Modifier.clip(RoundedCornerShape(22.dp)).padding(4.dp) else Modifier),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Box(Modifier.fillMaxWidth().heightIn(min=if(wide) 192.dp else 220.dp).then(if(wide) Modifier.clip(RoundedCornerShape(20.dp)) else Modifier.glass(RoundedCornerShape(20.dp)))) {
                if(!wide && featured!=null) {
                    val url = heroArt.ifBlank { featured.logo }
                    AsyncImage(model=remember(context, url) { homeImageRequest(context, url, 260, backdropWidth = 780).build() },contentDescription=null,modifier=Modifier.matchParentSize(),contentScale=if(heroArt.isNotBlank()) ContentScale.Crop else ContentScale.Fit,alignment=Alignment.CenterEnd)
                }
                if (!wide) Box(Modifier.matchParentSize().background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Theme.base,Theme.base.copy(alpha=0.85f),Theme.base.copy(alpha=0.08f)))))
                Column(Modifier.fillMaxWidth(if(wide) 0.60f else 0.72f).padding(horizontal=if(wide) 12.dp else 20.dp, vertical=if(wide) 4.dp else 20.dp),verticalArrangement=Arrangement.spacedBy(if(wide) 3.dp else 8.dp)) {
                    Text(if(featured!=null) selected?.second.orEmpty() else "YOUR ENTERTAINMENT CENTRE",color=if(wide) Color.White else blue,style=MaterialTheme.typography.labelSmall)
                    val title=featured?.let { cleanPosterTitle(it.name) } ?: "Live. Sport. Cinema."
                    var logoLoaded by remember(cinematic.logo) { mutableStateOf(false) }
                    if(wide && cinematic.logo.isNotBlank()) {
                        Box(Modifier.fillMaxWidth(0.84f).height(52.dp),contentAlignment=Alignment.CenterStart) {
                            if(!logoLoaded) Text(title,style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold,color=Color.White,maxLines=2,overflow=TextOverflow.Ellipsis)
                            AsyncImage(model=remember(context, cinematic.logo) { homeImageRequest(context, cinematic.logo, 180).build() },contentDescription=title,modifier=Modifier.fillMaxSize(),contentScale=ContentScale.Fit,alignment=Alignment.CenterStart,onSuccess={logoLoaded=true},onError={logoLoaded=false})
                        }
                    } else Text(title,style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold,color=Color.White,maxLines=2,overflow=TextOverflow.Ellipsis)
                    val featureRating=featured?.rating?.takeIf { it.toDoubleOrNull()?.let { v -> v>0 } == true }.orEmpty()
                    if(featured==null) Text(
                        if ((snapshot == null || catalogueLoading) && count > 0) "Loading library…" else "$count items in your library",
                        color=muted,maxLines=1
                    )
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
                        val url = tile.third.ifBlank { if(heroIndex==i) tileArt else tile.first.logo }
                        val width = with(androidx.compose.ui.platform.LocalDensity.current) { tileWidth.roundToPx() }
                        val image = remember(context, url, width) {
                            homeImageRequest(context, url, backdropWidth = if (width <= 300) 300 else 780).build()
                        }
                        AsyncImage(model=image,contentDescription=null,modifier=Modifier.matchParentSize(),contentScale=ContentScale.Crop)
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
        if (count == 0) item("connect") { Tile("Connect your IPTV source") { go("Settings") } }
        if (unfinished.isNotEmpty()) item("continue") { Section("Continue watching") { ContinueRow(unfinished, series, wide, active && !customise && !fixtureDialog && !scrolling, onOpen, focusRow) } }
        if (layout.position=="Below Continue watching") football()
        if(recentMovies.isNotEmpty()) item("recentMovies") { Section("Recently watched movies") { CardRow(recentMovies,true,if(wide) 160 else 130,onOpen, focusRow) } }
        if(recentSeries.isNotEmpty()) item("recentSeries") { Section("Recently watched TV shows & add-ons") { CardRow(recentSeries,true,if(wide) 160 else 130,onOpen, focusRow) } }
        if(recentLive.isNotEmpty()) item("recentLive") { Section("Recently watched channels") { CardRow(recentLive,false,if(wide) 200 else 150,onPlay, focusRow) } }
        if (watch.isNotEmpty()) item("watchlist") { Section("Watchlist") { CardRow(watch, true, 130, onOpen, focusRow) } }
        if (trendingMovies.isNotEmpty()) item("trendingMovies") { Section("Trending movies") { CardRow(trendingMovieCards,true,130,onOpen, focusRow) } }
        if (trendingSeries.isNotEmpty()) item("trendingSeries") { Section("Trending TV shows") { CardRow(trendingSeriesCards,true,130,onOpen, focusRow) } }
        if (added.isNotEmpty()) item("added") { Section("Recently added") { CardRow(addedCards,true,130,onOpen, focusRow) } }
        if (movieCards.isNotEmpty()) item("movies") { Section("Movies") { CardRow(movieCards, true, 120, onOpen, focusRow) } }
        if (series.isNotEmpty()) item("series") { Section("TV shows") { CardRow(seriesCards, true, 120, onOpen, focusRow) } }
        if (layout.position=="Bottom") football()
        item("customise") {
            Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center) {
                RemoteButton(onClick={customise=true}) { Text("Customise Home") }
            }
        }
    }
}
}
