package com.thirks.iptv

import android.content.Context
import com.google.gson.JsonObject
import java.time.Instant
import java.time.ZoneOffset

/** Football enrichment for privately configured SoccersAPI accounts. */
internal object SoccersData {
    private val api = PersonalSportsApi(SOCCER,"soccersapi","https://api.soccersapi.com/v2.2","data")
    fun configured(ctx: Context) = api.configured(ctx)
    fun saveKey(ctx: Context,value: String) = api.saveKey(ctx,value)
    fun allowanceText(ctx: Context) = api.allowanceText(ctx)

    private fun id(text: String) = text.toLongOrNull()?.takeIf { it>0 }?.toString()

    private fun league(ctx: Context,event: SportEvent): JsonObject? {
        if (!configured(ctx) || !SportsCompetitionPrefs.includes(ctx,event.leagueSlug)) return null
        val country = SportsCompetitionPrefs.country(event.leagueSlug)
        val name = Sports.homeLeagues[event.leagueSlug] ?: event.league
        return api.fetch(ctx,"leagues/?t=list",7*SPORTS_DAY)?.rows("data")?.singleOrNull {
            SportIdentity.canonical(it.field("name"))==SportIdentity.canonical(name) &&
                (it.child("country").field("name").equals(country,true) ||
                    (event.leagueSlug.startsWith("uefa.") && it.child("continent").field("name")=="Europe"))
        }
    }

    private fun standings(ctx: Context,event: SportEvent): Pair<String,List<JsonObject>>? {
        val league = league(ctx,event) ?: return null
        val season = id(league.field("id_current_season")) ?: return null
        val root = api.fetch(ctx,"leagues/?t=standings&season_id=$season",24*3600000L)?.child("data")
            ?.takeIf { it.field("season_id")==season && it.field("league_id")==league.field("id") &&
                it.field("has_groups") in setOf("0","false") } ?: return null
        return season to root.rows("standings")
    }

    fun table(ctx: Context,event: SportEvent): List<Standing> =
        standings(ctx,event)?.second.orEmpty().mapNotNull { row ->
            val team = row.field("team_name")
            val values = row.child("overall")
            fun count(key: String) = values.field(key).toIntOrNull()
            if (team.isBlank()) return@mapNotNull null
            Standing(count("position") ?: return@mapNotNull null,team,count("games_played") ?: return@mapNotNull null,
                count("won") ?: return@mapNotNull null,count("draw") ?: return@mapNotNull null,
                count("lost") ?: return@mapNotNull null,count("goals_diff") ?: return@mapNotNull null,
                count("points") ?: return@mapNotNull null,"",count("goals_scored"),count("goals_against"),
                row.field("recent_form").takeIf(String::isNotBlank))
        }.distinctBy { it.pos }.sortedBy { it.pos }

    fun squad(ctx: Context,event: SportEvent,team: String): List<JsonObject> {
        val (season,table) = standings(ctx,event) ?: return emptyList()
        val row = table.singleOrNull { SportIdentity.team(it.field("team_name"))==SportIdentity.team(team) }
        val teamId = id(row?.field("team_id").orEmpty()) ?: return emptyList()
        val confirmation = api.fetch(ctx,"teams/?t=info&id=$teamId",7*SPORTS_DAY)?.child("data")
        if (confirmation?.field("id")!=teamId ||
            listOf(confirmation.field("name"),confirmation.field("common_name")).none { SportIdentity.team(it)==SportIdentity.team(team) } ||
            confirmation.get("current_seasons")?.takeIf { it.isJsonArray }?.asJsonArray?.none { it.isJsonPrimitive && it.asString==season } != false)
            return emptyList()
        val root = api.fetch(ctx,"teams/?t=squad&id=$teamId&season_id=$season",7*SPORTS_DAY)?.child("data") ?: return emptyList()
        return squadRows(root,season)
    }

