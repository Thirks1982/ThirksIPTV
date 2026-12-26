package com.thirks.iptv

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson

data class WatchProgress(val item: Channel, val pos: Long, val dur: Long, val ts: Long, val hidden: Boolean = false) {
    fun showOnHome() = !hidden && (dur <= 0 || dur - pos >= 600_000L)
}

fun fmtTime(ms: Long): String {
    val s = ms / 1000; val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

/** Recently watched, watchlist and resume positions, kept on the device. */
object Library {
    private lateinit var p: SharedPreferences
    private val gson = Gson()
    private val watched = androidx.compose.runtime.mutableStateOf(emptySet<String>())
    val watchedMovies: Set<String> get() = watched.value

    // Match different quality copies of the same title while separating remakes.
    fun movieKey(c:Channel):String {
        val (title,year)=Ratings.clean(c.name)
        return if (title.isBlank()) id(c) else title.lowercase(java.util.Locale.ROOT)+"|"+year.orEmpty()
    }
    fun isWatched(c:Channel) = c.type=="movie" && movieKey(c) in watchedMovies
    fun completedMovie(c:Channel,pos:Long,dur:Long) = c.type=="movie" && dur>0 &&
        (pos>=dur || (pos>=30000L && dur-pos<600000L))

    fun init(ctx: Context) {
        p = ctx.getSharedPreferences("library", 0)
        val saved = p.getStringSet("watchedMovies",null)
        if (saved!=null) watched.value=saved.toSet()
        else {
            val known=progress().filter { completedMovie(it.item,it.pos,it.dur) }.map { movieKey(it.item) }.toSet()
            p.edit().putStringSet("watchedMovies",known).apply()
            watched.value=known
        }
    }

    fun setWatched(c:Channel, value:Boolean) {
        if (c.type!="movie" || !::p.isInitialized) return
        val key=movieKey(c)
        if ((key in watchedMovies)==value) return
        val updated=if (value) watchedMovies+key else watchedMovies-key
        p.edit().putStringSet("watchedMovies",updated).apply()
        watched.value=updated
    }
    fun id(c: Channel) = if (c.type == "stremio") "stremio:${c.group}:${c.streamId}" else if (c.type == "series") "series:" + c.seriesId else c.type + ":" + c.streamId.ifBlank { c.name }
    private class Parsed<T>(val json: String?, val rows: List<T>)
    private val channels = mutableMapOf<String,Parsed<Channel>>()
    private var positions: Parsed<WatchProgress>? = null
    @Synchronized internal fun trimParsed() {
        channels.clear()
        positions = null
    }

    @Synchronized private fun read(k: String): List<Channel> {
        val raw = p.getString(k,"[]")
        channels[k]?.takeIf { it.json === raw }?.let { return it.rows }
        val rows = runCatching { gson.fromJson(raw, Array<Channel>::class.java).toList() }.getOrDefault(emptyList())
        if (rows.size <= 30) channels[k] = Parsed(raw, rows) else channels.remove(k)
        return rows
    }
    fun recent(): List<Channel> = if (::p.isInitialized) read("recent").take(20) else emptyList()

    // The reset markers contain only v1 record digests and event times. The
    // preference editor persists each marker and its position change together.
    private const val RESET="progressReset:"
    internal fun isReset(key:String)=key.startsWith(RESET)
    internal fun resets(prefs:SharedPreferences):Map<String,Long> =
        prefs.all.mapNotNull { (key,value) ->
            if(key.startsWith(RESET) && value is Long) key.removePrefix(RESET) to value else null
        }.toMap()
    @Synchronized internal fun acknowledge(prefs:SharedPreferences,events:Map<String,Long>) {
        if(events.isEmpty()) return
        val edit=prefs.edit()
        events.forEach { (id,ts) -> if(prefs.getLong(RESET+id,0L)==ts) edit.remove(RESET+id) }
        edit.apply()
    }

    internal val historyRevision = androidx.compose.runtime.mutableIntStateOf(0)
    val progressRevision = androidx.compose.runtime.mutableIntStateOf(0)
    fun hideFromContinue(c: Channel, hidden: Boolean = true) {
        val rows = storedProgress()
        if (rows.none { id(it.item) == id(c) && it.hidden != hidden }) return
        val updated = rows.map { if (id(it.item) == id(c)) it.copy(hidden = hidden) else it }
        p.edit().putString("progress", gson.toJson(updated)).apply()
        progressRevision.intValue++
    }
    fun hiddenRecentLive(): Set<String> = p.getStringSet("hiddenRecentLive", emptySet()).orEmpty()

    fun hideRecentLive(key: String) {
        p.edit().putStringSet("hiddenRecentLive", hiddenRecentLive() + key).apply()
        historyRevision.intValue++
    }

    fun showRecentLive(key: String): Boolean {
        val hidden = hiddenRecentLive()
        if (key !in hidden) return false
        p.edit().putStringSet("hiddenRecentLive", hidden - key).apply()
        historyRevision.intValue++
        return true
    }

    fun addRecent(c: Channel) {
        if (!::p.isInitialized || c.url.isBlank()) return
        if (c.type != "live") hideFromContinue(c, false)
        val entry=gson.toJsonTree(c).asJsonObject.apply { addProperty("recentAt",System.currentTimeMillis()) }
        val raw = p.getString("recent","[]")
        val identity = id(c)
        val previous=runCatching {
            val parsed = read("recent")
            val same = raw === p.getString("recent","[]")
            val entries = com.google.gson.JsonParser.parseString(raw).asJsonArray
            entries.filterIndexed { i, row ->
                val item = if (same && parsed.size == entries.size()) parsed[i]
                    else gson.fromJson(row,Channel::class.java)
                id(item) != identity
            }
        }.getOrDefault(emptyList())
        val recent=listOf(entry)+previous
        p.edit().putString("recent", gson.toJson(if(CloudSync.retaining(Part.HISTORY)) recent else recent.take(20))).apply()
        historyRevision.intValue++
    }
    fun watch(): List<Channel> = if (::p.isInitialized) read("watch") else emptyList()
    fun inWatch(w: List<Channel>, c: Channel) = w.any { id(it) == id(c) }
    fun toggleWatch(c: Channel) {
        val l = watch()
        p.edit().putString("watch", gson.toJson(if (inWatch(l, c)) l.filter { id(it) != id(c) } else listOf(c) + l)).apply()
    }

    /** Items you stopped part-way through, newest first. */
    fun progress(): List<WatchProgress> = storedProgress().take(30)
    @Synchronized private fun storedProgress(): List<WatchProgress> {
        if (!::p.isInitialized) return emptyList()
        val raw = p.getString("progress","[]")
        positions?.takeIf { it.json === raw }?.let { return it.rows }
        val rows = runCatching { gson.fromJson(raw, Array<WatchProgress>::class.java).filterNotNull() }.getOrDefault(emptyList())
        positions = if (rows.size <= 30) Parsed(raw, rows) else null
        return rows
    }
    /** Remembers where you got to. Under 30 seconds or fully played counts as not started or finished, so it is cleared. */
    @Synchronized fun savePos(c: Channel, pos: Long, dur: Long) {
        if (!::p.isInitialized || c.type == "live" || c.url.isBlank() || dur <= 0) return
        val rows = storedProgress()
        val identity = id(c)
        val previous = rows.firstOrNull { id(it.item) == identity }
        // Pause and onStop often arrive together. Only collapse the same
        // observation, never a seek, reset, completion or later viewing event.
        val now=System.currentTimeMillis()
        if (previous != null && previous.item == c && previous.pos == pos && previous.dur == dur &&
            pos in 30000L until dur && now - previous.ts in 0L..1000L) return
        val hidden = previous?.hidden == true
        val rest = rows.filter { id(it.item) != identity }
        val done = pos >= dur
        if (completedMovie(c,pos,dur) && rows.none { id(it.item)==id(c) && completedMovie(it.item,it.pos,it.dur) }) {
            setWatched(c,true)
        }
        val cleared=pos < 30_000 || done
        if(cleared && !done && rows.size==rest.size) return
        val list = if (cleared) rest else listOf(WatchProgress(c, pos, dur, now, hidden)) + rest
        if (rows.filter { it.showOnHome() }.map { id(it.item) } != list.filter { it.showOnHome() }.map { id(it.item) }) progressRevision.intValue++
        val ordered = if ((1 until list.size).all { list[it-1].ts >= list[it].ts }) list
            else list.sortedByDescending { it.ts }
        val key=RESET+syncId("library","progress",id(c))
        val edit=p.edit()
        if(cleared) edit.putLong(key,now) else edit.remove(key)
        val saved = if(CloudSync.retaining(Part.PROGRESS)) ordered else ordered.take(30)
        val encoded = gson.toJson(saved)
        positions = if (saved.size <= 30) Parsed(encoded,saved) else null
        edit.putString("progress",encoded).apply()
    }
    fun resumeFrom(c: Channel): Long = progress().firstOrNull { id(it.item) == id(c) }?.pos ?: 0L
}
