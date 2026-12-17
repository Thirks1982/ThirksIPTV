package com.thirks.iptv

import android.content.Context
import com.google.gson.Gson
import java.io.File
import java.net.URL

object Store {
    private val gson = Gson()
    private lateinit var file: File
    private lateinit var atomic: android.util.AtomicFile
    private lateinit var account: android.content.SharedPreferences
    private lateinit var groups: android.content.SharedPreferences
    private var catalogue: android.database.sqlite.SQLiteDatabase? = null
    private var persistedChannels: List<Channel>? = null
    @Volatile var state = State()
    @Volatile var status = "Idle"
    @Synchronized fun init(ctx: Context) {
        if(::groups.isInitialized && catalogue!=null && persistedChannels!=null) return
        groups = ctx.getSharedPreferences("groups", 0)
        file = File(ctx.filesDir, "state.json")
        atomic = android.util.AtomicFile(file)
        account = ctx.getSharedPreferences("provider_account", 0)
        state = runCatching { gson.fromJson(String(atomic.readFully(), Charsets.UTF_8), State::class.java) ?: State() }.getOrElse { State() }
        val saved = runCatching { gson.fromJson(account.getString("xtream", null), Xtream::class.java) }.getOrNull()
        if (saved != null) state = state.copy(xtream = saved)
        else state.xtream?.let { account.edit().putString("xtream", gson.toJson(it)).commit() }
        // Keep settings independent of catalogue storage. Legacy JSON is migrated
        // only once; the database is authoritative after a successful transaction.
        runCatching {
            val d=android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(File(ctx.filesDir,"catalogue.db"),null)
            d.enableWriteAheadLogging()
            d.execSQL("CREATE TABLE IF NOT EXISTS catalogue (ordinal INTEGER PRIMARY KEY,type TEXT NOT NULL,group_name TEXT NOT NULL,name TEXT NOT NULL,stream_id TEXT NOT NULL,payload TEXT NOT NULL)")
            d.execSQL("CREATE INDEX IF NOT EXISTS catalogue_type_group ON catalogue(type,group_name,ordinal)")
            d.execSQL("CREATE INDEX IF NOT EXISTS catalogue_type_name ON catalogue(type,name COLLATE NOCASE)")
            d.execSQL("CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY,value INTEGER NOT NULL)")
            catalogue=d
            val migrated=d.rawQuery("SELECT value FROM meta WHERE key='ready'",null).use{it.moveToFirst() && it.getInt(0)==1}
            if(!migrated) {
                writeCatalogue(state.channels)
                val backup=File(ctx.filesDir,"state.legacy.json")
                if(file.exists() && !backup.exists()) runCatching{file.copyTo(backup)}
            } else {
                state=state.copy(channels=readCatalogue())
            }
            persistedChannels=state.channels
            save()
        }.onFailure {
            catalogue?.let{runCatching{it.close()}}
            catalogue=null
            persistedChannels=null
            if(state.channels.isEmpty()) {
                val backup=File(ctx.filesDir,"state.legacy.json")
                if(backup.exists()) runCatching { val legacy=gson.fromJson(backup.readText(),State::class.java);state=state.copy(channels=legacy.channels) }
            }
            status="Catalogue database unavailable; using saved settings and legacy backup if available"
        }
        Epg.init(ctx); Library.init(ctx)
    }
    private fun writeCatalogue(rows:List<Channel>) {
        val d=catalogue ?: return
        d.beginTransaction()
        try {
            d.execSQL("DELETE FROM catalogue")
            d.compileStatement("INSERT INTO catalogue(ordinal,type,group_name,name,stream_id,payload) VALUES(?,?,?,?,?,?)").use { stmt ->
                rows.forEachIndexed { i,c ->
                    stmt.clearBindings()
                    stmt.bindLong(1,i.toLong());stmt.bindString(2,c.type);stmt.bindString(3,c.group)
                    stmt.bindString(4,c.name);stmt.bindString(5,c.streamId);stmt.bindString(6,gson.toJson(c))
                    stmt.executeInsert()
                }
            }
            d.execSQL("INSERT OR REPLACE INTO meta VALUES('ready',1)")
            d.setTransactionSuccessful()
        } finally {d.endTransaction()}
    }
    private fun readCatalogue():List<Channel> {
        val d=catalogue ?: return emptyList()
        return d.rawQuery("SELECT payload FROM catalogue ORDER BY ordinal",null).use { c ->
            buildList { while(c.moveToNext()) add(gson.fromJson(c.getString(0),Channel::class.java)) }
        }
    }
    fun storageBytes(ctx:Context):Long=listOf("catalogue.db","catalogue.db-wal","catalogue.db-shm","state.json","state.legacy.json").sumOf{File(ctx.filesDir,it).length()}
    @Synchronized fun save() {
        state.xtream?.let { check(account.edit().putString("xtream", gson.toJson(it)).commit()) }
        val rows=state.channels
        val old=persistedChannels
        val changed=catalogue!=null && old!==rows
        if(changed) { writeCatalogue(rows); visibleCache.clear() }
        try {
            val bytes = gson.toJson(if(catalogue!=null) state.copy(channels=emptyList()) else state).toByteArray(Charsets.UTF_8)
            val out = atomic.startWrite()
            try { out.write(bytes); atomic.finishWrite(out) } catch (e: Exception) { atomic.failWrite(out); throw e }
            if(catalogue!=null) persistedChannels=rows
            CloudSync.changed(Part.ACCOUNT)
        } catch(e:Exception) {
            if(changed && old!=null) runCatching{writeCatalogue(old)}
            throw e
        }
    }
    @Synchronized internal fun restoreAccount(login:Xtream?, playlist:String) {
        check(catalogue!=null)
        val previous=state
        val changed=previous.xtream!=login || previous.playlistUrl!=playlist
        if(!changed) return
        try {
            state=previous.copy(xtream=login,playlistUrl=playlist,channels=emptyList())
            if(login==null) check(account.edit().remove("xtream").commit())
            save()
        } catch(e:Exception) {
            state=previous
            if(previous.xtream==null) check(account.edit().remove("xtream").commit())
            save()
            throw e
        }
    }

