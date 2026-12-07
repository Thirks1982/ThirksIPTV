package com.thirks.iptv
import androidx.compose.foundation.verticalScroll

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

data class SportEvent(val id: String, val home: String, val away: String, val title: String,
                      val league: String, val kind: String, val start: Long)  // kind: football | ufc | boxing
data class Standing(val pos: Int, val team: String, val played: Int, val win: Int, val draw: Int, val loss: Int, val gd: Int, val points: Int, val badge: String)


/** Fixtures from TheSportsDB (free community API, key "3"), matched against your own channels and guide. */
object Sports {
    val myTeams = listOf("Manchester United", "Oxford United")
    // Known TheSportsDB team IDs, used directly so the free tier's team-search restriction (search is Arsenal-only) never applies.
    private val teamIds = mapOf("Manchester United" to "133612", "Oxford United" to "134361")
    private val keys = listOf("123", "3")  // 123 is the current free key; 3 is the older test key
    private val gson = Gson()
    private lateinit var file: File
    private val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    @Volatile var events: List<SportEvent> = emptyList(); private set
    @Volatile var updated = 0L; private set
    @Volatile var status = "Not loaded"; private set

    private fun api(path: String): JsonObject {
        var last: Exception = IllegalStateException("no key")
        for (k in keys) try {
            val c = URL("https://www.thesportsdb.com/api/v1/json/$k/$path").openConnection() as HttpURLConnection
            c.connectTimeout = 10000; c.readTimeout = 15000; c.setRequestProperty("User-Agent", "ThirksIPTV/0.5 (Android)")
            return c.inputStream.bufferedReader().use { JsonParser.parseString(it.readText()).asJsonObject }
        } catch (e: Exception) { last = e }
        throw last
    }
    private fun JsonObject.s(k: String) = get(k)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
    private fun JsonObject.list(k: String) = get(k)?.takeIf { it.isJsonArray }?.asJsonArray?.map { it.asJsonObject }.orEmpty()

    private fun parse(o: JsonObject, kind: String): SportEvent? {
        val ts = o.s("strTimestamp").take(19).replace(' ', 'T')
        val t = runCatching { iso.parse(ts)!!.time }.getOrNull()
            ?: runCatching { iso.parse(o.s("dateEvent") + "T" + o.s("strTime").ifBlank { "12:00:00" })!!.time }.getOrNull() ?: return null
        val h = o.s("strHomeTeam"); val a = o.s("strAwayTeam")
        return SportEvent(o.s("idEvent"), h, a, o.s("strEvent").ifBlank { "$h v $a" }, o.s("strLeague"), kind, t)
    }

    @Synchronized fun refresh(ctx: Context, force: Boolean) {
        if (!::file.isInitialized) {
            file = File(ctx.filesDir, "sports.json")
            if (file.exists()) runCatching { events = gson.fromJson(file.readText(), Array<SportEvent>::class.java).toList(); updated = file.lastModified() }
        }
        if (!force && events.isNotEmpty() && System.currentTimeMillis() - updated < 3 * 3600000L) return
        val out = LinkedHashMap<String, SportEvent>(); val failed = mutableListOf<String>()
        fun add(j: JsonObject, kind: String, keep: (SportEvent) -> Boolean = { true }) = j.list("events").forEach { e -> parse(e, kind)?.takeIf(keep)?.let { out[it.id.ifBlank { it.title + it.start }] = it } }
        fun attempt(name: String, block: () -> Unit) { try { block() } catch (e: Exception) { failed += name + " (" + (e.message?.substringBefore(" for URL")?.take(40) ?: e.javaClass.simpleName) + ")" } }
        // The free key limits team search, so my-team fixtures come from league fixture lists instead.
        val cal = java.util.Calendar.getInstance(); val y = cal.get(java.util.Calendar.YEAR)
        val season = if (cal.get(java.util.Calendar.MONTH) >= 6) "$y-${y + 1}" else "${y - 1}-$y"
        attempt("Premier League") { add(api("eventsnextleague.php?id=4328"), "football") }
        attempt("League One") { add(api("eventsnextleague.php?id=4396"), "football") { isMine(it) } }
        attempt("Champions League") { add(api("eventsnextleague.php?id=4480"), "football") }
        attempt("UFC") { add(api("eventsnextleague.php?id=4443"), "ufc") }
        // Direct per-team fixture lookups: the free tier returns one fixture per league, but several fixtures per team.
        teamIds.forEach { (team, id) -> attempt("$team fixtures") { add(api("eventsnext.php?id=$id"), "football") } }
        val now = System.currentTimeMillis()
        val list = out.values.filter { it.start > now - 6 * 3600000L }.sortedBy { it.start }
        if (list.isNotEmpty()) { events = list; updated = now; runCatching { file.writeText(gson.toJson(list)) } }
        status = (if (list.isEmpty()) "No events found" else "${events.size} events") + if (failed.isEmpty()) "" else " · unavailable: ${failed.joinToString()}"
    }