    internal fun squadRows(root: JsonObject,season: String): List<JsonObject> =
        root.rows("squad").mapNotNull { member ->
            val player = member.child("player")
            val playerId = id(player.field("id")) ?: return@mapNotNull null
            val name = player.field("name")
            if (name.isBlank()) return@mapNotNull null
            JsonObject().apply {
                addProperty("idPlayer",playerId)
                addProperty("strPlayer",name)
                addProperty("strNumber",member.field("number"))
                addProperty("strPosition",when(member.field("position")) {
                    "G" -> "Goalkeepers"
                    "D" -> "Defenders"
                    "M" -> "Midfielders"
                    "F" -> "Forwards"
                    else -> "Other"
                })
                addProperty("soccerSeason",season)
            }
        }.groupBy { it.field("idPlayer") }.values.mapNotNull { it.distinct().singleOrNull() }

    fun player(ctx: Context, reference: AthleteReference): JsonObject? {
        val id = id(reference.id) ?: return null
        val root = api.fetch(ctx,"players/?t=info&id=$id",FINAL_TTL)?.child("data") ?: return null
        if (root.field("id")!=id || SportIdentity.canonical(root.field("name"))!=SportIdentity.canonical(reference.name)) return null
        return JsonObject().apply {
            addProperty("strNationality",root.child("country").field("name"))
            addProperty("dateBorn",root.field("birthday"))
            addProperty("strPosition",root.field("position"))
            addProperty("strNumber",root.field("shirtnumber"))
            addProperty("strHeight",root.field("height").takeIf(String::isNotBlank)?.let { "$it cm" })
            addProperty("strWeight",root.field("weight").takeIf(String::isNotBlank)?.let { "$it kg" })
            add("career",root.get("roles"))
        }
    }

    fun playerStats(ctx: Context, reference: AthleteReference): List<String> {
        val id = id(reference.id) ?: return emptyList()
        val season = id(reference.soccerSeason.orEmpty()) ?: return emptyList()
        val row = api.fetch(ctx,"stats/?t=player&id=$id&season_id=$season",SPORTS_DAY)
            ?.child("data")?.takeIf { it.field("id")==id } ?: return emptyList()
        val values = listOf("Appearances" to row.child("matches").child("played").field("total"),
            "Starts" to row.child("matches").child("starting").field("total"),"Minutes" to row.field("minutes_played"),
            "Goals" to row.child("goals").field("total"),"Assists" to row.child("assists").field("total"),
            "Shots" to row.child("shots").field("total"))
        return values.mapNotNull { (label,value) -> value.takeIf(String::isNotBlank)?.let { "$label · $it" } }
    }

    fun broadcastSample(ctx: Context): String {
        if (!configured(ctx)) return "Add a SoccersAPI key to test."
        val date = java.time.LocalDate.now(ZoneOffset.UTC)
        val response = api.fetch(ctx,"broadcast/?t=schedule&d=$date&include=tvs",0L)
            ?: return "No broadcaster data returned. Check key, access and quota."
        val events = response.rows("data")
        val names = events.flatMap { it.rows("tvs") }.map { it.field("name") }.filter { it.isNotBlank() }
        return "$date · ${events.size} fixtures · ${names.size} TV entries" +
            names.distinct().take(3).joinToString(", ").let { if (it.isEmpty()) "" else " · $it" }
    }

    private fun listing(ctx: Context,event: SportEvent): JsonObject? {
        if (event.kind!="football" || !configured(ctx) || !SportsCompetitionPrefs.includes(ctx,event.leagueSlug)) return null
        val league = league(ctx,event)?.field("id") ?: return null
        val date = Instant.ofEpochMilli(event.start).atZone(ZoneOffset.UTC).toLocalDate()
        return api.fetch(ctx,"broadcast/?t=schedule&d=$date&include=tvs",6*3600000L)
            ?.rows("data")?.singleOrNull { matches(event,league,it) }
    }

