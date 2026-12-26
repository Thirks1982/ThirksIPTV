package com.thirks.iptv

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.first

internal class CatalogueState {
    var source by mutableStateOf(CatalogueSource.ALL)
    var selected by mutableStateOf<StCat?>(null)
    var detail by mutableStateOf<TitleDetails?>(null)
    var knownGroups by mutableStateOf<List<TitleGroup>>(emptyList())
    var groupsLoaded by mutableStateOf(false)
    var homeRows by mutableStateOf<List<Channel>?>(null)
    var byId by mutableStateOf<Map<String,TitleGroup>>(emptyMap())
    var mappingRevision by mutableIntStateOf(0)
    val grid=LazyGridState()
    val categoryScroll=androidx.compose.foundation.lazy.LazyListState()
    var returnFocusId by mutableStateOf<String?>(null)
    val manifests=mutableStateMapOf<String,List<StCat>>()

    val pages=mutableStateMapOf<StCat,CataloguePage>()
    val loading=mutableStateMapOf<StCat,Boolean>()

}

internal fun watchTitleKey(c:Channel):String = when(c.type) {
    "episode" -> "series:"+c.seriesId
    "addon" -> "stremio:"+c.streamId.let { if(it.startsWith("series:")) it.replace(Regex(""":\d+:\d+$"""),"") else it }
    else -> Library.id(c)
}

