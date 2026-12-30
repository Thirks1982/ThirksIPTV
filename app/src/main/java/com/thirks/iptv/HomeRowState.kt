package com.thirks.iptv

/** A missing or failed input is not an authoritative empty row. */
internal enum class HomeRowStatus { InitialLoading, Refreshing, Ready, Empty, Failed }

internal data class HomeRowUpdate<T>(
    val status: HomeRowStatus,
    val items: List<T>? = null
) {
    companion object {
        fun <T> ready(items: List<T>) = HomeRowUpdate(
            if (items.isEmpty()) HomeRowStatus.Empty else HomeRowStatus.Ready, items)
    }
}

internal data class HomeRowSnapshot<T>(
    val items: List<T> = emptyList(),
    val status: HomeRowStatus = HomeRowStatus.InitialLoading
)

/** Only the most recent generation may publish; hidden/removed slots never survive a refresh. */
internal data class HomeRows<T>(
    val generation: Long = 0,
    val rows: Map<String, HomeRowSnapshot<T>> = emptyMap()
) {
    fun begin(visible: Set<String>) = HomeRows(generation + 1, visible.associateWith { id ->
        val previous = rows[id]
        HomeRowSnapshot(previous?.items.orEmpty(),
            if (previous == null) HomeRowStatus.InitialLoading else HomeRowStatus.Refreshing)
    })

    fun complete(token: Long, updates: Map<String, HomeRowUpdate<T>>): HomeRows<T> {
        if (token != generation) return this
        return copy(rows = rows.mapValues { (id, previous) ->
            val update = updates[id] ?: return@mapValues previous
            val status = if (update.status == HomeRowStatus.InitialLoading && previous.items.isNotEmpty())
                HomeRowStatus.Refreshing else update.status
            HomeRowSnapshot(update.items ?: previous.items, status)
        })
    }
}

/** Referential snapshot key: don't compare a full catalogue during composition. */
internal class HomeInputKey(private val value: Any?) {
    override fun equals(other: Any?): Boolean = other is HomeInputKey && value === other.value
    override fun hashCode(): Int = System.identityHashCode(value)
}

internal fun hasDisplayedCache(slots:List<String>,featured:Boolean,cards:Map<String,List<Channel>>,
                               populated:Set<HomeRow>,external:Set<HomeRow>):Boolean =
    slots.any { id ->
        val row=HomeRow.entries.firstOrNull { it.name==id }
        when(row) {
            HomeRow.Featured -> featured
            HomeRow.Sport,HomeRow.Teams,HomeRow.Ufc -> false
            null -> !cards[id].isNullOrEmpty()
            else -> row in populated || row in external
        }
    }

/** Distinguish an empty local snapshot from a read still in progress. */
internal data class CachedRows<T>(val rows:Map<HomeRow,List<T>>,val prepared:Boolean)

internal data class MeasuredHomeRow(val index:Int,val key:Any,val offset:Int,val height:Int)

internal fun homeFrameReady(keys:List<String>,count:Int,previous:List<MeasuredHomeRow>,current:List<MeasuredHomeRow>) =
    keys.size==count && current.isNotEmpty() && previous==current &&
        current.all { it.height>0 && keys.getOrNull(it.index)==it.key }
