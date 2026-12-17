package com.thirks.iptv

import android.util.AtomicFile
import java.io.File
import java.util.Collections

internal fun <K, V> boundedSportsMap(capacity: Int): MutableMap<K, V> =
    Collections.synchronizedMap(object : LinkedHashMap<K, V>(capacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > capacity
    })

internal fun writeSportsCache(file: File, json: String, maxBytes: Int = 1024 * 1024) {
    val bytes = json.toByteArray(Charsets.UTF_8)
    if (bytes.size > maxBytes) return
    val atomic = AtomicFile(file)
    val output = atomic.startWrite()
    try {
        output.write(bytes)
        atomic.finishWrite(output)
    } catch (error: Exception) {
        atomic.failWrite(output)
        throw error
    }
}

internal fun trimSportsCache(dir: File, prefix: String, limit: Int, retainMs: Long = 0) {
    dir.listFiles { file -> file.name.startsWith(prefix) && file.extension == "json" }
        ?.sortedByDescending { it.lastModified() }?.drop(limit)?.filter { System.currentTimeMillis() - it.lastModified() >= retainMs }?.forEach { it.delete() }
}
