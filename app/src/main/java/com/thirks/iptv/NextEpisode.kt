package com.thirks.iptv

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class EpisodePlaybackContext(val details: TitleDetails? = null, val meta: StMeta? = null,
    val target:VodTarget?=null,val filters:VodFilters=VodFilters(),val shuffled:Set<EpisodeNumber>?=null,
    val choice:StreamChoice?=null)

private data class EpisodeSuggestion(
    val number: EpisodeNumber,
    val title: Channel,
    val local: List<Channel>,
    val streamIds: List<String>,
    val aliases: List<String>
)

internal fun nextEpisodeNumber(current: EpisodeNumber, available: List<EpisodeNumber>): EpisodeNumber? =
    available.filter { it > current && it.episode > 0 && (it.season>0 || current.season==0) }.minOrNull()

private suspend fun suggestEpisode(
    current: Channel, context: EpisodePlaybackContext?, cachedEpisodes: List<Channel>
): EpisodeSuggestion? {
    val details = context?.details
    context?.target?.number?.let { n ->
        if(details!=null) {
            val numbers=details.availableEpisodes()
            val next=if(context.shuffled==null) nextEpisodeNumber(n,numbers)
                else shufflePool(numbers,context.shuffled).firstOrNull()
            if(next==null) return null
            val t=details.target(next)
            return EpisodeSuggestion(next,t.title,t.local,t.ids,t.aliases)
        }
    }
    val episodeId = current.streamId.removePrefix("series:")
    val detailsMeta = details?.let { d -> d.group.listings.mapNotNull { d.metadata[it] ?: it.meta } }.orEmpty()
    val currentNumber = episodeNumber(current.catalogueEpisode.orEmpty()) ?: episodeNumber(current.name)
        ?: (detailsMeta + listOfNotNull(context?.meta)).flatMap { it.videos }.firstOrNull { it.id==episodeId }
            ?.let { EpisodeNumber(it.season,it.episode) }
        ?: Regex("""^tt\d+:(\d+):(\d+)$""").matchEntire(episodeId)?.destructured?.let { (s,e) ->
            val season=s.toIntOrNull()
            val episode=e.toIntOrNull()
            if (season!=null && episode!=null) EpisodeNumber(season,episode) else null
        } ?: return null
    val iptv = details?.episodes?.values?.flatten().orEmpty()
    val sameSeries = if (current.type=="episode" && current.seriesId.isNotBlank()) {
        (cachedEpisodes + iptv).filter { it.type=="episode" && it.seriesId==current.seriesId }.ifEmpty {
            withContext(Dispatchers.IO) {
                runCatching { Store.client()?.episodes(current.seriesId).orEmpty() }.getOrDefault(emptyList())
            }
        }
    } else emptyList()
    var meta = context?.meta
    if (current.type=="addon" && detailsMeta.isEmpty() && meta==null) {
        val imdb = episodeId.substringBefore(':').takeIf { it.matches(Regex("""tt\d+""")) } ?: return null
        val name = current.name.replace(Regex("""(?i)\s+S\d+E\d+.*$"""),"")
        val seed = StMeta(imdb,"series",name,poster=current.logo)
        meta = withContext(Dispatchers.IO) {
            Addons.saved().firstNotNullOfOrNull { url ->
                runCatching {
                    val addon = Stremio.load(url)
                    if (Stremio.supports(addon,"meta","series",imdb))
                        Stremio.fullMeta(seed,listOf(addon),url).takeIf { it.videos.isNotEmpty() }
                    else null
                }.getOrNull()
            }
        }
    }
    val now = java.time.Instant.now()
    val videos = (detailsMeta + listOfNotNull(meta)).flatMap { it.videos }.filter { video ->
        val release = video.released?.takeIf { it.isNotBlank() }
        val time = release?.let { runCatching { java.time.Instant.parse(it) }.getOrNull() }
        val date = release?.let { runCatching { java.time.LocalDate.parse(it.take(10)) }.getOrNull() }
        if (time!=null) time<=now else date==null || date<=now.atZone(java.time.ZoneOffset.UTC).toLocalDate()
    }
    val local = (sameSeries + iptv).filter { it.type=="episode" && it.url.isNotBlank() }.distinctBy { it.url }
    val number = nextEpisodeNumber(currentNumber,local.mapNotNull { episodeNumber(it.name) } +
        videos.map { EpisodeNumber(it.season,it.episode) }) ?: return null
    val matchingLocal = local.filter { episodeNumber(it.name)==number }
        .sortedByDescending { current.seriesId.isNotBlank() && it.seriesId==current.seriesId }
    val ids = videos.filter { it.season==number.season && it.episode==number.episode }.map { it.id }
    val title = details?.card ?: meta?.let(::stremioChannel) ?: matchingLocal.firstOrNull() ?: return null
    val streamIds = if (ids.isNotEmpty()) (ids + details?.let { streamTargets(it.group,it.metadata,number) }.orEmpty()).distinct()
        else if (matchingLocal.isEmpty()) emptyList() else details?.let { streamTargets(it.group,it.metadata,number) }.orEmpty()
    return EpisodeSuggestion(number,title,matchingLocal,streamIds,
        details?.let { listingKeys(it.group) } ?: current.catalogueAliases.orEmpty())
}

