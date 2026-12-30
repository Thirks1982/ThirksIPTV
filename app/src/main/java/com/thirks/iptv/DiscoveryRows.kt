package com.thirks.iptv

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val pearl = Color(0xFFF5F8FF)
private val ink = Color(0xFF101827)
private val secondaryText = Color(0xFFBFCBDE)
private val rounded = RoundedCornerShape(14.dp)

@Composable
private fun Artwork(url: String, label: String, modifier: Modifier, shape: Shape = rounded) {
    Box(modifier.clip(shape).background(Brush.linearGradient(listOf(Color(0xFF354962), ink))),
        contentAlignment = Alignment.Center) {
        var loaded by remember(url) { mutableStateOf(false) }
        if (!loaded && label.isNotBlank()) Text(label.split(' ').take(2).joinToString("") { it.take(1) }.uppercase(),
            color = pearl, fontWeight = FontWeight.Bold)
        if (url.isNotBlank()) {
            val context = LocalContext.current
            AsyncImage(remember(context, url) { ImageRequest.Builder(context).data(url).diskCacheKey(url).diskCachePolicy(coil.request.CachePolicy.ENABLED).crossfade(180).build() },
                contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter, onSuccess = { loaded = true }, onError = { loaded = false })
        }
    }
}

@Composable
internal fun Highlight(modifier: Modifier, action: () -> Unit, content: @Composable (Color, Color) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val tv=isTelevision(LocalContext.current)
    val surface by animateColorAsState(if(Theme.midnight) Color.Transparent else if (focused) pearl else Color(0x40121E31), label = "Card focus")
    Box(modifier.onFocusChanged { focused = it.isFocused }.focusLift(focused && !tv, 1.015f).clip(rounded).background(surface)
        .border(if (focused) 2.dp else 1.dp, if (focused) Theme.focusOutline else if(Theme.midnight) Color.Transparent else Color(0x24FFFFFF), rounded)
        .clickable(onClick = action).padding(if(tv) 3.dp else 6.dp)) {
        content(if (focused && !Theme.midnight) ink else pearl, if (focused && !Theme.midnight) Color(0xFF425069) else secondaryText)
    }
}

