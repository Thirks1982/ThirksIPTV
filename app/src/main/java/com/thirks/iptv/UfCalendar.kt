package com.thirks.iptv

import android.content.Context
import com.google.gson.JsonObject
import java.time.Instant
import java.time.ZoneOffset

/** On-demand Fight API enrichment. ESPN remains the routine calendar. */
internal object UfCalendar {
    private val api = PersonalSportsApi(UFCAL,"ufcalendar","https://api.ufcalendar.com/v1","data",monthly=true,perMinute=10)
    fun configured(ctx: Context) = api.configured(ctx)
    fun saveKey(ctx: Context,value: String) = api.saveKey(ctx,value)
    fun allowanceText(ctx: Context) = api.allowanceText(ctx)

    private fun time(row: JsonObject) = runCatching { Instant.parse(row.field("starts_at")).toEpochMilli() }.getOrNull()
    private fun rowId(row: JsonObject) = row.field("id").toLongOrNull()?.takeIf { it>0 }

    internal fun matches(event: SportEvent,row: JsonObject): Boolean {
        val start = time(row) ?: return false
        val title = row.field("title")
        val pair = UfcData.cardKey(title)
        val number = Regex("""(?i)\bUFC\s+(\d+)\b""")
        val validVenue = row.child("venue").field("name").takeIf(String::isNotBlank)?.let { venue ->
            event.venue.isNullOrBlank() || SportIdentity.canonical(venue)==SportIdentity.canonical(event.venue)
        } ?: true
        return event.kind=="ufc" && rowId(row)!=null && SportIdentity.validTime(start) &&
            kotlin.math.abs(event.start-start)<=15*60_000L && validVenue &&
            number.find(event.title)?.groupValues?.get(1)==number.find(title)?.groupValues?.get(1) &&
            '/' in pair && pair==UfcData.cardKey(event.title) &&
            pair.split('/').none { it in setOf("","tba","tbc","tbd") }
    }

    internal fun card(row: JsonObject): List<UfcBout> = row.rows("card").sortedBy { it.field("ordering").toIntOrNull() ?: Int.MAX_VALUE }
        .mapNotNull { bout ->
            val id = rowId(bout) ?: return@mapNotNull null
            val a = bout.child("fighter_a")
            val b = bout.child("fighter_b")
            val first = a.field("name")
            val second = b.field("name")
            if (first.isBlank() || second.isBlank() || SportIdentity.canonical(first)==SportIdentity.canonical(second) ||
                rowId(a)==rowId(b)) return@mapNotNull null
            val status = bout.field("status")
            val result = bout.child("result")
            val winnerId = result.field("winner_fighter_id").toLongOrNull()
            val complete = status in setOf("completed","no_contest")
            val winner = if (complete && winnerId!=null) when (winnerId) {
                rowId(a) -> first
                rowId(b) -> second
                else -> null
            } else null
            UfcBout(first,second,null,null,cardGroup(bout.field("card_section")),bout.field("weight_class"),status,
                billing=1.takeIf { bout.field("is_main")=="true" },
                winner=winner, method=result.field("method").takeIf { complete && it.isNotBlank() },
                round=result.field("round").takeIf { complete && it.isNotBlank() },
                time=result.field("time").takeIf { complete && it.isNotBlank() },
                scheduledRounds=bout.field("scheduled_rounds").takeIf { it.isNotBlank() },
                providerId="ufc:$id", firstAthlete=a.field("slug").takeIf(String::isNotBlank),
                secondAthlete=b.field("slug").takeIf(String::isNotBlank),
                outcome=when {
                    status=="no_contest" || result.field("method_normalized")=="no_contest" -> "nc"
                    complete && result.field("method_normalized")=="draw" -> "draw"
                    else -> null
                })
        }.groupBy { it.providerId }.values.mapNotNull { it.distinct().singleOrNull() }