@Composable
internal fun ColumnScope.CatalogueGrid(
    state:CatalogueState, index:CatalogueIndex, kind:String, provider:List<Channel>, category:String?, choose:(String?)->Unit,
    query:String, favourites:Set<String>, watch:List<Channel>, showAll:Boolean, toggleQuality:()->Unit,
    focus:(Channel)->Unit, compactTv:Boolean=false
) {
    val scope=rememberCoroutineScope()
    val context=androidx.compose.ui.platform.LocalContext.current
    val urls=remember(index.revision) { Addons.saved() }
    val enabled=state.source!=CatalogueSource.IPTV
    val term=query.trim()
    val searching=term.isNotEmpty()
    val results=remember(term,kind,state.selected,index.revision) { mutableStateMapOf<StCat,List<StMeta>>() }
    var pendingSearch by remember(term,enabled,kind,state.selected,index.revision) { mutableIntStateOf(if(enabled && searching) urls.size else 0) }
    var failedSearch by remember(term,enabled,kind,state.selected,index.revision) { mutableIntStateOf(0) }
    LaunchedEffect(term,enabled,kind,urls,state.selected,index.revision) {
        if(!enabled || !searching) return@LaunchedEffect
        delay(350)
        state.grid.scrollToItem(0)
        val requests=kotlinx.coroutines.sync.Semaphore(2)
        coroutineScope {
            urls.forEach { url -> launch {
                try {
                    val manifest=requests.withPermit { runInterruptible(Dispatchers.IO) { Stremio.load(url) } }
                    val searchable=Stremio.searchCatalogues(Stremio.cats(manifest)).filter {
                        it.type==kind && !Stremio.isHidden(it)
                    }
                    coroutineScope {
                        searchable.forEach { cat -> launch {
                            try { results[cat]=requests.withPermit { Stremio.searchPage(cat,term) } }
                            catch(e:CancellationException) { throw e }
                            catch(e:Exception) { failedSearch++ }
                        } }
                    }
                } catch(e:CancellationException) { throw e }
                catch(e:Exception) { failedSearch++ }
                finally { pendingSearch-- }
            } }
        }
    }
    val cats=remember(urls,state.manifests.toMap()) {
        Stremio.sorted(urls.flatMap { state.manifests[it].orEmpty() }).distinct()
    }
    val selected=state.selected?.takeIf { !searching && it in cats }
    val snapshot=state.pages.toMap()
    val loaded=remember(cats,snapshot) { cats.filter { snapshot[it]?.titles?.isNotEmpty()==true } }
    val matchesFromAddons=results.toMap()
    val base=state.knownGroups
    var enriched by remember(state) { mutableIntStateOf(0) }
    // Resolve only matching listings during search. Reconcile the full browse
    // snapshot once when leaving search, including navigation away from the grid.
    DisposableEffect(state, searching) {
        onDispose {
            if (searching && enriched > 0) {
                state.mappingRevision++
                enriched = 0
            }
        }
    }
    LaunchedEffect(term,SnapshotKey(base),SnapshotKey(matchesFromAddons)) {
        if(term.isBlank()) return@LaunchedEffect
        delay(500)
        val candidates=withContext(Dispatchers.Default) {
            base.asSequence().flatMap { it.listings.asSequence() }.filter { it.identity.title.contains(term,true) }.toList()+
                matchesFromAddons.flatMap { (cat,titles) -> titles.map { Listing(stremioChannel(it),cat,it) } }
        }
        if(index.enrich(candidates,term)) enriched++
    }
    val groups by produceState(base,SnapshotKey(base),SnapshotKey(matchesFromAddons),term,enriched) {
        value=base
        if(term.isBlank() || matchesFromAddons.isEmpty() && enriched==0) return@produceState
        value=withContext(Dispatchers.Default) {
            val remote=Stremio.sorted(matchesFromAddons.keys.toList()).flatMap { cat ->
                matchesFromAddons[cat].orEmpty().map { index.resolve(Listing(stremioChannel(it),cat,it)) }
            }
            val titles=remote.mapTo(HashSet()) { it.identity.nameKey }
            val imdb=remote.mapNotNullTo(HashSet()) { it.identity.imdb }
            val tmdb=remote.mapNotNullTo(HashSet()) { it.identity.tmdb }
            val affected=base.filter { group -> group.listings.any {
                it.identity.nameKey in titles || it.identity.imdb in imdb || it.identity.tmdb in tmdb ||
                    it.identity.title.contains(term,true)
            } }
            groupTitles((affected.flatMap { it.listings }.map(index::resolve)+remote).distinctBy {
                Triple(it.catalog,Library.id(it.channel),it.channel.url to it.channel.group)
            })
        }
    }
    val source=state.source
    val categories by produceState(emptyList<String>(),SnapshotKey(provider),source) {
        value=if(source==CatalogueSource.ADDONS) emptyList() else withContext(Dispatchers.Default) {
            val present=provider.mapTo(HashSet()) { it.group }
            Store.allGroups(kind).filter { it in present }
        }
    }
    val recent=remember(category,Library.historyRevision.intValue,CloudSync.applied) {
        if(category=="history") firstPositions(Library.recent().map(::watchTitleKey)) else emptyMap()
    }
    val providerUrls by produceState<Set<String>?>(null, SnapshotKey(provider), kind) {
        value = if (kind == "movie") withContext(Dispatchers.Default) { provider.mapTo(HashSet()) { it.url } } else null
    }
    val localReady by produceState("", term) {
        if (term.isNotEmpty()) delay(180)
        value = term
    }
    val visible by produceState(GridRows(emptyList()),SnapshotKey(groups),source,selected,category,term,localReady,
            favourites,watch,recent,loaded,SnapshotKey(providerUrls),categories,SnapshotKey(matchesFromAddons)) {
        if (localReady != term || kind=="movie" && providerUrls==null) return@produceState
        val started = System.nanoTime()
        val allowed = providerUrls
        value=withContext(Dispatchers.Default) {
            val watched=watch.mapTo(HashSet(),::watchTitleKey)
            val catalogueOrder=firstPositions(loaded)
            val order=if(source==CatalogueSource.ADDONS || selected!=null) {
                val positions=HashMap<StCat,Map<String,Int>>()
                loaded.forEach { cat -> positions[cat]=snapshot[cat]!!.titles.mapIndexed { index,m -> m.id to index }.toMap() }
                positions
            } else emptyMap()
            val matches=groups.mapIndexedNotNull { i, group ->
                if(i%256==0) ensureActive()
                val candidates=if(category=="history" && group.listings.size>1)
                    group.listings.sortedBy { recent[Library.id(it.channel)] ?: Int.MAX_VALUE }
                    else group.listings
                val row=candidates.firstOrNull { item ->
                    val c=item.channel
                    (allowed==null || item.meta!=null || c.url in allowed) && item.accepts(source) && (selected==null || item.catalog==selected) &&
                        (item.identity.title.contains(term,true) || item.catalog!=null && item.meta in matchesFromAddons[item.catalog].orEmpty()) && when(if(searching && category in categories) null else category) {
                            null -> true
                            "★" -> group.listings.any { it.channel.name in favourites }
                            "＋" -> group.listings.any { Library.id(it.channel) in watched }
                            "history" -> group.listings.any { Library.id(it.channel) in recent }
                            "new" -> c.addedAt>0
                            else -> item.catalog==null && c.group==category
                        }
                }
                row?.let { group to it }
            }
            GridRows(when(category) {
                "new" -> matches.sortedByDescending { it.second.channel.addedAt }
                "history" -> matches.sortedBy { recent[Library.id(it.second.channel)] ?: -1 }
                else -> if(searching) matches.sortedBy { (_,row) ->
                    val title=row.identity.title
                    when {
                        title.equals(term,true) -> 0
                        title.startsWith(term,true) -> 1
                        title.contains(term,true) -> 2
                        else -> 3
                    }
                } else if(order.isEmpty()) matches else matches.sortedWith(compareBy(
                    { it.second.catalog?.let(catalogueOrder::get) ?: -1 },
                    { order[it.second.catalog]?.get(it.second.channel.streamId) }
                ))
            })
        }
        if (searching) Perf.mark("search_filter_ms", (System.nanoTime()-started)/1000000)
    }
    fun select(group:String?,cat:StCat?=null) {
        state.returnFocusId=null
        state.selected=cat
        choose(group)
        scope.launch { state.grid.scrollToItem(0) }
    }
    if(!compactTv) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            CatalogueSource.values().forEach { option ->
                FilterChip(selected=source==option,onClick={ state.source=option; select(null) },label={Text(option.label)})
            }
            TextButton(enabled=!index.running,onClick={index.request++}) { Text("Refresh catalogues") }
        }
        if(enabled && !searching) Row {
            CataloguePagination(state,index,cats,selected,snapshot,compactTv,scope)
        }
    }
    LazyRow(state=state.categoryScroll,horizontalArrangement=Arrangement.spacedBy(if(compactTv) CompactTvLayout.gap else 6.dp),verticalAlignment=Alignment.CenterVertically) {
        if(kind=="movie" && source!=CatalogueSource.ADDONS) item {
            CatalogueFilter(compactTv,showAll,if(showAll) "Restore quality filters" else "Show all qualities",toggleQuality)
        }
        items(listOf(null to "All","★" to "★ Favourites","＋" to "＋ Watchlist","history" to "History","new" to "Recently added")) { (id,label) ->
            CatalogueFilter(compactTv,category==id && selected==null,label) { select(id) }
        }
        items(categories) { g ->
            CatalogueFilter(compactTv,category==g,g.ifBlank{"Uncategorised"}) { select(g) }
        }
        if(enabled) items(cats) { cat ->
            CatalogueFilter(compactTv,selected==cat,"${cat.addon} · ${cat.name}") { select(null,cat) }
        }
    }
    val pin=if(searching) null else selected?.let(::homeCataloguePin) ?: category?.takeIf { it in categories }?.let{homeGroupPin(kind,it)}
    var pinned by remember(pin) { mutableStateOf(pin!=null && HomeLayout.load(context).pins.any{it.id==pin.id}) }
    val pending=if(searching) pendingSearch>0 else enabled && (state.loading.isNotEmpty() || index.running)
    val failed=if(searching) failedSearch>0 else enabled && (index.errors.isNotEmpty() || snapshot.values.any { it.failed })
    if(index.running) Text("Catalogues · ${index.completed} complete · ${index.total-index.completed} outstanding",style=MaterialTheme.typography.labelSmall)
    if(index.errors.isNotEmpty()) Text("Unavailable · "+index.errors.distinct().joinToString(" · "),modifier=Modifier.horizontalScroll(rememberScrollState()))
    val resultText="${visible.size} results"+(if(pending) " · Loading Add ons…" else "")+
        (if(failed) " · Some sources unavailable" else "")
    if(compactTv) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement=Arrangement.spacedBy(CompactTvLayout.gap),verticalAlignment=Alignment.CenterVertically) {
            Text(resultText,style=MaterialTheme.typography.labelSmall)
            if(pin!=null) CompactTvControl(onClick={pinHome(context,pin);pinned=true},enabled=!pinned){Text(if(pinned) "Added to Home" else "+ Add to Home")}
            if(enabled && !searching) CataloguePagination(state,index,cats,selected,snapshot,compactTv,scope)
        }
    } else Row(verticalAlignment=Alignment.CenterVertically) { Text(resultText,style=MaterialTheme.typography.labelSmall,modifier=Modifier.weight(1f)); if(pin!=null) TextButton(onClick={pinHome(context,pin);pinned=true},enabled=!pinned){Text(if(pinned) "Added to Home" else "Add to Home")} }
    LaunchedEffect(visible.isEmpty(),category,source,selected,query) {
        visible.getOrNull(state.grid.firstVisibleItemIndex)?.let { focus(it.first.card(it.second)) }
    }
    val restoreId=state.returnFocusId.takeIf { compactTv }
    val restoreIndex=if(restoreId==null) -1 else visible.indexOfFirst { Library.id(it.second.channel)==restoreId }
    val restoreFocus=remember { FocusRequester() }
    LaunchedEffect(restoreId,restoreIndex,visible.isNotEmpty()) {
        if(restoreId!=null && visible.isNotEmpty()) {
            if(restoreIndex>=0) {
                state.grid.scrollToItem(restoreIndex)
                val placed=withTimeoutOrNull(1000) {
                    snapshotFlow { state.grid.layoutInfo.visibleItemsInfo.any { it.index==restoreIndex } }.first { it }
                }==true
                if(placed) {
                    withFrameNanos { }
                    runCatching { restoreFocus.requestFocus() }
                }
            }
            state.returnFocusId=null
        }
    }
    val posterWidth=if(compactTv) CompactTvLayout.cataloguePosterWidth else Theme.posterWidth.dp
    LazyVerticalGrid(columns=GridCells.Adaptive(posterWidth),state=state.grid,modifier=Modifier.weight(1f),
        contentPadding=PaddingValues(vertical=if(compactTv) 2.dp else 6.dp)) {
        val displayed = visible
        itemsIndexed(displayed, key={ i, _ -> displayed.keys[i] }, contentType={ _, _ -> "poster" }) { position,(group,row) ->
            val card=remember(group,row) { group.card(row) }
            MediaCard(card.copy(name=row.channel.name),true,onFocused={ focus(card) },displayName=card.name,
                modifier=if(position==restoreIndex) Modifier.focusRequester(restoreFocus) else Modifier,
                compactCatalogue=compactTv) {
                if(compactTv) state.returnFocusId=Library.id(row.channel)
                state.detail=TitleDetails(group,row)
            }
        }
    }
}

