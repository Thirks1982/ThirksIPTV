package com.thirks.iptv

import android.content.Context
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneOffset

/** Shared static metadata and matched event artwork cache. */
internal object SportsMetadata {
    private fun encode(name: String) = URLEncoder.encode(name,"UTF-8")

    @Synchronized private fun lookup(ctx: Context, path: String, ttl: Long = 7*SPORTS_DAY, cacheOnly: Boolean = false, persistEmpty: Boolean = false): JsonObject? {
        val file = File(ctx.cacheDir,"sport_static_${java.util.UUID.nameUUIDFromBytes(path.toByteArray())}.json")
        val cached = runCatching {
            check(file.length() in 1..1048576L)
            file.bufferedReader().use { JsonParser.parseReader(it).asJsonObject }
        }.getOrNull()
        if (cached != null && freshSports(System.currentTimeMillis(),file.lastModified(),ttl)) return cached
        if (cacheOnly) return null
        return runCatching { Sports.tsdbApi(path,ttl) }.getOrNull()?.also { result ->
            if ((persistEmpty && result.has("tvevent") && !result.has("error") && !result.has("errors")) || result.entrySet().any { it.value.isJsonArray && it.value.asJsonArray.size()>0 }) {
                runCatching {
                    writeSportsCache(file,result.toString())
                    trimSportsCache(ctx.cacheDir,"sport_static_",96)
                }
            }
        } ?: cached.takeUnless { persistEmpty }
    }

    fun player(ctx: Context, report: PlayerReport): JsonObject? {
        if (report.id.toLongOrNull()==null) return null
        val key = "player:football:api:${report.id}:tsdb"
        val id = SportIdentity.lookup(ctx,key) ?: run {
            val rows = lookup(ctx,"searchplayers.php?p=${encode(report.name)}")?.rows("player").orEmpty()
            SportIdentity.player(report.name,report.team,rows)?.field("idPlayer")
        } ?: return null
        val rows = lookup(ctx,"lookupplayer.php?id=$id")?.rows("players").orEmpty()
        val player = SportIdentity.player(report.name,report.team,rows) ?: return null
        if (player.field("idPlayer") != id || !SportIdentity.remember(ctx,mapOf(key to id,
                "player:football:tsdb:$id:api" to report.id))) return null
        return player
    }

    internal fun matchingEvents(event: SportEvent, league: String, root: JsonObject): List<SportEvent> =
        (root.rows("events") + root.rows("event"))
            .filter { it.field("idLeague")==league }
            .mapNotNull { Sports.parseTsdb(it,event.kind)?.copy(leagueSlug=event.leagueSlug) }
            .filter { SportIdentity.same(event,it) }

    fun event(ctx: Context, event: SportEvent, cacheOnly: Boolean = false, artwork: Boolean = false): SportEvent? {
        if (!SportIdentity.validTime(event.start)) return null
        val league = when(event.kind) {
            "football" -> Sports.dbLeague(event.leagueSlug) ?: return null
            "ufc" -> "4443"
            "boxing" -> "4445"
            else -> return null
        }
        val id = SportIdentity.event(ctx,event,"tsdb")?.substringAfter(':')?.toLongOrNull()
        val day = Instant.ofEpochMilli(event.start).atZone(ZoneOffset.UTC).toLocalDate()
        val schedule = "eventsday.php?d=$day&l=$league"
        val daily = lookup(ctx,schedule,3600000L,cacheOnly=cacheOnly || id!=null)
        val matches = daily?.let { matchingEvents(event,league,it) }.orEmpty()
        if (matches.size>1) return null

        // The day feed can be truncated. Try one dated search only for missing football art.
        // A saved ID takes precedence for network lookups, even when the day cache is partial.
        val candidate = matches.singleOrNull() ?: run {
            val search = artwork && event.kind=="football" && event.home.isNotBlank() && event.away.isNotBlank()
            val result = if (search && (daily!=null || cacheOnly || id!=null)) {
                val pair = encode("${event.home} vs ${event.away}".replace(' ','_'))
                lookup(ctx,"searchevents.php?e=$pair&d=$day",3600000L,cacheOnly=cacheOnly || id!=null)
            } else null
            val found = result?.let { matchingEvents(event,league,it) }.orEmpty()
            if (found.size>1) return null
            found.singleOrNull() ?: id?.let {
                lookup(ctx,"lookupevent.php?id=$it",3600000L,cacheOnly)
                    ?.let { root -> matchingEvents(event,league,root).singleOrNull() }
            }
        } ?: return null
        if (id != null && candidate.id != "tsdb:$id") return null
        if (!SportIdentity.link(ctx,event,candidate)) return null
        return candidate
    }

