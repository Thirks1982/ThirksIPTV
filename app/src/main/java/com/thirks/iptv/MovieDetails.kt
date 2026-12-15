package com.thirks.iptv

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import kotlinx.coroutines.delay
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun extractYoutubeId(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isBlank()) return ""
    val patterns = listOf(
        Regex("""(?:v=|/embed/|/v/|youtu\.be/|/shorts/)([A-Za-z0-9_-]{11})"""),
        Regex("""^([A-Za-z0-9_-]{11})$""")
    )
    for (p in patterns) {
        p.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
    }
    return ""
}

@Composable
fun MovieDetailsScreen(
    movie: Channel,
    back: () -> Unit,
    play: () -> Unit,
    onChanged: () -> Unit = {},
    onTrailer: (String) -> Unit = {},
    onArtworkChanged: (String) -> Unit = {},
    openTitle: (Channel) -> Unit,
    playVideo: (String, String) -> Unit,
    canInspect: Boolean = false,
    agent: String = "",
    onStartOver: () -> Unit = play
) {
    var onList by remember(movie) { mutableStateOf(Library.inWatch(Library.watch(), movie)) }
    val watchFocus = remember { FocusRequester() }
    LaunchedEffect(movie) { delay(150); runCatching { watchFocus.requestFocus() } }
    var info by remember(movie) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var status by remember(movie) { mutableStateOf("Loading movie information...") }
    var rating by remember(movie) { mutableStateOf<Rating?>(null) }

    LaunchedEffect(movie) {
        val result = withContext(Dispatchers.IO) { runCatching { Store.client()?.movieInfo(movie.streamId,true).orEmpty() } }
        info = result.getOrDefault(emptyMap())
        MovieQuality.save(movie,info["qualityLines"]?.toIntOrNull() ?: 0,
            info["qualityTags"].orEmpty().split('|').filter { it.isNotBlank() },false)
        status = if (result.isFailure || info.none { !it.key.startsWith("quality") && it.value.isNotBlank() }) "Additional provider information unavailable." else ""
    }
    LaunchedEffect(movie) {
        if (Ratings.enabled) {
            rating = withContext(Dispatchers.IO) { runCatching { Ratings.lookup(movie.name, false) }.getOrNull() }
        }
    }

    val trailerId = remember(rating, info) {
        extractYoutubeId(rating?.trailer.orEmpty())
            .ifBlank { extractYoutubeId(info["youtube_trailer"].orEmpty()) }
    }

    val ctx=LocalContext.current
    val tv=isTelevision(ctx)
    var fallbackArt by remember(movie){mutableStateOf("")}
    LaunchedEffect(movie,info["backdrop"]) {
        if(!info["backdrop"].orEmpty().startsWith("http")) fallbackArt=withContext(Dispatchers.IO){Ratings.backdrop(movie.name)}
    }
    val poster=movie.logo.takeIf{it.startsWith("http")} ?: info["movie_image"].orEmpty()
    val backdrop=info["backdrop"].orEmpty().takeIf{it.startsWith("http")} ?: fallbackArt
    SideEffect { onArtworkChanged(backdrop.takeIf{it.startsWith("http")} ?: poster) }
    val scroll = rememberScrollState()
    Column(
        Modifier.fillMaxSize().tvScroll(scroll).verticalScroll(scroll).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TextButton(onClick = back) { Text("‹ Back") }
        DetailArtworkPanel(cleanPosterTitle(movie.name),poster,backdrop,if(tv) 146.dp else 104.dp) {
            Text(listOf(info["releasedate"].orEmpty(),info["duration"].orEmpty(),info["genre"].orEmpty(),info["rating"].orEmpty().ifBlank{movie.rating}).filter{it.isNotBlank()}.joinToString(" · "),color=Color.LightGray,style=MaterialTheme.typography.bodySmall)
            val scores=listOfNotNull(rating?.imdb?.takeIf{it.isNotBlank()}?.let{"IMDb $it"+rating?.imdbVotes?.takeIf{v->v.isNotBlank()}?.let{v->" ($v)"}.orEmpty()},rating?.tmdb?.takeIf{it.isNotBlank() && it!="0.0"}?.let{"TMDB $it"})
            if(scores.isNotEmpty()) Text(scores.joinToString(" · "),color=Color(0xFFFFD166),fontWeight=FontWeight.Bold)
            else if(!Ratings.enabled) Text("Add a TMDB or OMDb key in Settings for ratings.",color=Color.LightGray,style=MaterialTheme.typography.labelSmall)
            if(movie.type=="movie") {
                val quality=remember(movie,MovieQuality.revision){ MovieQuality.summary(movie,true) }
                val measured=MovieQuality.measured(movie)
                val label=if(measured) "Stream" else "Listed"
                if(quality.isNotBlank()) Text("$label · $quality",color=Color(0xFF81E6ED),style=MaterialTheme.typography.labelLarge)
            }
            info["qualityBitrate"]?.toLongOrNull()?.takeIf { it > 0 }?.let {
                Text("Provider bitrate · $it kbps",color=Color.LightGray,style=MaterialTheme.typography.labelSmall)
            }
            Text(info["plot"].orEmpty().ifBlank{info["description"].orEmpty()}.ifBlank{movie.plot}.ifBlank{rating?.overview.orEmpty()},color=Color.White,maxLines=if(tv) 3 else 2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis,style=MaterialTheme.typography.bodyMedium)
            Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
                val resume=Library.resumeFrom(movie)
                RemoteButton(onClick=play,modifier=Modifier.focusRequester(watchFocus)){Text(if(resume>0) "Resume · "+fmtTime(resume) else "Watch now")}
                if(resume>0) RemoteButton(onClick=onStartOver){Text("Start from beginning")}
                RemoteButton(onClick={Library.toggleWatch(movie);onList=Library.inWatch(Library.watch(),movie);onChanged()}){Text(if(onList) "✓ On watchlist" else "＋ Add to watchlist")}
                if(movie.type=="movie") {
                    val watched=Library.isWatched(movie)
                    RemoteButton(onClick={Library.setWatched(movie,!watched)}) {
                        Text(if(watched) "✓ Watched · Mark unwatched" else "Mark as watched")
                    }
                }
                if(trailerId.isNotBlank()) RemoteButton(onClick={onTrailer(trailerId)}){Text("▶ Trailer")}
            }
        }
        if(MovieProbe.enabled && MovieProbe.supports(movie)) {
            var attempt by remember(movie) { mutableIntStateOf(0) }
            var handled by remember(movie) { mutableIntStateOf(0) }
            var checking by remember(movie) { mutableStateOf(false) }
            var failed by remember(movie) { mutableStateOf(false) }
            val automatic=MovieQuality.autoCheck
            LaunchedEffect(movie,canInspect,attempt,automatic) {
                if(attempt>0 && attempt==handled) return@LaunchedEffect
                if(!canInspect || (attempt==0 && (!automatic || MovieQuality.measured(movie)))) return@LaunchedEffect
                if(attempt==0) delay(1200)
                handled=attempt
                checking=true
                failed=false
                try { failed=!MovieProbe.inspect(movie,agent) }
                finally { checking=false }
            }
            RemoteButton(onClick={ if(canInspect && !checking) attempt++ }) {
                Text(when {
                    !canInspect -> "Stop playback to check quality"
                    checking -> "Checking stream…"
                    MovieQuality.measured(movie) -> "Recheck stream quality"
                    else -> "Check stream quality"
                })
            }
            if(failed) Text("Couldn’t verify this stream. Playback can still detect quality.",color=Color.LightGray)
        }
        if(movie.type=="episode") {
            val parent=Store.visible("series").firstOrNull{it.seriesId.isNotBlank() && it.seriesId==movie.seriesId}
            val match=Regex("(?i)S(\\d+)E(\\d+)").find(movie.name)
            val season=match?.groupValues?.get(1)?.toIntOrNull()
            val ep=match?.groupValues?.get(2)?.toIntOrNull()
            val inferred=movie.name.replace(Regex("(?i)^S\\d+E\\d+\\s*"),"").substringBefore(" - S").replace(Regex("(?i)^[A-Z]{2}\\s*-\\s*"),"").trim()
            val show=parent?.name ?: inferred
            if(season!=null && ep!=null && show.isNotBlank()) EpisodeStreamingOptions(show,"",season,ep)
            else Text("Episode streaming lookup needs a series title and episode number.")
            if(parent!=null) WhereToWatchCard(parent.name,series=true)
        } else {
            DiscoveryRows(movie, info["cast"].orEmpty().ifBlank { info["actors"].orEmpty() },
                extractYoutubeId(info["youtube_trailer"].orEmpty()).ifBlank { trailerId }, playVideo, openTitle)
            WhereToWatchCard(movie.name)
        }
        Text("Synopsis", style = MaterialTheme.typography.titleLarge)
        Text(
            info["plot"].orEmpty()
                .ifBlank { info["description"].orEmpty() }
                .ifBlank { movie.plot }
                .ifBlank { rating?.overview.orEmpty() }
                .ifBlank { "Synopsis unavailable." }
        )
        info["director"]?.takeIf { it.isNotBlank() }?.let {
            Text("Director", style = MaterialTheme.typography.titleLarge)
            Text(it)
        }
        if (status.isNotBlank()) Text(status)
    }
}