    private val guideChannels = java.util.concurrent.ConcurrentHashMap<String, List<Channel>>()
    private val guideEnd = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val guideText = java.util.concurrent.ConcurrentHashMap<String, String>()
    fun channelsOf(e: SportEvent): List<Channel>? = guideChannels[e.id]
    fun end(e: SportEvent) = guideEnd[e.id] ?: (e.start + duration(e))
    fun isMine(e: SportEvent) = myTeams.any { t -> e.home.equals(t, true) || e.away.equals(t, true) ||
        (e.kind == "guide" && variants(t).any { e.title.lowercase(Locale.ROOT).contains(it) }) }
    fun matches(e: SportEvent, f: String): Boolean {
        val t = (e.league + " " + e.title + " " + (guideText[e.id] ?: "")).lowercase(Locale.ROOT)
        return when (f) { "My teams" -> isMine(e); "Premier League" -> t.contains("premier league"); "Champions League" -> t.contains("champions league")
            "UFC" -> e.kind == "ufc" || t.contains("ufc"); "Boxing" -> e.kind == "boxing" || t.contains("boxing"); else -> true }
    }
    private val sportChan = Regex("(?i)sport|espn|eurosport|tnt|\\bbt\\b|\\bsky\\b|dazn|premier|ppv|box office|viaplay|nba|nfl|nhl|mlb|\\bf1\\b|cricket|rugby|golf|tennis|ufc|fight|boxing|bein|supersport|setanta|mutv|motorsport|racing|football|soccer")
    private val notSport = Regex("(?i)cinema|movie|film|kids|news|drama|series|documentar")
    private val eventTitle = Regex("(?i)(\\sv\\s|\\svs\\.?\\s|\\sversus\\s|\\bufc\\b|\\bboxing\\b|fight night|grand prix|^live\\b|\\blive:)")

