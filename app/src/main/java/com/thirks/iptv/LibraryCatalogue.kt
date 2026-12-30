package com.thirks.iptv

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal enum class LibraryShelf(val label:String) {
    Overview("Overview"), Continue("Continue Watching"), Watch("Watchlist"),
    Favourites("Favourites"), Next("Next Up"), History("Watched / History")
}

internal enum class LibrarySort(val label:String) {
    Added("Recently added"), Watched("Recently watched"), Title("Title"), Year("Year"), Rating("Rating")
}

internal class LibraryNavigation {
    var shelf by mutableStateOf(LibraryShelf.Overview)
    val grid=LazyGridState()
    val overview=androidx.compose.foundation.lazy.LazyListState()
    var restore by mutableStateOf<String?>(null)
    var fallback by mutableIntStateOf(0)
    var revision by mutableIntStateOf(0)

    fun show(value:LibraryShelf) {
        if(value==shelf) return
        val returning=value==LibraryShelf.Overview
        if(!returning) restore=null
        shelf=value
        grid.requestScrollToItem(0)
    }
}

internal data class LibraryCard(
    val group:TitleGroup,val metadataOnly:Boolean,val episode:EpisodeNumber?,val origin:Channel=group.listings.first().channel,
    val progress:WatchProgress?=null
) {
    val selected=group.listings.first()
    val card=group.card(selected)
    val id=titleGroupKey(group)
    val title=TvTitle(card,selected.meta?.background.orEmpty(),selected.identity.type=="series")
}

internal class LibraryLookup(private val movies:Map<String,TitleGroup>,private val shows:Map<String,TitleGroup>) {
    private val byPublicId:Map<String,TitleGroup> = buildMap {
        (movies.values.asSequence()+shows.values.asSequence()).distinct().forEach { group ->
            for(listing in group.listings) {
                val identity=listing.identity
                identity.tmdb?.let { putIfAbsent("${identity.type}/tmdb/$it",group) }
                identity.imdb?.let { putIfAbsent("${identity.type}/imdb/$it",group) }
            }
        }
    }
    fun resolve(item:Channel):TitleGroup? {
        val keyed=watchTitleKey(item)
        val seed=libraryDetailsSeed(item)
        val map=if(libraryKind(item)=="series") shows else movies
        return map[keyed] ?: map[Library.id(seed.channel)] ?: byPublicId[libraryIdentity(item)]
            ?: seed.identity.imdb?.let { byPublicId["${seed.identity.type}/imdb/$it"] }
    }
    fun legacyFavourites(names:Set<String>):List<Channel> {
        if(names.isEmpty()) return emptyList()
        return (movies.values.asSequence()+shows.values.asSequence()).distinct()
            .mapNotNull { group -> group.listings.firstOrNull { it.channel.name in names }?.channel }.toList()
    }
    fun row(item:Channel,progress:WatchProgress?=null,episode:EpisodeNumber?=libraryEpisode(item)):LibraryCard {
        val group=resolve(item)
        return LibraryCard(group ?: groupTitles(listOf(libraryDetailsSeed(item))).single(),group==null,episode,item,progress)
    }
}

// Shared compatibility projection for the previous merged library view.
internal fun libraryCards(watch:List<Channel>,history:List<WatchProgress>,movies:Map<String,TitleGroup>,
    shows:Map<String,TitleGroup>):List<LibraryCard> {
    val lookup=LibraryLookup(movies,shows)
    return (history.filter { it.showOnHome() && it.pos>0 }.map { lookup.row(it.item,it) }+watch.map { lookup.row(it) })
        .distinctBy { it.id }
}

internal class FavouriteTitles(
    val saved:List<Channel>,private val suppressed:Set<String>,private val legacy:Set<String>
) {
    private val keys=saved.mapTo(hashSetOf(),::libraryIdentity)
    fun isFavourite(title:Channel,aliases:List<Channel> = emptyList()):Boolean {
        if(libraryIdentity(title) in keys || aliases.any { libraryIdentity(it) in keys }) return true
        return includesLegacy(title,aliases)
    }
    fun includesLegacy(title:Channel,aliases:List<Channel> = emptyList()):Boolean =
        (title.name in legacy || aliases.any { it.name in legacy }) &&
            (listOf(title)+aliases).none { LibraryFavourites.suppression(it) in suppressed }
}

internal object LibraryFavourites {
    private val gson=Gson()
    val revision=mutableIntStateOf(0)
    internal fun suppression(item:Channel)="legacy/"+streamKey(libraryIdentity(item))
    private fun decode(raw:String):Channel? = runCatching { gson.fromJson(raw,Channel::class.java) }
        .getOrNull()?.takeIf { it.name.isNotBlank() }

