package com.thirks.iptv

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal class TvBrowseState(val grid: LazyGridState = LazyGridState()) {
    val menuScroll = LazyListState()
    var open by mutableStateOf(false)
    var last: FocusRequester? = null
    var focusedId: String? = null
    var position by mutableIntStateOf(0)
    var restore by mutableStateOf<String?>(null)
    var category by mutableStateOf<String?>(null)
    var query by mutableStateOf("")
    fun reset() {
        focusedId = null
        last = null
        position = 0
        restore = null
        grid.requestScrollToItem(0)
    }
}

internal fun catalogueColumns(width: Float, poster: Int, density: Float): Int {
    val target = 124f * density * poster / 128f
    return if (poster == 128 && density == 1f && width >= 700f) 7
        else (width / target).toInt().coerceAtLeast(1)
}

internal fun catalogueBannerIndex(position: Int, count: Int, first: Int, last: Int, height: Float): Int? {
    if (count == 0 || height < 310f) return null
    // A manual scroll can move the last focused poster out of view.
    val focused = position.coerceIn(0, count - 1)
    return if (last < first || focused in first..last) focused else first.coerceIn(0, count - 1)
}

internal fun catalogueRestoreIndex(id: String?, position: Int, count: Int, identity: (Int)->String): Int {
    if (id == null) return -1
    if (position in 0 until count && identity(position) == id) return position
    return (0 until count).firstOrNull { identity(it) == id } ?: -1
}

@Composable
internal fun CatalogueDrawer(state: TvBrowseState, title: String, content: LazyListScope.() -> Unit) {
    if (!state.open) return
    val first = remember { FocusRequester() }
    Dialog(onDismissRequest = { state.open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().padding(start=58.dp, top=8.dp, bottom=8.dp)) {
            Column(Modifier.width(278.dp).fillMaxHeight()
                .background(Color(0xFA11253F), RoundedCornerShape(14.dp))
                .onPreviewKeyEvent {
                    if (it.type == KeyEventType.KeyDown && it.key in listOf(Key.DirectionRight, Key.DirectionLeft)) {
                        state.open = false
                        true
                    } else false
                }.padding(10.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style=MaterialTheme.typography.titleMedium, color=Color.White)
                    CompactTvControl({state.open=false}, Modifier.focusRequester(first)) { Text("Close") }
                }
                Spacer(Modifier.height(6.dp))
                LazyColumn(Modifier.weight(1f), state=state.menuScroll,
                    verticalArrangement=Arrangement.spacedBy(3.dp), content=content)
            }
        }
        LaunchedEffect(Unit) { withFrameNanos { }; first.requestFocus() }
    }
}

@Composable
internal fun TvBrowseState.option(label: String, selected: Boolean = false, enabled: Boolean = true, action: () -> Unit) {
    CompactTvControl(onClick = { open=false; action() }, modifier=Modifier.fillMaxWidth(),
        selected=selected, enabled=enabled) {
        Text(label, Modifier.fillMaxWidth(), maxLines=2, overflow=TextOverflow.Ellipsis)
    }
}

internal data class TvTitle(val card: Channel, val backdrop: String, val series: Boolean, val originalName:String=card.name)

internal fun paneHeight(height:Int,width:Int,tv:Boolean):Int = when {
    tv -> minOf(174,(height*.35f).toInt())
    width>height -> minOf(134,height/3)
    else -> minOf(168,height/4)
}.coerceAtLeast(84)

