package com.thirks.iptv

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.net.URLEncoder

internal enum class SearchKind(val label:String) {
    All("All"), Movie("Movies"), Show("TV shows"), Live("Live TV"),
    Person("People"), Service("Services"), Collection("Collections")
}

internal fun titleGroupKey(group:TitleGroup):String {
    val rows=group.listings
    val kind=rows.first().identity.type
    return rows.firstNotNullOfOrNull { it.identity.tmdb }?.let { "$kind/tmdb/$it" }
        ?: rows.firstNotNullOfOrNull { it.identity.imdb }?.let { "$kind/imdb/$it" }
        ?: rows.firstNotNullOfOrNull { it.identity.fallback }
        ?: listingKeys(group).first()
}

internal data class SearchHit(
    val kind:SearchKind,val key:String,val name:String,val subtitle:String="",val art:String="",
    val group:TitleGroup?=null,val live:Channel?=null,val person:Performer?=null,
    val service:HubService?=null,val hub:HubTitle?=null,val collection:HubRow?=null,
    val serviceOptions:List<Pair<HubService,HubTitle>> = emptyList()
)

internal fun searchTitle(group:TitleGroup,hub:HubTitle?=null,service:HubService?=null):SearchHit {
    val title=group.card(group.listings.first())
    val sources=buildList {
        if(group.listings.any { it.meta==null && it.channel.type!="stremio" && it.catalog==null }) add("IPTV")
        if(group.listings.any { it.catalog!=null || it.meta!=null && it.channel.streamId.startsWith("tt") }) add("Add ons")
        service?.let { add(it.name) }
    }
    return SearchHit(if(group.listings.first().identity.type=="series") SearchKind.Show else SearchKind.Movie,
        titleGroupKey(group),title.name,(listOfNotNull(title.releaseYear)+sources).joinToString(" · "),
        title.logo,group=group,hub=hub,service=service)
}

internal fun searchMatch(title:String,query:String):Boolean =
    discoveryName(title).let { name -> searchTerms(query).all { it in name } }

private val searchWhitespace=Regex("\\s+")
private fun searchTerms(query:String)=query.trim().split(searchWhitespace).map(::discoveryName).filter(String::isNotEmpty)

internal fun mergeSearch(local:List<SearchHit>,other:List<SearchHit>):List<SearchHit> {
    val all=local+other
    val videos=all.filter { it.group!=null }
    val evidence=java.util.IdentityHashMap<Listing,MutableList<SearchHit>>()
    val listings=videos.flatMap { hit ->
        hit.group!!.listings.onEach { evidence.getOrPut(it) { mutableListOf() }.add(hit) }
    }.distinct()
    val joined=groupTitles(listings).map { group ->
        val matches=group.listings.flatMap { evidence[it].orEmpty() }.distinctBy { it.key to it.service?.key }
        val options=matches.flatMap { hit -> hit.serviceOptions.ifEmpty {
            listOfNotNull(hit.service?.let { service -> hit.hub?.let { service to it } })
        } }.distinctBy { it.first.key }
        val serviceHit=matches.firstOrNull { it.hub!=null && !it.hub.unknown } ?: matches.firstOrNull { it.hub!=null }
        val canonical=searchTitle(group,serviceHit?.hub,serviceHit?.service)
        val services=options.map { it.first.name }.distinct()
        val labels=(canonical.subtitle.split(" · ").filter(String::isNotBlank)+services).distinct()
        // Prefer the existing local key so an Add-on or hub update cannot move focus.
        val key=matches.firstOrNull { it in local }?.key ?: canonical.key
        canonical.copy(key=key,subtitle=labels.joinToString(" · "),serviceOptions=options)
    }
    return (joined+all.filter { it.group==null }).distinctBy { it.kind to it.key }
}

internal class SearchGeneration {
    private var value=0L
    fun advance():Long=++value
    fun current(token:Long)=value==token
}

internal class SearchNavigation {
    var query by mutableStateOf("")
        private set
    var kind by mutableStateOf(SearchKind.All)
        private set
    var results by mutableStateOf<List<SearchHit>>(emptyList())
    var person by mutableStateOf<Performer?>(null)
    var live by mutableStateOf<Channel?>(null)
    var restore by mutableStateOf<String?>(null)
    var focusFirst by mutableStateOf(false)
    var pending by mutableStateOf(false)
    var remoteUnavailable by mutableStateOf(false)
    var completedInputs:List<Any>?=null
    val grid=LazyGridState()
    val generation=SearchGeneration()