internal fun shufflePool(numbers:List<EpisodeNumber>,seen:Set<EpisodeNumber>)=
    numbers.distinct().filter { it.season>0 && it.episode>0 && it !in seen }.shuffled()

internal fun releasedEpisode(date:String?,today:java.time.LocalDate=java.time.LocalDate.now()):Boolean {
    if(date.isNullOrBlank()) return true
    return runCatching { !java.time.Instant.parse(date).isAfter(java.time.Instant.now()) }.getOrElse {
        runCatching { !java.time.LocalDate.parse(date.take(10)).isAfter(today) }.getOrDefault(true)
    }
}

internal fun TitleDetails.availableEpisodes():List<EpisodeNumber> {
    val local=episodes.values.flatten().filter { it.url.isNotBlank() }.mapNotNull { episodeNumber(it.name) }
    val videos=group.listings.flatMap { (metadata[it] ?: it.meta)?.videos.orEmpty() }
        .filter { releasedEpisode(it.released) }.map { EpisodeNumber(it.season,it.episode) }
    return (local+videos).distinct().sorted()
}

internal fun sameFamily(c:Channel,last:Channel)= (c.type=="addon")==(last.type=="addon")
internal fun preferredRows(rows:List<VodRow>,last:Channel?):List<VodRow> {
    if(last==null) return rows
    val family=rows.filter { sameFamily(it.item,last) }
    return family.filter { if(last.type=="addon") last.addonProvider!=null && it.item.addonProvider==last.addonProvider
        else it.item.seriesId==last.seriesId }.ifEmpty { family }
}

internal fun autoChoice(rows:List<VodRow>,filters:VodFilters,preferred:String?,last:Channel?,
                        mode:SourceMode=SourceQuality.mode):StreamChoice? {
    val candidates=rows.filter { (last==null || sameFamily(it.item,last)) &&
        it.lines<=2160 && (mode!=SourceMode.HD || it.lines<=1080) }
    val ranked=ranked(candidates,filters)
    val playable=ranked.filter { SourceQuality.read(it.item).supported!=false }
    val bestLanguage=playable.firstOrNull()?.languageRank(filters.language)
    val eligible=preferredRows(playable.filter { it.languageRank(filters.language)==bestLanguage },last)
    if(eligible.isEmpty() || mode==SourceMode.ASK) return null
    val variants=eligible.map { row ->
        val q=SourceQuality.read(row.item)
        Variant(row.item,if(q.verified) q else q.copy(lines=row.lines,description=row.summary))
    }
    val ordered=filters.sort!="Provider order" ||
        listOf(filters.dv,filters.hdr,filters.atmos).contains("Prefer")
    val best=if(ordered) variants.firstOrNull()
        else recommend(variants,mode,preferred,false)
    return eligible.firstOrNull { it.item==best?.item }?.choice
}

