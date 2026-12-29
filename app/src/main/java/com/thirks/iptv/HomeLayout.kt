package com.thirks.iptv

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal enum class HomeRow(val label: String) {
    Featured("Featured carousel"),
    Continue("Continue Watching"),
    RecentLive("Recently watched channels"),
    Sport("Featured Sport"),
    Teams("My Teams"),
    Ufc("Upcoming UFC"),
    Watchlist("Watchlist"),
    NewMovies("New Movies"),
    NewShows("New TV Shows"),
    Returning("Returning TV Shows"),
    ComingSoon("Coming Soon"),
    NewEpisodes("New Episodes"),
    TrendingMovies("Trending movies"),
    TrendingShows("Trending TV shows"),
    AddedMovies("Recently added movies"),
    AddedShows("Recently added TV shows"),
    RecentMovies("Recently watched movies"),
    RecentShows("Recently watched TV shows & add-ons"),
    Movies("Movies"),
    Shows("TV shows"),
    FavouriteLive("Favourite Channels"),
    FootballVideos("Latest Football Highlights"),
    TeamVideos("My Teams Videos"),
    FightVideos("UFC & Boxing Highlights"),
    FightPreviews("Upcoming Fight Previews"),
    MovieTrailers("New Movie Trailers"),
    TvTrailers("New TV Trailers")
}

private val homeRowsById = HomeRow.entries.associateBy { it.name }

private fun homeSlotVisible(id: String, hidden: Set<HomeRow>, hiddenPins: Set<String>): Boolean {
    val row = homeRowsById[id]
    return if (row != null) row !in hidden else id !in hiddenPins
}

internal enum class HomeCarousel(val label: String) {
    Automatic("Automatic"),
    Trending("Trending movies"),
    Featured("Featured movies"),
    Recent("Recently added");

    companion object {
        fun fromPreference(value: String?) = entries.firstOrNull { it.name == value } ?: Automatic
    }
}

