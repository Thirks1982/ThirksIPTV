package com.thirks.iptv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.memory.MemoryCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal val homeGlass get() = if(Theme.midnight) Theme.panel else Color(0xE626262D)
internal val homeMuted get() = if(Theme.midnight) Color(0xFFBBD0E7) else Color(0xFFC6C6CF)

// Only TV Home uses these values; mobile and wide touch layouts retain their original sizing.
@Composable internal fun compactHomeTv():Boolean = isTelevision(LocalContext.current)

@Composable internal fun HomeCommand(onClick:()->Unit, modifier:Modifier=Modifier,
    content:@Composable RowScope.()->Unit) {
    if(compactHomeTv()) CompactTvControl(onClick=onClick,modifier=modifier,content=content)
    else RemoteButton(onClick=onClick,modifier=modifier,content=content)
}
internal val homeTvLandscapeWidth: androidx.compose.ui.unit.Dp @Composable get() = (170 * Theme.tvScale * LocalHomeSize.current.scale).dp
internal val homeTvPosterWidth: androidx.compose.ui.unit.Dp @Composable get() = ((CompactTvLayout.cataloguePosterWidth - 6.dp)*LocalHomeSize.current.scale).coerceAtLeast(64.dp)


@Composable
internal fun HomeProgress(progress: () -> Float, modifier: Modifier = Modifier) {
    LinearProgressIndicator(
        progress = progress,
        modifier = modifier.fillMaxWidth().height(2.dp).clip(RoundedCornerShape(2.dp)),
        color = if (compactHomeTv()) Color(0xFF91DCFF) else Color(0xFFE3E3EB), trackColor = Color(0x40FFFFFF),
        gapSize = 0.dp, drawStopIndicator = {}
    )
}

/** Keep the last decoded artwork for this keyed card during a URL upgrade or failed load. */
@Composable
internal fun HomeCardArtwork(url: String, modifier: Modifier, scale: ContentScale, backdropWidth: Int? = null) {
    val context = LocalContext.current
    var successful by remember { mutableStateOf("") }
    var previous by remember { mutableStateOf<MemoryCache.Key?>(null) }
    var retained by remember { mutableStateOf<Painter?>(null) }
    var failed by remember(url) { mutableStateOf(false) }
    val candidate = url.takeIf { it.startsWith("http") && !failed } ?: successful
    if (candidate.isEmpty()) return
    val image = remember(context, candidate, backdropWidth) {
        homeImageRequest(context, candidate, backdropWidth = backdropWidth)
            .placeholderMemoryCacheKey(previous).build()
    }
    AsyncImage(image, null, modifier, contentScale = scale, placeholder = retained, error = retained,
        onSuccess = { successful = candidate; previous = it.result.memoryCacheKey; retained = it.painter },
        onError = { if (candidate == url && successful != candidate) failed = true })
}

@Composable
internal fun BoxScope.HomeHeroArtwork(urls: List<String>, wide: Boolean, active: Boolean) {
    val context = LocalContext.current
    val compact=compactHomeTv()
    if (compact) {
        TvHeroImage(urls, active)
        val base = Color(0xFF060F20)
        Box(Modifier.matchParentSize()
            .background(Brush.horizontalGradient(0f to base, .35f to base.copy(alpha=.84f), .78f to Color.Transparent))
            .background(Brush.verticalGradient(.63f to Color.Transparent, 1f to base)))
        return
    }
    var index by remember(urls) { mutableIntStateOf(0) }
    var previous by remember { mutableStateOf<MemoryCache.Key?>(null) }
    val unique=remember(urls) { urls.distinct() }
    val url = unique.getOrNull(index)
    if (url != null) {
        val image = remember(context, url, wide) {
            homeImageRequest(context, url, backdropWidth = if (wide) null else 780)
                .apply { if (wide) size(1280, 720) }
                .placeholderMemoryCacheKey(previous)
                .build()
        }
        AsyncImage(image, null, Modifier.matchParentSize(),
            alignment = Alignment.CenterEnd, contentScale = ContentScale.Crop,
            onSuccess = { previous = it.result.memoryCacheKey },
            onError = { if (active && index < unique.lastIndex) index++ })
    }
    Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
        0f to (if(compact) Color(0xFA0A131F) else Color(0xF51A1A20)),
        0.32f to (if(Theme.midnight) Color(0xE0102B4D) else if(compact) Color(0xE0101C2B) else Color(0xC91A1A20)),
        0.62f to (if(Theme.midnight) Color(0x5023598C) else if(compact) Color(0x70101C2B) else Color(0x351A1A20)),
        1f to (if(compact) Color(0x240A131F) else Color(0x081A1A20))
    )).background(Brush.verticalGradient(
        0.54f to Color.Transparent, 1f to (if(compact) Color(0xEA0A131F) else Color(0xD91A1A20))
    )))
}

