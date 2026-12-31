package com.thirks.iptv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalDensity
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
    var collectionType by mutableIntStateOf(0)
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
        collectionType=0
        browse.query=""
        browse.category=null
        search=false
        selection=null
        results=emptyList()
        browse.reset()
    }
}

@Composable internal fun ServiceGlyph(service:HubService) {
    val resource=when(service.name) {
        "Disney+" -> R.drawable.service_disney
        "HBO Max" -> R.drawable.service_hbo
        "Apple TV" -> R.drawable.service_apple
        "Paramount+" -> R.drawable.service_paramount
        else -> R.drawable.service_netflix
    }
    Image(androidx.compose.ui.res.painterResource(resource),null,Modifier.size(29.dp,22.dp),
        contentScale=ContentScale.Fit)
}

@Composable internal fun ServiceSelector(services:List<HubService>,selected:String,choose:(String)->Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical=3.dp),
        horizontalArrangement=Arrangement.spacedBy(5.dp)) {
        services.forEach { service ->
            SettingsChip(service.name==selected,{choose(service.name)}) {
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                    ServiceGlyph(service)
                    Text(service.name,maxLines=1)
                }
            }
        }
    }
}

internal data class PersonalRows(val watch:List<HubEntry>,val progress:Map<String,WatchProgress>,val suggested:List<HubEntry>,val resume:List<HubEntry> = emptyList())
private fun personalRows(index:HubIndex,groups:Map<String,TitleGroup>,watch:List<Channel>):PersonalRows {
    val aliases=mutableMapOf<String,String>()
    for((key,g) in groups) for(l in g.listings) aliases[watchTitleKey(l.channel)]=key
    fun title(c:Channel)=aliases[watchTitleKey(c)]?.let(index.byKey::get) ?: index.match(Identity(c))
    val continuing=linkedMapOf<String,WatchProgress>()
    val history=Library.continuing()
    for(p in history) if(p.showOnHome() && p.pos>0) title(p.item)?.let { continuing.putIfAbsent(it.key,p) }
    val saved=watch.mapNotNull(::title).distinctBy { it.key }.map { HubEntry(it) }
    val suggested=Discover.cachedRecommendations(history.map { it.item }+Library.recent()).mapNotNull {
        index.byKey[(if(it.series) "tv/" else "movie/")+it.id]?.let { t -> HubEntry(t) }
    }
    return PersonalRows(saved,continuing,suggested,continuing.keys.mapNotNull { index.byKey[it]?.let { t -> HubEntry(t) } })
}

// Vertical movement belongs to the shelf. Leave the native horizontal
// bring-into-view behaviour in place for posters within each row.
@OptIn(ExperimentalFoundationApi::class)
private object ShelfScroll : BringIntoViewSpec {
    override fun calculateScrollDistance(offset:Float,size:Float,containerSize:Float)=0f
}