@Composable
internal fun EpisodeTransition(current:Channel?,context:EpisodePlaybackContext,cached:List<Channel>,
    autoplay:Boolean,close:()->Unit,play:(Channel,EpisodePlaybackContext)->Unit) {
    val ctx=androidx.compose.ui.platform.LocalContext.current
    var target by remember { mutableStateOf<VodTarget?>(null) }
    var choice by remember { mutableStateOf<StreamChoice?>(null) }
    var selector by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    var remaining by remember { mutableIntStateOf(10) }
    val shuffle=context.shuffled
    LaunchedEffect(Unit) {
        val next=if(current==null) context.details?.let { d ->
            shufflePool(d.availableEpisodes(),emptySet()).firstOrNull()?.let { d.target(it) }
        } else suggestEpisode(current,context,cached)?.let {
            VodTarget(it.title,it.number,it.local,it.streamIds,it.aliases)
        }
        if(next!=null) {
            target=next
            val preferred=context.details?.let { preferredSource(ctx,it.group) }
            choice=withContext(Dispatchers.IO) {
                autoChoice(next.resolve(discover=current?.type!="episode").first,context.filters,preferred,current)
            }
            selector=choice==null
        }
        done=true
    }
    val t=target
    fun start(source:StreamChoice,f:VodFilters) {
        val next=t ?: return
        val n=next.number ?: return
        if(shuffle==null) context.details?.let { it.season=n.season;it.episode=n }
        play(next.bind(source.item),context.copy(target=next,filters=f,shuffled=shuffle?.plus(n),choice=source))
    }
    val selected=choice
    if(!done) {
        AlertDialog(onDismissRequest=close,title={Text(if(shuffle==null)"Finding next episode…" else "Choosing a random episode…")},
            confirmButton={ DetailCommand(close) { Text("Cancel") } })
    } else if(t==null) {
        if(shuffle==null) LaunchedEffect(Unit) { close() }
        else AlertDialog(onDismissRequest=close,title={Text("No more available episodes in this shuffle.")},
            confirmButton={ DetailCommand(close) { Text("Close") } })
    } else if(selector || selected==null) {
        FindStreams(t,context.filters,message="Choose a stream for "+t.label,close=close,select=::start)
    } else if(current==null) {
        LaunchedEffect(Unit) { start(selected,context.filters) }
    } else {
        val timer=autoplay || shuffle!=null
        val focus=remember { androidx.compose.ui.focus.FocusRequester() }
        AlertDialog(onDismissRequest=close,title={Text((if(shuffle==null)"Next episode" else "Next random episode")+" · "+t.number?.label())},
            text={Column {
                Text(t.title.name)
                Text(selected.label,maxLines=2)
                val resolution=remember(selected) { VodRow(selected).resolution }
                if(resolution.isNotBlank() && context.filters.resolution!="Any" && resolution!=context.filters.resolution)
                    Text("Using $resolution · no matching ${context.filters.resolution} stream")
                if(timer) Text("Playing in "+remaining+" seconds")
            }},confirmButton={
                DetailCommand({start(selected,context.filters)}) { Text("Play now") }
                DetailCommand({selector=true}) { Text("Find streams") }
            },dismissButton={DetailCommand(close,Modifier.focusRequester(focus)) { Text("Cancel") }})
        LaunchedEffect(timer) {
            focus.requestFocus()
            if(timer) {
                while(remaining>0) { kotlinx.coroutines.delay(1000);remaining-- }
                start(selected,context.filters)
            }
        }
    }
}

internal fun playbackTitle(c:Channel,context:EpisodePlaybackContext?):String {
    if(c.type !in listOf("movie","series","episode","addon","stremio")) return LiveIdentity.displayName(c)
    val n=context?.target?.number ?: episodeNumber(c.catalogueEpisode.orEmpty())
        ?: (if(c.type=="episode") episodeNumber(c.name) else null) ?: return cleanPosterTitle(c.name)
    val show=context?.target?.title?.name ?: context?.details?.card?.name
    val video=(context?.details?.metadata?.values.orEmpty()+listOfNotNull(context?.meta))
        .asSequence().flatMap { it.videos.asSequence() }.firstOrNull { it.season==n.season && it.episode==n.episode }
    val name=c.name.replace(n.label(),"",ignoreCase=true).trim(' ','-','·',':')
    val title=video?.title?.takeIf { it.isNotBlank() } ?: name
    return listOfNotNull(n.label(),show,title).filter { it.isNotBlank() }.distinct().joinToString(" · ")
}