    fun snapshot(ctx:Context):FavouriteTitles {
        val prefs=ctx.getSharedPreferences("favourites",0)
        val values=prefs.getStringSet("titles",emptySet()).orEmpty()
        return FavouriteTitles(values.mapNotNull(::decode).sortedByDescending { it.addedAt },
            values.filterTo(hashSetOf()) { it.startsWith("legacy/") },prefs.getStringSet("names",emptySet()).orEmpty())
    }

    @Synchronized fun toggle(ctx:Context,item:Channel,aliases:List<Channel> = emptyList()) {
        val prefs=ctx.getSharedPreferences("favourites",0)
        val values=prefs.getStringSet("titles",emptySet()).orEmpty()
        val names=prefs.getStringSet("names",emptySet()).orEmpty()
        val matched=values.filter { raw ->
            val saved=decode(raw) ?: return@filter false
            sameLibraryItem(saved,item,false) || aliases.any { sameLibraryItem(saved,it,false) }
        }
        val rows=listOf(item)+aliases
        val keys=rows.mapTo(hashSetOf(),::suppression)
        val legacy=rows.any { it.name in names }
        val enabled=matched.isNotEmpty() || legacy && keys.none { it in values }
        val next=if(enabled) (values-matched.toSet())+if(legacy) keys else emptySet()
            else (values-keys)+gson.toJson(librarySafeCopy(item).copy(addedAt=System.currentTimeMillis()))
        prefs.edit().putStringSet("titles",next).apply()
        revision.intValue++
    }
}

internal data class LibraryEntry(val key:String,val label:String,val item:Channel,val row:LibraryCard?=null,val subtitle:String="")

private fun LibraryCard.entry(exact:Boolean=false,subtitle:String=""):LibraryEntry =
    LibraryEntry(if(exact && episode!=null) "$id/${episode.label()}" else id,card.name,origin,this,
        listOfNotNull(episode?.label(),subtitle.takeIf(String::isNotBlank)).joinToString(" · "))

internal fun projectLibrary(
    lookup:LibraryLookup,watch:List<Channel>,progress:List<WatchProgress>,recent:List<Channel>,
    favourites:List<Channel>,liveFav:List<Channel>,liveHistory:List<Channel>,
    liveKey:(Channel)->String,isWatched:(Channel)->Boolean
):Map<LibraryShelf,List<LibraryEntry>> {
    val sequential=progress.mapNotNull { it.sequential() }.sortedByDescending { it.ts }
    val rows=sequential.map { lookup.row(it.item,it) }
    val continuing=rows.filter { it.progress?.let { p -> !p.hidden && p.pos>0 && (p.dur<=0 || p.pos<p.dur*.95) }==true }
        .map { it.entry(subtitle=fmtTime(it.progress!!.pos)+" of "+fmtTime(it.progress.dur)) }
    val next=rows.distinctBy { it.id }.mapNotNull { row ->
        val p=row.progress ?: return@mapNotNull null
        val released=row.group.listings.flatMap { it.meta?.videos.orEmpty() }.filter { releasedEpisode(it.released) }
            .map { EpisodeNumber(it.season,it.episode) }
        val episode=nextLibraryEpisode(p,released) ?: return@mapNotNull null
        row.copy(episode=episode,progress=null).entry(true,"Available episode")
    }
    fun live(item:Channel)=LibraryEntry("live/"+liveKey(item),item.name,item,subtitle="Live TV")
    val permittedLive=liveHistory.associateBy(Library::id)
    val history=recent.mapNotNull { item ->
        if(item.type=="live") permittedLive[Library.id(item)]?.let(::live)
        else {
            val row=lookup.row(item)
            val complete=rows.any { it.id==row.id && it.episode==row.episode &&
                it.progress?.let { p -> p.dur>0 && p.pos>=p.dur*.95 }==true }
            row.entry(true,if(isWatched(item) || isWatched(row.card) || complete) "Watched" else "Recently viewed")
        }
    }+rows.filter { it.progress?.let { p -> p.dur>0 && p.pos>=p.dur*.95 }==true }.map { it.entry(true,"Watched") }
    return linkedMapOf(
        LibraryShelf.Continue to continuing.distinctBy { it.key },
        LibraryShelf.Watch to watch.map { lookup.row(it).entry() }.distinctBy { it.key },
        LibraryShelf.Favourites to (favourites.map { lookup.row(it).entry() }+liveFav.map(::live)).distinctBy { it.key },
        LibraryShelf.Next to next.distinctBy { it.key },
        LibraryShelf.History to history.distinctBy { it.key }
    )
}