@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun HubScreen(state:HubState,nav:HubNavigation,movies:CatalogueState,shows:CatalogueState,
    watch:List<Channel>,changed:()->Unit,releases:ReleaseState,active:Boolean,openSearch:()->Unit,launcherTitle:String?=null,launcherHandled:()->Unit={},open:(TitleDetails)->Unit) {
    val tv=compactHomeTv()
    val ctx=LocalContext.current
    val prefs=Theme.prefs(state.service)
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
                        hubSeed(batches.values.flatMap { it.cards },System.currentTimeMillis(),
                            if(service.worldwide) service.copy(region="GB") else service)))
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
    val format=nav.collectionType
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
            serviceBuckets(service,hubBuckets(snapshot.index.titles,today,now),snapshot.evidence)+mapOf(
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
    LaunchedEffect(service, buckets, prefs, active) {
        if (active && snapshot != null && buckets.isNotEmpty() && LauncherDiscovery.enabled(ctx)) {
            LauncherDiscovery.publish(ctx, service, prefs, launcherCards(visible, buckets))
        }
    }
    val display=visible.filter { tab!=3 || it in newRows }
    val category=HubRow.entries.firstOrNull { it.name==filter && it in prefs.order && it !in prefs.hidden }
    val results=nav.results
    LaunchedEffect(index,derived?.first,grid,tab,filter,format,HomeInputKey(category?.let { rows[it] })) {
        if(!grid || index==null || derived?.first!==index) return@LaunchedEffect
        val source=category?.let { rows[it].orEmpty() }
        nav.results=withContext(Dispatchers.Default) {
            (source?.asSequence() ?: index.titles.asSequence().map { HubEntry(it) }).filter {
                when {
                    search || category!=null -> format==0 || it.title.movie==(format==1)
                    tab in 1..2 -> it.title.movie==(tab==1)
                    else -> true
                }
            }.toList()
        }
    }
    fun select(entry:HubEntry,token:String) {
        val t=entry.title
        val match=groups[t.key]?.takeIf { it in (if(t.movie) mg else sg) }
        val group=match ?: groupTitles(listOf(homeListing(t.channel()))).single()
        nav.selection=entry
        nav.restore=token
        val details=TitleDetails(group,group.listings.first(),match==null)
        details.service=service
        details.hub=t
        details.season=entry.rank?.edition?.removePrefix("Season ")?.toIntOrNull()
        open(details)
    }
    LaunchedEffect(launcherTitle, prepared, derived?.first) {
        val id = launcherTitle ?: return@LaunchedEffect
        if (index == null || derived?.first !== index || prepared !== index) return@LaunchedEffect
        launcherHandled()
        index.byKey[id]?.takeUnless { it.unknown }?.let { select(HubEntry(it), it.key) }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical=5.dp),
        horizontalArrangement=Arrangement.spacedBy(5.dp),verticalAlignment=Alignment.CenterVertically) {
        ServiceGlyph(service);Text(service.name,style=MaterialTheme.typography.titleMedium,color=if(service.isNetflix) Color.White else Color(service.tint))
        hubTabs.forEachIndexed { i,s ->
            SettingsChip(i==tab && !search,{ nav.clearFilter();nav.tab=i }) {
                Text(s,modifier=Modifier,style=MaterialTheme.typography.labelLarge)
            }
        }
        HomeCommand({ browse.open=true },Modifier.focusRequester(focus)) { Text(category?.label ?: "Categories") }
        HomeCommand({ nav.clearFilter();nav.search=true }) { Text("Full catalogue") }
        HomeCommand(openSearch) { Text("Search") }
    }
    CatalogueDrawer(browse,"Categories") {
        item { browse.option("All titles",filter==null) { nav.clearFilter();if(tab !in 1..2) nav.search=true } }
        items(visible,key={ it.name }) { row ->
            browse.option(row.label,filter==row.name) { nav.clearFilter();browse.category=row.name }
        }
    }
    if(search || category!=null) Row(Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement=Arrangement.spacedBy(5.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(category?.label ?: "Full catalogue",style=MaterialTheme.typography.titleSmall)
        listOf("All","Movies","TV shows").forEachIndexed { type,label ->
            SettingsChip(type==format,{ nav.collectionType=type;browse.reset() }) { Text(label) }
        }
    }
    if(!service.isNetflix && !grid) {
        val collections=visible.filter { it !in standardRows }
        if(collections.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom=3.dp),
            horizontalArrangement=Arrangement.spacedBy(5.dp)) {
            collections.forEach { row ->
                HomeCommand({ nav.clearFilter();browse.category=row.name }) { Text(row.label) }
            }
        }
    }
    if(index==null || index.titles.isEmpty()) {
        Text(state.message.ifBlank { "${service.name} ${service.marketLabel} · Waiting for catalogue. Check API settings or refresh in Streaming Service Hubs." })
        return
    }
    if(buckets.isEmpty()) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    val size=remember { HomeLayout.load(ctx).defaultSize }
    if(state.status.success==0L && state.message.isNotBlank()) Text(state.message,style=MaterialTheme.typography.bodySmall)
    CompositionLocalProvider(LocalHomeSize provides size) {
      BoxWithConstraints(Modifier.fillMaxSize()) {
        val density=LocalDensity.current
        val heading=with(density) { MaterialTheme.typography.titleMedium.lineHeight.roundToPx() }
        val geometry=if(tv) hubGeometry(constraints.maxWidth,constraints.maxHeight,density.density,heading,
            Theme.tvScale*size.scale*(if(Theme.posterWidth>128) 1.12f else 1f)) else null
        val width=with(density) { geometry?.card?.toDp() ?: (Theme.posterWidth*size.scale).dp }
        val heroHeight=with(density) { geometry?.hero?.toDp() }
        val shelfHeight=with(density) { geometry?.shelf?.toDp() }
        val capacity=if(geometry!=null && constraints.maxHeight-geometry.hero>=2*geometry.shelf+with(density){9.dp.roundToPx()}) 2 else 1
        Column {

        if(grid) {
            if(results.isEmpty() && state.status.success==0L && state.busy) Text("More titles will appear as the catalogue downloads.")
            if(results.isEmpty() && !state.busy) Text("No titles available in this view.")
            val first by remember(browse.grid) { derivedStateOf { browse.grid.firstVisibleItemIndex } }
            val selected=(if(tv) nav.selection else results.getOrNull(first)) ?: results.firstOrNull()
            if(selected!=null) HubBanner(selected,active)
            Text("${results.size} titles · ${if(service.worldwide) "Worldwide · Check local availability" else "UK availability via JustWatch"}",style=MaterialTheme.typography.labelMedium)
            LazyVerticalGrid(geometry?.let { GridCells.Fixed(it.columns) } ?: GridCells.Adaptive(width),state=browse.grid,modifier=Modifier.fillMaxSize(),
                horizontalArrangement=Arrangement.spacedBy(6.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                gridItems(results,key={ it.key }) { e ->
                    HubPoster(e,nav,"grid",null,true,width) { select(e,"grid/"+e.key) }
                }
            }
        } else {
            val featured=HubRow.Featured in display
            val firstRow by remember(tab) { derivedStateOf { nav.vertical[tab].firstVisibleItemIndex } }
            val shelf=display.filterNot { it==HubRow.Featured }.getOrNull(firstRow)
            val shelfState=if(!tv && shelf!=null) nav.shelves.getOrPut(tab to shelf) { LazyListState() } else null
            val at by remember(shelfState) { derivedStateOf { shelfState?.firstVisibleItemIndex ?: 0 } }
            LaunchedEffect(tv,tab,firstRow,at,shelf) {
                if(!tv && shelf!=null && nav.restore==null) nav.selection=if(firstRow>0 || at>0 || !featured) rows[shelf]?.getOrNull(at) else null
            }
            val entries=if(featured) rows.getValue(HubRow.Featured) else display.firstOrNull()?.let { rows[it] }.orEmpty()
            if(entries.isNotEmpty()) {
                        HubHero(nav,entries,active,featured,heroHeight,personal.watch,{ t ->
                            val match=groups[t.key]
                            val sources=match?.listings.orEmpty().map { it.channel }+t.channel()
                            val saved=sources.any { Library.inWatch(watch,it) }
                            Library.setWatch(sources.first(),!saved,sources)
                            changed()
                        }) { select(it,"hero") }
            }
            val vertical=nav.vertical[tab]
            val nativeScroll=LocalBringIntoViewSpec.current
            var focusedShelf by remember(vertical) { mutableIntStateOf(-1) }
            var anchor by remember(vertical) { mutableIntStateOf(vertical.firstVisibleItemIndex) }
            LaunchedEffect(vertical,focusedShelf,capacity,geometry) {
                if(tv && focusedShelf>=0) {
                    anchor=hubAnchor(anchor,focusedShelf,capacity)
                    if(vertical.firstVisibleItemIndex!=anchor || vertical.firstVisibleItemScrollOffset!=0)
                        vertical.animateScrollToItem(anchor)
                }
            }
            CompositionLocalProvider(LocalBringIntoViewSpec provides if(tv) ShelfScroll else nativeScroll) {
            LazyColumn(Modifier.fillMaxSize(),state=vertical,verticalArrangement=Arrangement.spacedBy(9.dp)) {
                itemsIndexed(display.filterNot { it==HubRow.Featured },key={ _,row -> row.name }) { index,row ->
                    val entries=rows.getValue(row)
                    key(row) {
                        val shelfModifier=if(shelfHeight==null) Modifier else Modifier.heightIn(min=shelfHeight)
                            .onFocusChanged { if(it.hasFocus) focusedShelf=index }.focusGroup()
                        Column(shelfModifier) {
                            val week=entries.first().rank?.week
                            Text(row.label+(week?.let { "  ·  Week ending $it" } ?: ""),style=MaterialTheme.typography.titleMedium)
                            CompositionLocalProvider(LocalBringIntoViewSpec provides nativeScroll) {
                            LazyRow(state=nav.shelves.getOrPut(tab to row) { LazyListState() },
                                contentPadding=PaddingValues(vertical=4.dp),horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                                items(entries,key={ it.key }) { e ->
                                    val p=personal.progress[e.title.key]?.takeIf { row==HubRow.Continue }
                                    HubPoster(e,nav,row.name,p,false,width) { select(e,row.name+"/"+e.key) }
                                }
                            }
                            }
                        }
                    }
                }
                item {
                    Text((if(service.worldwide) "Worldwide · Check local availability" else "UK availability via JustWatch")+
                        " · ${state.freshness} · TMDB"+if(service.isNetflix && state.status.week.isBlank()) " · UK charts require import in Settings" else "",
                        style=MaterialTheme.typography.bodySmall)
                }
            }
            }
        }
        }
      }
    }
}