    fun edit(value:String) {
        val next=value.take(100)
        if(next==query) return
        generation.advance()
        query=next
        results=emptyList()
        remoteUnavailable=false
        completedInputs=null
        restore=null
        grid.requestScrollToItem(0)
    }
    fun filter(value:SearchKind) {
        if(kind==value) return
        generation.advance()
        kind=value
        remoteUnavailable=false
        completedInputs=null
        restore=null
        grid.requestScrollToItem(0)
    }
}

private fun playerPerson(person:Performer)=SearchHit(SearchKind.Person,"person/${person.id}",person.name,
    person.role,person.photo,person=person)

internal fun parsePeople(data:com.google.gson.JsonObject):List<SearchHit> =
    Addons.rows(data,"results").mapNotNull { row ->
        val id=row.number("id")
        val name=row.field("name")
        val department=row.field("known_for_department")
        val role=when(department) { "Directing" -> "Director"; "Acting" -> "Actor"; else -> return@mapNotNull null }
        if(id<=0 || name.isBlank()) return@mapNotNull null
        val photo=row.field("profile_path").takeIf { it.startsWith("/") }?.let { "https://image.tmdb.org/t/p/w342$it" }.orEmpty()
        playerPerson(Performer(id,name,role,photo))
    }.distinctBy(SearchHit::key)

private suspend fun remoteSearch(
    term:String,kind:SearchKind,cats:List<StCat>,index:CatalogueIndex,local:List<SearchHit>,key:String
):Pair<List<SearchHit>,Boolean> {
    val wanted=when(kind) {
        SearchKind.All -> setOf(SearchKind.Movie,SearchKind.Show,SearchKind.Person)
        SearchKind.Movie,SearchKind.Show,SearchKind.Person -> setOf(kind)
        else -> emptySet()
    }.filterTo(mutableSetOf()) { type -> local.none { it.kind==type && discoveryName(it.name)==discoveryName(term) } }
    if(wanted.isEmpty()) return emptyList<SearchHit>() to false
    val searchable=Stremio.searchCatalogues(cats).filter { !Stremio.isHidden(it) &&
        (if(it.type=="movie") SearchKind.Movie else SearchKind.Show) in wanted }
    val jobs=mutableListOf<suspend ()->List<SearchHit>>()
    if(SearchKind.Person in wanted && key.isNotBlank()) jobs.add {
        val query="query="+URLEncoder.encode(term,"UTF-8")+"&language=en-GB&include_adult=false"
        WorkloadCoordinator.interactive {
            runInterruptible(Dispatchers.IO) { parsePeople(Ratings.releaseQuery("search/person",query,key)) }
        }
    }
    for(cat in searchable.groupBy { it.addonUrl to it.type }.values.map { it.first() }.take(6)) jobs.add {
        WorkloadCoordinator.interactive { Stremio.searchPage(cat,term) }.take(24).map { meta ->
            val row=index.resolve(Listing(stremioChannel(meta),cat,meta))
            searchTitle(groupTitles(listOf(row)).single())
        }
    }
    return coroutineScope {
        val permits=kotlinx.coroutines.sync.Semaphore(3)
        val results=jobs.map { run -> async(Dispatchers.Default) {
            permits.acquire()
            try { Result.success(run()) }
            catch(e:CancellationException) { throw e }
            catch(e:Exception) { Result.failure<List<SearchHit>>(e) }
            finally { permits.release() }
        } }.awaitAll()
        results.flatMap { it.getOrDefault(emptyList()) } to results.any { it.isFailure }
    }
}