// Keep source discovery/pagination identical in both layouts; only the position changes.
@Composable private fun CataloguePagination(
    state:CatalogueState,index:CatalogueIndex,cats:List<StCat>,selected:StCat?,
    snapshot:Map<StCat,CataloguePage>,compactTv:Boolean,scope:CoroutineScope
) {
    fun load(cat:StCat) { scope.launch { index.page(cat) } }
    val exhausted=remember(snapshot) { mutableStateMapOf<StCat,Boolean>() }
    val candidates=if(selected!=null) listOf(selected) else cats
    val next=candidates.filter {
        snapshot[it]?.let { page -> !page.ended && !page.failed }==true &&
            it !in state.loading && it !in exhausted
    }.minByOrNull { snapshot[it]?.skip ?: 0 }
    val page=snapshot[next]
    var confirmed by remember(next,page) { mutableStateOf(false) }
    var retryPreview by remember(next,page) { mutableIntStateOf(0) }
    var failedPreview by remember(next,page) { mutableStateOf(false) }
    LaunchedEffect(next,page,retryPreview) {
        if(next!=null && page!=null) {
            val more=index.hasMore(next,page)
            confirmed=more==true
            failedPreview=more==null
            if(more==false) exhausted[next]=true
        }
    }
    candidates.firstOrNull { snapshot[it]?.failed==true && it !in state.loading }?.let { failed ->
        CatalogueAction(compactTv,"Retry · ${failed.name}") { load(failed) }
    }
    if(next!=null && confirmed) CatalogueAction(compactTv,"Load more · ${next.name}") { load(next) }
    if(failedPreview) CatalogueAction(compactTv,"Retry next page") { failedPreview=false;retryPreview++ }
}

