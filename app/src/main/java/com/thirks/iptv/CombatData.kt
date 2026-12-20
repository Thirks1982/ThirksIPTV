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

    @Volatile private var boxingOrder: List<String>? = null

    @Synchronized fun resetBoxing(ctx: Context) { attemptedBoxing=0; boxingOrder=null; ctx.getSharedPreferences("combat_cache",0).edit().remove("boxing_order").apply() }

    private fun visible(ctx: Context, rows: List<SportEvent>): List<SportEvent> {
        val order = SportPolicy.read(ctx).order(SportField.Boxing)
        val boxed = order.firstNotNullOfOrNull { provider ->
            rows.filter { row -> row.kind=="boxing" && when (provider) {
                BOXER -> Boxerbook.configured(ctx) && row.id.startsWith("boxerbook:")
                DB -> row.id.startsWith("tsdb:")
                else -> false
            } }.takeIf { it.isNotEmpty() }
        }.orEmpty()
        return rows.filter { it.kind!="boxing" } + boxed
    }

    @Synchronized fun cached(ctx: Context): List<SportEvent> {
        memory?.let { return visible(ctx,it) }
        val saved = runCatching { gson.fromJson(file(ctx).readText(), Array<SportEvent>::class.java).filterNotNull() }.getOrDefault(emptyList())
        memory = saved
        return visible(ctx,saved)
    }

    @Synchronized fun load(ctx: Context, boxing: Boolean, pastUfc: Boolean, refresh: Boolean = false): List<SportEvent> {
        cached(ctx)
        val old = memory.orEmpty()
        val order = SportPolicy.read(ctx).order(SportField.Boxing)
        val now = System.currentTimeMillis()
        val savedFile = file(ctx)
        val stamps = ctx.getSharedPreferences("combat_cache",Context.MODE_PRIVATE)
        val policyChanged = boxingOrder?.let { it!=order } == true ||
            stamps.getString("boxing_order","")!=order.joinToString("|")
        val fetchBoxing = boxing && order.isNotEmpty() &&
            (refresh || policyChanged || now-attemptedBoxing>=TTL && (!savedFile.exists() || !freshSports(now,stamps.getLong("boxing",0),TTL)))
        val fetchUfc = pastUfc && (refresh || now - attemptedUfc >= TTL &&
            (!savedFile.exists() || !freshSports(now,stamps.getLong("ufc",0),TTL)))
        if (!fetchBoxing && !fetchUfc) return visible(ctx,old)
        if (fetchBoxing) {
            attemptedBoxing = now
            boxingOrder = order
            stamps.edit().putString("boxing_order",order.joinToString("|")).apply()
        }
        if (fetchUfc) attemptedUfc = now
        val new = buildList {
            if (fetchBoxing) {
                addAll(order.firstNotNullOfOrNull { provider ->
                    runCatching {
                        when (provider) {
                            BOXER -> Boxerbook.schedule(ctx,refresh) + Boxerbook.recent(ctx,refresh)
                            DB -> SportsMetadata.boxing(ctx,false) + SportsMetadata.boxing(ctx,true)
                            else -> emptyList()
                        }
                    }.getOrDefault(emptyList()).takeIf { it.isNotEmpty() }
                }.orEmpty())
            }
            if (fetchUfc) addAll(runCatching { UfcData.past(ctx) }.getOrDefault(emptyList()))
        }
        if (new.isEmpty()) return visible(ctx,old)
        val merged = (new.sortedByDescending { it.phase=="post" } + old).distinctBy { it.id }.filter { it.start >= now - 90L*86400000L }.take(200)
        memory = merged
        runCatching {
            writeSportsCache(savedFile,gson.toJson(merged),2 * 1024 * 1024)
            stamps.edit().apply {
                if (new.any { it.kind=="boxing" }) putLong("boxing",now)
                if (new.any { it.kind=="ufc" }) putLong("ufc",now)
            }.apply()
        }
        return visible(ctx,merged)
    }
}
