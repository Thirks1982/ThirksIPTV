package com.thirks.iptv

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.google.gson.Gson

internal data class HomePin(val id:String,val kind:String,val label:String)
internal fun homeGroupPin(kind:String,group:String) =
    HomePin("pin:"+streamKey("group:$kind:$group"),kind,
        (when(kind){"movie"->"Movies";"series"->"TV shows";else->"Live TV"})+" · "+group.ifBlank{"Uncategorised"})
internal fun homeCataloguePin(cat:StCat)=
    HomePin("pin:"+streamKey("addon:${cat.addonUrl}:${cat.type}:${cat.id}"),"addon","${cat.addon} · ${cat.name}")

internal fun pinHome(context:Context,pin:HomePin) {
    val layout=HomeLayout.load(context)
    if(layout.pins.none { it.id==pin.id }) layout.copy(pins=layout.pins+pin,slotOrder=layout.slots+pin.id).save(context)
}

internal fun isHomeMovie(channel: Channel): Boolean = when (channel.type) {
    "movie" -> true
    "stremio" -> channel.group == "movie"
    "addon" -> channel.streamId.startsWith("movie:")
    else -> false
}

internal fun hideWatchedHomeMovie(channel: Channel, watched: Set<String>): Boolean {
    if (watched.isEmpty() || !isHomeMovie(channel)) return false
    val key = Library.movieKey(channel)
    if (key in watched) return true
    val year = channel.releaseYear?.takeIf { it.length == 4 && it.all(Char::isDigit) }
    return year != null && key.endsWith("|") && key + year in watched
}

internal data class HomeSources(
    val movies:List<Channel>,val shows:List<Channel>,val live:List<Channel>,
    val catalogues:Map<StCat,CataloguePage?>
) {
    private fun groups(kind:String,rows:List<Channel>)=rows.asSequence().map{it.group}.distinct()
        .map{homeGroupPin(kind,it)}.toList()
    fun choices()=(groups("movie",movies)+groups("series",shows)+groups("live",live)+
        catalogues.keys.map(::homeCataloguePin)).distinctBy{it.id}.sortedBy{it.label.lowercase()}
    fun carouselChoices(): List<HomePin> =
        (catalogues.keys.filter { it.type == "movie" }.map(::homeCataloguePin) + groups("movie", movies))
            .distinctBy { it.id }.sortedBy { it.label.lowercase() }

    // An absent page is still loading, even if its manifest is already installed.
    fun pinUpdate(pin: HomePin, watched: Set<String>, catalogueLoading: Boolean): HomeRowUpdate<Channel> {
        if (pin.kind == "addon") {
            val cat = catalogue(pin) ?: return HomeRowUpdate(HomeRowStatus.InitialLoading)
            val page = catalogues[cat] ?: return HomeRowUpdate(HomeRowStatus.InitialLoading)
            val items = cards(pin, watched)
            if (page.failed) return HomeRowUpdate(HomeRowStatus.Failed, items.takeIf { it.isNotEmpty() })
            return HomeRowUpdate.ready(items)
        }
        val items = cards(pin, watched)
        return if (items.isEmpty() && catalogueLoading) HomeRowUpdate(HomeRowStatus.InitialLoading)
        else HomeRowUpdate.ready(items)
    }

    fun featuredMovies(source: String, watched: Set<String>): List<Channel> =
        featuredUpdate(source, watched, false).items.orEmpty()

    private fun featuredCatalogue(source: String): StCat? {
        val movieCatalogues = catalogues.keys.filter { it.type == "movie" }
        return if (source.isNotEmpty()) movieCatalogues.firstOrNull { homeCataloguePin(it).id == source }
        else movieCatalogues.sortedBy { if (it.addonUrl == Stremio.CINEMETA) 0 else 1 }
            .firstOrNull { it.name.contains("featured", ignoreCase = true) ||
                it.addonUrl == Stremio.CINEMETA && it.id == "top" }
    }

    // Channel.logo is the poster. Resolve artwork against the current page even for restored lineups.
    fun featuredBackground(source: String, movie: Channel): String {
        if (movie.type != "stremio" || movie.streamId.isBlank()) return ""
        val cat = featuredCatalogue(source) ?: return ""
        return catalogues[cat]?.titles?.firstOrNull { it.id == movie.streamId }
            ?.background?.takeIf { it.startsWith("https://") && it != movie.logo }.orEmpty()
    }

    fun featuredUpdate(source: String, watched: Set<String>, catalogueLoading: Boolean): HomeRowUpdate<Channel> {
        val cat = featuredCatalogue(source)
        if (cat != null) return pinUpdate(homeCataloguePin(cat), watched, catalogueLoading)
        val groupPin = HomePin(source, "movie", "")
        return if (source.isNotEmpty() && group(groupPin) != null) pinUpdate(groupPin, watched, catalogueLoading)
        else HomeRowUpdate(if (catalogueLoading) HomeRowStatus.InitialLoading else HomeRowStatus.Failed)
    }

    fun pinInputKey(pin: HomePin): Any = when (pin.kind) {
        "addon" -> HomeInputKey(catalogues)
        "movie" -> HomeInputKey(movies)
        "series" -> HomeInputKey(shows)
        "live" -> HomeInputKey(live)
        else -> pin.kind
    }

    fun catalogue(pin:HomePin)=catalogues.keys.firstOrNull { homeCataloguePin(it).id==pin.id }
    fun group(pin:HomePin):String?=when(pin.kind){"movie"->movies;"series"->shows;"live"->live;else->emptyList()}.asSequence().map{it.group}.distinct().firstOrNull{homeGroupPin(pin.kind,it).id==pin.id}
    fun cards(pin:HomePin, watched: Set<String> = emptySet()):List<Channel> {
        if(pin.kind=="addon") return catalogues.entries.firstOrNull { homeCataloguePin(it.key).id==pin.id }
            ?.value?.titles.orEmpty().asSequence().map(::stremioChannel).filterNot { hideWatchedHomeMovie(it, watched) }.distinctBy(Library::id).take(60).toList()
        val source=when(pin.kind){"movie"->movies;"series"->shows;"live"->live;else->emptyList()}
        val group=group(pin) ?: return emptyList()
        return source.asSequence().filter{it.group==group}.filterNot { hideWatchedHomeMovie(it, watched) }.distinctBy(Library::id).take(60).toList()
    }
}

