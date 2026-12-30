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

@Composable internal fun StremioScreen(browse:TvBrowseState, onBrowsing:(Boolean)->Unit, onWatchChanged: () -> Unit = {}, initial: Channel? = null, onInitialConsumed: () -> Unit = {}, onPlaybackOrigin: (Channel) -> Unit = {}, onArtworkChanged: (String,Boolean) -> Unit = {_,_->}, openRelated:(Channel)->Unit={}, play: (Channel,StMeta?) -> Unit) {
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
    var picked by remember { mutableStateOf<String?>(null) }
    var pickedId by remember { mutableStateOf("") }
    var pickedType by remember { mutableStateOf("") }
    var detailRequest by remember { mutableStateOf(0) }
    var pageRequest by remember { mutableStateOf(0) }
    var offset by remember { mutableStateOf(0) }
    var ended by remember { mutableStateOf(false) }
    var refresh by remember { mutableStateOf(0) }
    var found by remember { mutableStateOf<Pair<List<StSource>, Int>?>(null) }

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
        val request = ++detailRequest
        scope.launch {
            val full = withContext(Dispatchers.IO) { runCatching { Stremio.fullMeta(m, addons, cat?.addonUrl) }.getOrNull() }
            if (full != null && request == detailRequest && detail?.id == m.id && detail?.type == m.type) detail = full
        }
    }
    // Opened from the Home watchlist: jump straight to that title's page once the add-ons have loaded.
    LaunchedEffect(initial, addons) {
        val c = initial
        if (c != null && !loadingAddons) {
            tab = "Discover"; picked=null
            val kind=if(c.type=="addon") c.streamId.substringBefore(':') else c.group
            val id=if(c.type=="addon") c.streamId.substringAfter(':') else c.streamId
            val parent=if(kind=="series") id.substringBefore(':') else id
            val name=if(c.type=="addon" && kind=="series") c.name.substringBeforeLast(" S") else c.name
            open(StMeta(parent,kind,name,poster=c.logo,description=c.plot,rating=c.rating))
            onInitialConsumed()
        }
    }
    fun openStreams(type: String, id: String, title: String) {
        pickedId = id; pickedType = type; picked = title; found = null
    }
    LaunchedEffect(picked, pickedId, pickedType, addons, tab) {
        if (picked == null || tab != "Discover") return@LaunchedEffect
        found = null
        val result = runCatching { Stremio.streams(pickedType, pickedId, addons) }
        result.onFailure { if (it is CancellationException) throw it }
        found = result.getOrDefault(emptyList<StSource>() to 0)
    }
    BackHandler(enabled = tab == "Discover" && (picked != null || detail != null)) { if (picked != null) picked = null else detail=null }

    val artworkBrowse=isTelevision(ctx) && tab=="Discover" && detail==null && picked==null
    val artworkDetail=isTelevision(ctx) && tab=="Discover" && detail!=null
    val detailMeta=detail
    var detailArt by remember(detailMeta?.id,detailMeta?.type){mutableStateOf("")}
    LaunchedEffect(artworkDetail,detailMeta?.id,detailMeta?.type,detailMeta?.background,detailMeta?.poster){
        val m=detailMeta ?: return@LaunchedEffect
        if(artworkDetail) detailArt=m.background.takeIf{it.startsWith("http")} ?: withContext(Dispatchers.IO){runCatching{Ratings.backdrop(m.name,m.type=="series")}.getOrDefault("")}.ifBlank{m.poster}
    }
    val displayed=if(showWatch) watchMetas else metas
    SideEffect {
        onBrowsing(artworkBrowse)
        onArtworkChanged(if(artworkDetail) detailArt.ifBlank { detailMeta?.background.orEmpty().ifBlank { detailMeta?.poster.orEmpty() } } else "",artworkDetail)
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
            picked != null -> Column(Modifier.fillMaxSize()) {
                TextButton(onClick = { picked = null }) { Text("‹ Back") }
                Text(picked.orEmpty(), style = MaterialTheme.typography.titleLarge, color = Color.White)
                val f = found
                var sort by remember(pickedId) { mutableStateOf("Default") }
                var filter by remember(pickedId) { mutableStateOf("All") }
                fun sizeMb(source: StSource): Double? {
                    val match = Regex("""(?i)\b(\d+(?:[.,]\d+)?)\s*(GiB|MiB|GB|MB|TB)\b""").find(source.name + " " + source.detail) ?: return null
                    val n = match.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
                    return n * when (match.groupValues[2].uppercase()) { "TB" -> 1000000.0; "GB" -> 1000.0; "GIB" -> 1073.741824; "MIB" -> 1.048576; else -> 1.0 }
                }
                fun resolution(source: StSource): Int {
                    val t = source.name + " " + source.detail
                    return when { Regex("2160p|4k|uhd", RegexOption.IGNORE_CASE).containsMatchIn(t) -> 2160; t.contains("1080", true) -> 1080; t.contains("720", true) -> 720; else -> 0 }
                }
                val atmosPattern = Regex("""\b(atmos|joc)\b""", RegexOption.IGNORE_CASE)
                val filtered = f?.first.orEmpty().distinctBy { Triple(it.url, it.name, it.detail) }.filter {
                    streamMatches(filter,it.name+" "+it.detail,it.playable)
                }
                val shown = when(sort) {
                    "Smallest" -> filtered.sortedBy { sizeMb(it) ?: Double.MAX_VALUE }
                    "Largest" -> filtered.sortedByDescending { sizeMb(it) ?: -1.0 }
                    "Quality" -> filtered.sortedByDescending { resolution(it) }
                    else -> filtered
                }
                if (f != null && f.first.isNotEmpty()) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        streamFilters.forEach { option -> BrowseChip(selected = filter == option, onClick = { filter = option }, label = { Text(option) }) }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Default", "Smallest", "Largest", "Quality").forEach { option -> BrowseChip(selected = sort == option, onClick = { sort = option }, label = { Text(option) }) }
                    }
                    Text("${shown.size} streams · format labels from add-on text", color = muted, style = MaterialTheme.typography.labelSmall)
                }
                if (f == null) Text("Searching your stream add-ons...", color = muted)
                else if (f.second == 0) Text("No stream add-on is installed for this title. Install one (for example Torrentio with your Real-Debrid key) under Add-ons.", color = muted)
                else if (f.first.isEmpty()) Text("No streams found." + Stremio.lastErrors.joinToString("") { "\n$it" }, color = muted)
                if (f != null && f.first.isNotEmpty() && shown.isEmpty()) Text(if (filter == "Atmos") "No streams labelled Atmos or JOC by your add-ons." else "No streams match this filter.", color = muted)
                LazyColumn(Modifier.weight(1f)) {
                    val show = detail
                    val episode = show?.videos?.firstOrNull { it.id == pickedId }
                    if (pickedType == "series" && show != null && episode != null) {
                        item { EpisodeStreamingOptions(show.name, show.id, episode.season, episode.episode) }
                    }
                    items(shown) { s ->
                        SRow(enabled = s.playable, onClick = { detail?.let { onPlaybackOrigin(stremioChannel(it)) }; play(Channel(name = picked.orEmpty(), url = s.url, group = "Stremio", logo = detail?.poster.orEmpty(), type = "addon", streamId = "$pickedType:$pickedId", addonProvider=s.providerKey),detail) }) {
                            Text(s.name, color = if (s.playable) Color.White else muted, fontWeight = FontWeight.SemiBold)
                            val sizeLabel = Regex("""(?i)\b\d+(?:[.,]\d+)?\s*(?:GiB|MiB|GB|MB|TB)\b""").find(s.name + " " + s.detail)?.value
                            val raw = s.name + " " + s.detail
                            val badges = listOf("4K" to "2160p|\\b4k\\b", "1080p" to "1080p", "Dolby Vision" to "Dolby[ ._-]?Vision|\\bDV\\b", "HDR10+" to "HDR10\\+", "HDR" to "\\bHDR10?\\b", "Atmos" to atmosPattern.pattern, "HEVC" to "HEVC|[xh]265", "5.1" to "\\b5[.]1\\b").filter { Regex(it.second, RegexOption.IGNORE_CASE).containsMatchIn(raw) }.map { it.first }
                            Text((listOf(sizeLabel ?: "Size not supplied") + badges).joinToString("  ·  "), color = blue, style = MaterialTheme.typography.labelMedium)
                            if (s.detail.isNotBlank()) Text(s.detail, color = muted, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                            if (!s.playable) Text(s.note, color = Color(0xFFFFB3B3), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            detail != null -> {
                val m = detail!!
                var season by remember(m.id) { mutableStateOf<Int?>(null) }
                val seasons = remember(m) { m.videos.map { it.season }.distinct() }
                val sel = season ?: seasons.firstOrNull { it > 0 } ?: seasons.firstOrNull()
                val dScroll = rememberScrollState()
                var onList by remember(m.id){mutableStateOf(Library.inWatch(Library.watch(),stremioChannel(m)))}
                var where by remember(m.id){mutableStateOf(false)}
                var expanded by remember(m.id){mutableStateOf(true)}
                val marker=stremioChannel(m).copy(type=m.type,name=m.name+detailsYear(m.year).takeIf{it.isNotBlank()}?.let{" ($it)"}.orEmpty())
                val trailer=extractYoutubeId(m.trailer)
                val meta=listOf(detailsYear(m.year),detailsScore(m.rating).takeIf{it.isNotBlank()}?.let{"★ $it"}.orEmpty(),if(m.type=="movie")detailsRuntime(m.runtime.orEmpty()) else "").filter{it.isNotBlank()}.joinToString(" · ")
                if(where) AlertDialog(onDismissRequest={where=false},title={Text("Where to Watch")},text={
                    Column(Modifier.heightIn(max=320.dp).verticalScroll(rememberScrollState())){WhereToWatchCard(m.name,m.type=="series",m.id,m.year,initiallyExpanded=true)}
                },confirmButton={TextButton(onClick={where=false}){Text("Close")}})
                Column(Modifier.fillMaxSize().tvScroll(dScroll).verticalScroll(dScroll), verticalArrangement = Arrangement.spacedBy(if(tv) 4.dp else 10.dp)) {
                    DetailActions {
                        DetailCommand({detail=null}){Text("‹ Back")}
                        DetailCommand({Library.toggleWatch(stremioChannel(m));onList=Library.inWatch(Library.watch(),stremioChannel(m));onWatchChanged()}){Text(if(onList) "✓ On watchlist" else "Add to watchlist")}
                        if(m.type=="movie") {
                            val watched=Library.isWatched(marker)
                            DetailCommand({Library.setWatched(marker,!watched)}){Text(if(watched) "Mark as unwatched" else "Mark as watched")}
                        }
                        if(trailer.isNotBlank())DetailCommand({trailerKey=trailer to m.name}){Text("▶ Trailer")}
                    }
                    var fallbackArt by remember(m.id,m.type){mutableStateOf("")}
                    LaunchedEffect(m.id,m.type,m.background){if(!tv && !m.background.startsWith("http"))fallbackArt=withContext(Dispatchers.IO){Ratings.backdrop(m.name,m.type=="series")}}
                    DetailArtworkPanel(m.name,m.poster,m.background.takeIf{it.startsWith("http")} ?: if(tv) detailArt else fallbackArt,if(tv) (104*Theme.tvScale).dp else 100.dp,metadata=meta) {
                        Text("Add ons",color=Theme.accent,style=MaterialTheme.typography.labelSmall)
                        DetailSynopsis(m.description.ifBlank{"No description available."})
                        val previous=(Library.progress().map{it.item}+Library.recent()).firstOrNull { c ->
                            c.type=="addon" && c.url.isNotBlank() && (c.streamId==m.type+":"+m.id || (m.type=="series" && c.streamId.startsWith("series:"+m.id+":")))
                        }
                        DetailActions {
                            if(previous!=null) {
                                DetailCommand({onPlaybackOrigin(stremioChannel(m));play(previous,m)}){Text("Previous link"+Library.resumeFrom(previous).takeIf{it>0}?.let{" · "+fmtTime(it)}.orEmpty())}
                                if(m.type=="series")DetailCommand({openStreams("series",previous.streamId.substringAfter(':'),previous.name)}){Text("Streams for previous episode")}
                            }
                            if(m.type!="series")DetailCommand({openStreams(m.type,m.id,m.name)}){Text("Find streams")}
                            DetailCommand({where=true}){Text("Where to Watch")}
                        }
                    }
                    if (m.type == "series") {
                        if (m.videos.isEmpty()) Text("No episode list from your Add ons yet.", color = muted)
                        DetailActions {
                            Text("Episodes",style=MaterialTheme.typography.titleMedium)
                            DetailCommand({expanded=!expanded}){Text(if(expanded) "Hide episodes" else "Show episodes")}
                            if(expanded) seasons.forEach { s -> DetailCommand({season=s},selected=s==sel){Text(if(s==0) "Specials" else "Season $s")} }
                        }
                        val episodeProgress=remember(m.id,Library.progressRevision.intValue){Library.progress()}
                        if(expanded) LazyRow(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                            items(m.videos.filter{it.season==sel},key={it.id}){v->
                                val progress=episodeProgress.firstOrNull{it.item.type=="addon" && it.item.streamId=="series:"+v.id}
                                DetailEpisodeCard(EpisodeNumber(v.season,v.episode).label(),v.title,v.thumbnail.orEmpty(),detailsRuntime(v.runtime.orEmpty()),progress) {
                                    openStreams("series",v.id,"${m.name} S${v.season}E${v.episode}")
                                }
                            }
                        }
                    }
                    DiscoveryRows(marker,"",trailer,{id,name->trailerKey=id to name},openRelated,providerDirector=m.director.orEmpty(),trailerInHeader=trailer.isNotBlank())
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