    /** Sports listings found in your own guide for the next 48 hours, merged across channels. Needs the EPG loaded. */
    fun guide(live: List<Channel>): List<SportEvent> {
        val now = System.currentTimeMillis(); val horizon = now + 48 * 3600000L
        val found = HashMap<String, MutableList<Channel>>(); val info = HashMap<String, Pair<Prog, String>>()
        for (c in live) {
            val tag = c.group + " " + c.name
            if (!sportChan.containsMatchIn(tag) || notSport.containsMatchIn(tag)) continue
            for (p in Epg.forChannel(c)) {
                if (p.stop <= now || p.start >= horizon || !eventTitle.containsMatchIn(p.title)) continue
                val key = p.title.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9 ]"), "").trim() + "|" + p.start / 600000L
                found.getOrPut(key) { ArrayList() }.add(c); info.putIfAbsent(key, p to c.group)
            }
        }
        return found.map { (k, chs) ->
            val (p, grp) = info.getValue(k); val id = "g:" + k.hashCode()
            guideChannels[id] = chs.distinctBy { it.streamId.ifBlank { it.name } }; guideEnd[id] = p.stop; guideText[id] = p.title + " " + p.desc
            SportEvent(id, "", "", p.title, grp, "guide", p.start) }.sortedBy { it.start }
    }
    /** Drops API fixtures that the guide already lists (the guide version knows the channel). */
    fun merge(api: List<SportEvent>, guide: List<SportEvent>): List<SportEvent> {
        val g = guide.map { it to it.title.lowercase(Locale.ROOT) }
        val keep = api.filter { a -> val hv = variants(a.home); g.none { (ge, t) -> Math.abs(ge.start - a.start) < 3600000L && hv.any { t.contains(it) } } }
        return (guide + keep).sortedBy { it.start }
    }
    fun display(e: SportEvent) = if (e.home.isNotBlank() && e.away.isNotBlank()) "${e.home} v ${e.away}" else e.title
    fun duration(e: SportEvent) = if (e.kind == "football") 2 * 3600000L else 5 * 3600000L

    private fun variants(team: String): List<String> {
        val b = team.lowercase(Locale.ROOT).replace(Regex("\\b(a?fc)\\b"), "").replace(Regex("\\s+"), " ").trim()
        return listOf(b, b.replace("manchester", "man"), b.replace("united", "utd"), b.replace("manchester", "man").replace("united", "utd"),
            b.replace("tottenham hotspur", "spurs"), b.replace("wolverhampton wanderers", "wolves")).distinct().filter { it.length > 2 }
    }
    private val keywords = mapOf(
        "football" to Regex("(?i)premier league|champions league|sky sports (main event|premier|football)|tnt sports|bt sport|prime video|amazon|mutv|football|soccer|viaplay|espn|dazn"),
        "ufc" to Regex("(?i)ufc|fight|dazn|box office|ppv|tnt sports|bt sport|espn|combat"),
        "boxing" to Regex("(?i)boxing|fight|dazn|box office|ppv|sky sports (box|main)|tnt sports|bt sport|espn|combat"))

    /** Best matches first: channel name has both teams, then a guide programme in the event window, then likely sports channels. */
    fun channelsFor(e: SportEvent, live: List<Channel>): List<Pair<Channel, String>> {
        val hv = variants(e.home); val av = variants(e.away); val kw = keywords.getValue(e.kind)
        val words = e.title.lowercase(Locale.ROOT).split(Regex("[^a-z0-9]+")).filter { it.length > 3 && it !in setOf("versus", "fight", "night", "card") }
        fun hit(t: String) = if (e.kind == "football") hv.any { t.contains(it) } || av.any { t.contains(it) } else words.count { t.contains(it) } >= 2
        val from = e.start - 45 * 60000L; val to = e.start + 4 * 3600000L
        val res = ArrayList<Triple<Channel, Int, String>>()
        for (c in live) {
            val n = c.name.lowercase(Locale.ROOT)
            if (hv.isNotEmpty() && av.isNotEmpty() && hv.any { n.contains(it) } && av.any { n.contains(it) }) { res += Triple(c, 100, "Channel name match"); continue }
            val p = Epg.forChannel(c).firstOrNull { it.stop > from && it.start < to && hit(it.title.lowercase(Locale.ROOT)) }
            if (p != null) { res += Triple(c, 90, "Guide: ${p.title.take(45)}"); continue }
            if (kw.containsMatchIn(c.name) || kw.containsMatchIn(c.group)) res += Triple(c, 10, "Sports channel")
        }
        return res.sortedWith(compareByDescending<Triple<Channel, Int, String>> { it.second }.thenBy { it.first.name }).take(40).map { it.first to it.third }
    }

    // ---- League tables (Premier League, Championship) ----
    private lateinit var tableFile: File
    @Volatile var tables: Map<String, List<Standing>> = emptyMap(); private set
    @Volatile var tablesUpdated = 0L; private set
    @Volatile var tablesStatus = "Not loaded"; private set
    private val leagueIds = linkedMapOf("Premier League" to "4328", "Championship" to "4329")

    private fun JsonObject.i(k: String) = listOf(k, k.replaceFirstChar { it.uppercase() }).firstNotNullOfOrNull { key ->
        get(key)?.takeIf { it.isJsonPrimitive }?.asString?.toDoubleOrNull()?.toInt() }

    private fun parseTable(o: JsonObject): Standing? {
        val team = o.s("strTeam").ifBlank { o.s("name") }; if (team.isBlank()) return null
        // TheSportsDB's exact field names have varied by version, so each stat tries several known spellings.
        fun pick(vararg keys: String) = keys.firstNotNullOfOrNull { o.i(it) } ?: 0
        return Standing(
            pos = pick("intRank", "rank", "intStanding"),
            team = team,
            played = pick("intPlayed", "played"),
            win = pick("intWin", "win"),
            draw = pick("intDraw", "draw"),
            loss = pick("intLoss", "loss"),
            gd = pick("intGoalDifference", "goalsdifference", "goaldifference"),
            points = pick("intPoints", "total", "points"),
            badge = o.s("strBadge").ifBlank { o.s("strTeamBadge") })
    }
    @Synchronized fun refreshTables(ctx: Context, force: Boolean) {
        if (!::tableFile.isInitialized) {
            tableFile = File(ctx.filesDir, "sports_tables.json")
            if (tableFile.exists()) runCatching {
                val type = object : com.google.gson.reflect.TypeToken<Map<String, List<Standing>>>() {}.type
                tables = gson.fromJson(tableFile.readText(), type); tablesUpdated = tableFile.lastModified()
            }
        }
        if (!force && tables.isNotEmpty() && System.currentTimeMillis() - tablesUpdated < 6 * 3600000L) return
        val cal = java.util.Calendar.getInstance(); val y = cal.get(java.util.Calendar.YEAR)
        val season = if (cal.get(java.util.Calendar.MONTH) >= 6) "$y-${y + 1}" else "${y - 1}-$y"
        val out = LinkedHashMap<String, List<Standing>>(); val failed = mutableListOf<String>()
        leagueIds.forEach { (name, id) ->
            try {
                val rows = api("lookuptable.php?l=$id&s=$season").list("table").mapNotNull(::parseTable).sortedBy { it.pos }
                if (rows.isNotEmpty()) out[name] = rows
            } catch (e: Exception) { failed += name }
        }
        if (out.isNotEmpty()) { tables = out; tablesUpdated = System.currentTimeMillis(); runCatching { tableFile.writeText(gson.toJson(tables)) } }
        tablesStatus = (if (out.isEmpty()) "No tables loaded" else "${out.size} table(s) loaded") + if (failed.isEmpty()) "" else " · unavailable: ${failed.joinToString()}"
    }
    fun isMineTeam(name: String) = myTeams.any { it.equals(name, true) }
}

