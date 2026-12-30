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
    var season by mutableStateOf<Int?>(null)
}

@Composable
internal fun UnifiedDetails(
    details:TitleDetails, idle:Boolean, agent:String, close:()->Unit, artwork:(String)->Unit, changed:()->Unit,
    openRelated:(Channel)->Unit, video:(String,String)->Unit,
    play:(Channel,Long?,()->Unit)->Unit
) {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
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
    val episodes=details.iptv.flatMap { details.episodes[it].orEmpty() }.groupBy { episodeNumber(it.name) }
    val metas=group.listings.mapNotNull { details.metadata[it] ?: it.meta }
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
    val lastEpisode=remember(details,episodeNumbers,progress,episodes,metas) { if(details.series) episodeNumbers.mapNotNull { number ->
        previous(number)?.let { number to it.ts }
    }.maxByOrNull { it.second }?.first else null }
    val completed=lastEpisode?.let { previous(it) }?.let { it.dur>0 && it.pos>=it.dur*0.95 }==true
    val selected=details.episode?.takeIf { it in episodeNumbers } ?: initialEpisode(episodeNumbers,lastEpisode,completed)
    val raw=if(details.series) episodes[selected].orEmpty() else details.iptv.map { it.channel }
    val local=raw.filter { it.url.isNotBlank() }.distinctBy { it.url }
    val old=if(!details.series || selected!=null) previous(selected) else null
    val watchMarker=title.copy(name=title.name+(title.releaseYear?.let { " ($it)" }.orEmpty()))
    var chooser by remember(details,selected) { mutableStateOf(false) }
    var where by remember { mutableStateOf(false) }
    var results by remember(details,selected) { mutableStateOf<StreamResults?>(null) }
    var task by remember(details,selected) { mutableStateOf<Job?>(null) }
    var finding by remember(details,selected) { mutableStateOf(false) }
    var requested by remember(details,selected) { mutableStateOf(false) }
    var filter by remember(details,selected) { mutableStateOf("All") }
    val currentTargets=targets(selected)
    val canFind=remember(details) { Addons.saved().isNotEmpty() } && (!details.series || selected!=null) && (currentTargets.isNotEmpty() || title.releaseYear!=null || title.tmdbId!=null)
    DisposableEffect(details,selected) { onDispose { task?.cancel() } }
    val discovered=remember(results,selected) { results?.choices.orEmpty().map {
        it.copy(item=it.item.copy(catalogueEpisode=selected?.label(),catalogueAliases=aliases))
    } }
    val preferred=remember(details) { preferredSource(ctx,group) }

    val rememberedLink=(listOfNotNull(old?.item)+remember(details) { Library.recent() }).firstOrNull {
        it.type=="addon" && reusableLink(it.url) && (it.streamId in currentTargets.map { id -> "$kind:$id" } ||
            it.catalogueEpisode==selected?.label() && it.catalogueAliases.orEmpty().any { alias -> alias in aliases }) &&
            (playbackKey(it)==preferred || it==old?.item) && results==null
    }
    val streams=(discovered+listOfNotNull(rememberedLink?.let { StreamChoice(it,"Previous link") })).distinctBy { it.item.url }
    val immediate=(local+streams.map { it.item }).distinctBy { it.url }
    val showChooser=immediate.size>1
    LaunchedEffect(details,details.alternatives,details.loaded,showChooser,idle) {
        if(details.alternatives && idle && (details.loaded || showChooser)) {
            chooser=showChooser || canFind
            details.alternatives=false
        }
    }
    var sourceFilter by remember(details,selected) { mutableStateOf("All") }
    var sort by remember(details,selected) { mutableStateOf("Provider order") }
    var episodesExpanded by remember(details) { mutableStateOf(true) }
    fun qualityText(item:Channel):String =
        streams.firstOrNull { it.item==item }?.let { it.label+" "+it.advertised } ?: MovieQuality.summary(item,true)+" "+item.name
    fun resolution(item:Channel):Int {
        val label=qualityText(item)
        val numeric=Regex("""(?i)\b(\d{3,4})p\b""").findAll(label).mapNotNull { it.groupValues[1].toIntOrNull() }.maxOrNull() ?: 0
        val above4k=Regex("""(?i)\b([5-9]|1[0-6])k\b""").containsMatchIn(label)
        return if(above4k) maxOf(4320,numeric) else maxOf(numeric,MovieQuality.titleLines(label))
    }
    val eligible=immediate.filter { resolution(it)<=2160 }
    val best=eligible.firstOrNull { playbackKey(it)==preferred } ?: eligible.firstOrNull()
    val filtered=if(chooser) immediate.filter {
        (sourceFilter=="All" || (sourceFilter=="Add ons")== (it.type=="addon")) &&
            streamMatches(filter,qualityText(it))
    }.let { rows ->
        when(sort) {
            "Quality" -> rows.sortedByDescending(::resolution)
            "File size" -> rows.sortedByDescending { it.fileSize ?: -1L }
            else -> rows
        }
    } else emptyList()
    var rememberChoice by remember { mutableStateOf(false) }
    fun start(item:Channel,pos:Long?,explicit:Boolean=false) {
        val save=explicit && rememberChoice
        val callback={ if(save) rememberSource(ctx,group,playbackKey(item)) }
        chooser=false
        val recorded=if(item.type=="addon") item.copy(catalogueAliases=aliases,catalogueEpisode=selected?.label()) else item
        play(recorded,pos,callback)
    }
    fun find(refresh:Boolean=false) {
        chooser=true
        if(!canFind || task?.isActive==true) return
        filter="All"
        requested=true
        finding=true
        task=scope.launch {
            try { results=TitleStreams.find(title,kind,currentTargets,selected,refresh) }
            catch(e:CancellationException) { throw e }
            catch(e:Exception) { CrashDiagnostics.record("Stream discovery",e); results=StreamResults(emptyList(),1) }
            finally { finding=false }
        }
    }
    val rating by produceState<Rating?>(null,details) {
        if(Ratings.enabled) value=withContext(Dispatchers.IO) {
            runCatching { Ratings.lookup(watchMarker.name,details.series) }.getOrNull()
        }
    }
    val picture=metas.firstOrNull { it.background.startsWith("https://") }?.background.orEmpty()
    val backdrop=details.info["backdrop"].orEmpty().ifBlank { picture }.ifBlank { hub?.backdrop.orEmpty() }
    SideEffect { artwork(backdrop.ifBlank { title.logo }) }
    val original=details.iptv.firstOrNull()?.channel ?: details.selected.channel
    val watchItems=group.listings.map { it.channel }+listOfNotNull(hub?.channel())
    var onList by remember(group) { mutableStateOf(watchItems.any { Library.inWatch(Library.watch(),it) }) }
    val trailer=extractYoutubeId(details.info["youtube_trailer"].orEmpty()).ifBlank { rating?.trailer.orEmpty() }.ifBlank {
        metas.firstOrNull { it.trailer.isNotBlank() }?.trailer.orEmpty()
    }
    BackHandler { close() }
    val tv=isTelevision(ctx)
    val year=detailsYear(title.releaseYear.orEmpty().ifBlank{details.info["releasedate"].orEmpty()}.ifBlank{details.info["releaseDate"].orEmpty()}.ifBlank{metas.firstOrNull{it.year.isNotBlank()}?.year.orEmpty()})
    val score=detailsScore(details.info["rating"].orEmpty().ifBlank{title.rating}.ifBlank{metas.firstOrNull{it.rating.isNotBlank()}?.rating.orEmpty()}.ifBlank{rating?.tmdb.orEmpty()})
    val runtime=if(details.series) "" else detailsRuntime(details.info["duration"].orEmpty().ifBlank{metas.firstNotNullOfOrNull{it.runtime?.takeIf{v->v.isNotBlank()}}.orEmpty()})
    val meta=listOf(year,score.takeIf{it.isNotBlank()}?.let{"★ $it"}.orEmpty(),runtime).filter{it.isNotBlank()}.joinToString(" · ")
    val synopsis=details.info["plot"].orEmpty().ifBlank { metas.firstOrNull { it.description.isNotBlank() }?.description.orEmpty() }
        .ifBlank { details.info["description"].orEmpty() }.ifBlank { title.plot }.ifBlank { rating?.overview.orEmpty() }.ifBlank { "Synopsis unavailable." }
    LazyColumn(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(if(tv) 4.dp else 8.dp)) {
        item {
            DetailActions {
                DetailCommand(close) { Text("‹ Back") }
                DetailCommand({
                    if(onList) watchItems.distinctBy(Library::id).forEach { if(Library.inWatch(Library.watch(),it)) Library.toggleWatch(it) }
                    else Library.toggleWatch(original)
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
            DetailArtworkPanel(title.name,title.logo.ifBlank { metas.firstOrNull()?.poster.orEmpty() },backdrop,if(tv) (80*Theme.tvScale).dp else 96.dp,metadata=meta,chosen=chosen.value) {
                val sources=listOfNotNull("IPTV".takeIf { details.iptv.isNotEmpty() },"Add ons".takeIf { !details.discoveryOnly && details.addons.isNotEmpty() })
                if(sources.isNotEmpty()) Text(sources.joinToString(" · "),style=MaterialTheme.typography.labelSmall,color=Theme.accent)
                if(hub!=null) Text(when {
                    hub.unknown -> "${details.service.name} UK availability unknown"
                    details.series -> "${details.service.name} UK · show listing only · episode availability unknown"
                    else -> "${details.service.name} UK · subscription listing via JustWatch"
                },style=MaterialTheme.typography.labelSmall)
                DetailSynopsis(synopsis)
                DetailActions {
                    if(old!=null) {
                        val resume=immediate.firstOrNull { it.url==old.item.url } ?: best
                        if(resume!=null) DetailCommand({ start(resume,old.pos) }) { Text("Resume · "+fmtTime(old.pos)) }
                    }
                    if(best!=null) DetailCommand({ start(best,0L) }) { Text("Watch now") }
                    if(showChooser || canFind || (best==null && immediate.isNotEmpty())) DetailCommand({ chooser=true }) { Text("Choose source") }
                    if(canFind) DetailCommand({ find() },enabled=!finding) { Text("Find streams") }
                    if(hub!=null) HubLaunch(details.service,hub,tv)
                    DetailCommand({ where=true }) { Text("Where to Watch") }
                }
            }
            if(finding || !details.loaded && immediate.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
            if(!details.loaded) Text("Loading details…",style=MaterialTheme.typography.labelSmall)
            if(details.failures>0) Text(if(details.series && episodeNumbers.isEmpty()) "Episode retrieval failed" else "Some source details are unavailable",style=MaterialTheme.typography.labelSmall)
            if(details.series && details.loaded && details.failures==0 && episodeNumbers.isEmpty()) Text("No episodes available")
        }
        if(details.series) item {
            DetailActions {
                Text("Episodes",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                DetailCommand({ episodesExpanded=!episodesExpanded }) { Text(if(episodesExpanded) "Hide episodes" else "Show episodes") }
                if(episodesExpanded) episodeNumbers.map { it.season }.distinct().forEach { season ->
                    DetailCommand({
                        details.season=season
                        details.episode=episodeNumbers.first { it.season==season }
                    },selected=(details.season ?: selected?.season)==season){Text(if(season==0) "Specials" else "Season $season")}
                }
            }
            if(episodesExpanded) {
                val numbers=episodeNumbers.filter { it.season==(details.season ?: selected?.season) }
                val rowState=androidx.compose.foundation.lazy.rememberLazyListState()
                LaunchedEffect(details.season,numbers) {
                    val index=numbers.indexOf(selected)
                    if(index>=0) rowState.scrollToItem(index)
                }
                LazyRow(state=rowState,horizontalArrangement=Arrangement.spacedBy(5.dp),contentPadding=PaddingValues(vertical=3.dp)) {
                    items(numbers,key={it.label()}) { number ->
                        val episodeMeta=metas.firstNotNullOfOrNull { meta -> meta.videos.firstOrNull { it.season==number.season && it.episode==number.episode } }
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
    if(chooser) AlertDialog(onDismissRequest={chooser=false},title={Text(selected?.let { "Choose source · ${it.label()}" } ?: "Choose source")},text={
        LazyColumn(Modifier.heightIn(max=380.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            item { FilterChip(selected=rememberChoice,onClick={rememberChoice=!rememberChoice},label={Text("Remember after successful playback")}) }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    listOf("All","IPTV","Add ons").forEach { option ->
                        FilterChip(selected=sourceFilter==option,onClick={sourceFilter=option},label={Text(option)})
                    }
                    listOf("Provider order","Quality","File size").forEach { option ->
                        FilterChip(selected=sort==option,onClick={sort=option},label={Text(option)})
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    streamFilters.forEach { option ->
                        FilterChip(selected=filter==option,onClick={filter=option},label={Text(option)})
                    }
                }
                if(filtered.isEmpty() && immediate.isNotEmpty()) Text("No sources match these filters")
            }
            items(filtered) { item ->
                TvCommand({ start(item,old?.pos,true) }) {
                    Text((if(item.type=="addon") "Add ons · " else "IPTV · ")+qualityText(item),maxLines=5)
                }
            }
            item {
                if(finding) Text("Searching for streams…")
                if(results?.failures?.let { it>0 }==true) Text("Some Add ons were unavailable")
                if(!finding && requested && streams.isEmpty() && results!=null) Text("No additional playable Add ons links found")
                if(canFind) TvCommand({ find(requested) },enabled=!finding) { Text(if(requested) "Refresh streams" else "Find streams") }
            }
        }
    },confirmButton={TextButton(onClick={chooser=false}) { Text("Close") }})
}