internal data class HomeLayout(
    val position: String = "Below featured",
    val competitions: Set<String> = emptySet(),
    val order: List<HomeRow> = HomeRow.entries.toList(),
    val hidden: Set<HomeRow> = emptySet(),
    val selectionCustom: Boolean = false,
    val defaultSize: HomeSize = HomeSize.Standard,
    val sizes: Map<String, HomeSize> = emptyMap(),
    val pins: List<HomePin> = emptyList(),
    val slotOrder: List<String> = emptyList(),
    val hiddenPins: Set<String> = emptySet(),
    val carousel: HomeCarousel = HomeCarousel.Automatic,
    val carouselCatalogue: String = "",
    val featuredFightsEnabled: Boolean = true
) {
    val slots: List<String> get() {
        val all = order.map { it.name } + pins.map { it.id }
        return (slotOrder.filter { it in all } + all).distinct()
    }
    fun sizeFor(id: String) = sizes[id] ?: defaultSize
    fun heading(slug: String, label: String?) = when (slug) {
        "selected" -> "Fixtures"
        "mine" -> "My teams"
        "live" -> "Live now"
        "ufc" -> "UFC fight cards"
        else -> label?.let { "$it fixtures" } ?: "Fixtures"
    }

    fun includes(slug: String) = (!selectionCustom && competitions.isEmpty()) || slug in competitions
    fun visible(row: HomeRow) = homeSlotVisible(row.name, hidden, hiddenPins)

    fun displaySlots(rowsWithContent: Set<HomeRow>): List<String> = slots.filter { id ->
        val row = homeRowsById[id]
        homeSlotVisible(id, hidden, hiddenPins) && (row == null || row in rowsWithContent)
    }

    fun save(ctx: Context) {
        ctx.getSharedPreferences("home_football", 0).edit()
            .putString("rows", order.joinToString(",") { it.name })
            .putStringSet("hidden_rows", hidden.map { it.name }.toSet())
            .putStringSet("competitions", competitions)
            .putBoolean("competition_selection_custom", true)
            .putString("default_size",defaultSize.name)
            .putStringSet("row_sizes",sizes.map { "${it.key}=${it.value.name}" }.toSet())
            .putString("pinned_rows",com.google.gson.Gson().toJson(pins))
            .putString("slot_order",slots.joinToString(","))
            .putStringSet("hidden_pins",hiddenPins)
            .putString("carousel_source", carousel.name)
            .putString("carousel_catalogue", carouselCatalogue)
            .putBoolean(FEATURED_FIGHTS_ENABLED, featuredFightsEnabled)
            .apply()
    }

    companion object {
        const val FEATURED_FIGHTS_ENABLED = "featured_fights_enabled"

        fun load(ctx: Context): HomeLayout {
            val prefs = ctx.getSharedPreferences("home_football", 0)
            return fromPreferences(
                prefs.getString("position", null),
                SportsCompetitionPrefs.selected(ctx),
                prefs.getString("rows", null),
                prefs.getStringSet("hidden_rows", emptySet()).orEmpty(),
                cinematicDefault = isTelevision(ctx) && !prefs.contains("slot_order")
            ).copy(selectionCustom = true,
                defaultSize = HomeSize.entries.firstOrNull { it.name == prefs.getString("default_size",null) } ?: HomeSize.Standard,
                sizes = prefs.getStringSet("row_sizes",emptySet()).orEmpty().mapNotNull { entry ->
                    HomeSize.entries.firstOrNull { it.name == entry.substringAfter('=') }?.let { entry.substringBefore('=') to it }
                }.toMap(),
                pins = runCatching { com.google.gson.Gson().fromJson(prefs.getString("pinned_rows","[]"),Array<HomePin>::class.java).orEmpty().toList() }.getOrDefault(emptyList()),
                slotOrder = prefs.getString("slot_order","").orEmpty().split(',').filter { it.isNotBlank() },
                hiddenPins = prefs.getStringSet("hidden_pins",emptySet()).orEmpty(),
                carousel = HomeCarousel.fromPreference(prefs.getString("carousel_source", null)),
                carouselCatalogue = prefs.getString("carousel_catalogue", "").orEmpty(),
                featuredFightsEnabled = prefs.getBoolean(FEATURED_FIGHTS_ENABLED, true)
            )
        }

        internal fun fromPreferences(position: String?, competitions: Set<String>, rows: String?, hidden: Set<String>, cinematicDefault: Boolean = false): HomeLayout {
            val defaults = HomeRow.entries.toList()
            val sports = listOf(HomeRow.Sport, HomeRow.Teams, HomeRow.Ufc)
            val withoutSports = defaults - sports.toSet()
            val legacyOrder = when (position) {
                null -> if (cinematicDefault && rows == null)
                    listOf(HomeRow.Featured, HomeRow.Sport) + (defaults - HomeRow.Featured - HomeRow.Sport)
                else defaults
                "Top" -> sports + withoutSports
                "Below featured" -> withoutSports.take(1) + sports + withoutSports.drop(1)
                "Below Continue watching" -> withoutSports.take(2) + sports + withoutSports.drop(2)
                "Bottom" -> withoutSports + sports
                else -> defaults
            }
            val order = rows?.split(',')?.mapNotNull { id -> defaults.firstOrNull { it.name == id } }
                ?.let { saved ->
                    val migrated = saved.distinct().toMutableList()
                    if (HomeRow.Sport !in migrated) {
                        val last = migrated.indexOfLast { it in sports }
                        if (last >= 0) migrated.add(last+1,HomeRow.Sport)
                    }
                    (migrated + defaults).distinct()
                } ?: legacyOrder
            val hiddenRows = defaults.filter { row ->
                row.name in hidden ||
                    (rows == null && position == "Hidden" && row in sports) ||
                    (row == HomeRow.Sport && rows?.split(',')?.contains(row.name) != true &&
                        "Teams" in hidden && "Ufc" in hidden)
            }.toSet()
            return HomeLayout(position ?: "Below featured", competitions, order, hiddenRows + if (rows?.split(',')?.contains(HomeRow.FavouriteLive.name) == true) emptySet() else setOf(HomeRow.FavouriteLive))
        }
    }
}