@Composable
fun SportsScreen(live: List<Channel>, play: (Channel) -> Unit, switch: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var rev by remember { mutableStateOf(0) }; var busy by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("All") }; var picked by remember { mutableStateOf<SportEvent?>(null) }
    fun load(force: Boolean) { if (!busy) scope.launch { busy = true; withContext(Dispatchers.IO) { runCatching { Sports.refresh(ctx, force) } }; busy = false; rev++ } }
    LaunchedEffect(Unit) { load(false) }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { runCatching { Sports.refreshTables(ctx, false) } } }
    val fmt = remember { SimpleDateFormat("EEE d MMM · HH:mm", Locale.UK) }
    val blue = Color(0xFF38BDF8); val muted = Color(0xFF8FA3B5)
    val guideEvents by produceState<List<SportEvent>>(emptyList(), live.size, rev) { value = withContext(Dispatchers.Default) { Sports.guide(live) } }
    val shown = remember(rev, filter, guideEvents) { Sports.merge(Sports.events, guideEvents).filter { Sports.matches(it, filter) } }
    Column(Modifier.fillMaxSize()) {
        switch()
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("All", "My teams", "Premier League", "Champions League", "UFC", "Boxing").forEach { f -> FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f) }) }
            TextButton(onClick = { load(true) }, enabled = !busy) { Text(if (busy) "Updating…" else "Refresh") }
        }
        Text(if (guideEvents.isEmpty()) "No sports listings in your guide yet. Refresh the EPG under Live TV > Guide." else "${guideEvents.size} listings from your guide", color = muted, style = MaterialTheme.typography.labelSmall)
        Text(Sports.status + if (Sports.updated > 0) " · updated ${fmt.format(Sports.updated)}" else "", color = muted, style = MaterialTheme.typography.labelSmall)
        if (shown.isEmpty() && !busy) Text("No events for this filter. Tap Refresh, or check your connection.", color = muted)
        val now = System.currentTimeMillis()
        val liveNow = shown.filter { now in it.start..Sports.end(it) }
        val upcoming = shown.filter { it.start > now }
        @Composable fun EventCard(e: SportEvent) {
            val on = System.currentTimeMillis() in e.start..Sports.end(e)
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF14263C)).clickable { picked = e }.padding(12.dp)) {
                Text(Sports.display(e), fontWeight = FontWeight.Bold, color = Color.White)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (on) Text("● LIVE", color = Color(0xFFFF3B30), style = MaterialTheme.typography.labelMedium)
                    Text(fmt.format(e.start), color = blue, style = MaterialTheme.typography.labelMedium)
                    Text(e.league + if (Sports.isMine(e)) " · My team" else "", color = muted, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (liveNow.isNotEmpty()) { item { Text("● LIVE NOW · ${liveNow.size}", color = Color(0xFFFF3B30), fontWeight = FontWeight.Bold) }; items(liveNow) { EventCard(it) } }
            item { Text("UPCOMING · ${upcoming.size}", color = blue, fontWeight = FontWeight.Bold) }
            if (upcoming.isEmpty()) item { Text("No upcoming events for this filter.", color = muted) }
            items(upcoming) { EventCard(it) }
        }
    }
    picked?.let { e ->
        val matches by produceState<List<Pair<Channel, String>>?>(null, e) { value = withContext(Dispatchers.Default) { Sports.channelsOf(e)?.map { it to "On air in your guide" } ?: Sports.channelsFor(e, live) } }
        AlertDialog(onDismissRequest = { picked = null }, title = { Text(Sports.display(e)) },
            text = {
                val m = matches
                when {
                    m == null -> Text("Searching your channels…")
                    m.isEmpty() -> Text("No matching channels in your visible Live TV groups. Check group visibility or your profile filter.")
                    else -> LazyColumn(Modifier.heightIn(max = 360.dp)) { items(m) { (c, why) ->
                        TextButton(onClick = { play(c); picked = null }) { Column { Text(c.name); Text(why, color = muted, style = MaterialTheme.typography.labelSmall) } } } }
                }
            },
            confirmButton = { TextButton(onClick = { picked = null }) { Text("Close") } })
    }
}

