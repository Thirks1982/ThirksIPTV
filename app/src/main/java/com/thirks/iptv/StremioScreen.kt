package com.thirks.iptv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val navy: Color get() = Theme.base
private val panel = Color(0x1FFFFFFF)
private val muted = Color(0xFF9FB4CA)
private val blue: Color get() = Theme.accent

@Composable private fun SCard(m: StMeta, onFocused: (StMeta)->Unit = {}, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val tv=isTelevision(LocalContext.current)
    Column(Modifier.fillMaxWidth().padding(if(tv) 2.dp else 3.dp).onFocusChanged { focused = it.isFocused; if(focused) onFocused(m) }
        .then(when {
            tv -> Modifier.compactTvFocus(focused, quiet = true)
            focused -> Modifier.glass(RoundedCornerShape(14.dp),true)
            else -> Modifier.clip(RoundedCornerShape(14.dp))
        }).clickable(onClick = onClick).padding(4.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f/3f).clip(RoundedCornerShape(10.dp)).background(navy), contentAlignment = Alignment.Center) {
            Text(m.name.take(2).uppercase(), color = muted, style = MaterialTheme.typography.headlineMedium)
            if (m.poster.startsWith("http")) AsyncImage(model = m.poster, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
        Text(m.name, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        Text(listOf(m.year, if (m.rating.isNotBlank()) "★ ${m.rating}" else "").filter { it.isNotBlank() }.joinToString("  "), color = muted, style = MaterialTheme.typography.labelSmall)
    }
}
@Composable private fun SRow(enabled: Boolean = true, onClick: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val tv = isTelevision(LocalContext.current)
    Column(Modifier.fillMaxWidth().padding(vertical = if (tv) 1.dp else 3.dp).onFocusChanged { focused = it.isFocused }
        .then(if (tv) Modifier.compactTvFocus(focused, enabled = enabled, quiet = true)
            else Modifier.glass(RoundedCornerShape(16.dp), focused, if (focused) Theme.accent.copy(alpha=0.12f) else Color.Transparent))
        .clickable(enabled = enabled, onClick = onClick).padding(if (tv) 7.dp else 12.dp), content = content)
}
private fun typeLabel(t: String) = when (t) { "movie" -> "Movies"; "series" -> "TV shows"; else -> t.replaceFirstChar { it.uppercase() } }

/** A Stremio title stored as a Channel so it can live in the same watchlist as your Xtream movies and series. */
internal fun stremioChannel(m: StMeta) = Channel(name = m.name, url = "", group = m.type, logo = m.poster, type = "stremio", streamId = m.id, plot = m.description, rating = m.rating, imdbId=m.imdbId, tmdbId=m.tmdbId, releaseYear=m.year.take(4))

@Composable internal fun StremioScreen(browse:TvBrowseState, onBrowsing:(Boolean)->Unit, onWatchChanged: () -> Unit = {}, initial: Channel? = null, onInitialConsumed: () -> Unit = {}, onPlaybackOrigin: (Channel) -> Unit = {}, onArtworkChanged: (String,Boolean) -> Unit = {_,_->}, openRelated:(Channel)->Unit={}, resolve:(Channel)->TitleGroup?={null},play: (Channel,Long?,EpisodePlaybackContext) -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    remember(ctx) { Stremio.initHiding(ctx) }   // synchronous, so hidden and reordered catalogues apply from the first frame
    var trailerKey by remember { mutableStateOf<Pair<String,String>?>(null) }
    trailerKey?.let { (k, t) -> TrailerPlayer(k, t) { trailerKey = null } }
    var tab by remember { mutableStateOf("Discover") }
    var rows by remember { mutableStateOf<List<Pair<String, StAddon?>>>(emptyList()) }
    var rev by remember { mutableStateOf(0) }; var loadingAddons by remember { mutableStateOf(true) }
    LaunchedEffect(rev) { loadingAddons = true; Stremio.ensureDefault(ctx); rows = Stremio.loadAll(rev > 0); loadingAddons = false }
    val addons = remember(rows) { rows.mapNotNull { it.second } }
    var catRev by remember { mutableStateOf(0) }
    val searchCats = remember(addons, catRev) { Stremio.sorted(addons.flatMap { Stremio.cats(it) }).filter { !Stremio.isHidden(it) } }
    val cats = remember(searchCats) { searchCats.filter { !it.searchOnly } }
    var cat by remember(cats) { mutableStateOf(Stremio.lastCatalogue(cats)) }
    var searchOpen by remember { mutableStateOf(false) }
    val tv = isTelevision(ctx)
    var query by remember { mutableStateOf(if (tv) browse.query else "") }
    var active by remember { mutableStateOf(query) }
    var metas by remember { mutableStateOf<List<StMeta>>(emptyList()) }
    var status by remember { mutableStateOf("") }; var loading by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<StMeta?>(null) }
    var showWatch by remember { mutableStateOf(tv && browse.category=="watch") }
    val watchMetas = remember(showWatch, detail) { Library.watch().filter { it.type == "stremio" }.map { StMeta(it.streamId, it.group, it.name, poster = it.logo, description = it.plot, rating = it.rating) } }
    var pageRequest by remember { mutableStateOf(0) }
    var offset by remember { mutableStateOf(0) }
    var ended by remember { mutableStateOf(false) }
    var refresh by remember { mutableStateOf(0) }


    LaunchedEffect(cat, active, searchCats, showWatch,refresh) {
        pageRequest++
        metas = emptyList(); loading = false; status = ""; offset=0;ended=false
        val c = cat; if (showWatch || (c == null && active.isBlank())) return@LaunchedEffect
        if(active.isBlank() && c!=null) {
            Stremio.savedBrowse(c)?.let { saved -> metas=saved.titles;offset=saved.offset;ended=saved.ended;status=if(ended) "End of catalogue." else "";return@LaunchedEffect }
        }
        loading = true; status = ""
        val r = withContext(Dispatchers.IO) { runCatching { if (active.isNotBlank()) Stremio.search(searchCats, active) else Stremio.catalog(c!!) } }
        r.onFailure { if (it is CancellationException) throw it }
        val raw=r.getOrDefault(emptyList())
        metas=raw.distinctBy { it.type to it.id };offset=raw.size;ended=raw.isEmpty() || (c!=null && !c.pagination)
        if(r.isSuccess && active.isBlank() && c!=null) Stremio.saveBrowse(c,Stremio.Browse(metas,offset,ended))
        status = if (r.isFailure) "Could not load: ${r.exceptionOrNull()?.let { Stremio.reason(it) }}" else if (metas.isEmpty()) "Nothing found." else ""
        loading = false
    }
    fun open(m: StMeta) {
        detail = m
    }
    // Opened from the Home watchlist: jump straight to that title's page once the add-ons have loaded.
    LaunchedEffect(initial, addons) {
        val c = initial
        if (c != null && !loadingAddons) {
            tab = "Discover"
            val kind=if(c.type=="addon") c.streamId.substringBefore(':') else c.group
            val id=if(c.type=="addon") c.streamId.substringAfter(':') else c.streamId
            val parent=if(kind=="series") id.substringBefore(':') else id
            val name=if(c.type=="addon" && kind=="series") c.name.substringBeforeLast(" S") else c.name
            open(StMeta(parent,kind,name,poster=c.logo,description=c.plot,rating=c.rating))
            onInitialConsumed()
        }
    }
    val artworkBrowse=tv && tab=="Discover" && detail==null
    val artworkDetail=tv && tab=="Discover" && detail!=null
    var detailArt by remember(detail) { mutableStateOf("") }
    val displayed=if(showWatch) watchMetas else metas
    SideEffect {
        onBrowsing(artworkBrowse)
        onArtworkChanged(if(artworkDetail) detailArt.ifBlank { detail?.poster.orEmpty() } else "",artworkDetail)
    }
    if (artworkBrowse) {
        fun change(value:String="", watch:Boolean=false) {
            browse.reset()
            browse.category=if (watch) "watch" else null
            browse.query=value
            query=value
            active=value
            showWatch=watch
        }
        CatalogueDrawer(browse,"Add-ons") {
            item { browse.option("Discover", !showWatch && active.isBlank()) { change() } }
            item { browse.option("Manage add-ons") { tab="Add-ons" } }
            item { browse.option("Search") {
                showTvEditor(ctx,query,"Search movies and series",false,false) { change(it.trim()) }
            } }
            if(active.isNotBlank()) item { browse.option("Clear search") { change() } }
            if(!showWatch) item { browse.option("Refresh",enabled=!loading) { Stremio.clearCatalogues(); refresh++ } }
            item { browse.option("＋ Watchlist",showWatch) { change(watch=true) } }
            item { DrawerHeading("Catalogues") }
            items(cats) { c ->
                browse.option("${c.addon} · ${c.name} · ${typeLabel(c.type)}",!showWatch && c==cat && active.isBlank()) {
                    change()
                    cat=c
                    Stremio.selectCatalogue(c)
                }
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        if (!artworkBrowse) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Add-ons", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = blue, modifier = Modifier.padding(end = 8.dp))
            BrowseChip(selected = tab == "Discover", onClick = { tab = "Discover" }, label = { Text("Discover") })
            BrowseChip(selected = tab == "Add-ons", onClick = { tab = "Add-ons" }, label = { Text("Add-ons") })
        }
        when {
            tab == "Add-ons" -> {
                var input by remember { mutableStateOf("") }; var note by remember { mutableStateOf("") }; var working by remember { mutableStateOf(false) }
                val manageScroll = rememberScrollState()
                Column(Modifier.fillMaxSize().tvScroll(manageScroll).verticalScroll(manageScroll), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Install an add-on", color = Color.White, fontWeight = FontWeight.Bold)
                    Text("Paste the add-on's manifest link (https:// or stremio://). For Real-Debrid, configure Torrentio on its website first, then paste the link it gives you. Links can contain your debrid key, so only the host is shown here.", color = muted, style = MaterialTheme.typography.bodySmall)
                    ProviderField(input, { input = it }, "Add-on link", uri = true)
                    Button(enabled = !working && input.isNotBlank(), onClick = {
                        working = true; note = "Checking add-on..."
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { runCatching { Stremio.install(input) } }
                            r.fold({ a -> note = "Installed ${a.name}"; input = ""; rev++ }, { note = "Could not install. Check the link is an add-on manifest over HTTPS." })
                            working = false
                        }
                    }) { Text("Install") }
                    if (note.isNotBlank()) Text(note, color = muted)
                    Text("Catalogues", color = Color.White, fontWeight = FontWeight.Bold)
                    Text("Use Top, ▲ and ▼ to choose the order catalogues appear in Discover. Switch off any you do not find useful, such as a debrid service's own download history.", color = muted, style = MaterialTheme.typography.bodySmall)
                    val allCats = remember(rows, catRev) { Stremio.sorted(rows.mapNotNull { it.second }.flatMap { Stremio.cats(it) }) }
                    if (allCats.isEmpty()) Text("No browsable catalogues yet.", color = muted)
                    allCats.forEach { c ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) { Text("${c.name} · ${typeLabel(c.type)}", color = Color.White); Text(c.addon, color = muted, style = MaterialTheme.typography.labelSmall) }
                            TextButton(onClick = { Stremio.moveToTop(allCats, c); catRev++ }) { Text("Top") }
                            TextButton(onClick = { Stremio.move(allCats, c, -1); catRev++ }) { Text("▲") }
                            TextButton(onClick = { Stremio.move(allCats, c, 1); catRev++ }) { Text("▼") }
                            Switch(checked = !Stremio.isHidden(c), onCheckedChange = { Stremio.setHidden(c, !it); catRev++ })
                        }
                    }
                    Text("Installed add-ons", color = Color.White, fontWeight = FontWeight.Bold)
                    if (loadingAddons) Text("Loading add-ons...", color = muted)
                    rows.forEach { (url, a) ->
                        Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(18.dp)).padding(12.dp)) {
                            Text(a?.name ?: "Could not load this add-on", color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text((if (a != null && a.version.isNotBlank()) "v${a.version} · " else "") + Stremio.host(url), color = muted, style = MaterialTheme.typography.labelSmall)
                            if (a != null) Text(Stremio.provides(a), color = blue, style = MaterialTheme.typography.labelMedium)
                            TextButton(onClick = { Stremio.remove(url); rev++ }) { Text("Remove") }
                        }
                    }
                    TextButton(onClick = { Stremio.clearCatalogues();rev++;refresh++ }) { Text("Refresh add-ons") }
                }
            }
            detail != null -> {
                val m=detail!!
                val details=remember(m) {
                    val c=stremioChannel(m)
                    val listing=Listing(c,cat,m)
                    val group=resolve(c) ?: groupTitles(listOf(listing)).single()
                    TitleDetails(group,group.listings.firstOrNull { it.meta?.id==m.id } ?: group.listings.first())
                }
                UnifiedDetails(details,true,"",close={detail=null},artwork={detailArt=it},changed=onWatchChanged,
                    openRelated=openRelated,video={id,name->trailerKey=id to name}) { item,pos,session ->
                    onPlaybackOrigin(stremioChannel(m))
                    play(item,pos,session)
                }
            }
            else -> Column(Modifier.fillMaxSize()) {
                if (cats.isEmpty() && !loadingAddons) Text("No catalogues available. Open Add-ons and install Cinemeta (${Stremio.CINEMETA}) or another catalogue add-on.", color = muted)
                if (artworkBrowse) {
                    val label = when {
                        showWatch -> "Watchlist"
                        active.isNotEmpty() -> active
                        else -> cat?.let { "${it.addon} · ${it.name} · ${typeLabel(it.type)}" }.orEmpty()
                    }
                    Text(label, color=muted, style=MaterialTheme.typography.labelSmall, maxLines=1, overflow=TextOverflow.Ellipsis)
                } else Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if(!searchOpen && active.isBlank()) TextButton(onClick={searchOpen=true}) { Text("Search") }
                    if(!showWatch) TextButton(enabled=!loading,onClick={Stremio.clearCatalogues();refresh++}) { Text("Refresh") }
                    BrowseChip(selected = showWatch, onClick = { showWatch = true; active = ""; query = "" }, label = { Text("＋ Watchlist") })
                    cats.forEach { c -> BrowseChip(selected = !showWatch && c == cat && active.isBlank(), onClick = { showWatch = false; cat = c; Stremio.selectCatalogue(c); active = ""; query = "" }, label = { Text("${c.name} · ${typeLabel(c.type)}") }) }
                }
                if(!artworkBrowse && (searchOpen || active.isNotBlank())) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.weight(1f)) { ProviderField(query, { query = it }, "Search movies and series") }
                    Button(onClick = { showWatch = false; active = query.trim() }) { Text("Search") }
                    TextButton(onClick = { active = ""; query = "";searchOpen=false }) { Text("Close") }
                }
                if (showWatch) { if (watchMetas.isEmpty()) Text("Nothing on your Stremio watchlist yet. Open a title and tap Add to watchlist.", color = muted) } else if (loading) Text("Loading...", color = muted) else if (status.isNotBlank()) Text(status, color = muted)
                if (artworkBrowse) {
                    val titles = remember(displayed) { displayed.distinctBy { it.type to it.id } }
                    TvPosterGrid(browse, titles, { i -> titles[i].let { it.type+":"+it.id } }, { i ->
                        val m=titles[i]
                        TvTitle(stremioChannel(m),m.background,m.type=="series")
                    }) { i -> open(titles[i]) }
                } else {
                    val cards=remember(displayed) { displayed.distinctBy { it.type to it.id } }
                    val first by remember(browse.grid) { derivedStateOf { browse.grid.firstVisibleItemIndex } }
                    cards.getOrNull(first)?.let { CatalogueBanner(TvTitle(stremioChannel(it),it.background,it.type=="series")) }
                    LazyVerticalGrid(state=browse.grid,columns = GridCells.Adaptive(Theme.posterWidth.dp), modifier = Modifier.weight(1f), contentPadding = PaddingValues(vertical = 6.dp)) {
                    items(cards, key = { it.type + ":" + it.id }) { m -> SCard(m) { open(m) } }
                }
                }
                if (!showWatch && active.isBlank() && metas.isNotEmpty() && cat != null && !loading && !ended) TextButton(onClick = {
                    val c = cat ?: return@TextButton
                    val request = ++pageRequest
                    val nextOffset = offset
                    loading = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { runCatching { Stremio.catalog(c, null, nextOffset) } }
                        if (request == pageRequest && cat == c && active.isBlank() && !showWatch) {
                            result.onSuccess { more ->
                                val before=metas.size
                                metas=(metas+more).distinctBy { it.type to it.id }
                                offset=nextOffset+more.size
                                ended=more.isEmpty() || metas.size==before
                                status=if(ended) "End of catalogue — no more unique titles returned." else ""
                                Stremio.saveBrowse(c,Stremio.Browse(metas,offset,ended))
                            }
                            result.onFailure { status = "Could not load more: ${Stremio.reason(it)}" }
                            loading = false
                        }
                    }
                }) { Text("Load more") }
            }
        }
    }
}