internal fun librarySort(rows:List<LibraryEntry>,sort:LibrarySort):List<LibraryEntry> = when(sort) {
    LibrarySort.Title -> rows.sortedBy { it.label.lowercase(java.util.Locale.ROOT) }
    LibrarySort.Year -> rows.sortedByDescending { it.row?.card?.releaseYear?.toIntOrNull() ?: -1 }
    LibrarySort.Rating -> rows.sortedByDescending { it.row?.card?.rating?.toDoubleOrNull() ?: -1.0 }
    else -> rows
}

@Composable internal fun ColumnScope.LibraryCatalogue(
    nav:LibraryNavigation,watch:List<Channel>,movies:CatalogueState,shows:CatalogueState,live:LiveChannelIndex,
    liveKey:(Channel)->String,toggleLive:(Channel)->Unit,openLive:(Channel)->Unit,changed:()->Unit,
    open:(TitleDetails)->Unit
) {
    val ctx=LocalContext.current
    val tv=isTelevision(ctx)
    val prefs=remember(ctx) { ctx.getSharedPreferences("library_ui",0) }
    val shelf=nav.shelf
    val default=if(shelf in setOf(LibraryShelf.Watch,LibraryShelf.Favourites)) LibrarySort.Added else LibrarySort.Watched
    val modes=when(shelf) {
        LibraryShelf.Favourites,LibraryShelf.History -> listOf(SearchKind.All,SearchKind.Movie,SearchKind.Show,SearchKind.Live)
        LibraryShelf.Next -> listOf(SearchKind.All,SearchKind.Show)
        else -> listOf(SearchKind.All,SearchKind.Movie,SearchKind.Show)
    }
    var filter by remember(shelf,CloudSync.applied) {
        mutableStateOf(modes.firstOrNull { it.name==prefs.getString(shelf.name,"")?.substringBefore('|') } ?: SearchKind.All)
    }
    var sort by remember(shelf,CloudSync.applied) {
        mutableStateOf(LibrarySort.entries.firstOrNull { it.name==prefs.getString(shelf.name,"")?.substringAfter('|') } ?: default)
    }
    fun preferences() {
        prefs.edit().putString(shelf.name,filter.name+"|"+sort.name).apply()
        nav.grid.requestScrollToItem(0)
    }
    val filmIds=movies.byId
    val showIds=shows.byId
    val lookup by produceState<LibraryLookup?>(null,HomeInputKey(filmIds),HomeInputKey(showIds)) {
        value=withContext(Dispatchers.Default) { LibraryLookup(filmIds,showIds) }
    }
    val current=lookup
    val watched=Library.watchedMovies
    val snapshots by produceState<Map<LibraryShelf,List<LibraryEntry>>>(emptyMap(),current,watch,live,
        Library.progressRevision.intValue,Library.historyRevision.intValue,watched,nav.revision,LibraryFavourites.revision.intValue,CloudSync.applied) {
        if(current!=null) value=withContext(Dispatchers.Default) {
            val history=Library.recent()
            val legacyNames=ctx.getSharedPreferences("favourites",0).getStringSet("names",emptySet()).orEmpty()
            val favourites=LibraryFavourites.snapshot(ctx)
            val legacy=(history.filter { it.type!="live" }+current.legacyFavourites(legacyNames))
                .filter { item -> favourites.includesLegacy(item,current.resolve(item)?.listings.orEmpty().map { it.channel }) }
            projectLibrary(current,watch,Library.progress(),history,favourites.saved+legacy,live.favourites,
                visibleHistory(live.recent,live.recentKeys,Library.hiddenRecentLive()),liveKey,Library::isWatched)
        }
    }
    val candidates=snapshots[shelf].orEmpty()
    val rows by produceState(candidates,HomeInputKey(candidates),filter,sort) {
        value=withContext(Dispatchers.Default) {
            librarySort(candidates.filter {
                filter==SearchKind.All || filter==SearchKind.Live && it.item.type=="live" ||
                    filter==SearchKind.Movie && libraryKind(it.item)=="movie" ||
                    filter==SearchKind.Show && libraryKind(it.item)=="series"
            },sort)
        }
    }
    val focussed=remember { FocusRequester() }
    val selector=remember { FocusRequester() }
    val restoreIndex=if(nav.restore==null) -1 else rows.indexOfFirst { it.key==nav.restore }
        .let { if(it>=0) it else nav.fallback.coerceAtMost(rows.lastIndex) }
    LaunchedEffect(nav.restore,shelf,HomeInputKey(rows)) {
        if(tv && shelf!=LibraryShelf.Overview && nav.restore!=null) {
            if(restoreIndex>=0) withTimeoutOrNull(1000) {
                snapshotFlow { nav.grid.layoutInfo.totalItemsCount>restoreIndex }.first { it }
                if(nav.grid.layoutInfo.visibleItemsInfo.none { it.index==restoreIndex }) nav.grid.scrollToItem(restoreIndex)
                withFrameNanos { }
                runCatching { focussed.requestFocus() }
            } else { withFrameNanos { };runCatching { selector.requestFocus() } }
            nav.restore=null
        }
    }
    var actions by remember { mutableStateOf<Pair<LibraryShelf,LibraryEntry>?>(null) }
    var confirm by remember { mutableStateOf(false) }
    fun openEntry(entry:LibraryEntry) {
        nav.restore=entry.key
        val row=entry.row
        if(row==null) openLive(entry.item)
        else open(TitleDetails(row.group,row.selected,row.metadataOnly).also {
            it.episode=row.episode
            it.season=row.episode?.season
        })
    }
    BackHandler(shelf!=LibraryShelf.Overview) { nav.show(LibraryShelf.Overview) }
    Text("My Library",style=MaterialTheme.typography.headlineSmall)
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)) {
        LibraryShelf.entries.forEach { value ->
            SettingsChip(value==shelf,{nav.show(value)}) { Text(value.label) }
        }
    }
    @Composable fun Item(entry:LibraryEntry,section:LibraryShelf,modifier:Modifier=Modifier,wide:Boolean=false) {
        val held={ actions=section to entry;confirm=false }
        var focused by remember(entry.key) { mutableStateOf(false) }
        Column(modifier.onFocusChanged { focused=it.isFocused }
            .compactTvFocus(focused,selected=false,quiet=true)
            .selectWithHold({openEntry(entry)},"Library actions",held).padding(3.dp)) {
            val row=entry.row
            val art=if(wide) row?.selected?.meta?.background.orEmpty().ifBlank { row?.card?.logo ?: entry.item.logo }
                else row?.card?.logo ?: entry.item.logo
            HomeCardArtwork(art,Modifier.fillMaxWidth().aspectRatio(if(wide) 16f/9 else 2f/3),
                if(row==null) androidx.compose.ui.layout.ContentScale.Fit else androidx.compose.ui.layout.ContentScale.Crop)
            val p=row?.progress
            if(p!=null && p.dur>0 && section==LibraryShelf.Continue) {
                LinearProgressIndicator(progress={ (p.pos.toFloat()/p.dur).coerceIn(0f,1f) },Modifier.fillMaxWidth().height(2.dp))
            }
            Text(entry.label,style=MaterialTheme.typography.labelLarge,maxLines=1,overflow=TextOverflow.Ellipsis)
            val subtitle=entry.subtitle.ifBlank { row?.card?.releaseYear.orEmpty() }
            if(subtitle.isNotBlank()) Text(subtitle,style=MaterialTheme.typography.labelSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
    }
    if(shelf==LibraryShelf.Overview) {
        androidx.compose.foundation.lazy.LazyColumn(state=nav.overview,modifier=Modifier.weight(1f)) {
            val recent=snapshots[LibraryShelf.Continue].orEmpty().firstOrNull()
            if(recent!=null) item("resume") {
                CatalogueBanner(recent.row!!.title,extra=recent.subtitle) {
                    DetailCommand({openEntry(recent)}) { Text("Open details") }
                }
            }
            LibraryShelf.entries.filter { it!=LibraryShelf.Overview }.forEach { section ->
                item(section.name) {
                    Row {
                        Text(section.label,Modifier.weight(1f).padding(vertical=6.dp),style=MaterialTheme.typography.titleMedium)
                        TextButton({nav.show(section)}) { Text("See all") }
                    }
                    val content=snapshots[section].orEmpty()
                    if(content.isEmpty()) Text("Nothing here yet.",style=MaterialTheme.typography.bodySmall)
                    else LazyRow(horizontalArrangement=Arrangement.spacedBy(6.dp),contentPadding=PaddingValues(3.dp)) {
                        items(content.take(12),key={it.key}) { entry ->
                            val wide=section!=LibraryShelf.Watch
                            val returning=tv && entry.key==nav.restore
                            val requester=remember { FocusRequester() }
                            if(returning) LaunchedEffect(entry.key) {
                                withFrameNanos { };runCatching { requester.requestFocus() };nav.restore=null
                            }
                            Item(entry,section,Modifier.width(if(wide) 146.dp else 95.dp)
                                .then(if(returning) Modifier.focusRequester(requester) else Modifier),wide)
                        }
                    }
                }
            }
        }
    } else {
        var sortOpen by remember(shelf) { mutableStateOf(false) }
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)) {
            modes.forEach { kind ->
                BrowseChip(kind==filter,{filter=kind;preferences()},
                    modifier=if(kind==SearchKind.All) Modifier.focusRequester(selector) else Modifier) { Text(kind.label) }
            }
            if(shelf!=LibraryShelf.Next) {
                Box {
                    TextButton({sortOpen=true}) { Text("Sort · ${sort.label}") }
                    DropdownMenu(sortOpen,{sortOpen=false}) {
                        (listOf(default,LibrarySort.Title)+if(filter!=SearchKind.Live) listOf(LibrarySort.Year,LibrarySort.Rating) else emptyList())
                            .forEach { order -> DropdownMenuItem({Text(order.label)},{sort=order;sortOpen=false;preferences()}) }
                    }
                }
            }
        }
        if(rows.isEmpty()) Text("No matching items in ${shelf.label}.",style=MaterialTheme.typography.bodyMedium)
        val wide=shelf!=LibraryShelf.Watch
        LazyVerticalGrid(GridCells.Adaptive(if(wide) 150.dp else Theme.posterWidth.dp),state=nav.grid,
            modifier=Modifier.weight(1f),horizontalArrangement=Arrangement.spacedBy(6.dp),
            verticalArrangement=Arrangement.spacedBy(7.dp),contentPadding=PaddingValues(3.dp)) {
            itemsIndexed(rows,key={_,entry->entry.key}) { i,entry ->
                Item(entry,shelf,Modifier
                    .then(if(i==restoreIndex) Modifier.focusRequester(focussed) else Modifier)
                    .onFocusChanged { if(it.isFocused) nav.fallback=i },wide)
            }
        }
    }
    actions?.let { (section,entry) ->
        val row=entry.row
        val aliases=row?.group?.listings.orEmpty().map { it.channel }
        val item=row?.card?.let { card ->
            if(row.episode==null) card.copy(catalogueAliases=listingKeys(row.group))
            else entry.item.copy(imdbId=card.imdbId,tmdbId=card.tmdbId)
        } ?: entry.item
        val playable=entry.item
        val watchedNow=Library.isWatched(item) || row?.progress?.let { it.dur>0 && it.pos>=it.dur*.95 }==true ||
            entry.subtitle.endsWith("Watched")
        fun finish() {
            nav.restore=entry.key;actions=null;confirm=false;nav.revision++;changed()
        }
        AlertDialog(onDismissRequest={actions=null;confirm=false},
            title={Text(if(confirm) "Reset progress?" else entry.label)},
            text={
                if(confirm) Text("Clear the saved position for this ${if(row?.episode==null) "title" else "episode"}.")
                else Column {
                    if(section==LibraryShelf.Watch) TextButton({ Library.setWatch(item,false,aliases);finish() }) { Text("Remove from Watchlist") }
                    if(section==LibraryShelf.Continue) TextButton({ Library.hideFromContinue(playable);finish() }) { Text("Remove from Continue Watching") }
                    if(row!=null && (libraryKind(item)=="movie" || row.episode!=null) && section!=LibraryShelf.Next) {
                        TextButton({Library.markLibraryWatched(item,!watchedNow,if(row.episode==null) aliases else listOf(playable));finish()}) {
                            Text(if(watchedNow) "Mark unwatched" else "Mark watched")
                        }
                    }
                    if(section==LibraryShelf.Continue || row?.progress!=null) TextButton({confirm=true}) { Text("Reset progress") }
                    val favourite=snapshots[LibraryShelf.Favourites].orEmpty().any { it.key==entry.key || row!=null && it.row?.id==row.id }
                    TextButton({
                        if(row==null) toggleLive(item)
                        else LibraryFavourites.toggle(ctx,row.card.copy(catalogueAliases=listingKeys(row.group)),aliases+row.origin)
                        finish()
                    }) { Text(if(favourite) "Remove from Favourites" else "Add to Favourites") }
                }
            },confirmButton={ TextButton({
                if(confirm) { Library.resetProgress(listOf(playable));finish() } else actions=null
            }) { Text(if(confirm) "Reset progress" else "Close") } },
            dismissButton={ if(confirm) TextButton({ confirm=false }) { Text("Cancel") } })
    }
}