@Composable internal fun ColumnScope.UniversalSearch(
    nav:SearchNavigation,movies:CatalogueState,shows:CatalogueState,index:CatalogueIndex,
    live:LiveChannelIndex,hubs:Map<String,HubState>,liveKey:(Channel)->String,
    open:(SearchHit)->Unit
) {
    val ctx=LocalContext.current
    val tv=isTelevision(ctx)
    val keyboard=LocalSoftwareKeyboardController.current
    val editor=remember { FocusRequester() }
    val target=remember { FocusRequester() }
    val term=nav.query.trim()
    val movieGroups=movies.knownGroups
    val showGroups=shows.knownGroups
    val cats=remember(movies.manifests.values.toList(),shows.manifests.values.toList()) {
        (movies.manifests.values.flatten()+shows.manifests.values.flatten()).distinct()
    }
    val activeServices=hubs.values.filter { Theme.prefs(it.service).enabled }
    val enabled=activeServices.map { it.service }
    val changes=activeServices.map { it.version }
    val remoteKey=Ratings.tmdbKey
    val selected=nav.kind
    val scopeData=remember(enabled) { enabled.map { service ->
        SearchHit(SearchKind.Service,service.key,service.name,"${service.marketLabel} streaming service",service=service)
    } }
    LaunchedEffect(term,selected,HomeInputKey(movieGroups),HomeInputKey(showGroups),live,enabled,changes,cats,remoteKey) {
        if(term.length<2 || discoveryName(term).isEmpty()) {
            nav.pending=false
            nav.results=emptyList()
            return@LaunchedEffect
        }
        val inputs=listOf(term,selected,HomeInputKey(movieGroups),HomeInputKey(showGroups),live,enabled,changes,cats,remoteKey)
        if(nav.completedInputs==inputs) return@LaunchedEffect
        val token=nav.generation.advance()
        val local=withContext(Dispatchers.Default) {
            val tokens=searchTerms(term)
            val titleMatches=listOf(movieGroups,showGroups).flatMap { groups ->
                groups.asSequence().filter { group -> group.listings.any { listing ->
                    val name=discoveryName(listing.identity.title)
                    tokens.all { it in name }
                } }.take(80).map { searchTitle(it) }.toList()
            }
            val channels=live.merged.asSequence().filter { searchMatch(it.name,term) }.take(40).map {
                SearchHit(SearchKind.Live,"live/"+liveKey(it),it.name,it.group,it.logo,live=it)
            }.toList()
            val people=Discover.cachedPeople().filter { searchMatch(it.name,term) }.map(::playerPerson)
            val collections=enabled.filterNot { it.isNetflix }.flatMap { service ->
                val prefs=Theme.prefs(service)
                prefs.order.filter { it !in standardRows && it !in prefs.hidden && searchMatch(it.label+" "+service.name,term) }.map {
                    SearchHit(SearchKind.Collection,service.key+"/"+it.name,it.label,service.name,service=service,collection=it)
                }
            }
            val serviceTitles=withContext(Dispatchers.IO) {
                try { HubStore.search(enabled,term) }
                catch(_:android.database.sqlite.SQLiteException) { emptyList() }
            }.map { (service,title) ->
                searchTitle(groupTitles(listOf(homeListing(title.channel()))).single(),title,service)
            }
            mergeSearch(titleMatches+channels+people+collections+scopeData.filter { searchMatch(it.name,term) },serviceTitles)
        }
        if(!nav.generation.current(token)) return@LaunchedEffect
        nav.results=local
        if(nav.focusFirst && local.isNotEmpty()) nav.restore=local.firstOrNull { selected==SearchKind.All || it.kind==selected }?.key
        nav.pending=true
        try {
            delay(350)
            if(term.length>=3 && !WorkloadCoordinator.playing) {
                val (remote,unavailable)=remoteSearch(term,selected,cats,index,local,remoteKey)
                val merged=withContext(Dispatchers.Default) { mergeSearch(local,remote) }
                ensureActive()
                if(nav.generation.current(token)) {
                    nav.results=merged
                    nav.remoteUnavailable=unavailable
                    nav.completedInputs=inputs
                }
            }
        } finally { if(nav.generation.current(token)) nav.pending=false }
    }
    val results=nav.results
    val groups=SearchKind.entries.filter { it!=SearchKind.All && (nav.kind==SearchKind.All || it==nav.kind) }
    val sections=remember(HomeInputKey(results),nav.kind) {
        groups.mapNotNull { type -> results.filter { it.kind==type }.takeIf { it.isNotEmpty() }?.let { type to it } }
    }
    val displayed=remember(sections,nav.kind) {
        sections.flatMap { (_,hits) -> if(nav.kind==SearchKind.All) hits.take(8) else hits }
    }
    val restore=nav.restore
    LaunchedEffect(restore,HomeInputKey(displayed),nav.focusFirst,nav.person,nav.live) {
        if(nav.person!=null || nav.live!=null) return@LaunchedEffect
        if(!tv && restore==null && !nav.focusFirst) return@LaunchedEffect
        val id=restore ?: displayed.firstOrNull()?.key ?: return@LaunchedEffect
        var position=0
        var wanted=-1
        for((_,hits) in sections) {
            position++
            for(hit in if(nav.kind==SearchKind.All) hits.take(8) else hits) {
                if(hit.key==id) wanted=position
                position++
            }
        }
        if(wanted>=0) {
            withTimeoutOrNull(1000) {
                snapshotFlow { nav.grid.layoutInfo.totalItemsCount>wanted }.first { it }
                if(nav.grid.layoutInfo.visibleItemsInfo.none { it.index==wanted }) nav.grid.scrollToItem(wanted)
                withFrameNanos { }
                runCatching { target.requestFocus() }
            }
        }
        nav.focusFirst=false
        nav.restore=null
    }
    Text("Search",style=MaterialTheme.typography.headlineSmall)
    if(tv) {
        TvCommand({
            val before=nav.query
            showTvEditor(ctx,before,"Search titles, channels and people",false,false) {
                nav.edit(it)
                nav.focusFirst=true
            }
        },Modifier.focusRequester(editor)) { Text(nav.query.ifBlank { "Search titles, channels and people" }) }
        LaunchedEffect(Unit) { if(nav.restore==null && !nav.focusFirst) { withFrameNanos { };editor.requestFocus() } }
    } else {
        OutlinedTextField(nav.query,{nav.edit(it)},Modifier.fillMaxWidth(),singleLine=true,
            label={ Text("Search titles, channels and people") },
            keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(imeAction=androidx.compose.ui.text.input.ImeAction.Search),
            keyboardActions=androidx.compose.foundation.text.KeyboardActions(onSearch={ keyboard?.hide();nav.focusFirst=true }),
            trailingIcon={ if(nav.query.isNotBlank()) TextButton({nav.edit("")}) { Text("Clear") } })
    }
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)) {
        SearchKind.entries.forEach { type -> SettingsChip(type==nav.kind,{ nav.filter(type) }) { Text(type.label) } }
    }
    if(nav.pending) LinearProgressIndicator(Modifier.fillMaxWidth())
    if(nav.remoteUnavailable) Text("Some remote results are unavailable. Cached results are shown.",style=MaterialTheme.typography.bodySmall)
    if(sections.isEmpty() && !nav.pending && term.length>=2) Text("No matching titles, channels or people.")
    LazyVerticalGrid(GridCells.Adaptive(if(tv) 180.dp else 155.dp),state=nav.grid,
        modifier=Modifier.weight(1f),horizontalArrangement=Arrangement.spacedBy(7.dp),
        verticalArrangement=Arrangement.spacedBy(5.dp),contentPadding=PaddingValues(3.dp)) {
        sections.forEach { (type,hits) ->
            item(key=type.name,span={ GridItemSpan(maxLineSpan) }) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text(type.label,Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
                    if(nav.kind==SearchKind.All && hits.size>8) TextButton({nav.filter(type)}) { Text("See all ${hits.size}") }
                }
            }
            items(if(nav.kind==SearchKind.All) hits.take(8) else hits,key={ it.key }) { hit ->
                val focused=hit.key==(restore ?: if(nav.focusFirst) displayed.firstOrNull()?.key else null)
                Highlight(Modifier.then(if(focused) Modifier.focusRequester(target) else Modifier),
                    { keyboard?.hide();nav.restore=hit.key;open(hit) }) { primary,secondary ->
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        if(hit.kind==SearchKind.Service && hit.service!=null) ServiceGlyph(hit.service)
                        else HomeCardArtwork(hit.art,Modifier.size(30.dp,38.dp),androidx.compose.ui.layout.ContentScale.Crop)
                        Column {
                            Text(hit.name,color=primary,maxLines=1,overflow=TextOverflow.Ellipsis)
                            if(hit.subtitle.isNotBlank()) Text(hit.subtitle,color=secondary,maxLines=1,overflow=TextOverflow.Ellipsis,
                                style=MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}
