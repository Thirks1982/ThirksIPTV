package com.thirks.iptv

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson

data class WatchProgress(val item: Channel, val pos: Long, val dur: Long, val ts: Long, val hidden: Boolean = false,val randomView:Boolean=false,
    val regularPos:Long=0,val regularDuration:Long=0,val regularTime:Long=0,
                         val next:String?=null, val keepUntilEnd:Boolean=false) {
    fun sequential():WatchProgress?=when {
        !randomView -> this
        regularTime==0L -> null
        else -> WatchProgress(item,regularPos,regularDuration,regularTime,hidden,next=next)
    }
    fun showOnHome() = !randomView && !hidden &&
        (dur <= 0 || if (keepUntilEnd) pos < dur else dur - pos >= 600_000L)
    internal fun finishedForLibrary() = dur > 0 && if (keepUntilEnd) pos >= dur else pos >= dur * .95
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
    fun isWatched(c:Channel):Boolean {
        if(libraryEpisode(c)!=null) return episodeMark(c) in watchedMovies
        return libraryKind(c)=="movie" && movieKey(c) in watchedMovies
    }
    private fun episodeMark(c:Channel)="episode/"+streamKey(libraryIdentity(c)+"#"+libraryEpisode(c)?.label())
    fun completedMovie(c:Channel,pos:Long,dur:Long) = libraryKind(c)=="movie" && dur>0 &&
        (pos>=dur || (pos>=30000L && dur-pos<600000L))

    fun init(ctx: Context) {
        p = ctx.getSharedPreferences("library", 0)
        val saved = p.getStringSet("watchedMovies",null)
        if (saved!=null) watched.value=saved.toSet()
        else {
            val known=progress().filter { !it.keepUntilEnd && completedMovie(it.item,it.pos,it.dur) }.map { movieKey(it.item) }.toSet()
            p.edit().putStringSet("watchedMovies",known).apply()
            watched.value=known
        }
    }

    @Synchronized fun setWatched(c:Channel, value:Boolean) {
        if(!::p.isInitialized) return
        val key=when {
            libraryEpisode(c)!=null -> episodeMark(c)
            libraryKind(c)=="movie" -> movieKey(c)
            else -> return
        }
        if ((key in watchedMovies)==value) return
        val updated=if (value) watchedMovies+key else watchedMovies-key
        p.edit().putStringSet("watchedMovies",updated).apply()
        watched.value=updated
    }
    fun id(c: Channel) = if (c.type == "stremio") "stremio:${c.group}:${c.streamId}" else if (c.type == "series") "series:" + c.seriesId else c.type + ":" + c.streamId.ifBlank { c.name }
    private fun read(k: String): List<Channel> = runCatching { gson.fromJson(p.getString(k, "[]"), Array<Channel>::class.java).toList() }.getOrDefault(emptyList())
    val historyRevision=androidx.compose.runtime.mutableIntStateOf(0)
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

    val progressRevision = androidx.compose.runtime.mutableIntStateOf(0)
    @Synchronized fun hideFromContinue(c: Channel, hidden: Boolean = true) {
        val rows = storedProgress()
        if(rows.none { sameLibraryItem(it.item,c,true) && it.hidden!=hidden }) return
        val updated=rows.map { if(sameLibraryItem(it.item,c,true)) it.copy(hidden=hidden) else it }
        p.edit().putString("progress", gson.toJson(updated)).apply()
        progressRevision.intValue++
    }
    fun hiddenRecentLive(): Set<String> = p.getStringSet("hiddenRecentLive", emptySet()).orEmpty()

    fun hideRecentLive(key: String) {
        p.edit().putStringSet("hiddenRecentLive", hiddenRecentLive() + key).apply()
    }

    fun showRecentLive(key: String): Boolean {
        val hidden = hiddenRecentLive()
        if (key !in hidden) return false
        p.edit().putStringSet("hiddenRecentLive", hidden - key).apply()
        return true
    }

    private var lastHistory:Channel?=null
    private var lastHistoryAt=0L
    @Synchronized fun addRecent(c: Channel) {
        if (!::p.isInitialized || c.url.isBlank()) return
        if (c.type != "live") hideFromContinue(c, false)
        val elapsed=android.os.SystemClock.elapsedRealtime()
        if(c==lastHistory && elapsed-lastHistoryAt<2000 && recent().firstOrNull()==c) return
        lastHistory=c
        lastHistoryAt=elapsed
        val entry=gson.toJsonTree(c).asJsonObject.apply { addProperty("recentAt",System.currentTimeMillis()) }
        val previous=runCatching {
            com.google.gson.JsonParser.parseString(p.getString("recent","[]")).asJsonArray
                .filter { id(gson.fromJson(it,Channel::class.java))!=id(c) }
        }.getOrDefault(emptyList())
        val recent=listOf(entry)+previous
        historyRevision.intValue++
        p.edit().putString("recent", gson.toJson(if(CloudSync.retaining(Part.HISTORY)) recent else recent.take(20))).apply()
    }
    fun watch(): List<Channel> = if (::p.isInitialized) read("watch") else emptyList()
    fun inWatch(w:List<Channel>,c:Channel)=w.any { sameLibraryItem(it,c,false) }

    @Synchronized fun setWatch(c:Channel,enabled:Boolean,aliases:List<Channel> = emptyList()) {
        val current=watch()
        val matches=current.filter { saved -> sameLibraryItem(saved,c,false) || aliases.any { sameLibraryItem(saved,it,false) } }
        if(enabled && matches.isNotEmpty() || !enabled && matches.isEmpty()) return
        val next=if(enabled) listOf(librarySafeCopy(c))+current else current-matches.toSet()
        p.edit().putString("watch",gson.toJson(next)).apply()
    }

    @Synchronized fun toggleWatch(c:Channel)=setWatch(c,!inWatch(watch(),c))

    @Synchronized internal fun resetProgress(items:List<Channel>) {
        val rows=storedProgress()
        val removed=rows.filter { row -> items.any { sameLibraryItem(row.item,it,true) } }
        if(removed.isEmpty()) return
        val edit=p.edit()
        val now=System.currentTimeMillis()
        for(row in removed) edit.putLong(RESET+syncId("library","progress",id(row.item)),now)
        edit.putString("progress",gson.toJson(rows-removed.toSet())).apply()
        progressRevision.intValue++
    }

    @Synchronized internal fun markLibraryWatched(item:Channel,enabled:Boolean,aliases:List<Channel>) {
        (listOf(item)+aliases).distinct().forEach { setWatched(it,enabled) }
        if(!enabled) {
            val completed=storedProgress().filter { row ->
                row.finishedForLibrary() && (listOf(item)+aliases).any { sameLibraryItem(row.item,it,true) }
            }
            resetProgress(completed.map { it.item })
        } else if(recent().none { sameLibraryItem(it,item,true) }) {
            val existing=runCatching { com.google.gson.JsonParser.parseString(p.getString("recent","[]")).asJsonArray.toList() }.getOrDefault(emptyList())
            val entry=gson.toJsonTree(librarySafeCopy(item)).asJsonObject.apply { addProperty("recentAt",System.currentTimeMillis()) }
            val next=listOf(entry)+existing
            p.edit().putString("recent",gson.toJson(if(CloudSync.retaining(Part.HISTORY)) next else next.take(20))).apply()
            historyRevision.intValue++
        }
    }

    /** Items you stopped part-way through, newest first. */
    fun continuing()=progress().mapNotNull { it.sequential() }.sortedByDescending { it.ts }
    fun progress(): List<WatchProgress> = storedProgress().take(30)
    private fun storedProgress(): List<WatchProgress> = if (::p.isInitialized)
        runCatching { gson.fromJson(p.getString("progress", "[]"), Array<WatchProgress>::class.java).filterNotNull() }.getOrDefault(emptyList()) else emptyList()
    /** Completed episodes retain their watched marker. Shuffle history preserves the sequential cursor. */
    @Synchronized fun savePos(c:Channel,pos:Long,dur:Long,randomView:Boolean=false) =
        saveLibraryPosition(c,pos,dur,randomView,null)

    @Synchronized internal fun saveLibraryPosition(c:Channel,pos:Long,dur:Long,randomView:Boolean,next:EpisodeNumber?,keepUntilEnd:Boolean=false) {
        if (!::p.isInitialized || c.type == "live" || c.url.isBlank() || dur <= 0) return
        val rows = storedProgress()
        if(rows.firstOrNull()?.let { it.item==c && it.pos==pos && it.dur==dur && it.randomView==randomView && it.keepUntilEnd==keepUntilEnd && (randomView || it.next==next?.label()) }==true) return
        val matching=rows.filter { sameLibraryItem(it.item,c,true) }
        val hidden=matching.any { it.hidden }
        val rest=rows-matching.toSet()
        val done = pos >= dur
        val reachedLegacyMovieThreshold = !keepUntilEnd && completedMovie(c,pos,dur) &&
            matching.none { !it.keepUntilEnd && id(it.item)==id(c) && completedMovie(it.item,it.pos,it.dur) }
        if (libraryKind(c)=="movie" && (done || reachedLegacyMovieThreshold)) {
            setWatched(c,true)
        }
        val now=System.currentTimeMillis()
        val episode=c.type=="episode" || c.type=="addon" && c.streamId.startsWith("series:")
        val cleared=(pos < (if(c.type=="addon" && c.playedAt!=null) 1L else 30_000L) && !done) || (done && !episode)
        if(randomView && cleared) return
        if(cleared && !done && rows.size==rest.size) return
        val normal=if(randomView) matching.mapNotNull { it.sequential() }.maxByOrNull { it.ts } else null
        val list = if (cleared) rest else listOf(WatchProgress(c,pos,dur,now,hidden,randomView,
            normal?.pos ?: 0,normal?.dur ?: 0,normal?.ts ?: 0,if(randomView) normal?.next else next?.label() ?: matching.firstOrNull()?.next, keepUntilEnd)) + rest
        if (done || rows.filter { it.showOnHome() }.map { id(it.item) } != list.filter { it.showOnHome() }.map { id(it.item) }) progressRevision.intValue++
        val ordered=list.sortedByDescending { it.ts }
        val key=RESET+syncId("library","progress",id(c))
        val edit=p.edit()
        for(prior in matching) if(id(prior.item)!=id(c))
            edit.putLong(RESET+syncId("library","progress",id(prior.item)),now)
        if(cleared) edit.putLong(key,now) else edit.remove(key)
        edit.putString("progress",gson.toJson(if(CloudSync.retaining(Part.PROGRESS)) ordered else ordered.take(30))).apply()
    }
    fun resumeFrom(c: Channel): Long = progress().firstOrNull { sameLibraryItem(it.item,c,true) && it.pos<it.dur }?.pos ?: 0L
}
