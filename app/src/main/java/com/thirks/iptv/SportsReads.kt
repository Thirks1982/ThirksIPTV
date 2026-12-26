package com.thirks.iptv

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.Semaphore

/** For legacy blocking provider APIs. Never hold a map or provider monitor across I/O. */
internal class ProviderReads<K : Any, V>(limit: Int) {
    private val slots = Semaphore(limit, true)
    private val active = ConcurrentHashMap<K, FutureTask<V>>()
    fun read(key: K, load: () -> V): V {
        val task = FutureTask {
            slots.acquire()
            try { load() } finally { slots.release() }
        }
        val existing = active.putIfAbsent(key, task)
        try {
            if (existing == null) task.run()
            return (existing ?: task).get()
        } catch (failure: ExecutionException) {
            throw failure.cause ?: failure
        } finally {
            if (existing == null) active.remove(key, task)
        }
    }
}

internal class UtcFormat(pattern: String) {
    private val local = object : ThreadLocal<java.text.SimpleDateFormat>() {
        override fun initialValue() = java.text.SimpleDateFormat(pattern, java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }
    }
    operator fun getValue(owner: Any?, property: kotlin.reflect.KProperty<*>) = local.get()!!
}