    // Explicit consumers only. No Home polling, channel inference or navigation.
    fun boxing(ctx:Context, completed:Boolean):List<SportEvent> {
        if (!SportPolicy.read(ctx).allows(SportField.Boxing,DB)) return emptyList()
        val endpoint=if (completed) "eventspastleague" else "eventsnextleague"
        val data=lookup(ctx,"$endpoint.php?id=4445",3600000L) ?: return emptyList()
        return boxingRows(data,completed)
    }

    internal fun boxingRows(root:JsonObject, completed:Boolean=false) = root.rows("events").filter {
        it.field("idLeague")=="4445" && it.field("strEvent").isNotBlank()
    }.mapNotNull { raw ->
        val event=Sports.parseTsdb(raw,"boxing") ?: return@mapNotNull null
        val a=SportIdentity.canonical(event.home)
        val b=SportIdentity.canonical(event.away)
        val title=SportIdentity.canonical(event.title)
        val verified=a.isNotBlank() && b.isNotBlank() && a!=b && title.contains(a) && title.contains(b)
        event.copy(leagueSlug="boxing",score="",phase=if (completed) "post" else event.phase,
            fights=if (verified) listOf(UfcBout(event.home,event.away,null,null,"Main event",null,null,billing=1)) else null)
    }
        .groupBy { it.id }.values.mapNotNull { it.distinct().singleOrNull() }

    fun fighter(ctx: Context, name: String, sport: String): JsonObject? {
        if (name.isBlank() || sport !in setOf("ufc","boxing")) return null
        val matches = lookup(ctx,"searchplayers.php?p=${encode(name)}")?.rows("player").orEmpty()
            .filter { it.field("strSport") in setOf("Fighting","Boxing") && SportIdentity.canonical(it.field("strPlayer"))==SportIdentity.canonical(name) }
        val id = matches.singleOrNull()?.field("idPlayer")?.toLongOrNull()?.toString() ?: return null
        return playerByTsdbId(ctx,id)
    }

    fun ufcPast(ctx: Context): List<SportEvent> {
        if (!SportPolicy.read(ctx).allows(SportField.Cards,DB)) return emptyList()
        val data=lookup(ctx,"eventspastleague.php?id=4443",3600000L) ?: return emptyList()
        return data.rows("events").filter { it.field("idLeague")=="4443" }
            .mapNotNull { Sports.parseTsdb(it,"ufc")?.copy(leagueSlug="ufc") }
    }

    fun featuredBroadcasters(ctx: Context, target: SportEvent, policy: SportPolicy): List<EventBroadcast> {
        val scheduleListings = target.broadcasts.orEmpty().filter { policy.allows(SportField.TV,it.source) }
        if (!policy.allows(SportField.TV,DB)) return scheduleListings
        val id = (if (target.id.startsWith("tsdb:")) target.id else SportIdentity.event(ctx,target,"tsdb"))
            ?.substringAfter(':')?.toLongOrNull() ?: return scheduleListings
        val cached = lookup(ctx,"lookuptv.php?id=$id",3600000L,cacheOnly=true)
        return scheduleListings + cached?.let { tvRows(it,id) }.orEmpty()
    }

    fun broadcasters(ctx: Context, target: SportEvent, refresh: Boolean = false): List<EventBroadcast> {
        return SportPolicy.read(ctx).order(SportField.TV).flatMap { source ->
            broadcaster(ctx,target,source,refresh)
        }.distinctBy { listOf(it.territory.lowercase(),it.service.lowercase(),it.linear.toString(),it.language,it.segment,it.streaming.toString()) }
    }