    internal fun matches(event: SportEvent, league: String, row: JsonObject): Boolean {
        if (id(row.field("id"))==null || row.field("deleted")=="1" || row.child("league").field("id")!=league) return false
        val time = row.child("time").field("timestamp").toLongOrNull()?.times(1000L) ?: return false
        return SportIdentity.same(event,event.copy(id="soccer:"+row.field("id"), start=time,
            home=row.child("teams").child("home").field("name"),away=row.child("teams").child("away").field("name")))
    }

    fun broadcasters(ctx: Context,event: SportEvent): List<EventBroadcast> =
        listing(ctx,event)?.rows("tvs").orEmpty().mapNotNull {
            val name=it.field("name")
            val country=it.child("country").field("name").ifBlank { it.child("country").field("cc") }
            if (name.isBlank() || country.isBlank() || name.contains("radio",true)) null
            else EventBroadcast(country,name,SOCCER,SportsChannelMatching.isLinearService(name),
                streaming=SportsChannelMatching.isStreamingService(name))
        }.distinct()

    fun details(ctx: Context,event: SportEvent): Sports.MatchDetails? {
        val listing = listing(ctx,event) ?: return null
        val fixture = id(listing.field("id")) ?: return null
        val ttl = if (event.phase=="post") FINAL_TTL else 3600000L
        val policy = SportPolicy.read(ctx)
        val stats = if (!policy.allows(SportField.Stats,SOCCER)) emptyList() else {
            val row = api.fetch(ctx,"fixtures/?t=info&id=$fixture&include=stats",ttl)?.child("data")
                ?.takeIf { it.field("id")==fixture && matches(event,listing.child("league").field("id"),it) }
            if (row==null) emptyList() else {
                fun side(key: String) = row.rows("stats").singleOrNull {
                    it.field("team_id")==row.child("teams").child(key).field("id")
                }
                val home = side("home")
                val away = side("away")
                listOf("possessionpercent" to "Possession %","xg" to "Expected goals","shots_total" to "Shots",
                    "shots_on_target" to "Shots on target","passing_accuracy" to "Passing accuracy %",
                    "corners" to "Corners","fouls" to "Fouls","offsides" to "Offsides").mapNotNull { (key,label) ->
                    val h = home?.field(key).orEmpty()
                    val a = away?.field(key).orEmpty()
                    if (h.isNotBlank() || a.isNotBlank()) Comparison(label,h,a) else null
                }
            }
        }
        val squads = if (!policy.allows(SportField.Lineups,SOCCER)) emptyList() else {
            val row = api.fetch(ctx,"fixtures/?t=match_lineups&id=$fixture",ttl)?.child("data")
            listOf("home" to event.home,"away" to event.away).mapNotNull { (key,name) ->
                val side = row?.child(key) ?: return@mapNotNull null
                val confirmed = side.field("confirmed_formation") in setOf("1","true")
                if (!confirmed) return@mapNotNull null
                val starters = side.rows("squad").mapIndexedNotNull { index, member ->
                    val player = member.child("player")
                    val playerId = id(player.field("id")) ?: return@mapIndexedNotNull null
                    val display = player.field("name").takeIf(String::isNotBlank) ?: return@mapIndexedNotNull null
                    val line = when(member.field("position")) { "G" -> 1; "D" -> 2; "M" -> 3; "F" -> 4; else -> 0 }
                    SquadMember("soccersapi:$playerId",display,member.field("number"),line,index,"")
                }.distinctBy { it.id }
                Squad(name,side.field("formation"),"",starters,emptyList()).takeIf { starters.size==11 }
            }.takeIf { it.size==2 }.orEmpty()
        }
        return if (stats.isEmpty() && squads.isEmpty()) null else Sports.MatchDetails("",emptyList(),emptyList(),
            centre=MatchCentreData(squads,stats,emptyList(),""))
    }
}
