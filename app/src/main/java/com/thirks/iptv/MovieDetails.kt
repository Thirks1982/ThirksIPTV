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
    var where by remember(movie){mutableStateOf(false)}
    val year=detailsYear(movie.releaseYear.orEmpty().ifBlank{info["releasedate"].orEmpty()}.ifBlank{Ratings.clean(movie.name).second.orEmpty()})
    val score=detailsScore(info["rating"].orEmpty().ifBlank{movie.rating}.ifBlank{rating?.tmdb.orEmpty()})
    val meta=listOf(year,score.takeIf{it.isNotBlank()}?.let{"★ $it"}.orEmpty(),detailsRuntime(info["duration"].orEmpty().ifBlank{movie.episodeRuntime.orEmpty()})).filter{it.isNotBlank()}.joinToString(" · ")
    if(where) AlertDialog(onDismissRequest={where=false},title={Text("Where to Watch")},text={
        Column(Modifier.heightIn(max=320.dp).verticalScroll(rememberScrollState())){WhereToWatchCard(movie.name,initiallyExpanded=true)}
    },confirmButton={TextButton(onClick={where=false}){Text("Close")}})
    Column(
        Modifier.fillMaxSize().tvScroll(scroll).verticalScroll(scroll).padding(if(tv) 4.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(if(tv) 4.dp else 10.dp)
    ) {
        DetailActions {
            DetailCommand(back){Text("‹ Back")}
            DetailCommand({Library.toggleWatch(movie);onList=Library.inWatch(Library.watch(),movie);onChanged()}){Text(if(onList) "✓ On watchlist" else "Add to watchlist")}
            if(movie.type=="movie") {
                val watched=Library.isWatched(movie)
                DetailCommand({Library.setWatched(movie,!watched)}){Text(if(watched) "Mark as unwatched" else "Mark as watched")}
            }
            if(trailerId.isNotBlank()) DetailCommand({onTrailer(trailerId)}){Text("▶ Trailer")}
        }
        val artKey="title|"+movie.type+"|"+movie.name+"|"+movie.releaseYear
        val chosen=selectedArtwork(artKey)
        AiAction(AiTask.MOVIE,artKey,selected=chosen) {
            movieLookup(movie.name,year,false)
        }
        DetailArtworkPanel(cleanPosterTitle(movie.name),poster,backdrop,if(tv) (104*Theme.tvScale).dp else 104.dp,metadata=meta,chosen=chosen.value) {
            val scores=listOfNotNull(rating?.imdb?.takeIf{it.isNotBlank()}?.let{"IMDb ${detailsScore(it)}"+rating?.imdbVotes?.takeIf{v->v.isNotBlank()}?.let{v->" ($v)"}.orEmpty()},rating?.tmdb?.takeIf{it.isNotBlank() && it!="0.0"}?.let{"TMDB ${detailsScore(it)}"})
            if(scores.isNotEmpty())Text(scores.joinToString(" · "),style=MaterialTheme.typography.labelSmall,color=Theme.accent)
            if(movie.type=="movie") {
                val quality=remember(movie,MovieQuality.revision){MovieQuality.summary(movie,true)}
                if(quality.isNotBlank())Text((if(MovieQuality.measured(movie)) "Stream" else "Listed")+" · "+quality,style=MaterialTheme.typography.labelSmall,color=Theme.accent)
            }
            info["qualityBitrate"]?.toLongOrNull()?.takeIf{it>0}?.let{Text("Provider bitrate · $it kbps",style=MaterialTheme.typography.labelSmall,color=Color.LightGray)}
            DetailSynopsis(info["plot"].orEmpty().ifBlank{info["description"].orEmpty()}.ifBlank{movie.plot}.ifBlank{rating?.overview.orEmpty()}.ifBlank{"Synopsis unavailable."})
            DetailActions {
                val resume=Library.resumeFrom(movie)
                DetailCommand(play,modifier=Modifier.focusRequester(watchFocus)){Text(if(resume>0) "Resume · "+fmtTime(resume) else "Watch now")}
                if(resume>0)DetailCommand(onStartOver){Text("Start from beginning")}
                if(movie.type!="episode")DetailCommand({where=true}){Text("Where to Watch")}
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
                trailerId, playVideo, openTitle,providerDirector=info["director"].orEmpty(),trailerInHeader=trailerId.isNotBlank())
        }
        if (status.isNotBlank()) Text(status)
    }
}
