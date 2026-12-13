package com.thirks.iptv

import android.content.Context
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.TimeZone

internal object UfcData {
    private val promotion = Regex("""(?i)\bUFC\b""")
    private val active = setOf("LIVE","EOR","WO","IN","PF")
    private var cached:List<SportEvent>? = null
    private var expires = 0L
    @Synchronized fun clear() { cached=null; expires=0 }

    internal fun cards(fights:List<JsonObject>, now:Long):List<SportEvent> {
        fun start(f:JsonObject) = (f.field("timestamp").toLongOrNull() ?: 0L)*1000L
        return fights.filter { promotion.containsMatchIn(it.field("slug")) &&
            it.child("status").field("short") !in listOf("CANC","PST") &&
            it.field("id").toLongOrNull()!=null && start(it)>now-12*3600000L
        }.distinctBy { it.field("id") }.groupBy { it.field("slug") }.mapNotNull { (name,card) ->
            val ordered=card.sortedBy(::start)
            val main=ordered.lastOrNull { it.field("is_main")=="true" } ?: ordered.last()
            val underway=card.any { it.child("status").field("short") in active }
            if (card.all { it.child("status").field("short")=="FT" } || (!underway && start(main)<now-3*3600000L)) return@mapNotNull null
            val a=main.child("fighters").child("first")
            val b=main.child("fighters").child("second")
            val bouts=ordered.reversed().map { fight ->
                val pair=fight.child("fighters")
                listOf(pair.child("first").field("name")+" v "+pair.child("second").field("name"),
                    fight.field("category"),fight.child("status").field("long")).filter { it.isNotBlank() }.joinToString(" · ")
            }
            SportEvent(id="mma:"+main.field("id"), home=a.field("name").ifBlank { "TBC" },
                away=b.field("name").ifBlank { "TBC" },title=name,league=name,kind="ufc",
                start=start(ordered.first()), phase=if (underway) "in" else "pre", leagueSlug="ufc",
                liveStatus=if (underway) "Live" else "", homeBadge=a.field("logo"),awayBadge=b.field("logo"),
                bouts=bouts)
        }.sortedBy { it.start }
    }

    private fun season(year:Int,key:String):List<JsonObject>? {
        val path="fights?season=$year"
        fun report(message:String,failed:Boolean) = FixtureLog.add(FixtureTrace("API-MMA","GET $path",message,failed))
        val connection=URL("https://v1.mma.api-sports.io/$path").openConnection() as HttpURLConnection
        return try {
            connection.instanceFollowRedirects=false
            connection.connectTimeout=8000
            connection.readTimeout=15000
            connection.setRequestProperty("x-apisports-key",key)
            val code=connection.responseCode
            if (code !in 200..299) {
                report("HTTP $code · Check MMA access",true)
                return null
            }
            val json=connection.inputStream.bufferedReader().use { JsonParser.parseReader(it).asJsonObject }
            val left=connection.getHeaderField("x-ratelimit-requests-remaining")?.toIntOrNull()
            val quota=left?.let { " · $it MMA requests left" }.orEmpty()
            if (json.get("errors").toString() !in listOf("[]","{}","null")) {
                report("HTTP $code · Check MMA subscription, season coverage or limits$quota",true)
                return null
            }
            json.rows("response").also { report("HTTP $code · ${it.size} fights$quota",false) }
        } catch (ex:Exception) {
            report(FixtureLog.failure(ex),true)
            null
        } finally { connection.disconnect() }
    }

    @Synchronized fun upcoming(ctx:Context,force:Boolean):List<SportEvent>? {
        val key=FootballData.prefs(ctx).getString("key","").orEmpty()
        if (key.isBlank()) return null
        val now=System.currentTimeMillis()
        if (!force && now<expires) return cached
        val calendar=Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        val year=calendar.get(Calendar.YEAR)
        val first=season(year,key)
        val next=if (calendar.get(Calendar.MONTH)==Calendar.DECEMBER) season(year+1,key) else null
        cached=if (first==null && next==null) null else cards(first.orEmpty()+next.orEmpty(),now)
        expires=now+when {
            cached==null -> 900000L
            cached.orEmpty().any { now in it.start..it.start+12*3600000L } -> 300000L
            else -> 3600000L
        }
        return cached
    }
}