    private fun listings(row: JsonObject) = row.rows("broadcasts").mapNotNull {
        val name=it.field("provider")
        val region=it.field("region")
        if (name.isBlank() || region.isBlank()) null else EventBroadcast(region,name,UFCAL,
            it.field("kind")=="tv" && SportsChannelMatching.isLinearService(name),
            streaming=SportsChannelMatching.isStreamingService(name))
    }.distinct()

    fun detail(ctx: Context,event: SportEvent): SportEvent {
        if (event.kind!="ufc" || !configured(ctx) || !SportPolicy.read(ctx).allows(SportField.CombatDetails,UFCAL)) return event
        val prefs = ctx.getSharedPreferences("ufcalendar_links",0)
        val key = "${event.id}:${event.start}:${SportIdentity.canonical(event.title)}"
        val saved = prefs.getLong(key,0)
        val date = Instant.ofEpochMilli(event.start).atZone(ZoneOffset.UTC).toLocalDate()
        val nativeId = if (saved>0) saved else api.fetch(ctx,
            "events?org=ufc&from=${date.minusDays(1)}&to=${date.plusDays(1)}&limit=25",SPORTS_DAY)
            ?.rows("data")?.singleOrNull { matches(event,it) }?.let(::rowId) ?: return event
        val row = api.fetch(ctx,"events/$nativeId",if (event.phase=="post") FINAL_TTL else SPORTS_DAY)
            ?.child("data")?.takeIf { rowId(it)==nativeId && matches(event,it) } ?: return event
        prefs.edit().putLong(key,nativeId).apply()
        val base = event.fights.orEmpty()
        val details = card(row).map { bout ->
            fun name(s: String) = SportIdentity.canonical(s)
            val old = base.singleOrNull { setOf(name(it.first),name(it.second))==setOf(name(bout.first),name(bout.second)) }
            if (old==null) bout else {
                val reversed=name(old.first)!=name(bout.first)
                bout.copy(firstImage=if(reversed) old.secondImage else old.firstImage,
                    secondImage=if(reversed) old.firstImage else old.secondImage,
                    winner=bout.winner ?: old.winner,method=bout.method ?: old.method,
                    round=bout.round ?: old.round,time=bout.time ?: old.time)
            }
        }
        val ordered = details.takeIf { it.isNotEmpty() }?.let { rows ->
            rows + base.filter { old -> rows.none { new ->
                setOf(SportIdentity.canonical(old.first),SportIdentity.canonical(old.second))==
                    setOf(SportIdentity.canonical(new.first),SportIdentity.canonical(new.second))
            } }
        } ?: base
        return event.copy(fights=ordered,broadcasts=event.broadcasts.orEmpty()+listings(row))
    }

    fun stats(ctx: Context,bout: UfcBout, section: String): JsonObject? {
        if (section !in setOf("stats","rounds","scorecards")) return null
        val id=bout.providerId?.takeIf { it.startsWith("ufc:") }?.substringAfter(':')?.toLongOrNull() ?: return null
        return api.fetch(ctx,"fights/$id/$section",FINAL_TTL)
    }

    fun comparison(ctx: Context,bout: UfcBout): JsonObject? {
        val a = bout.firstAthlete?.takeIf { it.matches(Regex("[a-z0-9-]{1,120}")) } ?: return null
        val b = bout.secondAthlete?.takeIf { it.matches(Regex("[a-z0-9-]{1,120}")) } ?: return null
        return api.fetch(ctx,"compare?a=$a&b=$b",SPORTS_DAY)?.child("data")
    }
    fun rankings(ctx: Context) = api.fetch(ctx,"rankings/ufc",7*SPORTS_DAY)?.child("data")

    fun fighter(ctx: Context, slug: String, history: Boolean): JsonObject? {
        if (!slug.matches(Regex("[a-z0-9-]{1,120}"))) return null
        return api.fetch(ctx,"fighters/$slug" + if (history) "/history" else "",FINAL_TTL)
    }
}
