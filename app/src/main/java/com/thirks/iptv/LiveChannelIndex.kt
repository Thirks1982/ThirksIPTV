package com.thirks.iptv

import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Compose keys for immutable snapshots. Never traverse the list to detect replacement. */
internal class SnapshotKey(private val value: Any?) {
    override fun equals(other: Any?) = other is SnapshotKey && value === other.value
    override fun hashCode() = System.identityHashCode(value)
}

internal class LiveIdentities(catalogue: List<Channel>, val version: Any = Any()) {
    val live = catalogue.filter { it.type == "live" }
    private val sources = live.associateWith(LiveIdentity::source)
    fun source(c: Channel) = sources[c] ?: LiveIdentity.source(c)
    private val automatic = LiveIdentity.automaticKeys(live)
    private val bySource = buildMap {
        for (c in live) putIfAbsent(source(c), automatic.getValue(c))
    }
    val legacy = live.groupBy(LiveIdentity::legacyKey).mapNotNull { (old, members) ->
        members.mapNotNull(automatic::get).distinct().singleOrNull()?.let { old to it }
    }.toMap()
    val aliases = legacy.entries.groupBy({ it.value }, { it.key })
    fun key(c: Channel, id: String = source(c)) = automatic[c] ?: bySource[id]
        ?: LiveIdentity.automaticKeys(listOf(c)).getValue(c)
}

internal class LiveChannelIndex(
    val identities: LiveIdentities, val visible: List<Channel>, order: List<String>,
    private val merge: Boolean, private val manual: Map<String, String>
) {
    fun key(c: Channel): String {
        val id = identities.source(c)
        if (!merge) return "source:$id"
        return manual[id]?.let { identities.legacy[it] ?: it } ?: identities.key(c, id)
    }
    val variants = visible.groupBy(::key).mapValues { (_, members) -> members.distinctBy(identities::source) }
    val rows = variants.values.map { it.first() }
    val positions = variants.keys.withIndex().associate { it.value to it.index }
    val urls = visible.mapTo(HashSet()) { it.url }
    val grouped = visible.distinctBy { it.group to key(it) }
    val byGroup = grouped.groupBy { it.group }
    val groups = order.filter(byGroup::containsKey)
    val bySource = buildMap {
        for (channel in visible) if (channel.url.isNotBlank()) putIfAbsent(identities.source(channel),channel)
    }
    fun resolve(old: Channel): Channel? {
        val id = identities.source(old)
        val options = variants[key(old)] ?: return null
        return options.firstOrNull { identities.source(it) == id } ?: options.first()
    }
    companion object {
        val Empty = LiveChannelIndex(LiveIdentities(emptyList()), emptyList(), emptyList(), true, emptyMap())
    }
}

@Composable
internal fun rememberLiveChannels(quality: LiveQuality): LiveChannelIndex {
    val state = Store.state
    val catalogue = state.channels
    val login = state.xtream
    val playlist = state.playlistUrl
    val account = remember(login, playlist, quality) { Any() }
    val source = Store.liveSources.key(catalogue)
    val revision = quality.mergeRevision
    val visibility = Store.liveVisibility.intValue
    val profile = state.profiles.find { it.name == state.active }
    var result by remember(account, source, revision, visibility, profile) { mutableStateOf(LiveChannelIndex.Empty) }
    LaunchedEffect(account, source, revision, visibility, profile) {
        val next = withContext(Dispatchers.Default) {
            val identities = quality.index.identities.takeIf { it.version === source } ?: LiveIdentities(catalogue, source)
            ensureActive()
            LiveChannelIndex(identities, Store.visible("live"), Store.allGroups("live"),
                quality.enabled, quality.manualKeys())
        }
        val current = Store.state
        if (Store.liveSources.key(current.channels) === source && current.xtream == login && current.playlistUrl == playlist &&
            current.profiles.find { it.name == current.active } == profile &&
            visibility == Store.liveVisibility.intValue && revision == quality.mergeRevision) {
            quality.publish(next)
            result = next
        }
    }
    return result
}
