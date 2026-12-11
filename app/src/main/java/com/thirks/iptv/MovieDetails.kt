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

private fun extractYoutubeId(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isBlank()) return ""
    val patterns = listOf(
        Regex("""(?:v=|/embed/|/v/|youtu\.be/|/shorts/)([A-Za-z0-9_-]{11})"""),
        Regex("""^([A-Za-z0-9_-]{11})$""")
    )
    for (p in patterns) {
        p.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
    }
    return trimmed
}

@Composable
fun MovieDetailsScreen(
    movie: Channel,
    back: () -> Unit,
    play: () -> Unit,
    onChanged: () -> Unit = {},
    onTrailer: (String) -> Unit = {}
) {
    var onList by remember(movie) { mutableStateOf(Library.inWatch(Library.watch(), movie)) }
    val watchFocus = remember { FocusRequester() }
    LaunchedEffect(movie) { delay(150); runCatching { watchFocus.requestFocus() } }
    var info by remember(movie) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var status by remember(movie) { mutableStateOf("Loading movie information...") }
    var rating by remember(movie) { mutableStateOf<Rating?>(null) }

    LaunchedEffect(movie) {
        val result = withContext(Dispatchers.IO) { runCatching { Store.client()?.movieInfo(movie.streamId).orEmpty() } }
        info = result.getOrDefault(emptyMap())
        status = if (result.isFailure || info.values.none { it.isNotBlank() }) "Additional provider information unavailable." else ""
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
    val scroll = rememberScrollState()
    Column(
        Modifier
            .fillMaxSize()
            .tvScroll(scroll)
            .verticalScroll(scroll)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TextButton(onClick = back) { Text("‹ Back to library") }
        val backdrop=info["backdrop"].orEmpty()
        Box(Modifier.fillMaxWidth().glass(RoundedCornerShape(24.dp))) {
            if(backdrop.startsWith("http")) {
                AsyncImage(model=coil.request.ImageRequest.Builder(ctx).data(backdrop).crossfade(200).build(),contentDescription=null,modifier=Modifier.matchParentSize(),contentScale=ContentScale.Crop)
                Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(Theme.base.copy(alpha=0.98f),Theme.base.copy(alpha=0.84f),Theme.base.copy(alpha=0.62f)))))
            }
            Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text(cleanPosterTitle(movie.name), style = MaterialTheme.typography.headlineMedium, fontWeight=FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            AsyncImage(
                model = info["movie_image"].orEmpty().ifBlank { movie.logo },
                contentDescription = null,
                modifier = Modifier
                    .width(if(tv) 150.dp else 100.dp)
                    .height(if(tv) 225.dp else 150.dp).clip(RoundedCornerShape(12.dp)),
                contentScale=ContentScale.Crop
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    listOf(
                        info["releasedate"].orEmpty(),
                        info["duration"].orEmpty(),
                        info["genre"].orEmpty(),
                        info["rating"].orEmpty().ifBlank { movie.rating }
                    ).filter { it.isNotBlank() }.joinToString(" | ")
                )
                val scores = listOfNotNull(
                    rating?.imdb?.takeIf { it.isNotBlank() }?.let { "IMDb $it" + rating?.imdbVotes?.takeIf { v -> v.isNotBlank() }?.let { v -> " ($v)" }.orEmpty() },
                    rating?.tmdb?.takeIf { it.isNotBlank() && it != "0.0" }?.let { "TMDB $it" }
                )
                if (scores.isNotEmpty()) {
                    Text(scores.joinToString("   ·   "), color = Color(0xFFFFD166), fontWeight = FontWeight.Bold)
                } else if (!Ratings.enabled) {
                    Text(
                        "Add a free TMDB or OMDb key in Settings to show IMDb and TMDB scores.",
                        color = Color(0xFF9FB4CA),
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    RemoteButton(onClick = play, modifier = Modifier.focusRequester(watchFocus)) { Text("Watch now") }
                    RemoteButton(onClick = {
                        Library.toggleWatch(movie)
                        onList = Library.inWatch(Library.watch(), movie)
                        onChanged()
                    }) {
                        Text(if (onList) "✓ On watchlist" else "＋ Add to watchlist")
                    }
                    if (trailerId.isNotBlank()) {
                        RemoteButton(onClick = { onTrailer(trailerId) }) { Text("▶ Trailer") }
                    }
                }
            }
        }
            }
        }
        WhereToWatchCard(movie.name)
        Text("Synopsis", style = MaterialTheme.typography.titleLarge)
        Text(
            info["plot"].orEmpty()
                .ifBlank { info["description"].orEmpty() }
                .ifBlank { movie.plot }
                .ifBlank { rating?.overview.orEmpty() }
                .ifBlank { "Synopsis unavailable." }
        )
        Text("Cast", style = MaterialTheme.typography.titleLarge)
        Text(info["cast"].orEmpty().ifBlank { info["actors"].orEmpty() }.ifBlank { "Cast unavailable." })
        Text("Director", style = MaterialTheme.typography.titleLarge)
        Text(info["director"].orEmpty().ifBlank { "Director unavailable." })
        if (status.isNotBlank()) Text(status)
    }
}