@Composable
internal fun CustomiseHome(
    layout: HomeLayout, choicesForPins: List<HomePin>, carouselChoices: List<HomePin>,
    close: () -> Unit, save: (HomeLayout) -> Unit
) {
    val ctx = LocalContext.current
    var order by remember { mutableStateOf(layout.slots) }
    var pins by remember { mutableStateOf(layout.pins) }
    var hiddenPins by remember { mutableStateOf(layout.hiddenPins) }
    var defaultSize by remember { mutableStateOf(layout.defaultSize) }
    var sizes by remember { mutableStateOf(layout.sizes) }
    var adding by remember { mutableStateOf(false) }
    var choosingCarousel by remember { mutableStateOf(false) }
    var featuredFightsEnabled by remember { mutableStateOf(layout.featuredFightsEnabled) }
    var carousel by remember { mutableStateOf(layout.carousel) }
    var carouselCatalogue by remember { mutableStateOf(layout.carouselCatalogue) }
    var previewId by remember { mutableStateOf(HomeRow.Featured.name) }
    var renaming by remember { mutableStateOf<HomePin?>(null) }
    var renameText by remember { mutableStateOf("") }
    var hidden by remember { mutableStateOf(layout.hidden) }
    var selected by remember { mutableStateOf(layout.competitions) }
    var catalogue by remember { mutableStateOf(Sports.catalogue) }
    var manageCompetitions by remember { mutableStateOf(false) }
    val showFootball = HomeRow.Teams !in hidden || HomeRow.Sport !in hidden
    LaunchedEffect(showFootball) {
        if (showFootball) {
            catalogue = withContext(Dispatchers.IO) { Sports.cachedCatalogue(ctx) }
            catalogue = withContext(Dispatchers.IO) { Sports.loadCatalogue(ctx) }
        }
    }
    val choices = remember(catalogue) {
        val seen = ctx.getSharedPreferences("home_football", 0).all.filterKeys { it.startsWith("seen:") }
            .mapKeys { it.key.removePrefix("seen:") }.mapValues { it.value.toString() }
        catalogue + (seen - catalogue.keys).toList().sortedBy { it.second }.toMap()
    }

    fun move(row: String, offset: Int) {
        val from = order.indexOf(row)
        val to = from + offset
        if (to in order.indices) order = order.toMutableList().apply {
            removeAt(from)
            add(to, row)
        }
    }

    if (manageCompetitions) ManageSportsCompetitions(choices, selected, { manageCompetitions = false }, { selected = it }, persist = false)
    if (choosingCarousel) {
        AlertDialog(
            onDismissRequest = { choosingCarousel = false },
            title = { Text("Featured movies source") },
            text = {
                LazyColumn(Modifier.heightIn(max = 340.dp)) {
                    item("automatic") {
                        BrowseChip(carouselCatalogue.isBlank(), {
                            carouselCatalogue = ""
                            choosingCarousel = false
                        }) { Text("Use a featured catalogue automatically") }
                    }
                    items(carouselChoices, key = { it.id }) { source ->
                        BrowseChip(carouselCatalogue == source.id, {
                            carouselCatalogue = source.id
                            choosingCarousel = false
                        }) { Text(source.label) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choosingCarousel = false }) { Text("Close") } }
        )
    }
    if (adding) {
        var query by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest={adding=false},title={Text("Add catalogue or group")},
            text={ Column {
                SettingsButton(onClick={ showTvEditor(ctx,query,"Filter catalogues and groups",false,false) { query=it } }) { Text(query.ifBlank { "Filter list" }) }
                LazyColumn(Modifier.heightIn(max=340.dp)) {
                    items(choicesForPins.filter { c -> pins.none { it.id==c.id } && c.label.contains(query,true) },key={it.id}) { pin ->
                        SettingsButton(onClick={pins=pins+pin;order=order+pin.id;adding=false}) { Text(pin.label) }
                    }
                }
                if(choicesForPins.none { c -> pins.none { it.id==c.id } && c.label.contains(query,true) }) Text("No matching available groups or catalogues")
            } },confirmButton={TextButton(onClick={adding=false}){Text("Close")}})
    }
    renaming?.let { pin ->
        AlertDialog(onDismissRequest={renaming=null},title={Text("Rename row")},
            text={SettingsButton(onClick={showTvEditor(ctx,renameText,"Row name",false,false){renameText=it.take(100)}}){Text(renameText)}},
            confirmButton={TextButton(onClick={pins=pins.map { if(it.id==pin.id) it.copy(label=renameText.trim().ifBlank { pin.label }) else it };renaming=null}) { Text("Save") }},
            dismissButton={TextButton(onClick={renaming=null}){Text("Cancel")}})
    }
    AlertDialog(
        onDismissRequest = close,
        modifier = Modifier.widthIn(max = 900.dp).fillMaxWidth(0.94f),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = { Text("Customise Home") },
        text = {
            BoxWithConstraints {
                val singleLine = maxWidth >= 560.dp
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 430.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item("carousel-source") {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Featured carousel source", style = MaterialTheme.typography.titleSmall)
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                HomeCarousel.entries.forEach { option ->
                                    BrowseChip(carousel == option, { carousel = option }) { Text(option.label) }
                                }
                            }
                            if (carousel == HomeCarousel.Featured) {
                                val label = carouselChoices.firstOrNull { it.id == carouselCatalogue }?.label
                                    ?: if (carouselCatalogue.isBlank()) "Automatic featured catalogue" else "Saved source unavailable"
                                SettingsButton(onClick = { choosingCarousel = true }) { Text(label) }
                            }
                            if (carousel == HomeCarousel.Trending) {
                                Text("Matches this week’s TMDB trends to movies in your library.", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    item("featured-fights") {
                        BrowseChip(selected = featuredFightsEnabled, onClick = {
                            featuredFightsEnabled = !featuredFightsEnabled
                        }) {
                            Text(if (featuredFightsEnabled) "Featured fights on" else "Featured fights off")
                        }
                    }
                    item("default-size") {
                        Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
                            Text("Default card size")
                            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            HomeSize.entries.forEach { size -> CompactTvControl(onClick={defaultSize=size},selected=defaultSize==size){Text(size.label)} }
                            }
                        }
                    }
                    item("size-preview") {
                        val size=sizes[previewId] ?: defaultSize
                        val landscape=previewId in listOf(HomeRow.Featured.name,HomeRow.Continue.name,HomeRow.RecentLive.name,HomeRow.FavouriteLive.name,HomeRow.Sport.name,HomeRow.Teams.name,HomeRow.Ufc.name) || pins.any{it.id==previewId && it.kind=="live"}
                        Text("Size preview · "+(HomeRow.entries.firstOrNull{it.name==previewId}?.label ?: pins.firstOrNull{it.id==previewId}?.label ?: "Home"),style=MaterialTheme.typography.labelSmall)
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                            repeat(3) {
                                Box(Modifier.width((if(landscape) 170.dp else 96.dp)*size.scale).height((if(landscape) 24.dp else 36.dp)*size.scale).compactTvFocus(false,control=true))
                            }
                        }
                    }
                    item("add-pin") {
                        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            CompactTvControl(onClick={adding=true}){Text("+ Add catalogue or group")}
                            CompactTvControl(onClick={
                                defaultSize=HomeSize.Standard;sizes=emptyMap()
                                order=HomeRow.entries.map{it.name}+pins.map{it.id}
                                hidden=setOf(HomeRow.FavouriteLive);hiddenPins=emptySet()
                                featuredFightsEnabled = true
                            }){Text("Reset layout")}
                        }
                    }
                    items(order, key = { it }) { id ->
                        val row=HomeRow.entries.firstOrNull { it.name==id }
                        val pin=pins.firstOrNull { it.id==id }
                        val isHidden = !homeSlotVisible(id, hidden, hiddenPins)
                        val options=listOf<HomeSize?>(null)+HomeSize.entries
                        val current=options.indexOf(sizes[id]).coerceAtLeast(0)
                        fun resize(delta:Int) {
                            previewId=id
                            val value=options[(current+delta+options.size)%options.size]
                            sizes=if(value==null) sizes-id else sizes+(id to value)
                        }
                        val controls: @Composable () -> Unit = {
                            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                CompactTvControl(onClick={resize(-1)}) { Text("‹") }
                                Text(sizes[id]?.label ?: "Default",Modifier.width(52.dp),style=MaterialTheme.typography.labelMedium)
                                CompactTvControl(onClick={resize(1)}) { Text("›") }
                                BrowseChip(selected = !isHidden, onClick = {
                                    if (row != null) hidden = if (isHidden) hidden - row else hidden + row
                                    else hiddenPins = if (isHidden) hiddenPins - id else hiddenPins + id
                                }, modifier = Modifier.widthIn(min = 62.dp)) {
                                    Text(if (isHidden) "Hidden" else "On Home")
                                }
                                CompactTvControl(onClick={move(id,-1)},enabled=id!=order.first()){Text("↑")}
                                CompactTvControl(onClick={move(id,1)},enabled=id!=order.last()){Text("↓")}
                                if(pin!=null) {
                                    CompactTvControl(onClick={renaming=pin;renameText=pin.label}){Text("Rename")}
                                    CompactTvControl(onClick={pins=pins-pin;order=order-id;sizes=sizes-id;hiddenPins=hiddenPins-id}){Text("Remove")}
                                }
                            }
                        }
                        if(singleLine) Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Text(row?.label ?: pin?.label.orEmpty(),Modifier.weight(1f),maxLines=2)
                            controls()
                        } else Column { Text(row?.label ?: pin?.label.orEmpty());controls() }
                    }
                    if (showFootball) {
                        item("football-settings") {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = { manageCompetitions = true }) { Text("Manage countries & competitions · ${selected.size} selected") }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            SettingsButton(onClick = {
                val updated = layout.copy(order = order.mapNotNull { id -> HomeRow.entries.firstOrNull { it.name==id } }, hidden = hidden, competitions = selected, selectionCustom = true,defaultSize=defaultSize,sizes=sizes,pins=pins,slotOrder=order,hiddenPins=hiddenPins,
                    carousel=carousel,carouselCatalogue=carouselCatalogue,featuredFightsEnabled=featuredFightsEnabled)
                updated.save(ctx)
                save(HomeLayout.load(ctx))
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } }
    )
}