    fun client() = state.xtream?.takeIf { it.host.isNotBlank() }?.let { XtreamClient(it) }

    @Synchronized fun importPlaylist(url: String) {
        val text = URL(url).openStream().bufferedReader().use { it.readText() }
        val previous=state
        state = state.copy(playlistUrl = url, channels = M3u.parse(text))
        try { save() } catch(e:Exception) { state=previous;throw e }
    }
    /** Pulls live, movies, series and EPG from the Xtream account (run off the main thread). */
    @Synchronized fun syncXtream() {
        val c = client() ?: run { status = "Failed: add Xtream login first"; return }
        val errors = mutableListOf<String>()
        fun fetch(type: String, load: () -> List<Channel>) {
            status = "Fetching $type…"
            val previous=state
            try { val items = load(); if (items.isEmpty() && state.channels.any { it.type == type }) error("Empty catalogue"); state = state.copy(channels = state.channels.filter { it.type != type } + items); save() }
            catch (e: Exception) { state=previous; errors.add(type) }
        }
        fetch("live", c::live); fetch("movie", c::movies); fetch("series", c::series)
        runCatching { Epg.load(c, state.channels.filter { it.type == "live" }) }.onFailure { errors.add("guide") }
        status = listOf("live", "movie", "series").joinToString(", ") { t -> "$t: ${state.channels.count { it.type == t }}" } + if (errors.isEmpty()) "" else "; failed: ${errors.joinToString()} (previous data retained)"
    }
    internal fun refreshVod(account:Xtream,type:String) {
        val client=XtreamClient(account)
        val fresh=if(type=="movie") client.movies() else client.series()
        synchronized(this) {
            check(state.xtream==account)
            val previous=state
            check(fresh.isNotEmpty() || previous.channels.none { it.type==type })
            state=previous.copy(channels=previous.channels.filter { it.type!=type }+fresh)
            try { save() } catch(e:Exception) { state=previous; throw e }
        }
    }

    fun refreshEpg(onlyIfStale:Boolean=false) {
        val c=client() ?: run { status="Connect an Xtream account first"; return }
        Epg.load(c,state.channels.filter{it.type=="live"},onlyIfStale)
        if (!onlyIfStale) status=Epg.status
    }
    private fun key(type: String): String {
        val source = state.xtream?.let { it.host.trim().trimEnd('/') + "|" + it.user } ?: state.playlistUrl
        return java.security.MessageDigest.getInstance("SHA-256").digest(source.toByteArray()).joinToString("") { "%02x".format(it) } + ":" + type
    }
    fun groupOrder(type: String): List<String> = groups.getString(key(type) + ":order", "").orEmpty().split('\u0001').filter { it.isNotEmpty() }
    fun setGroupOrder(type: String, order: List<String>) { groups.edit().putString(key(type) + ":order", order.joinToString("\u0001")).apply() }
    /** Groups in your saved order, otherwise alphabetical. */
    fun allGroups(type: String): List<String> {
        val idx = groupOrder(type).withIndex().associate { it.value to it.index }
        return state.channels.filter { it.type == type }.map { it.group }.distinct().sortedWith(compareBy<String> { idx[it] ?: Int.MAX_VALUE }.thenBy { it })
    }
    fun hidden(type: String): Set<String> = groups.getStringSet(key(type), emptySet()).orEmpty().toSet()
    fun setHidden(type: String, value: Set<String>) { groups.edit().putStringSet(key(type), value).apply() }
    /** Provider separators usually start or end with repeated hashes. Do not match single # or internal hashes. */
    fun isChannelPlaceholder(c:Channel):Boolean {
        if(c.type!="live") return false
        val name=c.name.trim()
        return name.startsWith("##") || name.endsWith("##") || name.isBlank()
    }
    fun hideChannelPlaceholders():Boolean = groups.getBoolean("hide_channel_placeholders",true)
    fun setHideChannelPlaceholders(value:Boolean) {
        groups.edit().putBoolean("hide_channel_placeholders",value).apply()
        visibleCache.remove("live")
    }
    private data class VisibleEntry(val source:List<Channel>,val hidden:Set<String>,val order:List<String>,val profile:Profile?,val hidePlaceholders:Boolean,val rows:List<Channel>)
    private val visibleCache=java.util.concurrent.ConcurrentHashMap<String,VisibleEntry>()
    fun visible(type: String): List<Channel> {
        val source=state.channels
        val hid = hidden(type)
        val order=groupOrder(type)
        val profile=if(type=="live") state.profiles.find { it.name==state.active } else null
        val hidePlaceholders=type=="live" && hideChannelPlaceholders()
        visibleCache[type]?.let { if(it.source===source && it.hidden==hid && it.order==order && it.profile==profile && it.hidePlaceholders==hidePlaceholders) return it.rows }
        val all = source.filter { it.type == type && it.group !in hid && (!hidePlaceholders || !isChannelPlaceholder(it)) }.let { l ->
            val saved = order
            if (saved.isEmpty()) l else { val idx = saved.withIndex().associate { it.value to it.index }; l.sortedBy { idx[it.group] ?: Int.MAX_VALUE } } }
        val rows=if (type == "live") Filter.apply(all, profile) else all
        visibleCache[type]=VisibleEntry(source,hid,order,profile,hidePlaceholders,rows)
        return rows
    }
}
