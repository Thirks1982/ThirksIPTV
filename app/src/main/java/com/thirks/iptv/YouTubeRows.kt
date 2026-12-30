package com.thirks.iptv

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.Locale

private val highlights = Regex("""(?i)\b(highlights?|goals?|recap)\b""")
private val previews = Regex("""(?i)\b(preview|weigh[- ]?ins?|press conference|countdown|face[- ]?off|embedded|prelims?|before the bell)\b""")
private val fights = Regex("""(?i)\b(highlights?|knockouts?|full fight|free fight|interview|prelims?|fight highlights|recap)\b""")
private val tv = Regex("""(?i)\b(season|series|episode|limited series|s\d+)\b""")
private val trailer = Regex("""(?i)\b(trailer|teaser)\b""")
private val seasonNumber = Regex("""(?i)\b(?:season |series |s)0*(\d+)\b""")

internal fun videoRows(videos: List<YouTubeVideo>, options: VideoOptions, visible: Set<HomeRow> = HomeRow.entries.toSet()): Map<HomeRow,List<YouTubeVideo>> {
    val groups = options.channels.filter { it.enabled }.associate { it.id to it.group }
    val rows = mutableMapOf<HomeRow,MutableList<YouTubeVideo>>()
    for (v in videos.sortedByDescending { it.published }) {
        fun add(row: HomeRow) { if (row in visible) rows.getOrPut(row) { mutableListOf() }.add(v) }
        when (groups[v.channel]) {
            VideoGroup.Football -> {
                add(HomeRow.TeamVideos)
                if (highlights.containsMatchIn(v.title)) add(HomeRow.FootballVideos)
            }
            VideoGroup.Combat -> {
                if (previews.containsMatchIn(v.title)) add(HomeRow.FightPreviews)
                if (fights.containsMatchIn(v.title)) add(HomeRow.FightVideos)
            }
            VideoGroup.Entertainment -> if (trailer.containsMatchIn(v.title)) {
                if (tv.containsMatchIn(v.title)) add(HomeRow.TvTrailers)
                else if (Regex("(?i)\\b(movie|film|cinemas?|theaters?)\\b").containsMatchIn(v.title) ||
                    options.labels[v.channel] in listOf("Focus Features","Universal Pictures","Sony Pictures","Lionsgate"))
                    add(HomeRow.MovieTrailers)
            }
            null -> Unit
        }
    }
    return rows
}

internal fun matchesVideo(title: String, terms: List<String>, season: Int?, any: Boolean): Boolean {
    val text = discoveryName(title)
    fun match(term: String) = discoveryName(term).let { it.length >= 3 && it in text }
    if (terms.isEmpty() || !(if (any) terms.any(::match) else terms.all(::match))) return false
    val number = seasonNumber.find(title)?.groupValues?.get(1)?.toIntOrNull()
    return season == null || number == null || number == season
}

@Composable
internal fun rememberVideoRows(layout: HomeLayout): CachedRows<YouTubeVideo> {
    val state = LocalYouTube.current ?: return CachedRows(emptyMap(),true)
    val visible = remember(layout.hidden) { setOf(HomeRow.TeamVideos, HomeRow.FootballVideos,
        HomeRow.FightVideos, HomeRow.FightPreviews, HomeRow.MovieTrailers, HomeRow.TvTrailers).filter(layout::visible).toSet() }
    if (visible.isEmpty() || (state.ready && !state.enabled)) return CachedRows(emptyMap(),true)
    if (!state.ready) return CachedRows(emptyMap(),false)
    val videos = state.videos
    val options = state.options
    // An options change is intentional; a new video snapshot is an ordinary refresh.
    var prepared by remember(state) { mutableStateOf(false) }
    var result by remember(state, options) { mutableStateOf(emptyMap<HomeRow,List<YouTubeVideo>>()) }
    LaunchedEffect(videos, options, visible) {
        result = withContext(Dispatchers.Default) { videoRows(videos, options, visible) }
        prepared=true
    }
    return CachedRows(remember(result, visible) { result.filterKeys { it in visible } },prepared)
}