@Composable
internal fun CatalogueBanner(title:TvTitle, modifier:Modifier=Modifier, active:Boolean=true, extra:String="",
    preferredHeight:androidx.compose.ui.unit.Dp?=null,actions:(@Composable ()->Unit)?=null) {
    val config=androidx.compose.ui.platform.LocalConfiguration.current
    val tv=compactHomeTv()
    val height=preferredHeight ?: paneHeight(config.screenHeightDp,config.screenWidthDp,tv).dp
    val small=height<145.dp
    val size=modifier.fillMaxWidth().height(height)
    val c = title.card
    val context = LocalContext.current
    var settled by remember(title) { mutableStateOf(false) }
    LaunchedEffect(title,active) { if(active) { delay(350); settled=true } }
    val id = c.tmdbId?.toIntOrNull()?.takeIf { it > 0 }
    val art = rememberHomeArt("catalogue:${title.series}:${homeArtKey(c)}:$id", settled && active && title.backdrop.isBlank()) {
        val found = Ratings.cinematic(c.name, title.series, id)
        if (found.backdrop.isBlank() && title.backdrop.isBlank() && c.type=="movie")
            found.copy(backdrop=homeMovieBackdrop(c,Store.state.xtream)) else found
    }
    val urls = remember(title,art) {
        tvHeroSources(art.backgroundFor(title.backdrop),art.backdrop,title.backdrop,"",c.logo)
    }
    Box(size.background(Color(0xFF060F20))) {
        var displayed by remember { mutableStateOf(emptyList<String>()) }
        LaunchedEffect(settled,urls,active) { if(active && settled && urls.isNotEmpty()) displayed=urls }
        HomeHeroArtwork(displayed,true,active)
        Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(if(tv) .60f else .86f).padding(horizontal=10.dp),
            verticalArrangement=Arrangement.spacedBy(3.dp)) {
            var loaded by remember(art.logo) { mutableStateOf(false) }
            Box(Modifier.fillMaxWidth().height(if(small) 24.dp else 40.dp), contentAlignment=Alignment.CenterStart) {
                if (!loaded || !settled) Text(c.name, style=if(small) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall, color=Color.White,
                    fontWeight=FontWeight.Bold, maxLines=2, overflow=TextOverflow.Ellipsis)
                if (settled && art.logo.isNotBlank()) AsyncImage(
                    remember(art.logo) { homeImageRequest(context,art.logo).size(680,140).build() },
                    c.name, Modifier.matchParentSize(), alignment=Alignment.CenterStart,
                    contentScale=ContentScale.Fit, onSuccess={loaded=true}, onError={loaded=false})
            }
            val metadata = listOf(homeHeroMetadata(c),extra).filter { it.isNotEmpty() }.joinToString(" · ")
            if (metadata.isNotEmpty()) Text(metadata, color=Color(0xFFC2F3FF), style=MaterialTheme.typography.labelLarge)
            val plot = c.plot.ifBlank { art.overview }
            if (plot.isNotBlank() && (!small || actions==null)) Text(plot, color=Color.White, style=MaterialTheme.typography.bodyMedium,
                maxLines=if(small) 1 else 2, overflow=TextOverflow.Ellipsis)
            actions?.invoke()
        }
    }
}

/** Only resolve metadata for visible posters and the title in focus. */
@Composable
internal fun ColumnScope.TvPosterGrid(state: TvBrowseState, entries: List<*>, identity: (Int)->String,
    title: (Int)->TvTitle, open: (Int)->Unit) {
    val count = entries.size
    if (count == 0) return
    val grid = state.grid
    val restore = state.restore
    val index = remember(restore,HomeInputKey(entries)) {
        catalogueRestoreIndex(restore,state.position,count,identity)
    }
    val requester = remember { FocusRequester() }
    DisposableEffect(state) {
        onDispose { if (state.restore==null) state.restore=state.focusedId }
    }
    LaunchedEffect(restore,index) {
        if (index >= 0) {
            state.position = index
            withTimeoutOrNull(1200) {
                snapshotFlow { grid.layoutInfo.visibleItemsInfo.isNotEmpty() }.first { it }
                if (grid.layoutInfo.visibleItemsInfo.none { it.index==index }) grid.scrollToItem(index)
                snapshotFlow { grid.layoutInfo.visibleItemsInfo.any { it.index==index } }.first { it }
                withFrameNanos { }
                runCatching { requester.requestFocus() }
            }
            state.restore=null
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
        val columns = catalogueColumns(maxWidth.value, Theme.posterWidth, Theme.tvScale)
        val height = maxHeight
        val bannerIndex by remember(state, count, height) {
            derivedStateOf {
                val visible = grid.layoutInfo.visibleItemsInfo
                catalogueBannerIndex(state.position, count, grid.firstVisibleItemIndex,
                    visible.lastOrNull()?.index ?: -1, height.value)
            }
        }
        Column(Modifier.fillMaxSize()) {
            bannerIndex?.let { i ->
                CatalogueBanner(title(i))
            }
            LazyVerticalGrid(columns=GridCells.Fixed(columns), state=grid, modifier=Modifier.weight(1f),
                contentPadding=PaddingValues(vertical=2.dp)) {
                items(count) { i ->
                    val entry = title(i)
                    val focus = remember { FocusRequester() }
                    val target = if (i==index) Modifier.focusRequester(requester) else Modifier
                    DisposableEffect(focus) { onDispose { if (state.last === focus) state.last=null } }
                    MediaCard(entry.card.copy(name=entry.originalName),true, onFocused={
                        state.last=focus
                        state.focusedId=identity(i)
                        state.restore=null
                        state.position=i
                    }, displayName=entry.card.name, modifier=target.focusRequester(focus),
                        compactCatalogue=true) {
                        state.restore=identity(i)
                        open(i)
                    }
                }
            }
        }
    }
}

@Composable
internal fun DrawerHeading(label: String) {
    Text(label, Modifier.padding(top=7.dp, start=6.dp), color=Color(0xFF91DCFF),
        style=MaterialTheme.typography.labelLarge)
}
