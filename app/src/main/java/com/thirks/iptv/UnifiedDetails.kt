package com.thirks.iptv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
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

internal class TitleDetails(val group:TitleGroup,val selected:Listing,val discoveryOnly:Boolean=false) {
    var service:HubService=netflix
    var hub:HubTitle?=null
    var serviceOptions:List<Pair<HubService,HubTitle>> = emptyList()
    val iptv=group.listings.filter { it.meta==null }
    val addons=group.listings.filter { it.meta!=null }
    val series=selected.identity.type=="series"
    val card=group.card(selected).copy(type=selected.identity.type)
    val metadata=mutableStateMapOf<Listing,StMeta>()
    val episodes=mutableStateMapOf<Listing,List<Channel>>()
    var info by mutableStateOf<Map<String,String>>(emptyMap())
    var alternatives by mutableStateOf(false)
    var episode by mutableStateOf<EpisodeNumber?>(null)
    var failures by mutableIntStateOf(0)
    var loaded by mutableStateOf(false)
    val scroll=androidx.compose.foundation.lazy.LazyListState()
    val episodeScroll=androidx.compose.foundation.lazy.LazyListState()
    var expanded by mutableStateOf(true)
    var season by mutableStateOf<Int?>(null)
}

@Composable
internal fun UnifiedDetails(
    details:TitleDetails, idle:Boolean, agent:String, close:()->Unit, artwork:(String)->Unit, changed:()->Unit,
    openRelated:(Channel)->Unit, video:(String,String)->Unit,
    play:(Channel,Long?,EpisodePlaybackContext)->Unit
) {
    val ctx=LocalContext.current

    val hub=details.hub
    val title=remember(details) { hub?.let {
        details.card.copy(tmdbId=it.id,logo=details.card.logo.ifBlank { it.poster },
            releaseYear=details.card.releaseYear ?: it.year)
    } ?: details.card }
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
                            if(details.series) {
                                val (info,rows)=runInterruptible(Dispatchers.IO) {
                                    Store.client()?.seriesDetails(row.seriesId)
                                } ?: error("Series provider unavailable")
                                details.episodes[listing]=rows
                                val fields=info.filterValues { it.isNotBlank() }
                                details.info=if(index==0) details.info+fields else fields+details.info
                            } else details.info=runInterruptible(Dispatchers.IO) {
                                Store.client()?.movieInfo(row.streamId,true).orEmpty()
                            }
                            if(index==0 && !details.series) MovieQuality.save(row,details.info["qualityLines"]?.toIntOrNull() ?: 0,
                                details.info["qualityTags"].orEmpty().split('|').filter { it.isNotBlank() },false)
                        }
                    } catch(e:CancellationException) { throw e }
                    catch(e:Exception) { details.failures++ }
                }
            }
            val summaries=details.addons.distinctBy { it.meta?.id }.toMutableList()
            var canonicalImdb=title.imdbId ?: title.tmdbId?.toLongOrNull()?.let { id ->
                withContext(Dispatchers.IO) { Ratings.externalImdb(id,details.series) }
            }
            if(canonicalImdb==null && summaries.isEmpty() && title.releaseYear!=null) {
                // An IPTV-only card may have no public id. A unique, dated catalogue
                // match supplies metadata without requesting a media stream.
                for(url in Addons.saved()) {
                    val match=try { runInterruptible(Dispatchers.IO) {
                        TitleStreams.searchSummary(Stremio.load(url),title,kind,false)
                    } } catch(e:CancellationException) { throw e }
                    catch(_:Exception) { details.failures++; null } ?: continue
                    canonicalImdb=Identity(stremioChannel(match)).imdb ?: continue
                    details.metadata[details.selected]=match
                    break
                }
            }
            if(canonicalImdb!=null && summaries.isEmpty())
                summaries.add(details.iptv.firstOrNull() ?: details.selected)
            summaries.forEach { listing ->
                launch {
                    val m=listing.meta ?: details.metadata[listing] ?: StMeta(canonicalImdb ?: return@launch,kind,title.name)
                    val urls=Addons.saved().sortedByDescending { it==listing.catalog?.addonUrl }
                    var combined=m
                    var answered=false
                    val ids=listOfNotNull(m.id,canonicalImdb).distinct()
                    for(id in ids) {
                    val seed=if(id==m.id) m else m.copy(id=id,videos=emptyList())
                    for(url in urls) {
                        try {
                            val full=slots.withPermit { runInterruptible(Dispatchers.IO) {
                                val addon=Stremio.load(url)
                                if(!Stremio.supports(addon,"meta",kind,id)) null
                                else Stremio.fullMeta(seed,listOf(addon),url)
                            } } ?: continue
                            if(full.id!=id || full.type.isNotBlank() && full.type!=kind) continue
                            answered=true
                            combined=mergeEpisodes(combined,full.copy(id=m.id,type=kind))
                            details.metadata[listing]=combined
                            if(if(details.series) full.videos.isNotEmpty() else combined.description.isNotBlank()) break
                        } catch(e:CancellationException) { throw e }
                        catch(e:Exception) { details.failures++ }
                    }
                    if(answered && (if(details.series) combined.videos.isNotEmpty() else combined.description.isNotBlank())) break
                    }
                    if(!answered && m.videos.isEmpty() && details.series) details.failures++
                }
            }
        }
        details.loaded=true
    }
    val localSnapshot=details.episodes.toMap()
    val episodes by produceState(emptyMap<EpisodeNumber?,List<Channel>>(),details,localSnapshot) {
        value=withContext(Dispatchers.Default) {
            details.iptv.flatMap { localSnapshot[it].orEmpty() }.groupBy { episodeNumber(it.name) }
        }
    }
    val metas=group.listings.mapNotNull { details.metadata[it] ?: it.meta }
    val videos by produceState(emptyMap<EpisodeNumber,List<StVideo>>(),metas) {
        value=withContext(Dispatchers.Default) { metas.flatMap { it.videos }.groupBy { EpisodeNumber(it.season,it.episode) } }
    }
    val progress=remember(details,Library.progressRevision.intValue) { Library.progress() }
    val history=remember(details,Library.historyRevision.intValue) { Library.recent().filter { it.playedAt!=null } }
    val titleIds=remember(group,metas,title) {
        (group.listings.mapNotNull { it.identity.imdb } + metas.map { it.id } +
            listOfNotNull(title.imdbId,title.tmdbId?.let { "tmdb:$it" })).toSet()
    }
    fun matches(item:Channel,number:EpisodeNumber?)=matchesSavedAddon(item,kind,number,aliases,titleIds)
    val savedNumbers=remember(progress,history,titleIds,aliases) {
        if(!details.series) emptyList() else (progress.map { it.item }+history).mapNotNull { item ->
            savedEpisode(item)?.takeIf { matches(item,it) }
        }
    }
    val episodeNumbers=remember(episodes,videos,savedNumbers) {
        (episodes.keys.filterNotNull()+videos.keys+savedNumbers).distinct().sorted()
    }
    fun targets(number:EpisodeNumber?)=streamTargets(group,details.metadata,number)
    fun previous(number:EpisodeNumber?):WatchProgress? {
        val originals=if(details.series) episodes[number].orEmpty() else details.iptv.map { it.channel }
        return progress.firstOrNull { entry ->
            originals.any { sameLibraryItem(it,entry.item,true) } || matches(entry.item,number)
        }
    }
    val lastEpisode=remember(details,episodeNumbers,progress,episodes,metas) { if(details.series) episodeNumbers.mapNotNull { number ->
        previous(number)?.sequential()?.let { number to it.ts }
    }.maxByOrNull { it.second }?.first else null }
    val completed=lastEpisode?.let { previous(it)?.sequential() }?.finishedForLibrary()==true
    val selected=details.episode?.takeIf { it in episodeNumbers } ?: initialEpisode(episodeNumbers,lastEpisode,completed)
    val raw=if(details.series) episodes[selected].orEmpty() else details.iptv.map { it.channel }
    val local=raw.filter { it.url.isNotBlank() }.distinctBy { it.url }
    val old=if(!details.series || selected!=null) previous(selected)?.let { if(details.episode==null) it.sequential() else it } else null
    val watchMarker=title.copy(name=title.name+(title.releaseYear?.let { " ($it)" }.orEmpty()))
    var chooser by remember(details,selected) { mutableStateOf(false) }
    var where by remember { mutableStateOf(false) }
    var surprise by remember(details) { mutableStateOf(false) }
    val filters=remember(details,chooser,surprise,CloudSync.applied) { VodFilters.load(ctx) }
    val currentTargets=targets(selected)
    val preferred=remember(details,selected,chooser) { preferredSource(ctx,group) }
    val lastAddon=remember(selected,progress,history,titleIds,aliases) {
        (history+progress.map { it.item }).filter { matches(it,selected) }
            .maxByOrNull { it.playedAt ?: 0L }
    }
    val rememberedLink=remember(lastAddon,SourceQuality.revision) {
        lastAddon?.takeIf { reusableLink(it.url) && !SourceQuality.unavailable(it) }
    }
    val target=remember(details,selected,local,currentTargets,rememberedLink) {
        VodTarget(title,selected,local,currentTargets,aliases,rememberedLink)
    }
    val immediate by key(target) {
        produceState<StreamChoice?>(null,filters,preferred,MovieQuality.revision) {
            value=withContext(Dispatchers.IO) {
                val rows=target.copy(previous=null).resolve(discover=false).first
                autoChoice(rows,filters,old?.item?.let(::playbackKey) ?: preferred,null)
            }
        }
    }
    val best=immediate?.takeIf { it.item in local }
    val canSelect=!details.series || selected!=null
    LaunchedEffect(details.alternatives,details.loaded,idle) {
        if(details.alternatives && idle && details.loaded) { chooser=canSelect;details.alternatives=false }
    }
    fun start(choice:StreamChoice,pos:Long?,f:VodFilters) {
        chooser=false
        if(selected!=null) { details.episode=selected;details.season=selected.season }
        play(target.bind(choice.item),pos,EpisodePlaybackContext(details,target=target,filters=f,choice=choice))
    }
    if(surprise) EpisodeTransition(null,EpisodePlaybackContext(details,filters=filters,shuffled=emptySet()),emptyList(),
        true,{surprise=false}) { item,session -> surprise=false;play(item,0L,session) }
    if(chooser && canSelect) FindStreams(target,filters,close={chooser=false}) { choice,f ->
        start(choice,old?.takeIf { it.dur>0 && !it.finishedForLibrary() }?.pos ?: 0L,f)
    }
    val rating by produceState<Rating?>(null,details) {
        if(Ratings.enabled) value=withContext(Dispatchers.IO) {
            runCatching { Ratings.lookup(watchMarker.name,details.series) }.getOrNull()
        }
    }
    val picture=metas.firstOrNull { it.background.startsWith("https://") }?.background.orEmpty()
    val logo=metas.firstNotNullOfOrNull { it.titleLogo }
    val cinematic by produceState(Ratings.CinematicArt(),title) {
        if(logo.isNullOrEmpty()) value=withContext(Dispatchers.IO) {
            Ratings.cinematic(watchMarker.name,details.series,title.tmdbId?.toIntOrNull())
        }
    }
    val backdrop=details.info["backdrop"].orEmpty().ifBlank { picture }.ifBlank { hub?.backdrop.orEmpty() }.ifBlank { cinematic.backdrop }
    SideEffect { artwork(backdrop.ifBlank { title.logo }) }
    val original=details.iptv.firstOrNull()?.channel ?: details.selected.channel
    val watchItems=group.listings.map { it.channel }+listOfNotNull(hub?.channel())
    var onList by remember(group,CloudSync.applied) { mutableStateOf(watchItems.any { Library.inWatch(Library.watch(),it) }) }
    val trailer=extractYoutubeId(details.info["youtube_trailer"].orEmpty()).ifBlank { rating?.trailer.orEmpty() }.ifBlank {
        metas.firstOrNull { it.trailer.isNotBlank() }?.trailer.orEmpty()
    }
    BackHandler { close() }
    val tv=isTelevision(ctx)
    val year=detailsYear(title.releaseYear.orEmpty().ifBlank{details.info["releasedate"].orEmpty()}.ifBlank{details.info["releaseDate"].orEmpty()}.ifBlank{metas.firstOrNull{it.year.isNotBlank()}?.year.orEmpty()})
    val score=detailsScore(details.info["rating"].orEmpty().ifBlank{title.rating}.ifBlank{metas.firstOrNull{it.rating.isNotBlank()}?.rating.orEmpty()}.ifBlank{rating?.tmdb.orEmpty()})
    val runtime=if(details.series) "" else detailsRuntime(details.info["duration"].orEmpty().ifBlank{metas.firstNotNullOfOrNull{it.runtime?.takeIf{v->v.isNotBlank()}}.orEmpty()})
    val meta=listOf(year,score.takeIf{it.isNotBlank()}?.let{"★ $it"}.orEmpty(),runtime,
        details.info["certification"].orEmpty().ifBlank { metas.firstNotNullOfOrNull { it.certification }.orEmpty() },
        details.info["genre"].orEmpty().ifBlank { metas.firstOrNull { it.genres.isNotBlank() }?.genres.orEmpty() }).filter{it.isNotBlank()}.joinToString(" · ")
    val synopsis=details.info["plot"].orEmpty().ifBlank { metas.firstOrNull { it.description.isNotBlank() }?.description.orEmpty() }
        .ifBlank { details.info["description"].orEmpty() }.ifBlank { title.plot }.ifBlank { rating?.overview.orEmpty() }.ifBlank { "Synopsis unavailable." }
    LazyColumn(Modifier.fillMaxSize(),state=details.scroll,verticalArrangement=Arrangement.spacedBy(if(tv) 4.dp else 8.dp)) {
        item {
            DetailActions {
                DetailCommand(close) { Text("‹ Back") }
                DetailCommand({
                    Library.setWatch(original.copy(imdbId=title.imdbId,tmdbId=title.tmdbId,releaseYear=title.releaseYear,
                        catalogueAliases=aliases),!onList,watchItems)
                    onList=!onList
                    changed()
                }) { Text(if(onList) "✓ On watchlist" else "Add to watchlist") }
                if(!details.series) {
                    val watched=Library.isWatched(watchMarker) || details.iptv.any { Library.isWatched(it.channel) }
                    DetailCommand({
                        Library.setWatched(watchMarker,!watched)
                        details.iptv.forEach { Library.setWatched(it.channel,!watched) }
                    }) { Text(if(watched) "Mark as unwatched" else "Mark as watched") }
                }
                if(trailer.isNotBlank()) DetailCommand({ video(trailer,title.name) }) { Text("▶ Trailer") }
            }
            val artKey="title|"+title.type+"|"+title.name+"|"+title.releaseYear
            val chosen=selectedArtwork(artKey)
            if(hub==null) AiAction(if(details.series) AiTask.TV else AiTask.MOVIE,artKey,selected=chosen) {
                movieLookup(title.name,year,details.series)
            }
            DetailArtworkPanel(title.name,title.logo.ifBlank { metas.firstOrNull()?.poster.orEmpty() },backdrop,if(tv) ((if(details.series)106 else 120)*Theme.tvScale).dp else 96.dp,metadata=meta,chosen=chosen.value,titleLogo=logo ?: cinematic.logo) {
                val sources=listOfNotNull("IPTV".takeIf { details.iptv.isNotEmpty() },"Add ons".takeIf { !details.discoveryOnly && details.addons.isNotEmpty() })
                if(sources.isNotEmpty()) Text(sources.joinToString(" · "),style=MaterialTheme.typography.labelSmall,color=Theme.accent)
                if(hub!=null) Text(when {
                    details.service.worldwide && hub.unknown -> "${details.service.name} collection · Local availability unknown"
                    details.service.worldwide -> "${details.service.name} Worldwide · Check local availability"
                    hub.unknown -> "${details.service.name} UK availability unknown"
                    details.series -> "${details.service.name} UK · show listing only · episode availability unknown"
                    else -> "${details.service.name} UK · subscription listing via JustWatch"
                },style=MaterialTheme.typography.labelSmall)
                if(!details.series) {
                    val listed=remember(title,MovieQuality.revision) { local.firstOrNull()?.let { MovieQuality.summary(it,true) }.orEmpty() }
                    if(listed.isNotBlank()) Text(listed,style=MaterialTheme.typography.labelSmall)
                }
                Box(Modifier.widthIn(max=400.dp)) { Column { DetailSynopsis(synopsis) } }
                DetailActions {
                    val resume=old?.takeIf { it.pos>0 && it.dur>0 && !it.finishedForLibrary() }
                    if(rememberedLink!=null) DetailCommand({
                        start(StreamChoice(rememberedLink,"Resume last link"),resume?.pos ?: 0L,filters)
                    }) { Text("Resume last link"+(resume?.let { " · "+fmtTime(it.pos) } ?: "")) }
                    if(lastAddon!=null && rememberedLink==null) Text("Last link unavailable · Find streams")
                    if(best!=null) {
                        DetailCommand({start(best,resume?.pos ?: 0L,filters)}) {
                            Text(when {
                                resume!=null -> "Resume · "+fmtTime(resume.pos)
                                else -> "Watch now"
                            })
                        }
                        if(resume!=null) DetailCommand({start(best,0L,filters)}) { Text("Start over") }
                    }
                    if(canSelect) DetailCommand({chooser=true}) { Text("Find streams") }
                    if(details.series && details.loaded && episodeNumbers.any { it.season>0 && it.episode>0 })
                        DetailCommand({surprise=true}) { Text("Surprise Me") }
                    val serviceOptions=details.serviceOptions.ifEmpty { listOfNotNull(hub?.let { details.service to it }) }
                    serviceOptions.forEach { (service,title) -> HubLaunch(service,title,tv) }
                    DetailCommand({ where=true }) { Text("Where to Watch");CachedServiceMarks(title,details.series,where) }
                }
            }
            val offered=remember(best) { best?.let { VodRow(it).resolution } }
            if(!offered.isNullOrBlank() && filters.resolution!="Any" && filters.resolution!=offered)
                Text("Available at $offered · preferred ${filters.resolution}",style=MaterialTheme.typography.labelMedium)
            if(!details.loaded && best==null) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
            if(!details.loaded) Text("Loading details…",style=MaterialTheme.typography.labelSmall)
            if(details.failures>0) Text(if(details.series && episodeNumbers.isEmpty()) "Episode retrieval failed" else "Some source details are unavailable",style=MaterialTheme.typography.labelSmall)
            if(details.series && details.loaded && details.failures==0 && episodeNumbers.isEmpty()) Text("No episodes available")
        }
        if(details.series) item {
            DetailActions {
                Text("Episodes",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                DetailCommand({ details.expanded=!details.expanded }) { Text(if(details.expanded) "Hide episodes" else "Show episodes") }
                if(details.expanded) episodeNumbers.map { it.season }.distinct().forEach { season ->
                    DetailCommand({
                        details.season=season
                        details.episode=episodeNumbers.first { it.season==season }
                    },selected=(details.season ?: selected?.season)==season){Text(if(season==0) "Specials" else "Season $season")}
                }
            }
            if(details.expanded) {
                val numbers=episodeNumbers.filter { it.season==(details.season ?: selected?.season) }
                val rowState=details.episodeScroll
                LaunchedEffect(details.season,numbers) {
                    restoreEpisodeIndex(numbers,selected,rowState.layoutInfo.visibleItemsInfo.map { it.index })?.let { rowState.scrollToItem(it) }
                }
                LazyRow(state=rowState,horizontalArrangement=Arrangement.spacedBy(5.dp),contentPadding=PaddingValues(vertical=3.dp)) {
                    items(numbers,key={it.label()}) { number ->
                        val episodeMeta=videos[number]?.firstOrNull()
                        val provider=episodes[number]?.firstOrNull()
                        val name=episodeMeta?.title?.takeIf{it.isNotBlank()} ?: provider?.name?.replace(Regex("""(?i)^S\d+E\d+\s*"""),"").orEmpty()
                        DetailEpisodeCard(number.label(),name,episodeMeta?.thumbnail.orEmpty().ifBlank{provider?.logo.orEmpty()},detailsRuntime(episodeMeta?.runtime.orEmpty().ifBlank{provider?.episodeRuntime.orEmpty()}),previous(number),selected==number) {
                            details.episode=number
                        }
                    }
                }
            }
        }
        item {
            DiscoveryRows(title,details.info["cast"].orEmpty().ifBlank { details.info["actors"].orEmpty() },trailer,video,openRelated,
                providerDirector=details.info["director"].orEmpty().ifBlank{metas.firstNotNullOfOrNull{it.director?.takeIf{v->v.isNotBlank()}}.orEmpty()},trailerInHeader=trailer.isNotBlank(),videoSeason=details.season ?: selected?.season)
        }
    }
    if(where) AlertDialog(onDismissRequest={where=false},title={Text("Where to Watch")},text={
        Column(Modifier.heightIn(max=320.dp).verticalScroll(rememberScrollState())) {
            if(details.series && selected!=null) EpisodeStreamingOptions(title.name,title.imdbId.orEmpty(),selected.season,selected.episode)
            WhereToWatchCard(title.name,series=details.series,imdb=title.imdbId.orEmpty(),
                yearHint=title.releaseYear.orEmpty(),initiallyExpanded=true)
        }
    },confirmButton={TextButton(onClick={where=false}) { Text("Close") }})
}