// Keep only a bounded list of stable title keys and a public artwork URL.
// No playback URLs, provider credentials or obsolete stream objects are persisted.
internal object FeaturedLineup {
    private data class Entry(val key:String,val label:String,val art:String)
    private val gson=Gson()
    private fun prefs(ctx:Context)=ctx.getSharedPreferences("home_featured_lineup",Context.MODE_PRIVATE)
    private fun key(c:Channel)=Library.id(c).let { id -> "${id.hashCode()}:${streamKey(id)}" }
    private fun scope(mode: HomeCarousel, source: String): String {
        val profile = "${Store.state.xtream}:${Store.state.playlistUrl}:${Store.state.active}:${Ratings.tmdbKey}"
        return streamKey(if (mode == HomeCarousel.Automatic) profile else "$profile:${mode.name}:$source")
    }
    private fun entriesKey(mode: HomeCarousel) = if (mode == HomeCarousel.Automatic) "entries" else "entries.${mode.name}"
    private fun scopeKey(mode: HomeCarousel) = if (mode == HomeCarousel.Automatic) "scope" else "scope.${mode.name}"
    fun save(ctx:Context, mode: HomeCarousel, source: String, items:List<Triple<Channel,String,String>>) {
        if(items.isEmpty())return
        val entries=items.take(8).map{(c,label,art)->Entry(key(c),label,art.takeIf{it.startsWith("https://image.tmdb.org/t/p/")}.orEmpty())}
        prefs(ctx).edit().putString(scopeKey(mode),scope(mode, source)).putString(entriesKey(mode),gson.toJson(entries)).apply()
    }
    fun restore(ctx:Context,mode: HomeCarousel,source: String,movies:List<Channel>,watched:Set<String>):List<Triple<Channel,String,String>> {
        if(prefs(ctx).getString(scopeKey(mode),null)!=scope(mode, source) || movies.isEmpty())return emptyList()
        val entries=runCatching{gson.fromJson(prefs(ctx).getString(entriesKey(mode),"[]"),Array<Entry>::class.java).orEmpty().take(8)}.getOrDefault(emptyList())
        // Resolve saved identities against the current library before enabling any actions.
        val wanted=entries.mapTo(HashSet()){it.key}
        val hashes=wanted.mapNotNullTo(HashSet()){it.substringBefore(':').toIntOrNull()}
        val found=HashMap<String,Channel>()
        for(c in movies) {
            if(Library.id(c).hashCode() !in hashes) continue
            val k=key(c)
            if(k in wanted && !hideWatchedHomeMovie(c, watched)) found.putIfAbsent(k,c)
            if(found.size==wanted.size)break
        }
        return entries.mapNotNull{entry->found[entry.key]?.let{Triple(it,entry.label,entry.art)}}
    }
}

@Composable
internal fun rememberHomeSources(
    movies: List<Channel>, shows: List<Channel>, live: List<Channel>,
    movieState: CatalogueState, seriesState: CatalogueState
): HomeSources {
    // SnapshotStateMap.toMap() shares immutable storage until the next mutation.
    val moviePages = movieState.pages.toMap()
    val seriesPages = seriesState.pages.toMap()
    val movieCats = movieState.manifests.toMap()
    val seriesCats = seriesState.manifests.toMap()
    val catalogues = remember(HomeInputKey(moviePages), HomeInputKey(seriesPages), HomeInputKey(movieCats), HomeInputKey(seriesCats)) {
        val cats = (movieCats.values.flatten() + seriesCats.values.flatten()).distinct()
        cats.associateWith { seriesPages[it] ?: moviePages[it] }
    }
    return remember(HomeInputKey(movies), HomeInputKey(shows), HomeInputKey(live), HomeInputKey(catalogues)) {
        HomeSources(movies, shows, live, catalogues)
    }
}
