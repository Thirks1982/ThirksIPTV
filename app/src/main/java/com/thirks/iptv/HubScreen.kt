package com.thirks.iptv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

import kotlinx.coroutines.*

private val hubTabs=listOf("Home","Movies","TV shows","New & Popular")
private val newRows=setOf(HubRow.Films,HubRow.Shows,HubRow.Added,HubRow.Movies,HubRow.Series,HubRow.Episodes,
    HubRow.PopularMovies,HubRow.PopularShows,HubRow.Soon)

internal class HubNavigation {
    var tab by mutableIntStateOf(0)
    val browse=TvBrowseState()
    val vertical=List(4) { LazyListState() }
    val shelves=mutableMapOf<Pair<Int,HubRow>,LazyListState>()
    var search by mutableStateOf(false)
    var restore by mutableStateOf<String?>(null)
    var slide by mutableIntStateOf(0)
    var selection by mutableStateOf<HubEntry?>(null)
    var snapshot by mutableStateOf<HubSnapshot?>(null)
    var personal by mutableStateOf(PersonalRows(emptyList(),emptyMap(),emptyList()))
    var version=-1
    var buckets by mutableStateOf<Map<HubRow,List<HubEntry>>>(emptyMap())
    var groups by mutableStateOf<Map<String,TitleGroup>>(emptyMap())
    var results by mutableStateOf<List<HubEntry>>(emptyList())
    fun releaseCatalogue() {
        snapshot=null
        selection=null
        buckets=emptyMap()
        groups=emptyMap()
        results=emptyList()
        personal=PersonalRows(emptyList(),emptyMap(),emptyList())
        version=-1
    }
    fun clearFilter() {
        browse.query=""
        browse.category=null
        search=false
        selection=null
        results=emptyList()
        browse.reset()
    }
}

