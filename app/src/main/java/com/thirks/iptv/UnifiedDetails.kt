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
    val scan=if(MovieProbe.enabled) scanSources(immediate,idle,agent,selected) else null
    val showChooser=immediate.size>1
    val variants=remember(immediate,SourceQuality.revision,streams,MovieQuality.revision) {
        immediate.map { item ->
            val observed=SourceQuality.read(item)
            val stream=streams.firstOrNull { it.item==item }
            val listed=if(stream==null) MovieQuality.summary(item,true) else stream.label+" "+stream.advertised
            val q=if(observed.description.isBlank()) observed.copy(
                lines=MovieQuality.titleLines(listed),description=listed.trim()) else observed
            Variant(item,q)
        }
    }
    val recommended=recommend(variants,SourceQuality.mode,preferred,false)
    LaunchedEffect(details,details.alternatives,details.loaded,showChooser,idle) {
        if(details.alternatives && idle && (details.loaded || showChooser)) {
            chooser=showChooser || canFind
            details.alternatives=false
        }
    }
    val filteredStreams=remember(streams,filter,variants) {
        streams.filter { stream ->
            val quality=variants.firstOrNull { it.item.url==stream.item.url }?.quality
            streamMatches(filter,stream.label+" "+stream.advertised+" "+quality?.description.orEmpty())
        }
    }
    val best=recommended?.item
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
    val backdrop=details.info["backdrop"].orEmpty().ifBlank { picture }
    SideEffect { artwork(backdrop.ifBlank { title.logo }) }
    val original=details.iptv.firstOrNull()?.channel ?: details.selected.channel
    val watchItems=group.listings.map { it.channel }
    var onList by remember(group) { mutableStateOf(watchItems.any { Library.inWatch(Library.watch(),it) }) }
    val trailer=extractYoutubeId(details.info["youtube_trailer"].orEmpty()).ifBlank { rating?.trailer.orEmpty() }.ifBlank {
        metas.firstOrNull { it.trailer.isNotBlank() }?.trailer.orEmpty()
    }
    BackHandler { close() }
    LazyColumn(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        item {
            TvCommand(close) { Text("‹ Back") }
            DetailArtworkPanel(title.name,title.logo.ifBlank { metas.firstOrNull()?.poster.orEmpty() },backdrop,96.dp) {
                val sources=listOfNotNull("IPTV".takeIf { details.iptv.isNotEmpty() },"Add ons".takeIf { details.addons.isNotEmpty() })
                Text("Catalogue · "+sources.joinToString(" / "))
                Text(listOfNotNull(title.releaseYear?.takeIf { it.isNotBlank() } ?: metas.firstOrNull { it.year.isNotBlank() }?.year,
                    details.info["rating"]?.takeIf { it.isNotBlank() } ?: title.rating.ifBlank { metas.firstOrNull { it.rating.isNotBlank() }?.rating.orEmpty() }.ifBlank { rating?.tmdb.orEmpty() }.takeIf { it.isNotBlank() }?.let { "★ $it" },details.info["duration"]?.takeIf { it.isNotBlank() },details.info["director"]?.takeIf { it.isNotBlank() }).joinToString(" · "))
                Text(details.info["plot"].orEmpty().ifBlank { metas.firstOrNull { it.description.isNotBlank() }?.description.orEmpty() }
                    .ifBlank { details.info["description"].orEmpty() }.ifBlank { title.plot }.ifBlank { rating?.overview.orEmpty() }.ifBlank { "Synopsis unavailable." },maxLines=4)
            }
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                if(old!=null) {
                    val resume=variants.firstOrNull { v -> v.quality.supported!=false &&
                        v.item.url==old.item.url }?.item
                        ?: old.item.takeIf { results==null && it.type=="addon" && reusableLink(it.url) && variants.none { v -> v.item.url==it.url && v.quality.supported==false } } ?: best
                    if(resume!=null) {
                        val quality=remember(resume,SourceQuality.revision) { SourceQuality.read(resume) }
                        RemoteButton({ start(resume,old.pos) }) {
                            Text("Resume · "+fmtTime(old.pos)+if(quality.verified && quality.lines>0) " · "+MovieQuality.display(quality.lines) else "")
                        }
                    }
                }
                if(best!=null) RemoteButton({ start(best,0L) }) { Text("Watch now"+recommended.quality.lines.takeIf { it>0 }?.let { " · "+MovieQuality.display(it) }.orEmpty()) }
                if(best==null && immediate.size==1) RemoteButton({ start(immediate.single(),0L) }) { Text("Play manually") }
                if(showChooser) RemoteButton({ chooser=true }) { Text("Choose source") }
                if(canFind) RemoteButton({ find() }) { Text("Find streams") }
                RemoteButton({ where=true }) { Text("Where to Watch") }
                if(scan!=null && immediate.isNotEmpty()) TvCommand({scan.cancelled=false; scan.recheck++},enabled=!scan.busy) { Text("Recheck stream quality") }
            }
            if(finding || !details.loaded && immediate.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
            if(scan!=null && scan.busy && scan.total>0) {
                LinearProgressIndicator(progress={scan.checked.toFloat()/scan.total},modifier=Modifier.fillMaxWidth())
                Text("Checking ${scan.current} · ${scan.checked} of ${scan.total} · ${scan.skipped} skipped or unverified",maxLines=1)
                TvCommand({ scan.cancelled=true; MovieProbe.stop() }) { Text("Cancel check") }
            } else if(scan!=null && scan.status.isNotBlank()) Text("${scan.status} · ${scan.checked} of ${scan.total}")
            if(scan?.busy!=true && immediate.isNotEmpty() && recommended==null && !showChooser )
                Text("No source meets the current playback preference")
            if(recommended!=null) Text("${immediate.size} links · Best known · "+
                (if(best?.type=="addon") "Add ons" else "IPTV")+" · "+recommended.quality.label(),maxLines=2)
            if(details.series) Text("Episodes",style=MaterialTheme.typography.titleMedium)
            if(!details.loaded) Text("Loading details…")
            if(details.failures>0) Text(if(details.series && episodeNumbers.isEmpty()) "Episode retrieval failed" else "Some source details are unavailable")
            if(details.series && details.loaded && details.failures==0 && episodeNumbers.isEmpty()) Text("No episodes available")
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
                    if(onList) watchItems.distinctBy { it.url }.forEach { if(Library.inWatch(Library.watch(),it)) Library.toggleWatch(it) }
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
            item { FilterChip(selected=rememberChoice,onClick={rememberChoice=!rememberChoice},label={Text("Remember after successful playback")}) }
            if(local.isNotEmpty()) item { Text("IPTV · Available links") }
            items(local) { item ->
                val q=variants.firstOrNull { it.item.url==item.url }?.quality
                TvCommand({ start(item,old?.pos,true) },enabled=true) { Text(item.name+" · "+q?.label().orEmpty()) }
            }
            if(streams.isNotEmpty()) item {
                Text("Add ons · Discovered links")
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    streamFilters.forEach { option ->
                        FilterChip(selected=filter==option,onClick={filter=option},label={Text(option)})
                    }
                }
                if(filteredStreams.isEmpty()) Text("No Add ons links match this filter")
            }
            items(filteredStreams) { stream ->
                TvCommand({ start(stream.item,old?.pos,true) }) {
                    val q=variants.firstOrNull { it.item.url==stream.item.url }?.quality
                    Text(stream.label+" · Advertised · "+stream.advertised+if(q!=null && q.detected>0) " · "+q.label() else "",maxLines=5)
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
