package com.thirks.iptv

import android.content.Context
import com.google.gson.Gson
import java.io.File

/** Explicit combat-hub discovery with one persistent snapshot and no periodic worker. */
internal object CombatData {
    private val gson = Gson()
    private const val TTL = 6 * 3600000L
    @Volatile private var memory: List<SportEvent>? = null
    @Volatile private var attemptedBoxing = 0L
    @Volatile private var attemptedUfc = 0L
    private fun file(ctx: Context) = File(ctx.filesDir, "combat_events_v1.json")

    @Synchronized fun cached(ctx: Context): List<SportEvent> {
        memory?.let { return it }
        val saved = runCatching { gson.fromJson(file(ctx).readText(), Array<SportEvent>::class.java).filterNotNull() }.getOrDefault(emptyList())
        memory = saved
        return saved
    }

    @Synchronized fun load(ctx: Context, boxing: Boolean, pastUfc: Boolean): List<SportEvent> {
        val old = cached(ctx)
        val now = System.currentTimeMillis()
        val fetchBoxing = boxing && now - attemptedBoxing >= TTL
        val fetchUfc = pastUfc && now - attemptedUfc >= TTL
        if (!fetchBoxing && !fetchUfc) return old
        if (fetchBoxing) attemptedBoxing = now
        if (fetchUfc) attemptedUfc = now
        val new = buildList {
            if (fetchBoxing) {
                addAll(runCatching { SportsMetadata.boxing(ctx,false) }.getOrDefault(emptyList()))
                addAll(runCatching { SportsMetadata.boxing(ctx,true) }.getOrDefault(emptyList()))
            }
            if (fetchUfc) addAll(runCatching { UfcData.past(ctx) }.getOrDefault(emptyList()))
        }
        if (new.isEmpty()) return old
        val merged = (new + old).distinctBy { it.id }.filter { it.start >= now - 90L*86400000L }.take(200)
        memory = merged
        runCatching { writeSportsCache(file(ctx),gson.toJson(merged),2 * 1024 * 1024) }
        return merged
    }
}