@Composable
internal fun HomeRecentChannels(
    channels: List<Channel>, wide: Boolean, active: Boolean, quality: LiveQuality,
    playing: Channel?, guideRevision: Int, guideSources: (Channel) -> List<Channel>, open: (Channel) -> Unit
) {
    val compact=compactHomeTv()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        while (true) {
            now = System.currentTimeMillis()
            delay(30_000)
        }
    }
    val schedules=guideWindow(if(active) channels else emptyList(),guideRevision,guideSources)
    LazyRow(state = homeRowState(), contentPadding = PaddingValues(if(compact) 2.dp else 4.dp),
        horizontalArrangement = Arrangement.spacedBy(if(compact) CompactTvLayout.gap else 12.dp)) {
        items(channels, key = quality::key) { channel ->
            val schedule=schedules[channel].orEmpty()
            val current = remember(schedule, now) { schedule.firstOrNull { now in it.start until it.stop } }
            val source = playing?.takeIf { quality.key(it) == quality.key(channel) } ?: channel
            val label = liveQualityLabel(source, quality.result(source), quality.hasCurrentFormat(source))
            val name = remember(channel) { LiveIdentity.displayName(channel) }
            var focused by remember { mutableStateOf(false) }
            val shape = RoundedCornerShape(12.dp)
            Column(Modifier.width(if(compact) homeTvLandscapeWidth else (if (wide) 236.dp else 205.dp)*LocalHomeSize.current.scale)
                .then(homeFocus(quality.key(channel))).onFocusChanged { focused = it.isFocused }
                .then(if(compact) Modifier.compactTvFocus(focused, quiet = true)
                    else Modifier.focusLift(wide && focused).clip(shape).background(homeGlass)
                        .border(if (focused) 3.dp else 1.dp, if (focused) Color.White else Color(0x24FFFFFF), shape))
                .clickable { open(channel) }.padding(if(compact) 6.dp else 12.dp),
                verticalArrangement = Arrangement.spacedBy(if(compact) 3.dp else 6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    ChannelLogo(channel, Modifier.size(if(compact) 25.dp else 34.dp))
                    Column {
                        Text(name, color = Color.White, fontWeight = FontWeight.SemiBold,
                            style=if(compact) MaterialTheme.typography.labelLarge else LocalTextStyle.current,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(label, color = homeMuted, style = MaterialTheme.typography.labelSmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Text(current?.title ?: "No current programme", color = homeMuted,
                    style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (current != null) HomeProgress({ ((now - current.start).toFloat() /
                    (current.stop - current.start).coerceAtLeast(1L)).coerceIn(0f, 1f) })
                else Spacer(Modifier.height(2.dp))
            }
        }
    }
}

@Composable
internal fun HomeFeatured(
    emptyMessage: String, titles: List<Triple<Channel, String, String>>,
    index: Int, listState: LazyListState, navigation: HomeNavigation, cinematic: Ratings.CinematicArt,
    heroArt: String, tileArt: String, catalogueArt: String, wide: Boolean, active: Boolean,
    select: (Int) -> Unit, onFocus: (Boolean) -> Unit, play: (Channel) -> Unit,
    open: (Channel) -> Unit, customise: () -> Unit, live: () -> Unit
) {
    val context = LocalContext.current
    val compact=compactHomeTv()
    val browsing = navigation.browsingFeatured
    val selected = titles.getOrNull(index)
    val channel = selected?.first
    val urls = remember(heroArt, cinematic, tileArt, catalogueArt, channel, compact) {
        if (compact) tvHeroSources(heroArt, cinematic.backdrop, catalogueArt, tileArt, channel?.logo.orEmpty())
        else listOf(heroArt, cinematic.backdrop, tileArt, channel?.logo.orEmpty())
            .filter { it.startsWith("http") }.distinct()
    }
    Column(Modifier.fillMaxWidth().onFocusChanged { onFocus(it.hasFocus) }.focusGroup(),
        verticalArrangement = Arrangement.spacedBy(if(compact) CompactTvLayout.gap else 8.dp)) {
        val shape = RoundedCornerShape(if(compact) 12.dp else 17.dp)
        Box(Modifier.fillMaxWidth().heightIn(min = (if(compact) (174 * Theme.tvScale).dp else if (wide) 218.dp else 208.dp)*LocalHomeSize.current.scale)
            .then(if (compact) Modifier.background(Color(0xFF060F20)) else
                Modifier.clip(shape).background(Color(0xFF202027)).border(1.dp, Color(0x20FFFFFF), shape))) {
            HomeHeroArtwork(urls, wide, active)
            Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(if (wide) 0.64f else 0.92f)
                .padding(horizontal = if(compact) 12.dp else if (wide) 22.dp else 16.dp, vertical = if(compact) 8.dp else 16.dp),
                verticalArrangement = Arrangement.spacedBy(if(compact) 3.dp else 6.dp)) {
                if (selected != null) Text(selected.second, color = homeMuted, style = MaterialTheme.typography.labelSmall)
                val title = remember(channel) { channel?.let { cleanPosterTitle(it.name) } ?: "Home" }
                val titleStyle = if(compact) MaterialTheme.typography.headlineSmall else if (wide) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.headlineMedium
                val titleText: @Composable () -> Unit = {
                    Text(title, style = titleStyle, fontWeight = FontWeight.Bold, color = Color.White,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                val useLogo = wide && cinematic.logo.isNotBlank()
                if (compact || useLogo) {
                    var logoLoaded by remember(cinematic.logo) { mutableStateOf(false) }
                    val titleHeight = if (compact) with(LocalDensity.current) {
                        (titleStyle.lineHeight * 2).toDp()
                    } else 54.dp
                    Box(Modifier.fillMaxWidth(if (useLogo) 0.84f else 1f).height(titleHeight),
                        contentAlignment = Alignment.CenterStart) {
                        if (!useLogo || !logoLoaded) titleText()
                        if (useLogo) {
                            val image = remember(context, cinematic.logo) {
                                homeImageRequest(context, cinematic.logo, 180).apply { if (compact) size(760, 160) }.build()
                            }
                            AsyncImage(image, title, Modifier.matchParentSize(), contentScale = ContentScale.Fit,
                                alignment = Alignment.CenterStart, onSuccess = { logoLoaded = true },
                                onError = { logoLoaded = false })
                        }
                    }
                } else titleText()

                if (channel == null) {
                    Text(emptyMessage, color = homeMuted, maxLines = 2)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        HomeCommand(live, homeFocus("live")) { Text("Watch live") }
                        HomeCommand(customise, homeFocus("edit")) { Text("Customise Home") }
                    }
                } else {
                    val rating = channel.rating.takeIf { (it.toDoubleOrNull() ?: 0.0) > 0 }
                    val metadata = if (compact) homeHeroMetadata(channel) else rating?.let { "★ $it" }.orEmpty()
                    if (metadata.isNotEmpty()) Text(metadata, color = homeMuted,
                        style = MaterialTheme.typography.labelLarge, minLines = 1, maxLines = 1)
                    val synopsis = cinematic.overview.ifBlank { channel.plot }
                    if (wide && synopsis.isNotBlank()) Text(synopsis, color = homeMuted,
                        style = MaterialTheme.typography.bodyMedium, minLines = if (compact) 2 else 1,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(if(compact) CompactTvLayout.gap else 8.dp)) {
                        if (channel.url.isNotBlank()) HomeCommand({ play(channel) }, homeFocus("play").then(
                            if (compact) Modifier.background(Color(0xFF284F77), RoundedCornerShape(9.dp)) else Modifier
                        )) { Text("▶ Watch now") }
                        HomeCommand({ open(channel) }, homeFocus("details")) { Text("Details") }
                        if (compact && titles.size > 1) {
                            HomeCommand({ select((index + titles.lastIndex) % titles.size) }, homeFocus("previous")) { Text("‹") }
                            HomeCommand({ navigation.browsingFeatured = !browsing }, homeFocus("browse")) {
                                Text(if (browsing) "Hide titles" else "Browse ${index+1}/${titles.size}")
                            }
                            HomeCommand({ select((index + 1) % titles.size) }, homeFocus("next")) { Text("›") }
                        }
                        HomeCommand(customise, homeFocus("edit")) { Text("Customise Home") }
                    }
                }
                if (!wide && titles.size > 1) Row(verticalAlignment = Alignment.CenterVertically) {
                    TvCommand({ select((index + titles.size - 1) % titles.size) }, homeFocus("previous")) { Text("‹") }
                    Text("  ${index + 1} / ${titles.size}  ", color = homeMuted)
                    TvCommand({ select((index + 1) % titles.size) }, homeFocus("next")) { Text("›") }
                }
            }
        }
        if (wide && titles.isNotEmpty() && (!compact || browsing)) BoxWithConstraints(Modifier.fillMaxWidth()) {
            val tileWidth = if(compact) homeTvLandscapeWidth else ((maxWidth - 44.dp) / 4).coerceIn(118.dp, 225.dp)*LocalHomeSize.current.scale
            val width = with(LocalDensity.current) { tileWidth.roundToPx() }
            LazyRow(state = listState, horizontalArrangement = Arrangement.spacedBy(if(compact) CompactTvLayout.gap else 12.dp),
                contentPadding = PaddingValues(if(compact) 2.dp else 4.dp)) {
                items(titles.size, key = { Library.id(titles[it].first) }) { i ->
                    val tile = titles[i]
                    val item = tile.first
                    var focused by remember { mutableStateOf(false) }
                    val tileShape = RoundedCornerShape(11.dp)
                    Box(Modifier.width(tileWidth).aspectRatio(16f / 9f)
                        .then(homeFocus("title:" + Library.id(item)))
                        .onFocusChanged { focused = it.isFocused; if (focused) select(i) }
                        .focusLift(focused && !compact).clip(tileShape).background(homeGlass)
                        .border(if (focused) (if(compact) 2.dp else 3.dp) else 1.dp, when {
                            focused -> Theme.focusOutline
                            index == i -> if(compact) Color(0xFF6385A3) else Color(0xBFFFFFFF)
                            compact -> Color.Transparent
                            else -> Color(0x26FFFFFF)
                        }, tileShape).homeActions(item) { select(i); open(item) }) {
                        val url = tile.third.ifBlank { if (index == i) tileArt else item.logo }
                        val image = remember(context, url, width) {
                            homeImageRequest(context, url, backdropWidth = if (width <= 300) 300 else 780).build()
                        }
                        AsyncImage(image, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                            listOf(Color.Transparent, Color(0xE9191920)))))
                        Text(cleanPosterTitle(item.name), Modifier.align(Alignment.BottomStart).padding(if(compact) 6.dp else 10.dp),
                            color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 2,
                            overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}


internal fun homeHeroMetadata(channel: Channel): String = listOfNotNull(
    channel.releaseYear?.trim()?.takeIf { it.length == 4 && it.all(Char::isDigit) },
    channel.rating.takeIf { (it.toDoubleOrNull() ?: 0.0) > 0 }?.let { "★ $it" }
).joinToString("    ")

internal fun homeShelfWidth(available: Float, gap: Float, scale: Float): Float =
    ((available - 4f - 3 * gap) / 4).coerceIn(144f, 280f) * scale

@Composable
internal fun HomeShelf(content: @Composable (androidx.compose.ui.unit.Dp) -> Unit) {
    if (!compactHomeTv()) {
        content(homeTvLandscapeWidth)
        return
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        content(homeShelfWidth(maxWidth.value, CompactTvLayout.gap.value,
            LocalHomeSize.current.scale * Theme.tvScale).dp)
    }
}
