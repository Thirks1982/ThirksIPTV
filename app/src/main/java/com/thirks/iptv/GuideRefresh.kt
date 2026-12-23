package com.thirks.iptv

import com.google.gson.JsonParser
import java.io.Reader

/** One in-flight request per stream. Readers may still use stale rows during a retry. */
internal class ShortGuide(private val now: () -> Long = System::currentTimeMillis) {
    private val entries = LinkedHashMap<String, Pair<Long,List<Prog>>>()
    private val loading = mutableSetOf<String>()

    @Synchronized operator fun get(id: String) = entries[id]?.second.orEmpty()

    fun fetch(id: String, download: () -> List<Prog>): Boolean {
        synchronized(this) {
            entries[id]?.let { if (now() - it.first in 0 until 600000L) return it.second.isNotEmpty() }
            if (!loading.add(id)) return get(id).isNotEmpty()
        }
        try {
            val rows = download()
            synchronized(this) {
                entries.remove(id)
                if (entries.size >= 256) entries.remove(entries.keys.first())
                entries[id] = now() to rows
            }
            return rows.isNotEmpty()
        } catch (_: Exception) {
            // Failure has no TTL. Never expose provider error text or discard last good rows.
            return false
        } finally {
            synchronized(this) { loading.remove(id) }
        }
    }
}

internal fun shortListings(reader: Reader, decode: (String) -> String): List<Prog> {
    val root = JsonParser.parseReader(reader).asJsonObject
    require(!root.has("error"))
    val listings = requireNotNull(root.getAsJsonArray("epg_listings"))
    return listings.map { item ->
        val row = item.asJsonObject
        fun value(key: String) = row[key]?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val start = value("start_timestamp").toLong()
        val stop = value("stop_timestamp").toLong()
        require(start > 0 && stop > start && stop <= Long.MAX_VALUE / 1000)
        Prog(start*1000, stop*1000, decode(value("title")).trim(), decode(value("description")).trim().take(500))
    }
}

/** Flush a bounded batch before reading more XML. No stream operation inside the write. */
internal class GuideBatch(private val write: (List<Pair<String,Prog>>) -> Unit) {
    private val pending = ArrayList<Pair<String,Prog>>(256)
    fun add(key: String, programme: Prog) {
        pending.add(key to programme)
        if (pending.size == 256) flush()
    }
    fun flush() {
        if (pending.isNotEmpty()) write(pending)
        pending.clear()
    }
}
