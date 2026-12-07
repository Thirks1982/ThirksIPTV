package com.thirks.iptv

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.Modifier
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

@Composable fun MovieDetailsScreen(movie: Channel, back: () -> Unit, play: () -> Unit, onChanged: () -> Unit = {}) {
    val ctx = LocalContext.current
    var onList by remember(movie) { mutableStateOf(Library.inWatch(Library.watch(), movie)) }
    val watchFocus = remember { FocusRequester() }
    LaunchedEffect(movie) { delay(150); runCatching { watchFocus.requestFocus() } }
    var info by remember(movie) { mutableStateOf<Map<String,String>>(emptyMap()) }
    var status by remember(movie) { mutableStateOf("Loading movie information...") }
    var rating by remember(movie) { mutableStateOf<Rating?>(null) }
    LaunchedEffect(movie) {
        val result = withContext(Dispatchers.IO) { runCatching { Store.client()?.movieInfo(movie.streamId).orEmpty() } }
        info = result.getOrDefault(emptyMap())
        status = if (result.isFailure || info.values.none { it.isNotBlank() }) "Additional provider information unavailable." else ""
    }
    LaunchedEffect(movie) { if (Ratings.enabled) rating = withContext(Dispatchers.IO) { runCatching { Ratings.lookup(movie.name, false) }.getOrNull() } }
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxSize().tvScroll(scroll).verticalScroll(scroll).padding(16.dp), verticalArrangement=Arrangement.spacedBy(12.dp)) {
        TextButton(onClick=back) { Text("Back to library") }
        Text(movie.name, style=MaterialTheme.typography.headlineMedium)
        Row(horizontalArrangement=Arrangement.spacedBy(16.dp)) {
            AsyncImage(model=info["movie_image"].orEmpty().ifBlank { movie.logo }, contentDescription=null, modifier=Modifier.width(120.dp).height(180.dp))
            Column(Modifier.weight(1f), verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text(listOf(info["releasedate"].orEmpty(), info["duration"].orEmpty(), info["genre"].orEmpty(), info["rating"].orEmpty().ifBlank { movie.rating }).filter { it.isNotBlank() }.joinToString(" | "))
                val scores = listOfNotNull(
                    rating?.imdb?.takeIf { it.isNotBlank() }?.let { "IMDb $it" + rating?.imdbVotes?.takeIf { v -> v.isNotBlank() }?.let { v -> " ($v)" }.orEmpty() },
                    rating?.tmdb?.takeIf { it.isNotBlank() && it != "0.0" }?.let { "TMDB $it" })
                if (scores.isNotEmpty()) Text(scores.joinToString("   ·   "), color=Color(0xFFFFD166), fontWeight=FontWeight.Bold)
                else if (!Ratings.enabled) Text("Add a free TMDB or OMDb key in Settings to show IMDb and TMDB scores.", color=Color(0xFF9FB4CA), style=MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Button(onClick=play, modifier=Modifier.focusRequester(watchFocus)) { Text("Watch now") }
                    OutlinedButton(onClick={ Library.toggleWatch(movie); onList = Library.inWatch(Library.watch(), movie); onChanged() }) { Text(if (onList) "✓ On watchlist" else "＋ Add to watchlist") }
                    rating?.trailer.orEmpty().takeIf { it.isNotBlank() }?.let { key ->
                        OutlinedButton(onClick={ runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$key")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }) { Text("▶ Trailer") } }
                }
            }
        }
        Text("Synopsis", style=MaterialTheme.typography.titleLarge)
        Text(info["plot"].orEmpty().ifBlank { info["description"].orEmpty() }.ifBlank { movie.plot }.ifBlank { rating?.overview.orEmpty() }.ifBlank { "Synopsis unavailable." })
        Text("Cast", style=MaterialTheme.typography.titleLarge)
        Text(info["cast"].orEmpty().ifBlank { info["actors"].orEmpty() }.ifBlank { "Cast unavailable." })
        Text("Director", style=MaterialTheme.typography.titleLarge)
        Text(info["director"].orEmpty().ifBlank { "Director unavailable." })
        if(status.isNotBlank()) Text(status)
    }
}
