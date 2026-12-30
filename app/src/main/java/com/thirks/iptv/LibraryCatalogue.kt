package com.thirks.iptv

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class LibraryCard(val group:TitleGroup,val metadataOnly:Boolean,val episode:EpisodeNumber?) {
    val selected=group.listings.first()
    val card=group.card(selected)
    val id=watchTitleKey(card)
    val title=TvTitle(card,selected.meta?.background.orEmpty(),selected.identity.type=="series")
}

internal fun libraryCards(watch:List<Channel>,history:List<WatchProgress>,movies:Map<String,TitleGroup>,
    shows:Map<String,TitleGroup>):List<LibraryCard> {
    val results=linkedMapOf<String,LibraryCard>()
    val continuing=history.filter { it.showOnHome() && it.pos>0 }.map { it.item }
    for(item in continuing+watch) {
        val key=watchTitleKey(item)
        val match=movies[key] ?: shows[key]
        if(match==null && item.type!="stremio") continue
        val group=match ?: groupTitles(listOf(homeListing(item))).single()
        val episode=when(item.type) {
            "episode" -> episodeNumber(item.name)
            "addon" -> item.catalogueEpisode?.let(::episodeNumber)
            else -> null
        }
        val row=LibraryCard(group,match==null,episode)
        val identity=row.selected.identity
        val canonical=identity.tmdb?.let { "${identity.type}/$it" } ?: identity.imdb ?: row.id
        results.putIfAbsent(canonical,row)
    }
    return results.values.toList()
}

@Composable internal fun ColumnScope.LibraryCatalogue(browse:TvBrowseState,watch:List<Channel>,movies:CatalogueState,
    shows:CatalogueState,open:(TitleDetails)->Unit) {
    val filmIds=movies.byId
    val showIds=shows.byId
    val cards by produceState<List<LibraryCard>?>(null,HomeInputKey(filmIds),HomeInputKey(showIds),watch,Library.progressRevision.intValue) {
        value=withContext(Dispatchers.Default) { libraryCards(watch,Library.continuing(),filmIds,showIds) }
    }
    Text("My Library · Continue Watching and Watchlist")
    val rows=cards ?: return
    if(rows.isEmpty()) { Text("No saved or unfinished titles available.");return }
    fun select(row:LibraryCard) {
        open(TitleDetails(row.group,row.selected,row.metadataOnly).also { it.episode=row.episode })
    }
    if(compactHomeTv()) TvPosterGrid(browse,rows,{ rows[it].id },{ rows[it].title }) { select(rows[it]) }
    else {
        val first by remember(browse) { derivedStateOf { browse.grid.firstVisibleItemIndex } }
        rows.getOrNull(first)?.let { CatalogueBanner(it.title) }
        LazyVerticalGrid(GridCells.Adaptive(Theme.posterWidth.dp),state=browse.grid,modifier=Modifier.weight(1f)) {
            items(rows,key={ it.id }) { row -> MediaCard(row.card,true) { select(row) } }
        }
    }
}
