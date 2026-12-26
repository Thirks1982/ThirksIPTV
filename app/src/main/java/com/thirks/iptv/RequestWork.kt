package com.thirks.iptv

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Call

/** An owner is confined to one synchronous exchange chain, including redirects and body reads. */
internal class RequestOwner {
    private var stopped = false
    private var call: Call? = null
    fun attach(next: Call) {
        val cancel = synchronized(this) { call = next; stopped }
        if (cancel) next.cancel()
    }
    fun cancel() {
        val current = synchronized(this) { stopped = true; call }
        current?.cancel()
    }
    companion object { val local = ThreadLocal<RequestOwner>() }
}

internal suspend fun <T> requestIO(block: () -> T): T = coroutineScope {
    val owner = RequestOwner()
    val work = async(Dispatchers.IO + RequestOwner.local.asContextElement(owner)) {
        try { runInterruptible { block() } }
        catch (e: Exception) {
            // OkHttp can surface cancellation as IOException when a socket closes.
            currentCoroutineContext().ensureActive()
            throw e
        }
    }
    try { work.await() }
    finally { if (!work.isCompleted || work.isCancelled) owner.cancel() }
}

/** Share reads only while at least one consumer remains. No results, failures or keys retained after completion. */
internal class SharedReads<K, V>(limit: Int) {
    private class Read<V>(val result: Deferred<V>, var users: Int = 0)
    private val active = mutableMapOf<K, Read<V>>()
    private val slots = Semaphore(limit)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    suspend fun get(key: K, load: suspend () -> V): V {
        val read = synchronized(active) {
            val current = active[key]?.takeUnless { it.result.isCompleted } ?: Read(scope.async(start = CoroutineStart.LAZY) {
                slots.withPermit { load() }
            }).also { active[key] = it }
            current.users++
            current
        }
        try { return read.result.await() }
        finally {
            val last = synchronized(active) {
                (--read.users == 0).also { if (it && active[key] === read) active.remove(key) }
            }
            if (last) read.result.cancel()
        }
    }
}
