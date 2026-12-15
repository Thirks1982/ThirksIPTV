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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

internal class CatalogueState {
    var source by mutableStateOf(CatalogueSource.ALL)
    var selected by mutableStateOf<StCat?>(null)
    var detail by mutableStateOf<Listing?>(null)
    val grid=LazyGridState()
    val categoryScroll=androidx.compose.foundation.lazy.LazyListState()
    val manifests=mutableStateMapOf<String,List<StCat>>()
    val unavailable=mutableStateMapOf<String,Boolean>()
    val pages=mutableStateMapOf<StCat,CataloguePage>()
    val loading=mutableStateMapOf<StCat,Boolean>()
    var limit by mutableIntStateOf(3)
}

private fun historyKey(c:Channel):String = when(c.type) {
    "episode" -> "series:"+c.seriesId
    "addon" -> "stremio:"+c.streamId.let { if(it.startsWith("series:")) it.replace(Regex(""":\d+:\d+$"""),"") else it }
    else -> Library.id(c)
}

@Composable
internal fun ColumnScope.CatalogueGrid(
    state:CatalogueState, kind:String, provider:List<Channel>, category:String?, choose:(String?)->Unit,
    query:String, favourites:Set<String>, watch:List<Channel>, showAll:Boolean, toggleQuality:()->Unit,
    focus:(Channel)->Unit, open:(Channel)->Unit
) {
    val scope=rememberCoroutineScope()
    val urls=remember { Addons.saved() }
    val enabled=state.source!=CatalogueSource.IPTV
    val active=if(enabled) urls.take(state.limit) else emptyList()
    fun load(cat:StCat) {
        if(state.loading.containsKey(cat)) return
        val previous=state.pages[cat] ?: CataloguePage()
        if(previous.ended) return
        state.loading[cat]=true
        scope.launch {
            try {
                state.pages[cat]=withContext(Dispatchers.IO) {
                    previous.next(cat) { Stremio.catalog(cat,skip=it) }
                }
            } finally { state.loading.remove(cat) }
        }
    }
    // Independent requests let a fast manifest and its first page appear immediately.
    active.forEach { url ->
        key(url) {
            LaunchedEffect(state.unavailable[url]) {
                if(url in state.manifests || url in state.unavailable) return@LaunchedEffect
                val result=withContext(Dispatchers.IO) {
                    runCatching { Stremio.cats(Stremio.load(url)).filter {
                        it.type==kind && !it.searchOnly && !Stremio.isHidden(it)
                    } }.getOrNull()
                }
                if(result==null) state.unavailable[url]=true else state.manifests[url]=result
            }
        }
    }
    val cats=remember(active,state.manifests.toMap()) {
        Stremio.sorted(active.flatMap { state.manifests[it].orEmpty() }).distinct()
    }
    val selected=state.selected
    val auto=selected?.let { listOf(it) } ?: cats.distinctBy { it.addonUrl }.take(2)
    LaunchedEffect(auto,state.loading.size) {
        auto.filter { it !in state.pages && it !in state.loading }.forEach(::load)
    }
    val snapshot=state.pages.toMap()
    // Parse large provider lists once. Page arrivals reuse the evidence for every IPTV row.
    val iptv by produceState(emptyList<Listing>(),provider) {
        value=withContext(Dispatchers.Default) { provider.map { Listing(it) } }
    }
    val loaded=remember(cats,snapshot) { cats.filter { snapshot[it]?.titles?.isNotEmpty()==true } }
    val groups by produceState(emptyList<TitleGroup>(),iptv,loaded,snapshot) {
        value=withContext(Dispatchers.Default) {
            groupTitles(buildList {
                addAll(iptv)
                loaded.forEach { cat -> snapshot[cat]?.titles?.forEach { add(Listing(stremioChannel(it),cat,it)) } }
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
        if(category=="history") Library.recent().map(::historyKey) else emptyList()
    }
    val visible by produceState(emptyList<Pair<TitleGroup,Listing>>(),groups,source,selected,category,query,favourites,watch,recent,loaded) {
        if(query.isNotBlank()) delay(180)
        value=withContext(Dispatchers.Default) {
            val watched=watch.mapTo(HashSet(),Library::id)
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
                    item.accepts(source) && (selected==null || item.catalog==selected) &&
                        c.name.contains(query,true) && when(category) {
                            null -> true
                            "★" -> c.name in favourites
                            "＋" -> Library.id(c) in watched
                            "history" -> Library.id(c) in recent
                            "new" -> c.addedAt>0
                            else -> item.catalog==null && c.group==category
                        }
                }
                row?.let { group to it }
            }
            when(category) {
                "new" -> matches.sortedByDescending { it.second.channel.addedAt }
                "history" -> matches.sortedBy { recent.indexOf(Library.id(it.second.channel)) }
                else -> if(order.isEmpty()) matches else matches.sortedWith(compareBy(
                    { loaded.indexOf(it.second.catalog) },
                    { order[it.second.catalog]?.get(it.second.channel.streamId) }
                ))
            }
        }
    }
    fun select(group:String?,cat:StCat?=null) {
        state.selected=cat
        choose(group)
        scope.launch { state.grid.scrollToItem(0) }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        CatalogueSource.values().forEach { option ->
            FilterChip(selected=source==option,onClick={ state.source=option; select(null) },label={Text(option.label)})
        }
        if(enabled) {
            if(active.size<urls.size) TextButton(onClick={state.limit+=3}) { Text("More Add ons") }
            if(state.unavailable.isNotEmpty()) TextButton(onClick={state.unavailable.clear()}) { Text("Retry unavailable Add ons") }
            val next=if(selected!=null) selected.takeIf { snapshot[it]?.ended==false && it !in state.loading }
                else cats.filter { it !in state.loading && snapshot[it]?.ended!=true && snapshot[it]?.failed!=true }
                    .minByOrNull { snapshot[it]?.skip ?: -1 }
            if(selected==null) cats.firstOrNull { snapshot[it]?.failed==true && it !in state.loading }?.let { failed ->
                TextButton(onClick={load(failed)}) { Text("Retry · ${failed.name}") }
            }
            if(next!=null) TextButton(onClick={ load(next) }) {
                Text(if(snapshot[next]?.failed==true) "Retry · ${next.name}" else "Load more · ${next.name}")
            }
        }
    }
    LazyRow(state=state.categoryScroll,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        if(kind=="movie" && source!=CatalogueSource.ADDONS) item {
            FilterChip(selected=showAll,onClick=toggleQuality,label={Text(if(showAll) "Restore quality filters" else "Show all qualities")})
        }
        items(listOf(null to "All","★" to "★ Favourites","＋" to "＋ Watchlist","history" to "History","new" to "Recently added")) { (id,label) ->
            FilterChip(selected=category==id && selected==null,onClick={select(id)},label={Text(label)})
        }
        items(categories) { g ->
            FilterChip(selected=category==g,onClick={select(g)},label={Text(g.ifBlank{"Uncategorised"})})
        }
        items(cats) { cat ->
            FilterChip(selected=selected==cat,onClick={select(null,cat)},label={Text("${cat.addon} · ${cat.name}")})
        }
    }
    val pending=enabled && (state.loading.isNotEmpty() || active.any { it !in state.manifests && it !in state.unavailable })
    val failed=enabled && (state.unavailable.isNotEmpty() || snapshot.values.any { it.failed })
    Text("${visible.size} results"+(if(pending) " · Loading Add ons…" else "")+
        (if(failed) " · Some sources unavailable" else ""),style=MaterialTheme.typography.labelSmall)
    LaunchedEffect(visible.isEmpty(),category,source,selected,query) {
        visible.getOrNull(state.grid.firstVisibleItemIndex)?.let { focus(it.first.card(it.second)) }
    }
    LazyVerticalGrid(columns=GridCells.Adaptive(Theme.posterWidth.dp),state=state.grid,modifier=Modifier.weight(1f),contentPadding=PaddingValues(vertical=6.dp)) {
        items(visible) { (group,row) ->
            MediaCard(remember(group,row){group.card(row)},true,onFocused=focus) {
                if(row.meta!=null) state.detail=row else open(row.channel)
            }
        }
        if(enabled && selected!=null && snapshot[selected]?.ended==false) item {
            TextButton(onClick={load(selected)}) { Text(if(snapshot[selected]?.failed==true) "Retry" else "Load more") }
        }
    }
}