@Composable private fun HubBanner(e:HubEntry,active:Boolean,heroHeight:Dp?=null,actions:(@Composable ()->Unit)?=null) {
    val title=e.title
    val card=remember(title) { title.channel().copy(type=title.type) }
    CatalogueBanner(TvTitle(card,title.backdrop,!title.movie),active=active,preferredHeight=heroHeight,
        extra=if(title.unknown) "Availability unknown" else e.rank?.edition.orEmpty(),actions=actions)
}

@Composable private fun HubHero(nav:HubNavigation,entries:List<HubEntry>,active:Boolean,featured:Boolean,heroHeight:Dp?,
    watch:List<HubEntry>,toggle:(HubTitle)->Unit,open:(HubEntry)->Unit) {
    val focus=remember { FocusRequester() }
    val entry=nav.selection?.takeIf { nav.snapshot?.index?.byKey?.containsKey(it.title.key)==true } ?: entries[nav.slide%entries.size]
    var focused by remember { mutableStateOf(false) }
    val rotate=active && featured && !focused && nav.selection==null && entries.size>1
    LaunchedEffect(rotate,HomeInputKey(entries)) {
        if(rotate) while(isActive) {
            delay(5000)
            if(!HomeDiagnostics.navigating()) nav.slide=(nav.slide+1)%entries.size
        }
    }
    HubBanner(entry,active,heroHeight) {
        Row(Modifier.onFocusChanged { focused=it.hasFocus }.focusGroup().horizontalScroll(rememberScrollState()),
            horizontalArrangement=Arrangement.spacedBy(5.dp)) {
            HomeCommand({ open(entry) },Modifier.focusRequester(focus)) { Text("View details") }
            HomeCommand({ toggle(entry.title) }) { Text(if(watch.any { it.title.key==entry.title.key }) "✓ Watchlist" else "+ Watchlist") }
            if(featured) HomeCommand({ nav.selection=null;nav.slide=(nav.slide+1)%entries.size }) { Text("Next") }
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

@Composable private fun HubPoster(entry:HubEntry,nav:HubNavigation,row:String,p:WatchProgress?,grid:Boolean,posterWidth:Dp,open:()->Unit) {
    val tv=compactHomeTv()
    val title=entry.title
    val rank=entry.rank
    val focus=remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val wide=p!=null && title.backdrop.isNotEmpty()
    val width=if(!wide) posterWidth else if(tv) homeTvLandscapeWidth else 205.dp*LocalHomeSize.current.scale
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
            if(wide || ((!tv || grid) && (title.unknown || !rank?.edition.isNullOrBlank())))
                Text(if(title.unknown) "Availability unknown" else rank?.edition ?: title.name,style=MaterialTheme.typography.labelSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
    }
    RestoreHubFocus(nav,row+"/"+entry.key,focus)
}

@Composable internal fun HubLaunch(service:HubService,title:HubTitle,tv:Boolean) {
    val ctx=LocalContext.current
    if(title.unknown || !remember(ctx,service,CloudSync.applied) { NativeStreaming.available(ctx,service.nativeLabel) }) return
    var confirm by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    DetailCommand({
        val links=WhereToWatch.savedLinks(ctx,title.key.substringBefore('/'),title.id,service.offerRegion)
            .filter { WhereToWatch.serviceLabel(it.name)==service.nativeLabel && it.type=="sub" }
            .flatMap { NativeStreaming.links(it,tv) }
        val search="https://www.netflix.com/search?q="+android.net.Uri.encode(title.name)
        confirm=(if(service.isNetflix) links+search else links).none { NativeStreaming.open(ctx,service.nativeLabel,it).startsWith("Sent") }
    }) { Text(if(title.movie) "Open ${service.name}" else "Find show on ${service.name}") }
    if(confirm) AlertDialog(onDismissRequest={ confirm=false },title={ Text("Open ${service.name} home?") },
        text={ Text(error.ifBlank { "No title link or search handler was available. Viewing progress in ${service.name} is separate." }) },
        confirmButton={ TextButton({
            val result=NativeStreaming.home(ctx,service.nativeLabel)
            if(result.startsWith("Sent")) confirm=false else error=result
        }) { Text("Open app home") } },dismissButton={ TextButton({ confirm=false }) { Text("Cancel") } })
}
