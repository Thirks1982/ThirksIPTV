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

    private fun boxingSources(ctx: Context) = SportPolicy.read(ctx).order(SportField.Boxing)
        .filter { it!=BOXER || Boxerbook.configured(ctx) }

    fun boxingSourcesChanged(ctx: Context): Boolean =
        boxingSources(ctx).isNotEmpty() && ctx.getSharedPreferences("combat_cache",0).getString("boxing_order","") !=
            boxingSources(ctx).joinToString("|",prefix="combined:")

    private fun visible(ctx: Context, rows: List<SportEvent>): List<SportEvent> {
        val order = boxingSources(ctx)
        val boxing = order.flatMap { provider ->
            rows.filter { row -> row.kind=="boxing" && when (provider) {
                BOXER -> row.id.startsWith("boxerbook:")
                DB -> row.id.startsWith("tsdb:")
                else -> false
            } }
        }
        return rows.filter { it.kind!="boxing" } + combineBoxingCards(boxing)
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
        val order = boxingSources(ctx)
        val now = System.currentTimeMillis()
        val savedFile = file(ctx)
        val stamps = ctx.getSharedPreferences("combat_cache",Context.MODE_PRIVATE)
        val policyChanged = boxingOrder?.let { it!=order } == true ||
            boxingSourcesChanged(ctx)
        val fetchBoxing = boxing && order.isNotEmpty() &&
            (refresh || policyChanged || now-attemptedBoxing>=TTL && (!savedFile.exists() || !freshSports(now,stamps.getLong("boxing",0),TTL)))
        val fetchUfc = pastUfc && (refresh || now - attemptedUfc >= TTL &&
            (!savedFile.exists() || !freshSports(now,stamps.getLong("ufc",0),TTL)))
        if (!fetchBoxing && !fetchUfc) return visible(ctx,old)
        if (fetchBoxing) {
            attemptedBoxing = now
            boxingOrder = order
            stamps.edit().putString("boxing_order",order.joinToString("|",prefix="combined:")).apply()
        }
        if (fetchUfc) attemptedUfc = now
        val new = buildList {
            if (fetchBoxing) {
                addAll(order.flatMap { provider ->
                    runCatching {
                        when (provider) {
                            BOXER -> Boxerbook.schedule(ctx,refresh) + Boxerbook.recent(ctx,refresh)
                            DB -> SportsMetadata.boxing(ctx,false) + SportsMetadata.boxing(ctx,true)
                            else -> emptyList()
                        }
                    }.getOrDefault(emptyList())
                })
            }
            if (fetchUfc) addAll(runCatching { UfcData.past(ctx) }.getOrDefault(emptyList()))
        }
        if (new.isEmpty()) return visible(ctx,old)
        val merged = (new.sortedByDescending { it.phase=="post" } + old).distinctBy { it.id }.filter { it.start >= now - 90L*86400000L }.take(250)
        memory = merged
        runCatching {
            writeSportsCache(savedFile,gson.toJson(merged),4 * 1024 * 1024)
            stamps.edit().apply {
                if (new.any { it.kind=="boxing" }) putLong("boxing",now)
                if (new.any { it.kind=="ufc" }) putLong("ufc",now)
            }.apply()
        }
        return visible(ctx,merged)
    }
}

/** Keep distinct cards even on the same date. Match one named pair and a compatible date/time. */
internal fun combineBoxingCards(rows: List<SportEvent>): List<SportEvent> {
    val boxerbook = rows.filter { it.id.startsWith("boxerbook:") }
    val other = rows.filterNot { it.id.startsWith("boxerbook:") }
    fun pair(a: String,b: String) = setOf(SportIdentity.canonical(a),SportIdentity.canonical(b))
    val duplicates = other.associateWith { card ->
        val names = pair(card.home,card.away)
        boxerbook.filter { candidate ->
            names.size==2 && names.none { it in setOf("","tba","tbc","tbd","unknown") } &&
                (pair(candidate.home,candidate.away)==names || candidate.fights.orEmpty().any { pair(it.first,it.second)==names }) &&
                if (card.startTimeKnown==false || candidate.startTimeKnown==false)
                    featuredSportsDay(card.start)==featuredSportsDay(candidate.start)
                else kotlin.math.abs(card.start-candidate.start)<=90*60_000L
        }.singleOrNull()
    }
    val paired = duplicates.filterValues { it!=null }.entries.groupBy { it.value }
    return boxerbook.map { card ->
        val secondary = paired[card]?.singleOrNull()?.key ?: return@map card
        val verifiedMain = secondary.fights.orEmpty().singleOrNull { it.group=="Main event" }
        val matchedMain = verifiedMain?.let { main -> card.fights.orEmpty().singleOrNull {
            pair(it.first,it.second)==pair(main.first,main.second)
        } }
        val headliner = matchedMain?.takeIf { card.fights.orEmpty().none { it.group=="Main event" } }
        card.copy(
            home=headliner?.first ?: card.home,
            away=headliner?.second ?: card.away,
            title=if (headliner!=null) "${headliner.first} v ${headliner.second}" else card.title,
            fights=if (headliner!=null) card.fights.orEmpty().map {
                if (it==headliner) it.copy(group="Main event",billing=1) else it
            } else card.fights,
            thumbnail=card.thumbnail ?: secondary.thumbnail,
            banner=card.banner ?: secondary.banner,
            poster=card.poster ?: secondary.poster,
            broadcasts=(card.broadcasts.orEmpty()+secondary.broadcasts.orEmpty()).distinct(),
            phase=if (secondary.phase=="post" && card.phase=="pre") "post" else card.phase
        )
    } + other.filter { secondary ->
        val match = duplicates[secondary]
        match==null || paired[match]?.size!=1
    }
}