@Composable
private fun Caption(title: String, subtitle: String, primary: Color, secondary: Color) {
    Column(Modifier.padding(horizontal = 3.dp, vertical = 2.dp)) {
        Text(title, color = primary, style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (subtitle.isNotBlank()) Text(subtitle, color = secondary, style = MaterialTheme.typography.bodySmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Heading(label: String) {
    Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
        color = pearl, modifier = Modifier.padding(top = if(isTelevision(LocalContext.current)) 3.dp else 8.dp, bottom = if(isTelevision(LocalContext.current)) 3.dp else 6.dp))
}

@Composable
private fun Posters(heading: String, titles: List<Suggestion>, select: (Suggestion) -> Unit, compact:Boolean=false) {
    if (titles.isEmpty()) return
    Heading(heading)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(if(compact) 4.dp else 8.dp)) {
        items(titles) { item ->
            Highlight(Modifier.width(if(compact) (70*Theme.tvScale).dp else 128.dp), { select(item) }) { primary, secondary ->
                Column {
                    Box {
                        Artwork(item.poster.ifBlank { item.local?.logo.orEmpty() }, item.title,
                            Modifier.fillMaxWidth().aspectRatio(2f / 3f))
                        if (item.local != null) Text("In library", color = pearl,
                            style = MaterialTheme.typography.labelSmall, modifier = Modifier.align(Alignment.BottomStart)
                                .padding(if(compact) 2.dp else 6.dp).background(ink.copy(alpha = 0.9f), CircleShape)
                                .padding(horizontal = if(compact) 3.dp else 8.dp, vertical = 2.dp))
                    }
                    Caption(item.title, listOf(if(compact) "" else if (item.series) "TV shows" else "Film", item.year)
                        .filter { it.isNotBlank() }.joinToString("  ·  "), primary, secondary)
                }
            }
        }
    }
}

@Composable
private fun Spotlight(close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val scroll = rememberScrollState()
        Column(Modifier.fillMaxWidth(0.94f).heightIn(max = 680.dp).fillMaxHeight(0.94f)
            .background(Brush.linearGradient(listOf(Color(0xFF243650), ink, Color(0xFF32253B))),
                RoundedCornerShape(24.dp)).tvScroll(scroll).verticalScroll(scroll).padding(20.dp)) {
            val back = remember { FocusRequester() }
            RemoteButton(onClick = close, modifier = Modifier.focusRequester(back)) { Text("‹ Back") }
            LaunchedEffect(Unit) { back.requestFocus() }
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
internal fun Profile(actor: Performer, channel: Channel, apiKey: String, close: () -> Unit, select: (Suggestion) -> Unit) {
    var profile by remember(actor) { mutableStateOf<Discovery?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(actor, retry) {
        failed = false
        profile = withContext(Dispatchers.IO) { runCatching { Discover.load(channel, apiKey, actor) }.getOrNull() }
        failed = profile == null
    }
    Spotlight(close) {
        var expanded by remember { mutableStateOf(false) }
        var truncated by remember { mutableStateOf(false) }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Artwork(actor.photo, actor.name, Modifier.width(if (isTelevision(LocalContext.current)) 144.dp else 88.dp).aspectRatio(2f / 3f))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(actor.name, style = MaterialTheme.typography.headlineSmall, color = pearl, fontWeight = FontWeight.Bold)
                if (actor.role.isNotBlank()) Text(actor.role, color = Theme.accent)
                val bio = profile?.biography.orEmpty()
                if (bio.isNotBlank()) {
                    Text(bio, color = pearl, style = MaterialTheme.typography.bodyMedium,
                        maxLines = if (expanded) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis,
                        onTextLayout = { if (!expanded) truncated = it.hasVisualOverflow })
                    if (expanded || truncated) TextButton(onClick = { expanded = !expanded }) {
                        Text(if (expanded) "Show less" else "Full biography", color = pearl)
                    }
                } else if (profile != null) Text("Biography unavailable", color = secondaryText)
                if (failed) RemoteButton(onClick = { retry++ }) { Text("Retry profile") }
                else if (profile == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        Posters("Filmography", profile?.titles.orEmpty(), select)
    }
}

@Composable
internal fun DiscoveryRows(
    channel: Channel, providerCast: String, trailer: String,
    playVideo: (String, String) -> Unit, openTitle: (Channel) -> Unit,
    providerDirector:String="",trailerInHeader:Boolean=false, videoSeason:Int?=null
) = key(channel) {
    val apiKey = Ratings.tmdbKey
    var data by remember { mutableStateOf(Discovery()) }
    var related by remember { mutableStateOf(emptyList<Suggestion>()) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var actor by remember { mutableStateOf<Performer?>(null) }
    var preview by remember { mutableStateOf<Suggestion?>(null) }
    LaunchedEffect(apiKey, retry) {
        loading = true
        val result = withContext(Dispatchers.IO) {
            runCatching { if (apiKey.isBlank()) Discovery() else Discover.load(channel, apiKey) }
        }
        data = result.getOrDefault(Discovery())
        failed = result.isFailure
        if (data.titles.isEmpty()) related = withContext(Dispatchers.IO) { Discover.moreInGroup(channel) }
        loading = false
    }
    fun select(item: Suggestion) {
        if (item.local != null) {
            actor = null
            openTitle(item.local)
        } else preview = item
    }
    actor?.let { Profile(it, channel, apiKey, { actor = null }, ::select) }
    preview?.let { item ->
        Spotlight({ preview = null }) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Artwork(item.poster, item.title, Modifier.width(if (isTelevision(LocalContext.current)) 144.dp else 88.dp).aspectRatio(2f/3f))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(item.title, color = pearl, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(listOf(if (item.series) "Series" else "Film", item.year, item.role)
                        .filter { it.isNotBlank() }.joinToString("  ·  "), color = Theme.accent)
                    Text(item.overview.ifBlank { "Synopsis unavailable" }, color = pearl)
                }
            }
            Text("No match in your visible library", color = secondaryText, modifier = Modifier.padding(vertical = 10.dp))
            WhereToWatchCard(item.title, series = item.series, yearHint = item.year)
        }
    }
    Column(Modifier.fillMaxWidth()) {
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = Theme.accent)
        val tv=isTelevision(LocalContext.current)
        val fallbackDirectors=providerDirector.split(',', ';').map{it.trim()}.filter{it.isNotBlank()}.distinct()
        val directors=data.directors
        if (data.cast.isNotEmpty() || directors.isNotEmpty() || fallbackDirectors.isNotEmpty() || providerCast.isNotBlank()) {
            Heading("Cast & Crew")
            LazyRow(horizontalArrangement = Arrangement.spacedBy(if(tv) 4.dp else 8.dp)) {
                if(directors.isEmpty()) items(fallbackDirectors) { name ->
                    Row(Modifier.width(if(tv) ((if(channel.type=="series") 176 else 222)*Theme.tvScale).dp else 208.dp).clip(rounded).background(Theme.panel).padding(4.dp),verticalAlignment=Alignment.CenterVertically) {
                        Artwork("",name,Modifier.size(if(tv) 58.dp else 56.dp),CircleShape)
                        Caption(name,"Director",pearl,secondaryText)
                    }
                }
                items((directors+data.cast).distinctBy{it.id to it.role},key={it.id.toString()+":"+it.role}) { person ->
                    Highlight(Modifier.width(if(tv) ((if(channel.type=="series") 176 else 222)*Theme.tvScale).dp else 208.dp), { actor = person }) { primary, secondary ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Artwork(person.photo, person.name, Modifier.size(if(tv) (58*Theme.tvScale).dp else 56.dp), CircleShape)
                            Caption(person.name, person.role, primary, secondary)
                        }
                    }
                }
            }
            if(data.cast.isEmpty() && providerCast.isNotBlank()) {
                Text(providerCast,color=pearl,style=MaterialTheme.typography.bodySmall)
            }
        }
        val youtube=LocalYouTube.current
        val cached by produceState(emptyList<YouTubeVideo>(),youtube?.videos,youtube?.options,videoSeason,youtube?.enabled,youtube?.ready) {
            if(youtube==null || !youtube.ready || !youtube.enabled) { value=emptyList();return@produceState }
            val ids=youtube.options.channels.filter { it.enabled && it.group==VideoGroup.Entertainment }.map { it.id }.toSet()
            val uploads=youtube.videos
            value=withContext(Dispatchers.Default) {
                val terms=listOf(Ratings.clean(channel.name).first)
                uploads.filter { it.channel in ids && matchesVideo(it.title,terms,videoSeason,false) && it.current(System.currentTimeMillis()) && it.region==videoRegion() }
                    .sortedByDescending { it.published }.distinctBy { it.id }
            }
        }
        val allVideos = data.videos + if (youtubeKey.matches(trailer) && data.videos.none { it.key == trailer })
            listOf(Extra(trailer, "Trailer", "Trailer")) else emptyList()
        val videos=if(trailerInHeader && allVideos.size==1 && allVideos.single().key==trailer) emptyList() else allVideos
        val extras=cached.filterNot { it.id==trailer || allVideos.any { v -> v.key==it.id } }
        if (videos.isNotEmpty() || extras.isNotEmpty()) {
            Heading("Videos")
            val leading:androidx.compose.foundation.lazy.LazyListScope.()->Unit={
                items(videos.distinctBy { it.key }, key = { it.key }) { video ->
                    Highlight(Modifier.width(if(tv) (216*Theme.tvScale).dp else 210.dp), { playVideo(video.key, video.title) }) { primary, secondary ->
                        Column {
                            Box(contentAlignment = Alignment.Center) {
                                Artwork("https://i.ytimg.com/vi/" + video.key + "/mqdefault.jpg", "",
                                    Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                                Icon(Icons.Filled.PlayArrow, null, tint = ink,
                                    modifier = Modifier.size(if(tv) 22.dp else 32.dp).background(pearl, CircleShape).padding(5.dp))
                            }
                            Caption(video.title, video.type, primary, secondary)
                        }
                    }
                }
            }
            if(extras.isEmpty()) LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp),content=leading)
            else VideoRow(extras,false,true,leading)
        }
        if (data.titles.isNotEmpty()) Posters("Recommendations", data.titles, ::select,compact=tv)
        else Posters("More in " + channel.group, related, ::select,compact=tv)
        if (!loading && apiKey.isBlank()) Text("Add your TMDB key in Settings for cast profiles, videos and recommendations.",
            color = secondaryText, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 8.dp))
        if (!loading && !failed && apiKey.isNotBlank() && data == Discovery())
            Text("No TMDB extras found for this title", color = secondaryText, style = MaterialTheme.typography.bodySmall)
        if (!loading && failed) TextButton(onClick = { retry++ }) { Text("Couldn’t load TMDB extras · Retry", color = pearl) }
    }
}
