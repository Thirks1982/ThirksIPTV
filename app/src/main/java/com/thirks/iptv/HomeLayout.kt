package com.thirks.iptv

import android.content.Context
import androidx.compose.foundation.layout.*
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
    TrendingMovies("Trending movies"),
    TrendingShows("Trending TV shows"),
    AddedMovies("Recently added movies"),
    AddedShows("Recently added TV shows"),
    RecentMovies("Recently watched movies"),
    RecentShows("Recently watched TV shows & add-ons"),
    Movies("Movies"),
    Shows("TV shows")
}

internal data class HomeLayout(
    val position: String = "Below featured",
    val competitions: Set<String> = emptySet(),
    val order: List<HomeRow> = HomeRow.entries.toList(),
    val hidden: Set<HomeRow> = emptySet()
) {
    fun heading(slug: String, label: String?) = when (slug) {
        "selected" -> "Fixtures"
        "mine" -> "My teams"
        "live" -> "Live now"
        "ufc" -> "UFC fight cards"
        else -> label?.let { "$it fixtures" } ?: "Fixtures"
    }

    fun includes(slug: String) = competitions.isEmpty() || slug in competitions
    fun visible(row: HomeRow) = row !in hidden

    fun save(ctx: Context) {
        ctx.getSharedPreferences("home_football", 0).edit()
            .putString("rows", order.joinToString(",") { it.name })
            .putStringSet("hidden_rows", hidden.map { it.name }.toSet())
            .putStringSet("competitions", competitions)
            .apply()
    }

    companion object {
        fun load(ctx: Context): HomeLayout {
            val prefs = ctx.getSharedPreferences("home_football", 0)
            return fromPreferences(
                prefs.getString("position", null),
                prefs.getStringSet("competitions", emptySet()).orEmpty().toSet(),
                prefs.getString("rows", null),
                prefs.getStringSet("hidden_rows", emptySet()).orEmpty()
            )
        }

        internal fun fromPreferences(position: String?, competitions: Set<String>, rows: String?, hidden: Set<String>): HomeLayout {
            val defaults = HomeRow.entries.toList()
            val sports = listOf(HomeRow.Sport, HomeRow.Teams, HomeRow.Ufc)
            val withoutSports = defaults - sports.toSet()
            val legacyOrder = when (position) {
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
            val hiddenRows = if (rows == null && position == "Hidden") sports.toSet()
                else defaults.filter { it.name in hidden || (it == HomeRow.Sport &&
                    rows?.split(',')?.contains(it.name) != true && "Teams" in hidden && "Ufc" in hidden) }.toSet()
            return HomeLayout(position ?: "Below featured", competitions, order, hiddenRows)
        }
    }
}

@Composable
internal fun CustomiseHome(layout: HomeLayout, close: () -> Unit, save: (HomeLayout) -> Unit) {
    val ctx = LocalContext.current
    var order by remember { mutableStateOf(layout.order) }
    var hidden by remember { mutableStateOf(layout.hidden) }
    var selected by remember { mutableStateOf(layout.competitions) }
    var catalogue by remember { mutableStateOf(Sports.catalogue) }
    var search by remember { mutableStateOf("") }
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

    fun move(row: HomeRow, offset: Int) {
        val from = order.indexOf(row)
        val to = from + offset
        if (to in order.indices) order = order.toMutableList().apply {
            removeAt(from)
            add(to, row)
        }
    }

    AlertDialog(
        onDismissRequest = close,
        modifier = Modifier.widthIn(max = 650.dp).fillMaxWidth(0.94f),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = { Text("Customise Home") },
        text = {
            BoxWithConstraints {
                val singleLine = maxWidth >= 460.dp
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 430.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(order, key = { it.name }) { row ->
                        val controls: @Composable () -> Unit = {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                TvCommand({ hidden = if (row in hidden) hidden - row else hidden + row }) {
                                    Text(if (row in hidden) "Show" else "Hide")
                                }
                                TvCommand({ move(row, -1) }, enabled = row != order.first()) { Text("↑ Up") }
                                TvCommand({ move(row, 1) }, enabled = row != order.last()) { Text("↓ Down") }
                            }
                        }
                        val label: @Composable (Modifier) -> Unit = { modifier ->
                            Text(row.label, modifier, fontWeight = FontWeight.Medium)
                        }
                        if (singleLine) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                label(Modifier.weight(1f))
                                controls()
                            }
                        } else Column {
                            label(Modifier)
                            controls()
                        }
                    }
                    if (showFootball) {
                        item("football-settings") {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Football competitions", color = Theme.accent, fontWeight = FontWeight.Bold)
                                Text("Selections apply to Home and Sports Centre.", style = MaterialTheme.typography.bodySmall)
                                SettingsChip(selected.isEmpty(), { selected = emptySet() }) { Text("All competitions") }
                                OutlinedTextField(search, { search = it }, label = { Text("Search competitions") }, singleLine = true)
                            }
                        }
                        items(choices.toList().filter { it.first.contains(search, true) || it.second.contains(search, true) },
                            key = { "league:${it.first}" }) { (id, label) ->
                            SettingsChip(id in selected, { selected = if (id in selected) selected - id else selected + id }) {
                                Text(label)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            SettingsButton(onClick = {
                val updated = layout.copy(order = order, hidden = hidden, competitions = selected)
                updated.save(ctx)
                save(updated)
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
    var featuredIndex by mutableIntStateOf(0)
    var featuredItem by mutableStateOf<String?>(null)
    var footballFilter = "mine"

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

private val LocalHomeRow = staticCompositionLocalOf<Pair<HomeNavigation, String>?> { null }

@Composable
internal fun HomeRowScope(navigation: HomeNavigation, row: String, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalHomeRow provides (navigation to row), content = content)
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
