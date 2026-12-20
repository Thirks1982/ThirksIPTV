package com.thirks.iptv

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

private data class WatchOptions(
    val matches: List<SportsChannelMatch>,
    val listings: List<EventBroadcast>
)

private data class WatchListings(val broadcasts: List<EventBroadcast>, val rights: List<CompetitionBroadcastRight>)
private val watchListings = boundedSportsMap<SportEvent,WatchListings>(96)

@Composable
internal fun FixtureChannels(e: SportEvent, live: List<Channel>, play: (Channel) -> Unit, close: () -> Unit) {
    val ctx = LocalContext.current.applicationContext
    val tv=isTelevision(ctx)
    val quality = remember(ctx) { LiveQuality(ctx) }
    val links=remember(ctx){FocusChannelLinks(ctx)}
    val linkRevision=FocusChannelLinks.revision.intValue
    val event = remember(e) { Sports.broadcastEvent(e) }
    val hideScores = remember(ctx) { ctx.getSharedPreferences("sports_ui",0).getBoolean("hideScores",false) }
    var international by rememberSaveable(e.id) { mutableStateOf(false) }
    var comparison by rememberSaveable(e.id) { mutableStateOf(false) }
    var directory by rememberSaveable(e.id) { mutableStateOf(false) }
    var details by rememberSaveable(e.id) { mutableStateOf(false) }
    var options by remember(event,live) { mutableStateOf<WatchOptions?>(null) }
    var loading by remember(event,live) { mutableStateOf(true) }
    var refresh by remember(event.id) { mutableIntStateOf(0) }
    var handledRefresh by remember(event.id) { mutableIntStateOf(0) }
    val cacheKey = remember(event) { event.copy(score="",liveStatus="",scorers=null,keyIncidents=null) }
    LaunchedEffect(event,live,refresh) {
        loading = true
        val active = !Sports.finished(event,System.currentTimeMillis())
        val initial = watchListings[cacheKey]
        fun matches(listings: WatchListings) = WatchOptions(
            if (active) SportsChannelMatching.candidates(event,live,listings.broadcasts,listings.rights,Epg::forChannel)
            else emptyList(), listings.broadcasts)
        options = withContext(Dispatchers.IO) {
            matches(initial ?: WatchListings(event.broadcasts.orEmpty(),emptyList()))
        }
        val force = refresh != handledRefresh
        if (event.kind!="guide" && (initial==null || force)) {
            options = withContext(Dispatchers.IO) {
                val found = SportsMetadata.broadcasters(ctx,event,force)
                val listings = WatchListings(found.ifEmpty { initial?.broadcasts ?: event.broadcasts.orEmpty() },
                    SportsMetadata.rights(ctx,event).ifEmpty { initial?.rights.orEmpty() })
                watchListings[cacheKey] = listings
                matches(listings)
            }
        }
        handledRefresh = refresh
        if (!active) directory = options?.listings?.isNotEmpty() == true
        loading = false
    }
    var linking by rememberSaveable(event.id) { mutableStateOf(false) }
    if (linking) {
        FocusLinkDialog(event,live,quality,links) { linking=false }
        return
    }
    if (details) {
        MatchDetailsDialog(e) { details = false }
        return
    }
    val matches = remember(options,quality,linkRevision,event,live) {
        SportsChannelMatching.rank(links.candidates(event,live,quality)+options?.matches.orEmpty(),quality)
            .sortedBy(SportsChannelMatching::watchPriority)
            .distinctBy { LiveIdentity.source(it.channel) }.take(40)
    }
    val recommended = matches.firstOrNull()
    val shown = if (comparison) matches else remember(matches,quality) {
        matches.distinctBy { quality.key(it.channel) to it.territory }
    }
    val alternatives = shown.drop(1)
    val confirmed = alternatives.filter { SportsChannelMatching.watchPriority(it)<=1 }
    val fallbacks = alternatives - confirmed.toSet()
    val local = fallbacks.filter { it.territory in setOf("UK","") || it.evidence in setOf(ChannelEvidence.Linked,ChannelEvidence.ClubChannel) }
    val overseas = fallbacks - local.toSet()
    val listings = options?.listings.orEmpty().sortedBy{SportsChannelMatching.territory(it.territory)!="UK"}
    fun watch(c: Channel) { play(c); close() }
    AlertDialog(
        onDismissRequest = close,
        modifier = if(tv) Modifier.widthIn(max=720.dp).fillMaxWidth(.86f) else Modifier,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=!tv),
        containerColor = Theme.panel,
        title = { Text("Where to watch") },
        text = {
            LazyColumn(Modifier.heightIn(max=440.dp),verticalArrangement=Arrangement.spacedBy(sportsDp(tv,8,4))) {
                item {
                    Text(if (event.kind=="football") "${event.home} v ${event.away}" else event.title,
                        style=MaterialTheme.typography.titleSmall)
                }
                if (recommended!=null) item {
                    Text("Recommended",fontWeight=FontWeight.Bold,color=Theme.accent)
                    WatchChannel(recommended,quality,comparison,hideScores,
                        if (recommended.evidence in setOf(ChannelEvidence.Guide,ChannelEvidence.Broadcaster) &&
                            Sports.liveNow(event,System.currentTimeMillis())) "Watch live" else "Watch channel",
                        play=::watch)
                } else if (!loading) item {
                    Text(if (event.phase=="post") "Past event · historical listings" else "No matching IPTV channel found.")
                }
                if (loading) item { Text("Checking broadcaster listings…") }
                if (confirmed.isNotEmpty()) {
                    item { Text("Confirmed channels",fontWeight=FontWeight.Bold,color=Theme.accent) }
                    items(confirmed,key={ LiveIdentity.source(it.channel) }) {
                        WatchChannel(it,quality,comparison,hideScores,play=::watch)
                    }
                }
                if (event.kind=="football" && event.phase!="post") item {
                    DetailCommand(onClick={ linking=true }) { Text("Link channel to match or club") }
                }
                if (matches.isNotEmpty()) item {
                    DetailCommand(onClick={ comparison=!comparison }) {
                        Text(if (comparison) "Hide quality comparison" else "Compare channel quality")
                    }
                }
                if (local.isNotEmpty()) {
                    item { Text("Alternative channels",fontWeight=FontWeight.Bold,color=Theme.accent) }
                    items(local,key={ LiveIdentity.source(it.channel) }) {
                        WatchChannel(it,quality,comparison,hideScores,play=::watch)
                    }
                }
                if (overseas.isNotEmpty()) item {
                    DetailCommand(onClick={ international=!international }) {
                        Text(if (international) "Hide international alternatives" else "International alternatives (${overseas.size})")
                    }
                }
                if (international) items(overseas,key={ LiveIdentity.source(it.channel) }) {
                    WatchChannel(it,quality,comparison,hideScores,play=::watch)
                }
                if (listings.isNotEmpty()) item {
                    DetailCommand(onClick={ directory=!directory }) {
                        Text(if (directory) "Hide broadcasters" else "Event broadcasters (${listings.size})")
                    }
                }
                if (directory) items(listings) { listing ->
                    Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            if (listing.logo.startsWith("https://"))
                                AsyncImage(listing.logo,null,Modifier.size(sportsDp(tv,34,26)),contentScale=ContentScale.Fit)
                            Column {
                                Text("${listing.service} · ${listing.territory}",fontWeight=FontWeight.SemiBold)
                                Text(listOf(listing.source,listing.language,listing.segment,
                                    when { listing.streaming==true -> "Streaming service"; listing.linear -> "TV listing"; else -> "Linear IPTV availability unverified" })
                                    .filter { it.isNotBlank() }.joinToString(" · "),style=MaterialTheme.typography.labelSmall)
                            }
                        }
                        matches.filter { it.evidence in setOf(ChannelEvidence.Guide,ChannelEvidence.Broadcaster) &&
                            SportsChannelMatching.listingMatch(it.channel,listing,it.territory) }.forEach {
                            WatchChannel(it,quality,comparison,hideScores,play=::watch)
                        }
                    }
                }
                if (event.kind=="football") item {
                    DetailCommand(onClick={ details=true }) { Text("Match details") }
                }
            }
        },
        dismissButton={ DetailCommand(onClick={ refresh++ },enabled=!loading) { Icon(Icons.Filled.Refresh,"Refresh channel matches") } },
        confirmButton={ DetailCommand(onClick=close) { Text("Close") } }
    )
}