@Composable fun TablesScreen() {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var rev by remember { mutableStateOf(0) }; var busy by remember { mutableStateOf(false) }
    fun load() { if (!busy) scope.launch { busy = true; withContext(Dispatchers.IO) { runCatching { Sports.refreshTables(ctx, true) } }; busy = false; rev++ } }
    val muted = Color(0xFF8FA3B5); val blue = Color(0xFF38BDF8)
    val fmt = remember { SimpleDateFormat("d MMM, HH:mm", Locale.UK) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row { TextButton(onClick = { load() }, enabled = !busy) { Text(if (busy) "Updating…" else "Refresh tables") } }
        Text(Sports.tablesStatus + if (Sports.tablesUpdated > 0) " · updated ${fmt.format(Sports.tablesUpdated)}" else "", color = muted, style = MaterialTheme.typography.labelSmall)
        if (Sports.tables.isEmpty() && !busy) Text("No tables yet. Tap Refresh tables.", color = muted)
        Sports.tables.forEach { (league, rows) ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF14263C)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(league, fontWeight = FontWeight.Bold, color = blue, style = MaterialTheme.typography.titleMedium)
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Text("#", Modifier.width(24.dp), color = muted, style = MaterialTheme.typography.labelSmall)
                    Text("Team", Modifier.weight(1f), color = muted, style = MaterialTheme.typography.labelSmall)
                    Text("P", Modifier.width(28.dp), color = muted, style = MaterialTheme.typography.labelSmall)
                    Text("GD", Modifier.width(36.dp), color = muted, style = MaterialTheme.typography.labelSmall)
                    Text("Pts", Modifier.width(36.dp), color = muted, style = MaterialTheme.typography.labelSmall)
                }
                rows.forEach { r ->
                    val mine = Sports.isMineTeam(r.team)
                    Row(Modifier.fillMaxWidth().background(if (mine) Color(0x2238BDF8) else Color.Transparent, RoundedCornerShape(6.dp)).padding(vertical = 4.dp, horizontal = 2.dp)) {
                        Text("${r.pos}", Modifier.width(24.dp), color = Color.White, fontWeight = if (mine) FontWeight.Bold else FontWeight.Normal)
                        Text(r.team, Modifier.weight(1f), color = Color.White, fontWeight = if (mine) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Text("${r.played}", Modifier.width(28.dp), color = Color.White)
                        Text(if (r.gd > 0) "+${r.gd}" else "${r.gd}", Modifier.width(36.dp), color = Color.White)
                        Text("${r.points}", Modifier.width(36.dp), color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
