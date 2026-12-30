package com.thirks.iptv

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.*
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal data class ReleaseCard(val item: Release, val channel: Channel, val date: String,
    val catalogue: String, val offers: String, val logo: String, val group: TitleGroup?)

internal fun releaseRows(
    releases: List<Release>, today: LocalDate, options: ReleaseOptions, services: List<String>,
    matches: ReleaseMatches, now: Long, visible: Set<HomeRow> = HomeRow.entries.toSet()
): Map<HomeRow,List<ReleaseCard>> {
    val formatter = DateTimeFormatter.ofPattern("d MMM")
    val byRow = releases.filter { r ->
        val age = today.toEpochDay() - LocalDate.parse(r.day).toEpochDay()
        age in -options.upcoming.toLong() until options.recent.toLong() &&
            (!options.localOnly || matches.group(r) != null) &&
            (!options.following || r.kind != ReleaseKind.Episode || r.key in matches.personal) &&
            (!options.ukOnly || !r.uk?.ukOffers().isNullOrEmpty()) &&
            (!options.subscriptions || !r.uk?.subscription.isNullOrEmpty())
    }.groupBy { r ->
        when {
            r.day > today.toString() -> HomeRow.ComingSoon
            r.movie -> HomeRow.NewMovies
            r.kind == ReleaseKind.New -> HomeRow.NewShows
            r.kind == ReleaseKind.Returning -> HomeRow.Returning
            else -> HomeRow.NewEpisodes
        }
    }
    return byRow.filterKeys { it in visible }.mapValues { (row, items) ->
        val upcoming = row == HomeRow.ComingSoon
        items.sortedWith(compareByDescending<Release> { it.key in matches.personal }
            .thenByDescending { it.preferred(services) }
            .thenBy { if (upcoming) LocalDate.parse(it.day).toEpochDay() else -LocalDate.parse(it.day).toEpochDay() }
            .thenByDescending { it.rank }).distinctBy { it.canonical }.map { r ->
            val group = matches.group(r)
            val channel = group?.let { it.card(it.listings.first()) } ?: r.channel()
            val sources = group?.listings?.map { if (it.meta == null) "IPTV" else "Add ons" }
                ?.distinct()?.joinToString(" + ") ?: "No local match"
            val date = LocalDate.parse(r.day)
            val days = date.toEpochDay() - today.toEpochDay()
            val whenText = date.format(formatter) + if (days > 0) " · in ${days}d" else ""
            val detail = if (r.movie) "UK digital" else EpisodeNumber(r.season,r.episode).label() +
                if (r.count > 1) " +${r.count-1}" else ""
            val offers = r.uk?.ukOffers().orEmpty().sortedByDescending { WhereToWatch.isMine(it.second, services) }
            val provider = offers.firstOrNull()?.second.orEmpty()
            val logo = r.uk?.logos?.let { it[WhereToWatch.serviceLabel(provider)] ?: it[provider] }.orEmpty()
            val info = if (offers.isEmpty()) "UK streaming unconfirmed" else {
                val labels = offers.distinctBy { it.first }.joinToString("\n") { (kind, name) -> "$kind · $name" }
                val scope = if (r.movie) "UK" else "UK show"
                val cached = if (stale(r.checked, now, DAY_MS)) "Cached " else ""
                "$cached$scope\n$labels"
            }
            ReleaseCard(r, channel.copy(logo = r.poster.ifBlank { channel.logo }), "$whenText\n$detail",
                sources, info, logo, group)
        }
    }
}

// Use the original provider key even when enrichment adds or changes an external ID.
// The canonical ID also catches the same show listed under another source key.
internal fun visibleReleases(rows: Map<HomeRow,List<ReleaseCard>>, visibility: ReleaseVisibility): Map<HomeRow,List<ReleaseCard>> {
    val hidden = if (visibility.respectHidden) visibility.hidden else emptyMap()
    val canonical = hidden.values.mapTo(hashSetOf()) { it.canonical }
    return rows.mapValues { (_, cards) ->
        cards.asSequence().filterNot { it.item.key in hidden || it.item.canonical in canonical }.take(30).toList()
    }.filterValues { it.isNotEmpty() }
}