@Composable
private fun WatchChannel(
    match: SportsChannelMatch,
    quality: LiveQuality,
    comparison: Boolean,
    hideScores: Boolean,
    action: String? = null,
    play: (Channel) -> Unit
) {
    val tv=isTelevision(LocalContext.current)
    val c = match.channel
    val observed = remember(c,quality) { quality.result(c) }
    Column(verticalArrangement=Arrangement.spacedBy(3.dp)) {
        DetailCommand(onClick={ play(c) },modifier=Modifier.fillMaxWidth()) {
            if (!c.logo.startsWith("https://") && match.logo?.startsWith("https://")==true) {
                AsyncImage(match.logo,null,Modifier.size(sportsDp(tv,28,22)),contentScale=ContentScale.Fit)
            } else ChannelLogo(c,Modifier.size(sportsDp(tv,28,22)))
            Spacer(Modifier.width(8.dp))
            Text(listOfNotNull(action,LiveIdentity.displayName(c)).joinToString(" · "),Modifier.weight(1f))
            if(tv) Text("${match.evidence.label} · ${match.territory.ifBlank { "Region unknown" }}",style=MaterialTheme.typography.labelSmall)
        }
        val region = match.territory.ifBlank { "Region unknown" }
        if(!tv) Text("${match.evidence.label} · $region",style=MaterialTheme.typography.labelMedium)
        if (!hideScores || match.evidence!=ChannelEvidence.Guide)
            Text(match.reason,style=MaterialTheme.typography.labelSmall)
        if (comparison) {
            val height = observed?.height?.takeIf { it>0 }
            val advertisedHeight = LiveIdentity.advertisedHeight(c).takeIf { it>0 }
            Text("Resolution · " + (height?.let { "observed ${it}p" }
                ?: advertisedHeight?.let { "advertised ${it}p" } ?: "unknown"),
                style=MaterialTheme.typography.labelMedium)
            val format = observed?.format.orEmpty()
            val labels = LiveIdentity.labels(c)
            val hdr = Regex("""(?i)\b(?:HDR10\+?|HDR|HLG|Dolby Vision|SDR)\b""").find(format)?.value
            val fps = Regex("""(?i)\b\d+(?:\.\d+)? fps\b""").find(format)?.value
            val advertisedHdr = labels.firstOrNull { it.startsWith("HDR") || it=="HLG" }
            val advertisedFps = labels.firstOrNull { it.endsWith("FPS") }
            Text("HDR · " + (hdr ?: advertisedHdr?.let { "advertised $it" } ?: "unknown") +
                "   FPS · " + (fps ?: advertisedFps?.let { "advertised $it" } ?: "unknown"),
                style=MaterialTheme.typography.labelSmall)
            if (observed!=null) {
                Text(listOfNotNull("Last session ${observed.outcome.lowercase()}",
                    observed.startupMs?.let { "${it} ms startup" },
                    "${observed.bufferingMs} ms buffering",
                    observed.dropped?.let { "$it dropped frames" }).joinToString(" · "),
                    style=MaterialTheme.typography.labelSmall)
                Text("Last session · " + DateFormat.getDateTimeInstance().format(Date(observed.observedAt)),
                    style=MaterialTheme.typography.labelSmall)
            } else Text("Reliability unknown · No playback observation",style=MaterialTheme.typography.labelSmall)
        }
    }
}
