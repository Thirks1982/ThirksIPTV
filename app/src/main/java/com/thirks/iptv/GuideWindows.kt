package com.thirks.iptv

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel as Queue

internal data class GuideWindow(val from: Long, val until: Long) {
    fun overlaps(p: Prog) = p.stop > from && p.start < until
}

internal fun nextGuideChange(now: Long, rows: List<Prog>): Long {
    var next = now + 60000
    for (row in rows) {
        if (row.start > now) next = minOf(next, row.start)
        if (row.stop > now) next = minOf(next, row.stop)
    }
    return next - now
}

// Combine requests from the same composition pass. Only visible rows enqueue reads.
// Cancelling a row discards its pending work without interrupting another row.
private object VisibleGuide {
    private class Read(val channels: List<Channel>, val range: GuideWindow, val reply: CompletableDeferred<List<Prog>>)
    private val requests = Queue<Read>(64)
    init {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            for (first in requests) {
                delay(8)
                val batch = mutableListOf(first)
                while (batch.size < 64) batch.add(requests.tryReceive().getOrNull() ?: break)
                for ((range, reads) in batch.filter { it.reply.isActive }.groupBy { it.range }) {
                    try {
                        val results = Epg.window(reads.flatMap { it.channels }.distinct(), range)
                        reads.forEach { read ->
                            val rows = read.channels.firstNotNullOfOrNull { results[it]?.takeIf(List<Prog>::isNotEmpty) }
                            read.reply.complete(rows.orEmpty())
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        reads.forEach { it.reply.complete(emptyList()) }
                        Terminations.failed(Refresh.Guide)
                    }
                }
            }
        }
    }
    suspend fun read(channels: List<Channel>, range: GuideWindow): List<Prog> {
        val reply = CompletableDeferred<List<Prog>>()
        try {
            requests.send(Read(channels, range, reply))
            return reply.await()
        } finally { reply.cancel() }
    }
}

private class GuideScheduleSnapshot(val items: List<Prog>)

@Composable
internal fun guideRows(c: Channel, sources: List<Channel> = emptyList(), range: GuideWindow? = null): List<Prog> {
    val generation = Epg.generation.intValue
    val account = Store.state.xtream
    return key(c, sources, range, generation, account) {
        val rows by produceState(GuideScheduleSnapshot(emptyList())) {
            val channels = (sources + c).distinct()
            while (true) {
                val now = System.currentTimeMillis()
                val start = now - now % 1800000
                val window = range ?: GuideWindow(start, start + 12*3600000)
                val result = VisibleGuide.read(channels, window)
                if (generation != Epg.generation.intValue || account != Store.state.xtream) break
                // A new snapshot at programme boundaries also updates "Now" labels.
                value = GuideScheduleSnapshot(result)
                if (range != null) break
                delay(nextGuideChange(now, result))
            }
        }
        rows.items
    }
}

@Composable
internal fun archiveRows(c: Channel): List<Prog> {
    val now = System.currentTimeMillis()
    val minute = now / 60000 * 60000
    return guideRows(c, range = GuideWindow(minute - c.archiveDays * 86400000L, minute + 60000))
        .filter { it.stop < now && it.start > now - c.archiveDays * 86400000L }
}