    fun broadcaster(ctx: Context, target: SportEvent, source: String, refresh: Boolean = false): List<EventBroadcast> =
        when (source) {
            SOCCER -> if (target.kind=="football") SoccersData.broadcasters(ctx,target) else emptyList()
            UFCAL -> if (target.kind=="ufc") UfCalendar.detail(ctx,target).broadcasts.orEmpty().filter { it.source==UFCAL } else emptyList()
            BOXER -> if (target.id.startsWith("boxerbook:")) Boxerbook.detail(ctx,target,refresh).broadcasts.orEmpty().filter { it.source==BOXER } else emptyList()
            ESPN -> target.broadcasts.orEmpty().filter { it.source==ESPN }
            DB -> {
                val verified = if (!SportIdentity.validTime(target.start)) null
                    else if (target.id.startsWith("tsdb:")) target else event(ctx,target,artwork=true)
                val id = verified?.id?.removePrefix("tsdb:")?.toLongOrNull()
                id?.let { eventId -> lookup(ctx,"lookuptv.php?id=$eventId",if (refresh) 0L else 3600000L,persistEmpty=true)
                    ?.let { tvRows(it,eventId) } }.orEmpty()
            }
            else -> emptyList()
        }

    internal fun espnBroadcasts(row: JsonObject): List<EventBroadcast> =
        row.rows("competitions").flatMap { it.rows("geoBroadcasts") }.mapNotNull {
            val territory = it.field("region")
            val service = it.child("media").field("shortName")
            if (territory.isBlank() || service.isBlank()) null else EventBroadcast(
                territory, service, ESPN, it.child("type").field("shortName").equals("TV",true),
                language=it.field("lang"), streaming=it.child("type").field("shortName").equals("STREAMING",true))
        }.distinct()

    internal fun espnTvRows(target: SportEvent, row: JsonObject?): List<EventBroadcast> {
        val prefix = when(target.kind) {
            "football" -> "espn:"
            "ufc" -> "ufc-espn:"
            else -> return emptyList()
        }
        return if (row!=null && row.field("id").isNotBlank() && target.id==prefix+row.field("id"))
            espnBroadcasts(row) else emptyList()
    }

    internal fun tvRows(root: JsonObject, id: Long) = root.rows("tvevent").filter {
        it.field("idEvent").toLongOrNull()==id && it.field("strCountry").isNotBlank() && it.field("strChannel").isNotBlank()
    }.map {
        val service = it.field("strChannel")
        EventBroadcast(it.field("strCountry"),service,DB,SportsChannelMatching.isLinearService(service),
            logo=it.field("strLogo"), language=it.field("strLanguage"),
            segment=cardGroup(it.field("strCardSegment")).orEmpty(),streaming=SportsChannelMatching.isStreamingService(service))
    }.distinct()

    fun rights(ctx: Context, event: SportEvent): List<CompetitionBroadcastRight> {
        if (event.kind!="football" || !SportPolicy.read(ctx).allows(SportField.TV,DB) ||
            !SportIdentity.validTime(event.start)) return emptyList()
        val league = Sports.dbLeague(event.leagueSlug) ?: return emptyList()
        val row = lookup(ctx,"lookupleague.php?id=$league")?.rows("leagues")
            ?.singleOrNull { it.field("idLeague")==league } ?: return emptyList()
        return SportsChannelMatching.datedRights(event,row.field("strTvRights"))
    }

    /** Explicit team-page lookup, requiring one unique matched identity in the competition. */
    fun teamPage(ctx: Context, event: SportEvent, name: String): JsonObject? {
        val home = SportIdentity.team(event.home)==SportIdentity.team(name)
        val away = SportIdentity.team(event.away)==SportIdentity.team(name)
        if (!home && !away) return null
        val side = if (home) event.homeId else event.awayId
        val source = event.id.substringBefore(':')
        val league = Sports.dbLeague(event.leagueSlug)
        val mapped = if (source=="tsdb") side else side?.let { SportIdentity.lookup(ctx,"team:football:$source:$it:tsdb") }
        val path = mapped?.let { "lookupteam.php?id=$it" } ?: "searchteams.php?t=${encode(name)}"
        return lookup(ctx,path)?.rows("teams")?.filter {
            it.field("strSport")=="Soccer" && SportIdentity.team(it.field("strTeam"))==SportIdentity.team(name) &&
                (if (mapped!=null) it.field("idTeam")==mapped else league!=null && it.field("idLeague")==league)
        }?.singleOrNull()
    }

