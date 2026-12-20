package com.thirks.iptv

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class EpisodePlaybackContext(val details: TitleDetails? = null, val meta: StMeta? = null)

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

@Composable
internal fun NextEpisodePrompt(
    current: Channel, context: EpisodePlaybackContext?, cachedEpisodes: List<Channel>,
    play: (Channel,EpisodePlaybackContext?) -> Unit
) {
    var dismissed by remember(current) { mutableStateOf(false) }
    if (dismissed) return
    val suggestion by produceState<EpisodeSuggestion?>(null,current,context) {
        value = suggestEpisode(current,context,cachedEpisodes)
    }
    val next = suggestion ?: return
    var showStreams by remember(current,next.number) { mutableStateOf(current.type=="addon" && next.streamIds.isNotEmpty()) }
    val choices by produceState<StreamResults?>(null,current,next,showStreams) {
        if (showStreams) value = try {
            TitleStreams.find(next.title,"series",next.streamIds,next.number,refresh=false)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { StreamResults(emptyList(),1) }
    }
    val preferredLocal = next.local.firstOrNull()
    fun playNext(channel: Channel) {
        dismissed = true
        play(channel,context)
    }
    AlertDialog(
        onDismissRequest={dismissed=true},
        title={Text("Next episode · ${next.number.label()}")},
        text={
            LazyColumn(Modifier.heightIn(max=300.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                if (current.type=="addon" && next.title.type!="episode") item { Text(next.title.name) }
                if (preferredLocal!=null) item {
                    DetailCommand({ playNext(preferredLocal) }) { Text("Play · ${preferredLocal.name}") }
                }
                val streams = choices?.choices.orEmpty().sortedByDescending {
                    current.addonProvider!=null && it.item.addonProvider==current.addonProvider
                }
                items(streams,key={it.item.url}) { choice ->
                    DetailCommand({ playNext(choice.item.copy(catalogueEpisode=next.number.label(), catalogueAliases=next.aliases)) }) {
                        Text(choice.label,maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                }
                if (showStreams && choices==null) item { Text("Finding streams…") }
                if (showStreams && choices!=null && streams.isEmpty()) item { Text("No playable Add on streams found.") }
            }
        },
        confirmButton={
            if (!showStreams && next.streamIds.isNotEmpty())
                DetailCommand({showStreams=true}) { Text("Find streams") }
        },
        dismissButton={DetailCommand({dismissed=true}) { Text("Close") }}
    )
}
