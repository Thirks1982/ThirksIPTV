package com.thirks.iptv

import android.content.Context
import com.google.gson.JsonObject
import java.net.URI
import java.time.OffsetDateTime
import java.time.LocalDate
import java.time.ZoneOffset

/** Personal-use, attributed lookups under Boxerbook's API terms. */
internal object Boxerbook {
    private val api = PersonalSportsApi(BOXER,"boxerbook","https://boxerbook.com/v1","attribution")
    fun configured(ctx: Context) = api.configured(ctx)
    fun saveKey(ctx: Context,value: String) = api.saveKey(ctx,value)
    fun allowanceText(ctx: Context) = api.allowanceText(ctx)

    private fun timestamp(raw: String): Long? = runCatching { OffsetDateTime.parse(raw).toInstant().toEpochMilli() }.getOrNull()
    private fun dateStamp(raw: String): Long? = runCatching {
        LocalDate.parse(raw).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
    }.getOrNull()

    internal fun sourceLink(raw: String): String? = runCatching {
        val url = URI(raw)
        raw.takeIf { url.scheme=="https" && url.host in setOf("boxerbook.com","www.boxerbook.com") &&
            url.userInfo==null && !url.path.orEmpty().startsWith("/go/") }
    }.getOrNull()

    internal fun bout(row: JsonObject): UfcBout? {
        val id = row.field("id").toLongOrNull()?.takeIf { it>0 } ?: return null
        val a = row.child("a")
        val b = row.child("b")
        val an = a.field("name").trim()
        val bn = b.field("name").trim()
        val names = listOf(an,bn).map(SportIdentity::canonical)
        if (names.any { it in setOf("","tba","tbc","unknown") } || names.distinct().size!=2) return null
        val swap = row.get("display")?.takeIf { it.isJsonArray }?.asJsonArray?.firstOrNull()?.let {
            it.isJsonPrimitive && it.asString=="b"
        } == true
        val status = row.field("status")
        val outcome = row.field("winner")
        val terminal = status in setOf("completed","finished","final") || (status.isBlank() && outcome.isNotBlank())
        val winner = if (terminal) when(outcome) { "a" -> an; "b" -> bn; else -> null } else null
        return UfcBout(if (swap) bn else an,if (swap) an else bn,null,null,
            if (row.field("main_event")=="true") "Main event" else "Fight card",
            row.field("division"),status,
            winner=winner,method=row.field("method").takeIf { terminal && it.isNotBlank() },
            round=row.field("round").takeIf { terminal && it.isNotBlank() },
            time=row.field("time").takeIf { terminal && it.isNotBlank() },
            scheduledRounds=row.field("scheduled_rounds").takeIf { (it.toIntOrNull() ?: 0)>0 },
            billing=1.takeIf { row.field("main_event")=="true" },
            providerId=id.toString(),
            outcome=outcome.takeIf { terminal && it in setOf("draw","nc") },
            title=row.field("title_text").takeIf(String::isNotBlank),
            confirmation=row.field("confirmation").takeIf(String::isNotBlank),
            sourceUrl=sourceLink(row.field("url")),
            firstAthlete=(if(swap) b else a).field("id").toLongOrNull()?.takeIf { it>0 }?.toString(),
            secondAthlete=(if(swap) a else b).field("id").toLongOrNull()?.takeIf { it>0 }?.toString())
    }

    private fun bouts(rows: List<JsonObject>) = rows.mapNotNull(::bout).groupBy { it.providerId }
        .values.mapNotNull { it.distinct().singleOrNull() }

    private fun broadcasts(row: JsonObject) = row.rows("broadcasts").mapNotNull {
        val name = it.field("platform")
        val region = it.field("region")
        if (name.isBlank() || region.isBlank()) null else EventBroadcast(region,name,BOXER,
            SportsChannelMatching.isLinearService(name),segment=when(it.field("segment")) {
                "main" -> "Main card"
                "prelims" -> "Prelims"
                else -> ""
            },streaming=SportsChannelMatching.isStreamingService(name))
    }.distinct()

