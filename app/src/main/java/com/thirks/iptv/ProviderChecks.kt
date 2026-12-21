package com.thirks.iptv

import kotlinx.coroutines.*

/** The UI deadline also applies when a provider is waiting on a blocking socket or cache lock. */
@OptIn(ExperimentalCoroutinesApi::class)
private val checkScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(6))

internal suspend fun <T> timedProviderCheck(millis: Long, block: suspend () -> T): T? {
    val work = checkScope.async {
        try { block() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }
    }
    return try { withTimeoutOrNull(millis) { work.await() } }
    finally { work.cancel() }
}