// Filtering stays local. Only the separate external search action shares the query with YouTube.
@Composable
internal fun VideoFilter(group: VideoGroup, terms: List<String>, season: Int? = null,
                         teams: Boolean = false, eventTime: Long? = null, ufcTitle: String? = null) {
    val state = LocalYouTube.current ?: return
    if (!state.ready || !state.enabled) return
    val ids = state.options.channels.filter { it.enabled && it.group == group }.map { it.id }.toSet()
    val searchTnt = ufcTitle != null && TNT_FIGHT_SPORTS in ids
    if (ids.isEmpty() || (state.videos.isEmpty() && !searchTnt)) return
    var show by remember(terms,season,eventTime,ufcTitle) { mutableStateOf(false) }
    val label = if (teams) "My Teams" else terms.joinToString(" · ") + (season?.let { " · Season $it" } ?: "")
    HomeCommand(onClick={show=!show},modifier=homeFocus("filter")) {
        Text(if (show) "Hide YouTube results" else "Filter cached YouTube videos · $label")
    }
    if (show) {
        val items = state.videos
        val results by produceState<List<YouTubeVideo>?>(null,items,ids,terms,season,eventTime,teams,ufcTitle) {
            value = withContext(Dispatchers.Default) {
                if (group == VideoGroup.Entertainment)
                    items.filter { it.channel in ids && matchesVideo(it.title,terms,season,teams) }
                        .sortedByDescending { it.published }
                else sportsVideoResults(items,ids,group,terms,teams,eventTime,ufcTitle)
            }
        }
        results?.let {
            if (it.isEmpty()) Text("No matching public uploads in cache")
            else VideoRow(it, group != VideoGroup.Entertainment)
        }
        if (searchTnt && ufcTitle != null) {
            val ctx = LocalContext.current
            var failed by remember { mutableStateOf(false) }
            HomeCommand(onClick={
                state.stop()
                failed = runCatching {
                    val url = tntFightSearch(terms,ufcTitle)
                    ctx.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)))
                }.isFailure
            }) { Text("Search TNT Fight Sports on YouTube · Spoilers possible") }
            if (failed) Text("Open YouTube or install a browser to search externally.")
        }
    }
}

internal fun maskVideo(sport: Boolean, protect: Boolean, scoresHidden: Boolean, revealed: Boolean) =
    sport && (protect || scoresHidden) && !revealed

@Composable
internal fun VideoRow(items: List<YouTubeVideo>, sport: Boolean,details:Boolean=false,
    leading:androidx.compose.foundation.lazy.LazyListScope.()->Unit={}) {
    val state = LocalYouTube.current ?: return
    val ctx = LocalContext.current
    val protected = state.options.protect
    val hide = sport && ctx.getSharedPreferences("sports_ui",0).getBoolean("hideScores",false)
    var selected by remember { mutableStateOf<YouTubeVideo?>(null) }
    var embed by remember { mutableStateOf(false) }
    var rejected by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val width = if(details) (216*Theme.tvScale).dp else if (compactHomeTv()) homeTvLandscapeWidth else 202.dp * LocalHomeSize.current.scale
    val px = with(LocalDensity.current) { width.roundToPx() }
    LazyRow(state=homeRowState(),horizontalArrangement=Arrangement.spacedBy(7.dp)) {
        leading()
        items(items.take(30),key={it.id}) { v ->
            var revealed by remember(v.id,protected,hide) { mutableStateOf(false) }
            val masked = maskVideo(sport,protected,hide,revealed)
            Highlight((if(details) Modifier else homeFocus(v.id)).width(width),{
                if (masked) revealed=true else { selected=v; failed=false; rejected=false }
            }) { primary, secondary ->
                Column {
                    if (masked) Text("Sports video · Reveal",color=primary)
                    else {
                        val art = v.thumbnail(px,px*9/16,DeviceMemory.budget.workers==1)
                        val file = art?.let { state.artwork["${v.id}-${it.width}"] }
                            ?: state.artwork.entries.firstOrNull { it.key.startsWith(v.id+"-") }?.value
                        if (file!=null) AsyncImage(file,null,Modifier.fillMaxWidth().aspectRatio(16f/9))
                        Text(v.title,color=primary,maxLines=3,style=MaterialTheme.typography.labelLarge)
                    }
                    Text("YouTube · ${v.publisher}",color=secondary,style=MaterialTheme.typography.labelSmall)
                    val duration = "%d:%02d".format(Locale.ROOT,v.seconds/60,v.seconds%60)
                    Text("${Instant.ofEpochMilli(v.published).atZone(ukZone).toLocalDate()} · $duration ${v.quality}",
                        color=secondary,style=MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
    selected?.let { chosen ->
        val v = items.firstOrNull { it.id == chosen.id }
        if (v == null || !v.current(System.currentTimeMillis()) || v.region != videoRegion()) {
            LaunchedEffect(chosen.id) { selected=null; embed=false; state.playing=false }
            return@let
        }
        fun close() { selected=null; embed=false; state.playing=false }
        DisposableEffect(v.id) { onDispose { state.playing=false } }
        if (embed && v.embed) TrailerPlayer(v.id,v.title,onUnavailable={
            rejected=true
            embed=false
            state.playing=false
        }) { close() }
        else AlertDialog(onDismissRequest=::close,title={ Text(v.title) },text={
            Column {
                Text("YouTube · ${v.publisher} · Playback stops any IPTV preview.")
                if (!v.embed || rejected) Text("Embedding unavailable. Open on YouTube.")
                if (failed) Text("Install YouTube or a browser to open this link.")
                SettingsButton(onClick={
                    state.stop()
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://www.youtube.com/watch?v=${v.id}"))) }
                        .onSuccess { close() }.onFailure { failed=true }
                }) { Text("Open on YouTube") }
            }
        },confirmButton={
            if (v.embed && !rejected) SettingsButton(onClick={state.stop(); state.playing=true; embed=true}) { Text("Play here") }
        },dismissButton={ SettingsButton(onClick=::close) { Text("Back") } })
    }
}