    internal fun event(row: JsonObject): SportEvent? {
        val id = row.field("id").toLongOrNull()?.takeIf { it>0 } ?: return null
        val source = sourceLink(row.field("url"))
            ?: row.rows("bouts").firstNotNullOfOrNull { sourceLink(it.field("url")) }
            ?: return null
        val date = dateStamp(row.field("date"))
        val instant = timestamp(row.field("start_utc"))
        val start = instant ?: date ?: return null
        val fights = bouts(row.rows("bouts"))
        val lead = fights.filter { it.group=="Main event" }.singleOrNull()
        val venue = row.field("venue").ifBlank { row.field("city") }
        val title = lead?.let { "${it.first} v ${it.second}" } ?: listOf(row.field("promoter"),venue).filter(String::isNotBlank).distinct().joinToString(" · ").ifBlank { "Boxing card" }
        val status = row.field("status").lowercase()
        val phase = when (status) {
            "completed","finished","final" -> "post"
            "cancelled","canceled","postponed" -> "cancelled"
            else -> "pre"
        }
        return SportEvent("boxerbook:$id",lead?.first.orEmpty(),lead?.second.orEmpty(),title,
            "Boxing","boxing",start,phase=phase,leagueSlug="boxing",venue=venue,fights=fights,
            broadcasts=broadcasts(row),startTimeKnown=instant!=null,sourceUrl=source,
            liveStatus=status.takeIf { phase=="cancelled" }.orEmpty(),
            mainCardStart=timestamp(row.field("main_card_utc")))
    }

    internal fun results(root: JsonObject): List<SportEvent> =
        root.rows("bouts").filter { (it.field("event_id").toLongOrNull() ?: 0)>0 }.groupBy { it.field("event_id") }
            .mapNotNull { (id,rows) ->
                val fights = bouts(rows)
                val date = rows.mapNotNull { dateStamp(it.field("date")) }.distinct().singleOrNull()
                val source = fights.firstNotNullOfOrNull { it.sourceUrl }
                if (date==null || source==null || fights.isEmpty()) return@mapNotNull null
                SportEvent("boxerbook:$id","","","Boxing results","Boxing","boxing",date,
                    phase="post",leagueSlug="boxing",fights=fights,startTimeKnown=false,sourceUrl=source)
            }

    fun schedule(ctx: Context, refresh: Boolean = false, cacheOnly: Boolean = false): List<SportEvent> =
        api.fetch(ctx,"schedule?when=30d",if (refresh) 0L else 6*3600000L, cacheOnly = cacheOnly)?.rows("events").orEmpty().mapNotNull(::event)
            .groupBy { it.id }.values.mapNotNull { it.distinct().singleOrNull() }

    fun recent(ctx: Context, refresh: Boolean = false): List<SportEvent> =
        api.fetch(ctx,"results?days=14",if (refresh) 0L else 6*3600000L)?.let(::results).orEmpty()

    fun fighter(ctx: Context,id: String,history: Boolean): JsonObject? {
        val numeric = id.toLongOrNull()?.takeIf { it>0 } ?: return null
        val root = api.fetch(ctx,"boxers/$numeric" + if (history) "/bouts?limit=50" else "",FINAL_TTL)
        return root?.takeIf { history || it.field("id").toLongOrNull()==numeric }
    }

    fun rankings(ctx: Context,publisher: String): JsonObject? {
        if (publisher !in setOf("wbc","wba","ibf","wbo")) return null
        return api.fetch(ctx,"rankings/hea?publisher=$publisher",7*SPORTS_DAY)
    }

    fun detail(ctx: Context, entry: SportEvent, refresh: Boolean = false): SportEvent {
        val id = entry.id.removePrefix("boxerbook:").toLongOrNull() ?: return entry
        val detailed = api.fetch(ctx,"events/$id",if (refresh) 0L else if (entry.phase=="post") FINAL_TTL else 6*3600000L)
            ?.let(::event)?.takeIf { it.id==entry.id } ?: return entry
        val merged = (detailed.fights.orEmpty()+entry.fights.orEmpty()).groupBy { it.providerId }.values.map { versions ->
            val first = versions.first()
            val last = versions.last()
            if (setOf(first.first,first.second)==setOf(last.first,last.second) &&
                first.winner==null && first.outcome==null && (last.winner!=null || last.outcome!=null) &&
                !first.status.orEmpty().contains("cancel",true)) first.copy(winner=last.winner,method=last.method,
                round=last.round,time=last.time,confirmation=last.confirmation,outcome=last.outcome) else first
        }
        return detailed.copy(phase=if (entry.phase=="post") "post" else detailed.phase, fights=merged,
            startTimeKnown=detailed.startTimeKnown!=false && (entry.startTimeKnown==false || detailed.start==entry.start),
            title=detailed.title.takeUnless { it=="Boxing card" } ?: entry.title,
            broadcasts=detailed.broadcasts.orEmpty().ifEmpty { entry.broadcasts.orEmpty() })
    }
}