internal class HomeNavigation {
    data class Target(val row: String, val item: String)
    val vertical = LazyListState()
    private val horizontal = object : LinkedHashMap<Target, LazyListState>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Target, LazyListState>?) = size > 48
    }
    val requesters = mutableStateMapOf<Target, FocusRequester>()
    var lastFocus: Target? = null
    var browsingFeatured by mutableStateOf(false)
    var featuredIndex by mutableIntStateOf(0)
    var featuredItem by mutableStateOf<String?>(null)

    fun list(row: String, slot: String): LazyListState =
        horizontal.getOrPut(Target(row, slot)) { LazyListState() }

    suspend fun restore(target: Target): Boolean {
        val requester = withTimeoutOrNull(600) {
            snapshotFlow { requesters[target] }.first { it != null }
        } ?: requesters.entries.firstOrNull { it.key.row == target.row }?.value ?: return false
        withFrameNanos { }
        return runCatching { requester.requestFocus() }.isSuccess
    }
}

internal enum class HomeSize(val label:String,val scale:Float) { Small("Small",0.78f), Standard("Standard",1f), Large("Large",1.28f), XL("XL",1.65f) }
internal val LocalHomeSize=staticCompositionLocalOf { HomeSize.Standard }

private val LocalHomeRow = staticCompositionLocalOf<Pair<HomeNavigation, String>?> { null }

@Composable
internal fun HomeRowScope(navigation: HomeNavigation, row: String, size:HomeSize=HomeSize.Standard, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalHomeRow provides (navigation to row), LocalHomeSize provides size, content = content)
}

@Composable
internal fun homeRowState(slot: String = "cards"): LazyListState {
    val scope = LocalHomeRow.current
    return remember(scope, slot) { scope?.first?.list(scope.second, slot) ?: LazyListState() }
}

@Composable
internal fun homeFocus(item: String): Modifier {
    val (navigation, row) = LocalHomeRow.current ?: return Modifier
    val target = remember(row, item) { HomeNavigation.Target(row, item) }
    val requester = remember(target) { FocusRequester() }
    DisposableEffect(navigation, target, requester) {
        navigation.requesters[target] = requester
        onDispose {
            if (navigation.requesters[target] === requester) navigation.requesters.remove(target)
        }
    }
    return Modifier.focusRequester(requester).onFocusChanged {
        if (it.isFocused) navigation.lastFocus = target
    }
}