    /** Roster is loaded only when the team Squad tab is opened. */
    fun squad(ctx: Context, teamId: String): List<JsonObject> {
        if (teamId.toLongOrNull()==null) return emptyList()
        val root = lookup(ctx,"lookup_all_players.php?id=$teamId") ?: return emptyList()
        return squadRows(root,teamId)
    }

    internal fun squadRows(root: JsonObject, teamId: String): List<JsonObject> =
        (root.rows("player") + root.rows("players")).filter {
            it.field("idPlayer").toLongOrNull()?.let { id -> id>0 } == true &&
                it.field("strPlayer").isNotBlank() && it.field("idTeam")==teamId &&
                it.field("strSport") in setOf("","Soccer")
        }.groupBy { it.field("idPlayer") }.values.mapNotNull { it.distinct().singleOrNull() }

    fun playerByTsdbId(ctx: Context, id: String): JsonObject? {
        if (id.toLongOrNull()==null) return null
        return lookup(ctx,"lookupplayer.php?id=$id")?.rows("players")?.singleOrNull { it.field("idPlayer")==id }
    }

    fun cachedClubArt(ctx: Context, event: SportEvent, shape: SportShape): List<String> {
        val id = if (event.id.startsWith("tsdb:")) event.homeId
            else SportIdentity.mappedTeam(ctx,event,event.homeId,"tsdb")
        val league = Sports.dbLeague(event.leagueSlug)
        val paths = listOfNotNull(id?.let { "lookupteam.php?id=$it" }, "searchteams.php?t=${encode(event.home)}")
        for (path in paths) {
            val team = lookup(ctx,path,cacheOnly=true)?.rows("teams")?.singleOrNull {
                it.field("strSport")=="Soccer" && SportIdentity.team(it.field("strTeam"))==SportIdentity.team(event.home) &&
                    (if (id!=null) it.field("idTeam")==id else league!=null && it.field("idLeague")==league)
            } ?: continue
            val fields = listOf("strBanner","strStadiumThumb")
            return (if (shape==SportShape.Strip) fields else fields.reversed())
                .map { team.field(it) }.filter { it.startsWith("https://") }
        }
        return emptyList()
    }

    fun info(ctx: Context, event: SportEvent, field: SportField, home: Boolean): String {
        val policy = SportPolicy.read(ctx)
        val name = if (home) event.home else event.away
        val side = if (home) event.homeId else event.awayId
        val source = event.id.substringBefore(':')
        val league = Sports.dbLeague(event.leagueSlug)
        for (provider in policy.order(field)) {
            if (provider != DB) {
                if ((source=="espn" && provider==ESPN) || (source=="api" && provider==FOOT))
                    return "$provider · " + if (field==SportField.Competition) event.league else name
                continue
            }
            if (field == SportField.Competition && league != null) {
                val row = lookup(ctx,"lookupleague.php?id=$league")?.rows("leagues")?.singleOrNull()
                if (row?.field("idLeague")==league)
                    return listOf(DB,row.field("strLeague"),row.field("strCountry")).filter(String::isNotBlank).joinToString(" · ")
            } else if (field == SportField.Team && !side.isNullOrBlank()) {
                val key = "team:football:$source:$side:tsdb"
                val id = if (source=="tsdb") side else SportIdentity.lookup(ctx,key)
                val path = if (id!=null) "lookupteam.php?id=$id" else "searchteams.php?t=${encode(name)}"
                val row = lookup(ctx,path)?.rows("teams")?.filter {
                    it.field("strSport")=="Soccer" && SportIdentity.team(it.field("strTeam"))==SportIdentity.team(name) &&
                        (if (id!=null) it.field("idTeam")==id else league!=null && it.field("idLeague")==league)
                }?.singleOrNull() ?: continue
                val target = row.field("idTeam").toLongOrNull()?.toString() ?: continue
                if (!SportIdentity.remember(ctx,mapOf(key to target,"team:football:tsdb:$target:$source" to side))) continue
                return listOf(DB,row.field("strTeam"),row.field("strStadium")).filter(String::isNotBlank).joinToString(" · ")
            }
        }
        return "No verified metadata"
    }
}