@Composable internal fun NetflixGlyph() {
    Text("N",Modifier.width(40.dp).semantics { contentDescription="Netflix" },color=Color(0xFFFF2536),
        fontWeight=FontWeight.Black,fontSize=21.sp,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
}

internal data class PersonalRows(val watch:List<HubEntry>,val progress:Map<String,WatchProgress>,val suggested:List<HubEntry>,val resume:List<HubEntry> = emptyList())
private fun personalRows(index:HubIndex,groups:Map<String,TitleGroup>,watch:List<Channel>):PersonalRows {
    val aliases=mutableMapOf<String,String>()
    for((key,g) in groups) for(l in g.listings) aliases[watchTitleKey(l.channel)]=key
    fun title(c:Channel)=aliases[watchTitleKey(c)]?.let(index.byKey::get) ?: index.match(Identity(c))
    val continuing=linkedMapOf<String,WatchProgress>()
    val history=Library.progress()
    for(p in history) if(p.showOnHome() && p.pos>0) title(p.item)?.let { continuing.putIfAbsent(it.key,p) }
    val saved=watch.mapNotNull(::title).distinctBy { it.key }.map { HubEntry(it) }
    val suggested=Discover.cachedRecommendations(history.map { it.item }+Library.recent()).mapNotNull {
        index.byKey[(if(it.series) "tv/" else "movie/")+it.id]?.let { t -> HubEntry(t) }
    }
    return PersonalRows(saved,continuing,suggested,continuing.keys.mapNotNull { index.byKey[it]?.let { t -> HubEntry(t) } })
}

@Composable internal fun HubScreen(state:HubState,nav:HubNavigation,movies:CatalogueState,shows:CatalogueState,
    watch:List<Channel>,changed:()->Unit,releases:ReleaseState,active:Boolean,open:(TitleDetails)->Unit) {
    val tv=compactHomeTv()
    val ctx=LocalContext.current
    val prefs=Theme.hub
    val browse=nav.browse
    val service=state.service
    val focus=remember { FocusRequester() }
    val batches=releases.batches
    LaunchedEffect(state.version,batches.isEmpty()) {
        if(nav.version!=state.version || nav.snapshot?.index?.titles.isNullOrEmpty()) {
            try {
                val version=state.version
                nav.snapshot=withContext(Dispatchers.IO) {
                    val saved=HubStore.load(service)
                    if(saved.index.titles.isNotEmpty()) saved else saved.copy(index=HubIndex(
                        hubSeed(batches.values.flatMap { it.cards },System.currentTimeMillis(),service)))
                }
                nav.version=version
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) { state.message="Catalogue unavailable · try Refresh in Settings" }
        }
    }
    LaunchedEffect(Unit) { if(tv && nav.restore==null) { withFrameNanos {}; focus.requestFocus() } }
    BackHandler(nav.search || browse.category!=null) { nav.clearFilter() }
    val tab=nav.tab
    val filter=browse.category
    val grid=nav.search || filter!=null || tab==1 || tab==2
    val search=nav.search
    val query=browse.query.trim()
    val snapshot=nav.snapshot
    val index=snapshot?.index
    val mg=movies.knownGroups
    val sg=shows.knownGroups
    val progress=Library.progressRevision.intValue
    val today=java.time.Instant.ofEpochMilli(state.now).atZone(ukZone).toLocalDate()
    val buckets=nav.buckets
    val groups=nav.groups
    val personal=nav.personal
    var prepared by remember { mutableStateOf<HubIndex?>(null) }
    var derived by remember { mutableStateOf<Pair<HubIndex,Map<HubRow,List<HubEntry>>>?>(null) }
    LaunchedEffect(snapshot,today) {
        if(snapshot==null) return@LaunchedEffect
        val now=state.now
        derived=snapshot.index to withContext(Dispatchers.Default) {
            val ranks=snapshot.index.ranked(snapshot.chart)
            hubBuckets(snapshot.index.titles,today,now)+mapOf(
                HubRow.Films to ranks.filter { it.title.movie },HubRow.Shows to ranks.filterNot { it.title.movie })
        }
    }
    LaunchedEffect(index,HomeInputKey(mg),HomeInputKey(sg),batches) {
        if(index==null) return@LaunchedEffect
        val matches=withContext(Dispatchers.Default) {
            val mappings=ctx.getSharedPreferences("catalogue_external_ids",0)
            val byImdb=mutableMapOf<String,HubTitle>()
            for(t in index.titles) mappings.getString(t.type+"/"+t.id,null)?.let { byImdb[t.type+"/"+it]=t }
            val map=(index.matches(mg,byImdb)+index.matches(sg,byImdb)).toMutableMap()
            // Reuse TVMaze → TMDB/IMDb bridges already resolved by release discovery.
            val bridges=batches.values.flatMap { it.cards }.filter { it.tmdb>0 && it.imdb.isNotBlank() }
            if(bridges.isNotEmpty()) {
                val linked=ReleaseMatches(bridges)
                mg.forEach(linked::catalogue)
                sg.forEach(linked::catalogue)
                for(r in bridges) linked.group(r)?.let { map.putIfAbsent((if(r.movie) "movie/" else "tv/")+r.tmdb,it) }
            }
            map
        }
        nav.groups=matches
        prepared=index
    }
    LaunchedEffect(index,HomeInputKey(groups),watch,progress,prepared,HomeInputKey(derived)) {
        val built=derived ?: return@LaunchedEffect
        if(index==null || prepared!==index || built.first!==index) return@LaunchedEffect
        val updates=withContext(Dispatchers.Default) { personalRows(index,groups,watch) }
        nav.personal=updates
        nav.buckets=built.second
    }
    val rows=remember(buckets,personal) {
        buckets+mapOf(HubRow.Watch to personal.watch,HubRow.Recommended to personal.suggested,
            HubRow.Continue to personal.resume)
    }
    val visible=prefs.order.filter { it !in prefs.hidden && !rows[it].isNullOrEmpty() }
    val display=visible.filter { tab!=3 || it in newRows }
    val category=visible.firstOrNull { it.name==filter }
    val results=nav.results
    LaunchedEffect(index,grid,tab,filter,query,HomeInputKey(category?.let { rows[it] })) {
        if(!grid || index==null) return@LaunchedEffect
        val source=category?.let { rows[it] }
        if(query.isNotBlank()) delay(160)
        nav.results=withContext(Dispatchers.Default) {
            (source?.asSequence() ?: index.titles.asSequence().map { HubEntry(it) }).filter {
                (search || tab !in 1..2 || it.title.movie==(tab==1)) && it.title.name.contains(query,true)
            }.toList()
        }
    }
    fun select(entry:HubEntry,token:String) {
        val t=entry.title
        val match=groups[t.key]?.takeIf { it in (if(t.movie) mg else sg) }
        val group=match ?: groupTitles(listOf(homeListing(t.channel()))).single()
        nav.restore=token
        val details=TitleDetails(group,group.listings.first(),match==null)
        details.hub=t
        details.season=entry.rank?.edition?.removePrefix("Season ")?.toIntOrNull()
        open(details)
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical=5.dp),
        horizontalArrangement=Arrangement.spacedBy(5.dp),verticalAlignment=Alignment.CenterVertically) {
        NetflixGlyph();Text(service.name,style=MaterialTheme.typography.titleMedium)
        hubTabs.forEachIndexed { i,s ->
            SettingsChip(i==tab && !search,{ nav.clearFilter();nav.tab=i }) {
                Text(s,modifier=Modifier,style=MaterialTheme.typography.labelLarge)
            }
        }
        HomeCommand({ browse.open=true },Modifier.focusRequester(focus)) { Text(category?.label ?: "Categories") }
        HomeCommand({ nav.clearFilter();nav.search=true }) { Text("Search "+service.name) }
    }
    CatalogueDrawer(browse,"Categories") {
        item { browse.option("All titles",filter==null) { nav.clearFilter();if(tab !in 1..2) nav.search=true } }
        items(visible,key={ it.name }) { row ->
            browse.option(row.label,filter==row.name) { nav.clearFilter();browse.category=row.name }
        }
    }
    if(search) OutlinedTextField(browse.query,{ browse.query=it.take(100);browse.reset();nav.selection=null },
        Modifier.fillMaxWidth(),singleLine=true,label={ Text("Search Netflix UK") },trailingIcon={ TextButton({ nav.clearFilter() }) { Text("Close") } })
    if(index==null || index.titles.isEmpty()) {
        Text(state.message.ifBlank { "Netflix UK · Waiting for catalogue. Check API settings or refresh in Streaming Service Hubs." })
        return
    }
    if(buckets.isEmpty()) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    val size=remember { HomeLayout.load(ctx).defaultSize }
    CompositionLocalProvider(LocalHomeSize provides size) {
        val width=if(tv) homeTvPosterWidth else (Theme.posterWidth*size.scale).dp
        if(state.status.success==0L && state.message.isNotBlank()) Text(state.message,style=MaterialTheme.typography.bodySmall)
        if(grid) {
            if(results.isEmpty() && state.status.success==0L && state.busy) Text("More titles will appear as the catalogue downloads.")
            val selected=nav.selection ?: results.firstOrNull()
            if(tv && selected!=null) HubBanner(selected,active)
            Text("${results.size} titles · UK availability via JustWatch",style=MaterialTheme.typography.labelMedium)
            LazyVerticalGrid(GridCells.Adaptive(width),state=browse.grid,modifier=Modifier.fillMaxSize(),
                horizontalArrangement=Arrangement.spacedBy(6.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                gridItems(results,key={ it.key }) { e ->
                    HubPoster(e,nav,"grid",null,true) { select(e,"grid/"+e.key) }
                }
            }
        } else {
            if(tab==3 && tv) (nav.selection ?: display.firstOrNull()?.let { rows[it]?.firstOrNull() })?.let { HubBanner(it,active) }
            LazyColumn(Modifier.fillMaxSize(),state=nav.vertical[tab],verticalArrangement=Arrangement.spacedBy(9.dp)) {
                items(display,key={ it.name }) { row ->
                    val entries=rows.getValue(row)
                    if(row==HubRow.Featured) {
                        HubHero(nav,entries,active,personal.watch,{ t ->
                            val match=groups[t.key]
                            val sources=match?.listings.orEmpty().map { it.channel }+t.channel()
                            val saved=sources.distinctBy(Library::id).filter { Library.inWatch(watch,it) }
                            if(saved.isEmpty()) Library.toggleWatch(sources.first()) else saved.forEach(Library::toggleWatch)
                            changed()
                        }) { select(it,"hero") }
                    } else {
                        Column {
                            val week=entries.first().rank?.week
                            Text(row.label+(week?.let { "  ·  Week ending $it" } ?: ""),style=MaterialTheme.typography.titleMedium)
                            LazyRow(state=nav.shelves.getOrPut(tab to row) { LazyListState() },
                                contentPadding=PaddingValues(vertical=4.dp),horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                                items(entries,key={ it.key }) { e ->
                                    val p=personal.progress[e.title.key]?.takeIf { row==HubRow.Continue }
                                    HubPoster(e,nav,row.name,p,false) { select(e,row.name+"/"+e.key) }
                                }
                            }
                        }
                    }
                }
                item {
                    Text("UK availability via JustWatch · ${state.freshness} · TMDB"+if(state.status.week.isBlank()) " · UK charts require import in Settings" else "",
                        style=MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable private fun HubBanner(e:HubEntry,active:Boolean) {
    Box(Modifier.fillMaxWidth().height(90.dp)) {
        HomeHeroArtwork(listOf(e.title.backdrop).filter { it.isNotBlank() },true,active)
        Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(.65f).padding(8.dp)) {
            Text(e.title.name,style=MaterialTheme.typography.headlineSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
            Text(listOf(e.title.year,e.rank?.edition.orEmpty(),if(e.title.unknown) "UK availability unknown" else "").filter { it.isNotBlank() }.joinToString(" · "))
        }
    }
}

@Composable private fun HubHero(nav:HubNavigation,entries:List<HubEntry>,active:Boolean,watch:List<HubEntry>,toggle:(HubTitle)->Unit,open:(HubEntry)->Unit) {
    val tv=compactHomeTv()
    val focus=remember { FocusRequester() }
    val entry=entries[nav.slide%entries.size]
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(active,focused,entries) {
        if(active && !focused && entries.size>1) while(isActive) {
            delay(5000)
            if(!HomeDiagnostics.navigating()) nav.slide=(nav.slide+1)%entries.size
        }
    }
    Box(Modifier.fillMaxWidth().heightIn(min=if(tv) 174.dp else 200.dp).onFocusChanged { focused=it.hasFocus }.focusGroup()) {
        HomeHeroArtwork(listOf(entry.title.backdrop),true,active)
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(9.dp)) {
            Text("FEATURED   ·   "+entry.title.year,style=MaterialTheme.typography.labelLarge,color=Theme.focusOutline)
            Text(entry.title.name,Modifier.fillMaxWidth(if(tv) .65f else 1f),style=MaterialTheme.typography.headlineSmall,maxLines=2,overflow=TextOverflow.Ellipsis)
            if(entry.title.overview.isNotBlank()) Text(entry.title.overview,Modifier.fillMaxWidth(if(tv) .52f else 1f),
                style=MaterialTheme.typography.bodyMedium,maxLines=2,minLines=2,overflow=TextOverflow.Ellipsis)
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                HomeCommand({ open(entry) },Modifier.focusRequester(focus)) { Text("View details") }
                HomeCommand({ toggle(entry.title) }) { Text(if(watch.any { it.title.key==entry.title.key }) "✓ Watchlist" else "+ Watchlist") }
                HomeCommand({ nav.slide=(nav.slide+1)%entries.size }) { Text("Next  ${nav.slide%entries.size+1}/${entries.size}") }
            }
        }
    }
    RestoreHubFocus(nav,"hero",focus)
}

@Composable private fun RestoreHubFocus(nav:HubNavigation,id:String,focus:FocusRequester) {
    if(nav.restore==id) LaunchedEffect(id) {
        withFrameNanos {}
        if(runCatching { focus.requestFocus() }.isSuccess) nav.restore=null
    }
}

@Composable private fun HubPoster(entry:HubEntry,nav:HubNavigation,row:String,p:WatchProgress?,grid:Boolean,open:()->Unit) {
    val tv=compactHomeTv()
    val title=entry.title
    val rank=entry.rank
    val focus=remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val wide=p!=null && title.backdrop.isNotEmpty()
    val width=if(tv) (if(wide) homeTvLandscapeWidth else homeTvPosterWidth) else (if(wide) 205.dp else Theme.posterWidth.dp)*LocalHomeSize.current.scale
    Row(verticalAlignment=Alignment.CenterVertically) {
        if(!grid && rank!=null) Text(rank.rank.toString(),fontSize=(width.value*.64f).sp,fontWeight=FontWeight.Black,
            color=if(focused) Theme.focusOutline else Color(0xFF91AECB))
        Column((if(grid) Modifier.fillMaxWidth() else Modifier.width(width)).focusRequester(focus)
            .onFocusChanged { focused=it.isFocused;if(focused) nav.selection=entry }
            .compactTvFocus(focused).semantics { contentDescription=listOfNotNull(rank?.rank?.toString(),title.name,rank?.edition).joinToString(" ") }
            .clickable(onClick=open).padding(3.dp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(if(wide) 16f/9f else 2f/3f)) {
                Text(title.name,Modifier.align(Alignment.Center).padding(4.dp),maxLines=4,overflow=TextOverflow.Ellipsis)
                HomeCardArtwork(if(wide) title.backdrop else title.poster,Modifier.matchParentSize(),ContentScale.Crop)
                if(p!=null && p.dur>0) HomeProgress({ (p.pos.toFloat()/p.dur).coerceIn(0f,1f) },Modifier.align(Alignment.BottomCenter))
            }
            if(title.unknown || !rank?.edition.isNullOrBlank() || wide)
                Text(if(title.unknown) "UK status unknown" else rank?.edition ?: title.name,style=MaterialTheme.typography.labelSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
    }
    RestoreHubFocus(nav,row+"/"+entry.key,focus)
}

@Composable internal fun HubLaunch(title:HubTitle,tv:Boolean) {
    val ctx=LocalContext.current
    if(!remember(ctx,CloudSync.applied) { NativeStreaming.available(ctx,netflix.name) }) return
    var confirm by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    DetailCommand({
        val links=WhereToWatch.savedLinks(ctx,title.key.substringBefore('/'),title.id,netflix.region)
            .filter { WhereToWatch.serviceLabel(it.name)==netflix.name && it.type=="sub" }
            .flatMap { NativeStreaming.links(it,tv) }
        val search="https://www.netflix.com/search?q="+android.net.Uri.encode(title.name)
        confirm=(links+search).none { NativeStreaming.open(ctx,netflix.name,it).startsWith("Sent") }
    }) { Text(if(title.movie) "Open Netflix" else "Find show on Netflix") }
    if(confirm) AlertDialog(onDismissRequest={ confirm=false },title={ Text("Open Netflix home?") },
        text={ Text(error.ifBlank { "No title link or search handler was available. Viewing progress in Netflix is separate." }) },
        confirmButton={ TextButton({
            val result=NativeStreaming.home(ctx,netflix.name)
            if(result.startsWith("Sent")) confirm=false else error=result
        }) { Text("Open app home") } },dismissButton={ TextButton({ confirm=false }) { Text("Cancel") } })
}
