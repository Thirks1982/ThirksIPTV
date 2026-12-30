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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withPermit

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
    val browse = TvBrowseState(grid)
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
    onQuery:(String)->Unit, manageGroups:()->Unit, compactTv:Boolean=false, openSearch:()->Unit={}
) {
    val scope=rememberCoroutineScope()
    val context=androidx.compose.ui.platform.LocalContext.current
    val urls=remember { Addons.saved() }
    val enabled=state.source!=CatalogueSource.IPTV
    val term=query.trim()
    val searching=term.isNotEmpty()
    val results=remember(term,kind,state.selected,index.revision) { mutableStateMapOf<StCat,List<StMeta>>() }
    var pendingSearch by remember(term,enabled,kind,state.selected,index.revision) { mutableIntStateOf(if(enabled && searching) urls.size else 0) }
    var failedSearch by remember(term,enabled,kind,state.selected,index.revision) { mutableIntStateOf(0) }
    LaunchedEffect(term,enabled,kind,urls,state.selected,index.revision) {
        if(!enabled || !searching) return@LaunchedEffect
        delay(350)
        if (!compactTv || state.browse.restore==null) state.grid.scrollToItem(0)
        coroutineScope {
            urls.forEach { url -> launch {
                try {
                    val manifest=WorkloadCoordinator.interactive { runInterruptible(Dispatchers.IO) { Stremio.load(url) } }
                    val searchable=Stremio.searchCatalogues(Stremio.cats(manifest)).filter {
                        it.type==kind && !Stremio.isHidden(it)
                    }
                    coroutineScope {
                        searchable.forEach { cat -> launch {
                            try { results[cat]=WorkloadCoordinator.interactive { Stremio.searchPage(cat,term) } }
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
    LaunchedEffect(term,base,matchesFromAddons) {
        if(term.isBlank()) return@LaunchedEffect
        delay(500)
        val candidates=withContext(Dispatchers.Default) {
            base.asSequence().flatMap { it.listings.asSequence() }.filter { it.identity.title.contains(term,true) }.toList()+
                matchesFromAddons.flatMap { (cat,titles) -> titles.map { Listing(stremioChannel(it),cat,it) } }
        }
        if(index.enrich(candidates,term)) state.mappingRevision++
    }
    val groups by produceState(base,base,matchesFromAddons,term) {
        value=base
        if(matchesFromAddons.isEmpty()) return@produceState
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
            groupTitles((affected.flatMap { it.listings }+remote).distinctBy {
                Triple(it.catalog,Library.id(it.channel),it.channel.url to it.channel.group)
            })
        }
    }
    val source=state.source
    val categories by produceState(emptyList<String>(),provider,source) {
        value=if(source==CatalogueSource.ADDONS) emptyList() else withContext(Dispatchers.Default) {
            val present=provider.mapTo(HashSet()) { it.group }
            Store.allGroups(kind).filter { it in present }
        }
    }
    val recent=remember(category,Library.progressRevision.intValue) {
        if(category=="history") Library.recent().map(::watchTitleKey) else emptyList()
    }
    val favouriteRevision=if(category=="★") LibraryFavourites.revision.intValue else 0
    val visible by produceState(emptyList<Pair<TitleGroup,Listing>>(),groups,source,selected,category,query,favourites,favouriteRevision,watch,recent,loaded,provider,categories) {
        if(query.isNotBlank()) delay(180)
        value=withContext(Dispatchers.Default) {
            val watched=watch.mapTo(HashSet(),::watchTitleKey)
            val saved=if(category=="★") LibraryFavourites.snapshot(context) else null
            val allowed=if(kind=="movie") provider.mapTo(HashSet()) { it.url } else null
            val order=if(source==CatalogueSource.ADDONS || selected!=null) {
                val positions=HashMap<StCat,Map<String,Int>>()
                loaded.forEach { cat -> positions[cat]=snapshot[cat]!!.titles.mapIndexed { index,m -> m.id to index }.toMap() }
                positions
            } else emptyMap()
            val matches=groups.mapNotNull { group ->
                val candidates=if(category=="history" && group.listings.size>1)
                    group.listings.sortedBy { recent.indexOf(Library.id(it.channel)).let { n -> if(n<0) Int.MAX_VALUE else n } }
                    else group.listings
                val row=candidates.firstOrNull { item ->
                    val c=item.channel
                    (allowed==null || item.meta!=null || c.url in allowed) && item.accepts(source) && (selected==null || item.catalog==selected) &&
                        (item.identity.title.contains(term,true) || item.catalog!=null && item.meta in matchesFromAddons[item.catalog].orEmpty()) && when(if(searching && category in categories) null else category) {
                            null -> true
                            "★" -> saved?.isFavourite(group.card(item),group.listings.map { it.channel })==true
                            "＋" -> group.listings.any { Library.id(it.channel) in watched }
                            "history" -> group.listings.any { Library.id(it.channel) in recent }
                            "new" -> c.addedAt>0
                            else -> item.catalog==null && c.group==category
                        }
                }
                row?.let { group to it }
            }
            when(category) {
                "new" -> matches.sortedByDescending { it.second.channel.addedAt }
                "history" -> matches.sortedBy { recent.indexOf(Library.id(it.second.channel)) }
                else -> if(searching) matches.sortedBy { (_,row) ->
                    val title=row.identity.title
                    when {
                        title.equals(term,true) -> 0
                        title.startsWith(term,true) -> 1
                        title.contains(term,true) -> 2
                        else -> 3
                    }
                } else if(order.isEmpty()) matches else matches.sortedWith(compareBy(
                    { loaded.indexOf(it.second.catalog) },
                    { order[it.second.catalog]?.get(it.second.channel.streamId) }
                ))
            }
        }
    }
    fun select(group:String?,cat:StCat?=null) {
        if (compactTv) state.browse.reset()
        state.selected=cat
        choose(group)
        if (!compactTv) scope.launch { state.grid.scrollToItem(0) }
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
    val filters = listOf(null to "All","★" to "★ Favourites","＋" to "＋ Watchlist","history" to "History","new" to "Recently added")
    if (compactTv) {
        val browse = state.browse
        CatalogueDrawer(browse, if (kind=="movie") "Movies" else "TV shows") {
            item { browse.option("Search") { openSearch() } }
            if (searching) item { browse.option("Clear search") { onQuery("") } }
            item { browse.option("Refresh catalogues",enabled=!index.running) { index.request++ } }
            item { browse.option("Manage groups",action=manageGroups) }
            if (kind=="movie" && source!=CatalogueSource.ADDONS) item {
                browse.option(if(showAll) "Restore quality filters" else "Show all qualities",showAll) {
                    browse.reset()
                    toggleQuality()
                }
            }
            item { DrawerHeading("Sources") }
            items(CatalogueSource.values().toList()) { option ->
                browse.option(option.label, source==option) { state.source=option; select(null) }
            }
            item { DrawerHeading("Library") }
            items(filters) { (id,label) ->
                browse.option(label, category==id && selected==null) { select(id) }
            }
            if (enabled && cats.isNotEmpty()) {
                item { DrawerHeading("Catalogues") }
                items(cats) { cat ->
                    browse.option("${cat.addon} · ${cat.name}", selected==cat) {
                        if (searching) onQuery("")
                        select(null,cat)
                    }
                }
            }
            if (categories.isNotEmpty()) {
                item { DrawerHeading("Provider groups") }
                items(categories) { group ->
                    browse.option(group.ifBlank { "Uncategorised" },category==group) {
                        if (searching) onQuery("")
                        select(group)
                    }
                }
            }
        }
    } else LazyRow(state=state.categoryScroll,horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically) {
        if(kind=="movie" && source!=CatalogueSource.ADDONS) item {
            CatalogueFilter(compactTv,showAll,if(showAll) "Restore quality filters" else "Show all qualities",toggleQuality)
        }
        items(filters) { (id,label) ->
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
            val selection = if (searching) query else selected?.name ?: filters.firstOrNull { it.first==category }?.second ?: category
            Text(listOfNotNull(source.label,selection?.takeUnless { it==source.label }, resultText).joinToString("   ·   "),style=MaterialTheme.typography.labelSmall)
            if(pin!=null) CompactTvControl(onClick={pinHome(context,pin);pinned=true},enabled=!pinned){Text(if(pinned) "Added to Home" else "+ Add to Home")}
            if(enabled && !searching) CataloguePagination(state,index,cats,selected,snapshot,compactTv,scope)
        }
    } else Row(verticalAlignment=Alignment.CenterVertically) { Text(resultText,style=MaterialTheme.typography.labelSmall,modifier=Modifier.weight(1f)); if(pin!=null) TextButton(onClick={pinHome(context,pin);pinned=true},enabled=!pinned){Text(if(pinned) "Added to Home" else "Add to Home")} }
    if (compactTv) {
        TvPosterGrid(state.browse,visible, { Library.id(visible[it].second.channel) }, { i ->
            val (group,row) = visible[i]
            TvTitle(group.card(row),row.meta?.background.orEmpty(),kind=="series",row.channel.name)
        }) { i ->
            val (group,row) = visible[i]
            state.detail=TitleDetails(group,row)
        }
    } else {
        val first by remember(state.grid) { derivedStateOf { state.grid.firstVisibleItemIndex } }
        visible.getOrNull(first)?.let { (group,row) ->
            CatalogueBanner(TvTitle(group.card(row),row.meta?.background.orEmpty(),kind=="series"))
        }
        LazyVerticalGrid(columns=GridCells.Adaptive(Theme.posterWidth.dp),state=state.grid,modifier=Modifier.weight(1f),
        contentPadding=PaddingValues(vertical=6.dp)) {
        itemsIndexed(visible) { _,(group,row) ->
            val card=remember(group,row) { group.card(row) }
            MediaCard(card.copy(name=row.channel.name),true,displayName=card.name) {
                state.detail=TitleDetails(group,row)
            }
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
    LaunchedEffect(HomeInputKey(provider),HomeInputKey(pages),HomeInputKey(manifests),version) {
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
    LaunchedEffect(groups,visible,groupsLoaded) {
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