@Composable
internal fun rememberReleaseRows(state: ReleaseState, movies: CatalogueState, shows: CatalogueState,
                                 watch: List<Channel>, recent: List<Channel>, layout: HomeLayout): CachedRows<ReleaseCard> {
    val visible = remember(layout.hidden) { setOf(HomeRow.NewMovies, HomeRow.NewShows, HomeRow.Returning,
        HomeRow.ComingSoon, HomeRow.NewEpisodes).filter(layout::visible).toSet() }
    if (visible.isEmpty()) return CachedRows(emptyMap(),true)
    val options = state.options.withoutVisibility()
    val now = state.clock
    val today = Instant.ofEpochMilli(now).atZone(ukZone).toLocalDate()
    val batches = state.batches
    val services = state.services
    val movieGroups = movies.knownGroups
    val showGroups = shows.knownGroups
    var preparedOnce by remember(state) { mutableStateOf(false) }
    var rows by remember(state, options) { mutableStateOf(emptyMap<HomeRow,List<ReleaseCard>>()) }
    LaunchedEffect(options, today, batches, services, movieGroups, showGroups, watch, recent,
        Library.progressRevision.intValue, visible, state.ready, state.busy) {
        val cards = batches.filter { (feed,batch) -> options.enabled(feed) && batch.usable(now) }
            .values.flatMap { it.cards }
        if (cards.isEmpty()) {
            if (state.ready && !state.busy) rows = emptyMap()
            preparedOnce=state.ready
            return@LaunchedEffect
        }
        val prepared = homeRow<Map<HomeRow,List<ReleaseCard>>?>(Refresh.Releases, null) { withContext(Dispatchers.Default) {
            val matches = ReleaseMatches(cards)
            val history = watch + recent + Library.progress().map { it.item }
            history.forEach(matches::history)
            val ids = history.mapTo(hashSetOf(), ::watchTitleKey)
            for (groups in listOf(movieGroups,showGroups)) groups.forEachIndexed { index, group ->
                if (index % 256 == 0) ensureActive()
                matches.catalogue(group)
                if (group.listings.any { Library.id(it.channel) in ids })
                    group.listings.forEach { matches.history(it.channel) }
            }
            releaseRows(cards, today, options, services, matches, now, visible)
        } }
        while (preparedOnce && HomeDiagnostics.navigating()) delay(250)
        ensureActive()
        if (prepared != null) rows = prepared
        preparedOnce=state.ready
    }
    val visibility = state.options.visibility
    return CachedRows(remember(rows, visibility, visible) { visibleReleases(rows, visibility).filterKeys { it in visible } },preparedOnce)
}

@Composable
internal fun ReleaseRow(cards: List<ReleaseCard>, open: (ReleaseCard) -> Unit, hide: (Release) -> Unit, focus: (Channel) -> Unit) {
    val compact = compactHomeTv()
    LazyRow(state = homeRowState(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(cards, key = { it.item.canonical }) { card ->
            Column(Modifier.width((if (compact) 130.dp else 150.dp) * LocalHomeSize.current.scale)) {
                MediaCard(card.channel, true, focus, home = true, displayName = card.item.name,
                    modifier = homeFocus(card.item.canonical), compactCatalogue = compact, notInterested = { hide(card.item) }) { open(card) }
                Text(card.date, style = MaterialTheme.typography.labelMedium)
                Row {
                    if (card.logo.isNotEmpty()) AsyncImage(card.logo, null, Modifier.size(24.dp).padding(end = 3.dp))
                    Text(card.offers, style = MaterialTheme.typography.labelSmall)
                }
                Text(card.catalogue, color = Theme.accent, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
    Text("TVmaze · TV dates worldwide, UK offers for the show only · TMDB / JustWatch",
        style = MaterialTheme.typography.labelSmall)
}
