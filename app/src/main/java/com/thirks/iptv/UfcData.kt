package com.thirks.iptv

import android.content.Context
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.Calendar
import java.util.TimeZone

internal object UfcData {
    private val promotion = Regex("""(?i)\bUFC\b""")
    private val active = setOf("LIVE","EOR","WO","IN","PF")
    private var cached:List<SportEvent>? = null
    private var expires = 0L
    private var lastAttempt = 0L
    private var lastSuccess = 0L
    @Synchronized fun clear() { cached=null; expires=0; lastAttempt=0 }

    internal fun cardKey(title: String): String {
        val clean = java.text.Normalizer.normalize(title.lowercase(Locale.ROOT), java.text.Normalizer.Form.NFD)
            .replace(Regex("""\p{M}+"""), "").replace(Regex("[^a-z0-9]+"), " ").trim()
        val names = clean.removePrefix("ufc ").removePrefix("fight night ")
            .replaceFirst(Regex("""^\d+ +"""), "").split(Regex(" +vs? +"))
        return if (names.size == 2) names.map { it.substringAfterLast(' ') }.sorted().joinToString("/") else clean
    }

    internal fun mergeCards(events: List<SportEvent>): List<SportEvent> {
        if (events.none { it.kind == "ufc" }) return events
        val rows = events.filter { it.kind == "ufc" &&
            (!it.id.startsWith("tsdb:") || SportIdentity.validTime(it.start)) }.distinctBy { it.id }
        val primary = rows.filter { it.id.startsWith("ufc-espn:") }
        val remaining = rows.filterNot { it.id.startsWith("ufc-espn:") }
        val merged = primary.map { card ->
            SportIdentity.unique(card,remaining)?.takeIf { SportIdentity.unique(it,primary) == card }
                ?.let { card.withArtwork(it) } ?: card
        }
        return events.filterNot { it.kind == "ufc" } + (merged + remaining.filter { other ->
            primary.none { SportIdentity.same(it,other) }
        }).sortedBy { it.start }
    }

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
            val fights = ordered.asReversed().map { fight ->
                val pair = fight.child("fighters")
                val first = pair.child("first")
                val second = pair.child("second")
                UfcBout(first.field("name"), second.field("name"), first.field("logo"), second.field("logo"),
                    cardGroup(fight.field("card"), fight.field("segment"), fight.field("type"))
                        ?: "Main card".takeIf { fight.field("is_main") == "true" },
                    fight.field("category"), fight.child("status").field("long"), 1.takeIf { fight.field("is_main")=="true" })
            }
            SportEvent(id="mma:"+main.field("id"), home=a.field("name").ifBlank { "TBC" },
                away=b.field("name").ifBlank { "TBC" },title=name,league=name,kind="ufc",
                start=start(ordered.first()), phase=if (underway) "in" else "pre", leagueSlug="ufc",
                liveStatus=if (underway) "Live" else "", homeBadge=a.field("logo"),awayBadge=b.field("logo"),
                bouts=fights.map { it.summary() }, fights=fights,
                poster=main.field("poster"), eventArtwork=main.field("poster").ifBlank { main.field("image") })
        }.sortedBy { it.start }
    }

    private fun key(ctx:Context):String {
        val p=FootballData.prefs(ctx)
        return p.getString("mmaKey","").orEmpty().ifBlank { p.getString("key","").orEmpty() }
    }

    // Classify without logging raw error text: account and key details can be echoed by providers.
    internal fun rejection(json:JsonObject):String? {
        val errors=json.get("errors")?.toString()?.lowercase(Locale.ROOT) ?: return null
        return when {
            errors in listOf("[]","{}","null") -> null
            "quota" in errors || "rate limit" in errors || "request limit" in errors || "requests" in errors -> "MMA request limit reached"
            "season" in errors || "year" in errors -> "Season unavailable on this MMA plan"
            "subscription" in errors || "subscribe" in errors -> "MMA subscription required or inactive"
            "key" in errors || "token" in errors -> "MMA key rejected"
            "plan" in errors -> "MMA plan restriction"
            "ip address" in errors -> "MMA network address restricted"
            else -> "MMA query rejected"
        }
    }

    private fun request(path:String,key:String):JsonObject? {
        fun report(message:String,failed:Boolean) = FixtureLog.add(FixtureTrace("API-MMA","GET $path",message,failed))
        HomeDiagnostics.request()
        if (path!="status" && !SportsRequests.withinQuota(MMA)) return null
        val connection=URL("https://v1.mma.api-sports.io/$path").openConnection() as HttpURLConnection
        return try {
            connection.instanceFollowRedirects=false
            connection.connectTimeout=8000
            connection.readTimeout=15000
            connection.setRequestProperty("x-apisports-key",key)
            val code=SportsRequests.code(MMA,connection)
            if (code !in 200..299) {
                report("HTTP $code · MMA access failed",true)
                return null
            }
            val json=connection.inputStream.bufferedReader().use { JsonParser.parseReader(it).asJsonObject }
            val left=connection.getHeaderField("x-ratelimit-requests-remaining")?.toIntOrNull()
            val quota=left?.let { " · $it MMA requests left" }.orEmpty()
            val reason=rejection(json)
            if (reason!=null) {
                if ("limit" in reason) SportsRequests.limited(MMA)
                report("HTTP $code · $reason$quota",true)
                return null
            }
            if (path=="status") {
                val active=json.child("response").child("subscription").field("active")=="true"
                report("HTTP $code · MMA subscription "+if(active) "active" else "inactive",!active)
            } else report("HTTP $code · ${json.rows("response").size} fights$quota",false)
            json
        } catch (ex:Exception) {
            report(FixtureLog.failure(ex),true)
            null
        } finally { connection.disconnect() }
    }

    fun test(ctx:Context):String {
        val saved=key(ctx)
        if (saved.isBlank()) return "No API-Sports key saved"
        val response=request("status",saved)?.child("response") ?: return "MMA status failed · See log below"
        if (response.child("subscription").field("active")!="true") return "MMA subscription inactive"
        val usage=response.child("requests")
        val used=usage.field("current").toIntOrNull()
        val limit=usage.field("limit_day").toIntOrNull()
        if (used!=null && limit!=null) SportsRequests.allowance(MMA,(limit-used).coerceAtLeast(0),limit)
        return "MMA active"+if (used!=null && limit!=null) " · $used of $limit daily requests used" else ""
    }

    fun sample(ctx: Context): String {
        val account = test(ctx)
        if (!account.startsWith("MMA active")) return account
        val year = java.time.LocalDate.now(java.time.ZoneOffset.UTC).year
        val rows = request("fights?season=$year",key(ctx))?.rows("response")
            ?: return "$account · Fight lookup unavailable"
        val example = rows.firstNotNullOfOrNull { row -> row.field("slug").takeIf(String::isNotBlank) }
        return "$account · ${rows.size} fights in $year" + (example?.let { " · $it" } ?: "")
    }

    internal fun espnCards(root:JsonObject, completed:Boolean=false):List<SportEvent> {
        val format=SimpleDateFormat("yyyy-MM-dd'T'HH:mm",Locale.US).apply { timeZone=TimeZone.getTimeZone("UTC") }
        return root.rows("events").mapNotNull { e ->
            val name=e.field("name")
            val state=e.child("status").child("type")
            if (!promotion.containsMatchIn(name) || (!completed && state.field("state")=="post") || (completed && state.field("state")!="post") ||
                state.field("name") in listOf("STATUS_CANCELED","STATUS_POSTPONED")) return@mapNotNull null
            val start=runCatching { format.parse(e.field("date"))?.time }.getOrNull() ?: return@mapNotNull null
            val fights = e.rows("competitions").asReversed().mapIndexedNotNull { index, fight ->
                val competitors = fight.rows("competitors")
                val fighters = competitors.map { it.child("athlete") }
                if (fighters.size != 2 || fighters.any { it.field("displayName").isBlank() }) return@mapIndexedNotNull null
                fun photo(index: Int): String {
                    val athlete = fighters[index]
                    if (athlete.field("displayName").contains("TBA", true)) return ""
                    return athlete.child("headshot").field("href")
                        .ifBlank { athlete.field("headshot") }.ifBlank {
                            val id = competitors[index].field("id").toLongOrNull()
                                ?: athlete.field("id").toLongOrNull()
                            if (id == null) "" else "https://a.espncdn.com/i/headshots/mma/players/full/$id.png"
                        }
                }
                val type = fight.child("type")
                val group = cardGroup(type.field("text"), type.field("abbreviation"), fight.field("cardSegment"))
                val division = fight.field("weightClass").ifBlank { fight.child("weightClass").field("text") }
                    .ifBlank { type.field("abbreviation").takeIf { group == null }.orEmpty() }
                val resultStatus = fight.child("status").child("type")
                val final = (resultStatus.field("state")=="post" ||
                    (resultStatus.field("state").isBlank() && state.field("state")=="post")) &&
                    !Regex("(?i)cancel|postpon").containsMatchIn(resultStatus.field("name"))
                UfcBout(fighters[0].field("displayName"), fighters[1].field("displayName"),
                    photo(0), photo(1),
                    group, division,
                    fight.child("status").child("type").field("shortDetail"),
                    (index+1).takeUnless { fight.child("status").child("type").field("name") in
                        setOf("STATUS_CANCELED","STATUS_CANCELLED","STATUS_POSTPONED") },
                    winner=competitors.takeIf { final }?.singleOrNull { it.field("winner")=="true" }?.child("athlete")?.field("displayName"),
                    method=fight.child("status").child("type").field("detail").takeIf { final && it.isNotBlank() && it !in setOf("Final","Scheduled") },
                    round=fight.child("status").field("period").takeIf { final && it.isNotBlank() && it!="0" },
                    time=fight.child("status").field("displayClock").takeIf { final && it.isNotBlank() && it!="0:00" },
                    scheduledRounds=fight.field("scheduledRounds").takeIf { it.toIntOrNull() in 1..15 })
            }
            val names=name.substringAfter(": ","").split(Regex("(?i) +vs?\\.? +"),limit=2)
            SportEvent("ufc-espn:"+e.field("id"),names.first().ifBlank { "TBC" },names.getOrNull(1) ?: "TBC",
                name,name,"ufc",start,venue=e.rows("competitions").firstOrNull()?.child("venue")?.field("fullName"),phase=when(state.field("state")) { "in" -> "in"; "post" -> "post"; else -> "pre" },
                broadcasts=SportsMetadata.espnBroadcasts(e), leagueSlug="ufc", bouts=fights.map { it.summary() }, fights=fights,
                eventArtwork=e.child("image").field("href").ifBlank { e.field("image") },
                homeBadge=fights.firstOrNull()?.firstImage, awayBadge=fights.firstOrNull()?.secondImage)
        }.sortedBy { it.start }
    }

    private fun espn(now:Long,completed:Boolean=false):List<SportEvent>? {
        val format=SimpleDateFormat("yyyyMMdd",Locale.US).apply { timeZone=TimeZone.getTimeZone("UTC") }
        val dates=if (completed) format.format(java.util.Date(now-45L*86400000L))+"-"+format.format(java.util.Date(now-86400000L))
            else format.format(java.util.Date(now-86400000L))+"-"+format.format(java.util.Date(now+90*86400000L))
        val path="mma/ufc/scoreboard?dates=$dates&limit=50"
        val cards=runCatching {
            val c=MetadataRoutes.open(URL("https://site.api.espn.com/apis/site/v2/sports/$path"))
            try {
                c.connectTimeout=6000
                c.readTimeout=8000
                val status=SportsRequests.code(ESPN,c)
                if (status !in 200..299) {
                    FixtureLog.add(FixtureTrace("API-MMA","ESPN · GET $path","HTTP $status",true))
                    return@runCatching null
                }
                c.inputStream.bufferedReader().use { espnCards(JsonParser.parseReader(it).asJsonObject,completed) }.also {
                    val bouts = it.flatMap { card -> card.fights.orEmpty() }
                    val photos = bouts.sumOf { bout -> listOf(bout.firstImage, bout.secondImage).count { url -> !url.isNullOrBlank() } }
                    FixtureLog.add(FixtureTrace("API-MMA","ESPN · GET $path",
                        "${it.size} UFC cards · $photos/${bouts.size * 2} fighter image URLs", false))
                }
            } finally { c.disconnect() }
        }.onFailure { FixtureLog.add(FixtureTrace("API-MMA","ESPN · GET $path",FixtureLog.failure(it),true)) }.getOrNull()
        return cards
    }

    fun past(ctx:Context):List<SportEvent> = SportPolicy.read(ctx).order(SportField.Cards).firstNotNullOfOrNull { source ->
        when(source) {
            ESPN -> espn(System.currentTimeMillis(),completed=true)
            DB -> SportsMetadata.ufcPast(ctx)
            else -> null
        }?.takeIf { it.isNotEmpty() }
    }.orEmpty()

    @Synchronized fun upcoming(ctx:Context,force:Boolean):List<SportEvent>? {
        val now=System.currentTimeMillis()
        if (!force && now<expires) return cached
        if (force && now - lastAttempt < 15000L) return cached
        lastAttempt = now
        val calendar=Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        val year=calendar.get(Calendar.YEAR)
        val policy=SportPolicy.read(ctx)
        val result=policy.order(SportField.Cards).firstNotNullOfOrNull { source ->
            when (source) {
                ESPN -> espn(now)
                DB -> runCatching { Sports.ufcSchedule() }.getOrNull()
                else -> {
                    val saved=key(ctx)
                    if (saved.isBlank() || !SportsRequests.ready(MMA)) null else {
                        val first=request("fights?season=$year",saved)
                        val next=if (first!=null && calendar.get(Calendar.MONTH)==Calendar.DECEMBER)
                            request("fights?season=${year+1}",saved) else null
                        cards(first?.rows("response").orEmpty()+next?.rows("response").orEmpty(),now)
                    }
                }
            }?.takeIf { it.isNotEmpty() }
        }
        cached=result?.take(60)?.let { rows ->
            if (rows.any { !it.id.startsWith("tsdb:") }) rows
            else rows.map { it.copy(eventArtwork=null).withArtwork(it,policy) }
        } ?: cached?.filter { it.start>now }?.takeIf { it.isNotEmpty() }?.map { it.copy(savedAt=it.savedAt ?: lastSuccess.takeIf { stamp -> stamp>0 }) }
        if (result!=null) lastSuccess=now
        expires=now+when {
            result==null -> 900000L
            cached.orEmpty().any { now in it.start..it.start+12*3600000L } -> 300000L
            else -> 3600000L
        }
        return cached
    }
}