@Composable private fun CatalogueFilter(compactTv:Boolean, selected:Boolean,label:String,onClick:()->Unit) {
    if(compactTv) CompactTvControl(onClick=onClick,selected=selected) { Text(label) }
    else FilterChip(selected=selected,onClick=onClick,label={Text(label)})
}

@Composable private fun CatalogueAction(compactTv:Boolean,label:String,onClick:()->Unit) {
    if(compactTv) CompactTvControl(onClick=onClick) { Text(label) }
    else TextButton(onClick=onClick) { Text(label) }
}

/** Materialise the same visible groups for browsing, Home and library entry points.
 * Build one section at a time on low-memory devices. */
private val groupingLock=kotlinx.coroutines.sync.Mutex()
@Composable internal fun PrepareCatalogue(state:CatalogueState,index:CatalogueIndex,provider:List<Channel>,visible:List<Channel> = provider) {
    val pages=state.pages.toMap()
    val manifests=state.manifests.toMap()
    val version=state.mappingRevision
    LaunchedEffect(SnapshotKey(provider),SnapshotKey(pages),SnapshotKey(manifests),version) {
        if(state.knownGroups.isNotEmpty()) delay(250)
        val groups=withContext(Dispatchers.Default) {
            groupingLock.lock()
            try {
                val rows=ArrayList<Listing>(provider.size)
                provider.forEachIndexed { i,channel ->
                    if(i%256==0) ensureActive()
                    rows.add(index.resolve(Listing(channel)))
                }
                val cats=Stremio.sorted(manifests.values.flatten().distinct())
                for(cat in cats) {
                    ensureActive()
                    pages[cat]?.titles?.forEach { rows.add(index.resolve(Listing(stremioChannel(it),cat,it))) }
                }
                ensureActive()
                groupTitles(rows)
            } finally { groupingLock.unlock() }
        }
        state.knownGroups=groups
        state.groupsLoaded=true
    }
    val groups=state.knownGroups
    val groupsLoaded=state.groupsLoaded
    LaunchedEffect(SnapshotKey(groups),SnapshotKey(visible),groupsLoaded) {
        if (!groupsLoaded) return@LaunchedEffect
        val (ids,home)=withContext(Dispatchers.Default) {
            val allowed=if(visible===provider) null else visible.mapTo(HashSet()) { it.url }
            val ids=HashMap<String,TitleGroup>()
            val cards=ArrayList<Channel>()
            groups.forEach { group ->
                val first=group.listings.firstOrNull { it.meta==null && (allowed==null || it.channel.url in allowed) }
                group.listings.forEach { ids[Library.id(it.channel)]=group }
                if(first!=null) {
                    val card=group.card(first)
                    cards.add(if(card==first.channel) first.channel else card)
                }
            }
            ids to cards
        }
        state.byId=ids
        state.homeRows=home
    }
}

internal fun <T> firstPositions(values: List<T>): Map<T, Int> = buildMap {
    values.forEachIndexed { index, key -> if (key !in this) put(key, index) }
}

internal class GridRows(rows: List<Pair<TitleGroup, Listing>>) : List<Pair<TitleGroup, Listing>> by rows {
    val keys = occurrenceKeys(rows.map { Library.id(it.second.channel) })
}

internal fun occurrenceKeys(ids: List<String>): List<String> {
    val counts = HashMap<String, Int>()
    return ids.map { id ->
        val n = counts[id] ?: 0
        counts[id] = n + 1
        "$n:$id"
    }
}
