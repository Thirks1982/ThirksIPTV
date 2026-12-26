package com.thirks.iptv

internal data class CataloguePatch(val first: Int, val oldEnd: Int, val newEnd: Int) {
    val delta get() = newEnd - oldEnd
    val unchanged get() = first == oldEnd && first == newEnd
}

internal fun cataloguePatch(old: List<Channel>, next: List<Channel>): CataloguePatch {
    val common = minOf(old.size,next.size)
    var prefix = 0
    while (prefix < common && old[prefix] == next[prefix]) prefix++
    var suffix = 0
    while (suffix < common-prefix && old[old.lastIndex-suffix] == next[next.lastIndex-suffix]) suffix++
    return CataloguePatch(prefix,old.size-suffix,next.size-suffix)
}

// Keep the type's position and provider order. Mixed playlists retain the original
// append-on-replacement behaviour, with no changes at all for identical rows.
internal fun replaceType(rows: List<Channel>, type: String, items: List<Channel>): List<Channel> {
    val first = rows.indexOfFirst { it.type == type }
    if (first < 0) return if (items.isEmpty()) rows else rows + items
    val end = rows.indexOfLast { it.type == type } + 1
    val block = rows.subList(first,end)
    if (block.any { it.type != type }) {
        if (block.filter { it.type == type } == items) return rows
        return rows.filterNot { it.type == type } + items
    }
    if (block == items) return rows
    return buildList(rows.size-block.size+items.size) {
        addAll(rows.subList(0,first))
        addAll(items)
        addAll(rows.subList(end,rows.size))
    }
}

/** A VOD-only replacement retains live identity. Never keep the mixed list alive. */
internal class LiveSources {
    private var ref = java.lang.ref.WeakReference<List<Channel>>(null)
    private var token = Any()
    @Synchronized fun key(rows: List<Channel>): Any {
        if (ref.get() !== rows) {
            ref = java.lang.ref.WeakReference(rows)
            token = Any()
        }
        return token
    }
    @Synchronized fun preserve(previous: List<Channel>, rows: List<Channel>) {
        key(previous)
        ref = java.lang.ref.WeakReference(rows)
    }
}
