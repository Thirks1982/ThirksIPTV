package com.thirks.iptv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withPermit

internal class TitleDetails(val group:TitleGroup,val selected:Listing) {
    val iptv=group.listings.filter { it.meta==null }
    val addons=group.listings.filter { it.meta!=null }
    val series=selected.identity.type=="series"
    val card=group.card(selected).copy(type=selected.identity.type)
    val metadata=mutableStateMapOf<Listing,StMeta>()
    val episodes=mutableStateMapOf<Listing,List<Channel>>()
    var info by mutableStateOf<Map<String,String>>(emptyMap())
    var episode by mutableStateOf<EpisodeNumber?>(null)
    var failures by mutableIntStateOf(0)
    var loaded by mutableStateOf(false)
    var season by mutableStateOf<Int?>(null)
}

@Composable
internal fun UnifiedDetails(
    details:TitleDetails, close:()->Unit, artwork:(String)->Unit, changed:()->Unit,
    openRelated:(Channel)->Unit, video:(String,String)->Unit,
    play:(Channel,Long?,()->Unit)->Unit
) {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    val title=details.card
    val group=details.group
    val kind=title.type
    val aliases=remember(group) { listingKeys(group) }
    LaunchedEffect(details) {
        if(details.loaded) return@LaunchedEffect
        supervisorScope {
            val slots=kotlinx.coroutines.sync.Semaphore(4)
            details.iptv.distinctBy { Library.id(it.channel) }.forEachIndexed { index, listing ->
                if(!details.series && index!=0) return@forEachIndexed
                launch {
                    try {
                        slots.withPermit {
                            val row=listing.channel
                            if(details.series) details.episodes[listing]=runInterruptible(Dispatchers.IO) {
                                Store.client()?.episodes(row.seriesId).orEmpty()
                            }
                            if(index==0) details.info=runInterruptible(Dispatchers.IO) {
                                if(details.series) Store.client()?.seriesInfo(row.seriesId).orEmpty()
                                else Store.client()?.movieInfo(row.streamId,true).orEmpty()
                            }
                            if(index==0 && !details.series) MovieQuality.save(row,details.info["qualityLines"]?.toIntOrNull() ?: 0,
                                details.info["qualityTags"].orEmpty().split('|').filter { it.isNotBlank() },false)
                        }
                    } catch(e:CancellationException) { throw e }
                    catch(e:Exception) { details.failures++ }
                }
            }
            details.addons.distinctBy { it.catalog?.addonUrl to it.meta?.id }.forEach { listing ->
                launch {
                    val m=listing.meta ?: return@launch
                    val url=listing.catalog?.addonUrl
                    try {
                        slots.withPermit {
                            details.metadata[listing]=runInterruptible(Dispatchers.IO) {
                                val available=if(url!=null) listOf(Stremio.load(url)) else listOfNotNull(
                                    Stremio.cachedAddonFor(m.type,m.id) ?: Stremio.CINEMETA.takeIf {
                                        it in Addons.saved() && m.id.matches(Regex("tt[0-9]{7,}"))
                                    }?.let { Stremio.load(it) })
                                val full=Stremio.fullMeta(m,available,url)
                                if(full.id==m.id && full.type==m.type) full.copy(videos=(m.videos+full.videos).distinctBy { it.id }) else m
                            }
                        }
                    } catch(e:CancellationException) { throw e }
                    catch(e:Exception) { details.failures++ }
                }
            }
        }
        details.loaded=true
    }
    val episodes=details.iptv.flatMap { details.episodes[it].orEmpty() }.groupBy { episodeNumber(it.name) }
    val metas=details.addons.mapNotNull { details.metadata[it] ?: it.meta }
    val episodeNumbers=(episodes.keys.filterNotNull()+metas.flatMap { meta ->
        meta.videos.map { EpisodeNumber(it.season,it.episode) }
    }).distinct().sorted()
    val progress=remember(details,Library.progressRevision.intValue) { Library.progress() }
    fun targets(number:EpisodeNumber?)=streamTargets(group,details.metadata,number)
    fun previous(number:EpisodeNumber?):WatchProgress? {
        val originals=if(details.series) episodes[number].orEmpty() else details.iptv.map { it.channel }
        val addonIds=targets(number).map { "$kind:$it" }
        return progress.firstOrNull { entry ->
            originals.any { Library.id(it)==Library.id(entry.item) } ||
                entry.item.type=="addon" && (entry.item.streamId in addonIds ||
                    entry.item.catalogueEpisode==number?.label() && entry.item.catalogueAliases.orEmpty().any { it in aliases })
        }
    }
    val lastEpisode=if(details.series) episodeNumbers.mapNotNull { number ->
        previous(number)?.let { number to it.ts }
    }.maxByOrNull { it.second }?.first else null
    val selected=details.episode ?: lastEpisode ?: episodeNumbers.firstOrNull()
    val raw=if(details.series) episodes[selected].orEmpty() else details.iptv.map { it.channel }
    val local=raw.filter { it.url.isNotBlank() }.distinctBy(Library::id)
    val old=if(!details.series || selected!=null) previous(selected) else null
    val watchMarker=title.copy(name=title.name+(title.releaseYear?.let { " ($it)" }.orEmpty()))
    var chooser by remember { mutableStateOf(false) }
    var where by remember { mutableStateOf(false) }
    var results by remember(details,selected) { mutableStateOf<StreamResults?>(null) }
    var task by remember(details,selected) { mutableStateOf<Job?>(null) }
    var finding by remember(details,selected) { mutableStateOf(false) }
    var requested by remember(details,selected) { mutableStateOf(false) }
    val currentTargets=targets(selected)
    val canFind=(!details.series || selected!=null) && (currentTargets.isNotEmpty() || title.releaseYear!=null || title.tmdbId!=null)
    DisposableEffect(details,selected) { onDispose { task?.cancel() } }
    val streams=results?.choices.orEmpty()
    val preferred=preferredSource(ctx,group)
    val immediate=local+streams.map { it.item }
    val rememberedLink=(listOfNotNull(old?.item)+Library.recent()).firstOrNull {
        it.type=="addon" && it.url.startsWith("https://") && (it.streamId in currentTargets.map { id -> "$kind:$id" } ||
            it.catalogueEpisode==selected?.label() && it.catalogueAliases.orEmpty().any { alias -> alias in aliases }) &&
            playbackKey(it)==preferred
    }
    val best=immediate.firstOrNull { playbackKey(it)==preferred } ?: rememberedLink ?: immediate.firstOrNull()
    fun start(item:Channel,pos:Long?) {
        val callback={ rememberSource(ctx,group,playbackKey(item)) }
        chooser=false
        val recorded=if(item.type=="addon") item.copy(catalogueAliases=aliases,catalogueEpisode=selected?.label()) else item
        play(recorded,pos,callback)
    }
    fun find(refresh:Boolean=false) {
        chooser=true
        if(!canFind || task?.isActive==true) return
        requested=true
        finding=true
        task=scope.launch {
            try { results=TitleStreams.find(title,kind,currentTargets,selected,refresh) }
            finally { finding=false }
        }
    }
    val picture=metas.firstOrNull { it.background.startsWith("https://") }?.background.orEmpty()
    val backdrop=details.info["backdrop"].orEmpty().ifBlank { picture }
    SideEffect { artwork(backdrop.ifBlank { title.logo }) }
    val original=details.iptv.firstOrNull()?.channel ?: details.selected.channel
    val watchItems=group.listings.map { it.channel }
    var onList by remember(group) { mutableStateOf(watchItems.any { Library.inWatch(Library.watch(),it) }) }
    val trailer=extractYoutubeId(details.info["youtube_trailer"].orEmpty()).ifBlank {
        metas.firstOrNull { it.trailer.isNotBlank() }?.trailer.orEmpty()
    }
    BackHandler { close() }
    LazyColumn(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        item {
            TvCommand(close) { Text("‹ Back") }
            DetailArtworkPanel(title.name,title.logo.ifBlank { metas.firstOrNull()?.poster.orEmpty() },backdrop,96.dp) {
                val sources=listOfNotNull("IPTV".takeIf { details.iptv.isNotEmpty() },"Add ons".takeIf { details.addons.isNotEmpty() })
                Text("Catalogue · "+sources.joinToString(" / "))
                Text(listOfNotNull(title.releaseYear?.takeIf { it.isNotBlank() },
                    details.info["rating"]?.takeIf { it.isNotBlank() } ?: title.rating.takeIf { it.isNotBlank() }?.let { "★ $it" }).joinToString(" · "))
                Text(details.info["plot"].orEmpty().ifBlank { metas.firstOrNull { it.description.isNotBlank() }?.description.orEmpty() }
                    .ifBlank { title.plot }.ifBlank { "Synopsis unavailable." },maxLines=4)
            }
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                if(old!=null) {
                    val resume=immediate.firstOrNull { Library.id(it)==Library.id(old.item) && (it.type!="addon" || it.url==old.item.url) }
                        ?: old.item.takeIf { it.type=="addon" && it.url.startsWith("https://") } ?: best
                    if(resume!=null) RemoteButton({ start(resume,old.pos) }) { Text("Resume · "+fmtTime(old.pos)) }
                }
                if(best!=null) RemoteButton({ start(best,0L) }) { Text("Watch now") }
                if(local.isNotEmpty() || streams.isNotEmpty()) RemoteButton({ chooser=true }) { Text("Choose source") }
                if(canFind) RemoteButton({ find() }) { Text("Find streams") }
                RemoteButton({ where=true }) { Text("Where to Watch") }
            }
            if(details.series) Text("Episodes",style=MaterialTheme.typography.titleMedium)
            if(!details.loaded) Text("Loading details…")
            if(details.failures>0) Text("Some source details are unavailable")
            if(details.series && details.loaded && episodeNumbers.isEmpty()) Text("No episodes available")
            if(details.series && episodeNumbers.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    episodeNumbers.map { it.season }.distinct().forEach { season ->
                        FilterChip(selected=(details.season ?: selected?.season)==season,onClick={
                            details.season=season
                            details.episode=episodeNumbers.first { it.season==season }
                        },label={Text("Season $season")})
                    }
                }
            }
        }
        items(episodeNumbers.filter { it.season==(details.season ?: selected?.season) },key={it.label()}) { number ->
            val name=metas.firstNotNullOfOrNull { meta ->
                meta.videos.firstOrNull { it.season==number.season && it.episode==number.episode }?.title?.takeIf { it.isNotBlank() }
            } ?: episodes[number]?.firstOrNull()?.name?.replace(Regex("""(?i)^S\d+E\d+\s*"""),"").orEmpty()
            TvCommand({ details.episode=number },Modifier.fillMaxWidth()) {
                Text(listOfNotNull("✓".takeIf { selected==number },number.label(),name.takeIf { it.isNotBlank() },
                    previous(number)?.let { fmtTime(it.pos) }).joinToString(" · "))
            }
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                TvCommand({
                    if(onList) watchItems.distinctBy(Library::id).forEach { if(Library.inWatch(Library.watch(),it)) Library.toggleWatch(it) }
                    else Library.toggleWatch(original)
                    onList=!onList
                    changed()
                }) { Text(if(onList) "✓ On watchlist" else "Add to watchlist") }
                if(!details.series) {
                    val watched=Library.isWatched(watchMarker) || details.iptv.any { Library.isWatched(it.channel) }
                    TvCommand({
                        Library.setWatched(watchMarker,!watched)
                        details.iptv.forEach { Library.setWatched(it.channel,!watched) }
                    }) { Text(if(watched) "Mark unwatched" else "Mark watched") }
                }
                if(trailer.isNotBlank()) TvCommand({ video(trailer,title.name) }) { Text("Trailer") }
            }
            DiscoveryRows(title,details.info["cast"].orEmpty().ifBlank { details.info["actors"].orEmpty() },trailer,video,openRelated)
        }
    }
    if(where) AlertDialog(onDismissRequest={where=false},title={Text("Where to Watch")},text={
        Column(Modifier.heightIn(max=320.dp).verticalScroll(rememberScrollState())) {
            if(details.series && selected!=null) EpisodeStreamingOptions(title.name,title.imdbId.orEmpty(),selected.season,selected.episode)
            WhereToWatchCard(title.name,series=details.series,imdb=title.imdbId.orEmpty(),
                yearHint=title.releaseYear.orEmpty(),initiallyExpanded=true)
        }
    },confirmButton={TextButton(onClick={where=false}) { Text("Close") }})
    if(chooser) AlertDialog(onDismissRequest={chooser=false},title={Text(selected?.let { "Choose source · ${it.label()}" } ?: "Choose source")},text={
        LazyColumn(Modifier.heightIn(max=380.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            if(local.isNotEmpty()) item { Text("IPTV · Available links") }
            items(local) { item ->
                val quality=MovieQuality.summary(item,true)
                val label=if(MovieQuality.measured(item)) "Verified" else "Advertised"
                TvCommand({ start(item,old?.pos) }) { Text(listOf(item.name,quality.takeIf { it.isNotBlank() }?.let { "$label · $it" }.orEmpty()).filter { it.isNotBlank() }.joinToString(" · ")) }
            }
            if(streams.isNotEmpty()) item { Text("Add ons · Discovered links") }
            items(streams) { stream ->
                TvCommand({ start(stream.item,old?.pos) }) {
                    Text(stream.label+stream.advertised.takeIf { it.isNotBlank() }?.let { " · Advertised · $it" }.orEmpty())
                }
            }
            item {
                if(finding) Text("Searching for streams…")
                if(results?.failures?.let { it>0 }==true) Text("Some Add ons were unavailable")
                if(!finding && requested && streams.isEmpty() && results!=null) Text("No playable links found")
                if(canFind) TvCommand({ find(requested) },enabled=!finding) { Text(if(requested) "Refresh streams" else "Find streams") }
            }
        }
    },confirmButton={TextButton(onClick={chooser=false}) { Text("Close") }})
}
