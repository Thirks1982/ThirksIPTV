package com.thirks.iptv

import android.content.Context
import com.google.gson.Gson
import java.io.File
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

object Store {
    private val gson = Gson()
    private lateinit var file: File
    private lateinit var atomic: android.util.AtomicFile
    private lateinit var account: ProviderAccount
    internal var accountUnavailable=false
        private set
    private lateinit var groups: android.content.SharedPreferences
    private var catalogue: android.database.sqlite.SQLiteDatabase? = null
    private var persistedChannels: List<Channel>? = null
    @Volatile private var preview:List<Channel>?=null
    val loadingCatalogue get()=preview!=null
    @Volatile var state = State()
    @Volatile var status = "Idle"
    @Synchronized fun init(ctx: Context) {
        if(::groups.isInitialized && catalogue!=null && persistedChannels!=null) return
        groups = ctx.getSharedPreferences("groups", 0)
        file = File(ctx.filesDir, "state.json")
        atomic = android.util.AtomicFile(file)
        val prefs=ctx.getSharedPreferences("provider_account",0)
        account=ProviderAccount(prefs.getString("xtream",null),{ deviceKey("thirks.provider.v1",it) }) {
            prefs.edit().putString("xtream",it).commit()
        }
        val raw=try { atomic.readFully() } catch(e:java.io.FileNotFoundException) {
            if(file.exists() || File(ctx.filesDir,"state.json.bak").exists()) throw e
            null
        }
        state=if(raw==null) State() else recoverState(ctx.filesDir,raw) {
            status="Saved damaged settings. Check restored settings and provider."
        }
        val needsMigration = state.xtream != null || state.channels.isNotEmpty()
        accountUnavailable=false
        try {
            state=state.copy(xtream=account.load(state.xtream))
        } catch(e:IllegalStateException) {
            accountUnavailable=true
            state=state.copy(xtream=null)
            status="Provider account unavailable. Reconnect or restore an encrypted backup."
        }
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
                if(file.exists() && !backup.exists() && !File(ctx.filesDir,"state.corrupt.json").exists()) runCatching { backup.writeText(gson.toJson(state.copy(xtream=null))) }
            } else {
                // Read a bounded sample via the existing type index. Never copy
                // stream URLs or provider credentials into a separate Home cache.
                val large=d.rawQuery("SELECT 1 FROM catalogue LIMIT 1 OFFSET 192",null).use { it.moveToFirst() }
                val rows=if(large) readPreview(d,HomePreview.read(ctx)) else readCatalogue()
                state=state.copy(channels=rows)
                preview=if(large) rows else null
            }
            persistedChannels=state.channels
            if(!accountUnavailable) {
                // Always run provider verification/migration. A clean SQLite launch
                // does not need a settings rewrite or a new account sync event.
                try {
                    if(!migrated || raw == null || needsMigration) save()
                    else account.save(state.xtream)
                } catch(e:IllegalStateException) {
                    status="Could not save provider settings. Existing files retained."
                }
            }
        }.onFailure {
            catalogue?.let{runCatching{it.close()}}
            catalogue=null
            persistedChannels=null
            preview=null
            if(state.channels.isEmpty()) {
                val backup=File(ctx.filesDir,"state.legacy.json")
                if(backup.exists()) runCatching { val legacy=gson.fromJson(backup.readText(),State::class.java);state=state.copy(channels=legacy.channels) }
            }
            status="Catalogue database unavailable; using saved settings and legacy backup if available"
        }
        Epg.init(ctx); Library.init(ctx)
    }
    internal fun recoverState(dir:File,raw:ByteArray,onCorrupt:()->Unit):State {
        fun parse(bytes:ByteArray):State? = try {
            gson.fromJson(String(bytes,Charsets.UTF_8),State::class.java)?.also {
                requireNotNull(it.channels)
                requireNotNull(it.profiles)
                requireNotNull(it.active)
                requireNotNull(it.playlistUrl)
            }
        } catch(e:com.google.gson.JsonParseException) { null }
          catch(e:IllegalArgumentException) { null }
        parse(raw)?.let { return it }

        // Preserve exact bytes before any reset. A failed copy must abort startup.
        var target=File(dir,"state.corrupt.json")
        var index=0
        while(target.exists() && !target.readBytes().contentEquals(raw)) {
            target=File(dir,"state.corrupt.${++index}.json")
        }
        if(!target.exists()) {
            val tmp=File.createTempFile("state-corrupt-",null,dir)
            try {
                tmp.outputStream().use { it.write(raw); it.fd.sync() }
                check(tmp.renameTo(target)) { "Could not preserve damaged settings" }
            } finally { tmp.delete() }
        }
        onCorrupt()
        val legacy=File(dir,"state.legacy.json")
        return if(legacy.exists()) parse(legacy.readBytes()) ?: State() else State()
    }

    private fun writeCatalogue(rows:List<Channel>, old:List<Channel>? = null) {
        val d=catalogue ?: return
        val patch = if (old == null) CataloguePatch(0,0,rows.size) else cataloguePatch(old, rows)
        if (old != null && patch.unchanged) return
        d.beginTransaction()
        try {
            if (old == null) d.execSQL("DELETE FROM catalogue")
            else if (patch.delta != 0) {
                d.execSQL("DELETE FROM catalogue WHERE ordinal>=? AND ordinal<?", arrayOf<Any>(patch.first,patch.oldEnd))
                if (patch.oldEnd < old.size) {
                    // Park the suffix in the unused negative ordinal range so both
                    // shifts are collision-free, even on Android 9 SQLite.
                    d.execSQL("UPDATE catalogue SET ordinal=-ordinal-1 WHERE ordinal>=?", arrayOf<Any>(patch.oldEnd))
                    d.execSQL("UPDATE catalogue SET ordinal=-ordinal-1+? WHERE ordinal<0", arrayOf<Any>(patch.delta))
                }
            }
            d.compileStatement("INSERT OR REPLACE INTO catalogue(ordinal,type,group_name,name,stream_id,payload) VALUES(?,?,?,?,?,?)").use { stmt ->
                for (i in patch.first until patch.newEnd) {
                    val c = rows[i]
                    if (patch.delta == 0 && old != null && old[i] == c) continue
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
    private fun readPreview(db:android.database.sqlite.SQLiteDatabase,ordinals:List<Int>):List<Channel> {
        val rows=mutableMapOf<Long,Channel>()
        if(ordinals.isNotEmpty()) {
            val args=ordinals.map { it.toString() }.toTypedArray()
            val placeholders=args.joinToString(",") { "?" }
            db.rawQuery("SELECT ordinal,payload FROM catalogue WHERE ordinal IN ($placeholders)",args).use { c ->
                while(c.moveToNext()) rows.getOrPut(c.getLong(0)) { gson.fromJson(c.getString(1),Channel::class.java) }
            }
        }
        val fallback=(192-rows.size)/3
        for(type in listOf("movie","series","live")) {
            db.rawQuery("SELECT ordinal,payload FROM catalogue WHERE type=? LIMIT $fallback",arrayOf(type)).use { c ->
                while(c.moveToNext()) rows.getOrPut(c.getLong(0)) { gson.fromJson(c.getString(1),Channel::class.java) }
            }
        }
        return rows.toSortedMap().values.toList()
    }

    // Serialise with provider refresh, without blocking settings during the read.
    // A source replacement invalidates the sample even if the old read finishes.
    internal fun finishCatalogue()=refreshLock.withLock {
        val sample=preview ?: return@withLock
        val rows=readCatalogue()
        synchronized(this) {
            if(state.channels===sample && persistedChannels===sample) {
                persistedChannels=rows
                state=state.copy(channels=rows)
                visibleCache.clear()
            }
            preview=null
        }
    }

    private fun readCatalogue():List<Channel> {
        val d=catalogue ?: return emptyList()
        return d.rawQuery("SELECT payload FROM catalogue ORDER BY ordinal",null).use { c ->
            buildList { while(c.moveToNext()) add(gson.fromJson(c.getString(0),Channel::class.java)) }
        }
    }
    fun storageBytes(ctx:Context):Long=listOf("catalogue.db","catalogue.db-wal","catalogue.db-shm","state.json","state.legacy.json").sumOf{File(ctx.filesDir,it).length()}
    @Synchronized fun save() {
        // Leave the unreadable preference untouched until explicit reconnection or restore.
        if(accountUnavailable && state.xtream==null) {
            saveState()
            return
        }
        account.save(state.xtream) { saveState() }
        accountUnavailable=false
    }
    internal fun settingsJson(value:State,hasCatalogue:Boolean):String =
        gson.toJson(value.copy(xtream=null,channels=if(hasCatalogue) emptyList() else value.channels))

    private fun saveState() {
        val rows=state.channels
        val old=persistedChannels
        val changed=catalogue!=null && old!==rows
        // Never use a partial catalogue as a replacement or rollback snapshot.
        check(!changed || preview==null) { "Catalogue is still loading" }
        if(changed) { writeCatalogue(rows,old); visibleCache.clear() }
        try {
            val bytes = settingsJson(state,catalogue!=null).toByteArray(Charsets.UTF_8)
            val out = atomic.startWrite()
            try { out.write(bytes); atomic.finishWrite(out) } catch (e: Exception) { atomic.failWrite(out); throw e }
            if(catalogue!=null) persistedChannels=rows
            CloudSync.changed(Part.ACCOUNT)
        } catch(e:Exception) {
            if(changed && old!=null) runCatching{writeCatalogue(old,rows)}
            throw e
        }
    }
    @Synchronized internal fun restoreAccount(login:Xtream?, playlist:String) {
        check(catalogue!=null && !loadingCatalogue)
        val previous=state
        val changed=previous.xtream!=login || previous.playlistUrl!=playlist
        if(!changed) return
        try {
            state=previous.copy(xtream=login,playlistUrl=playlist,channels=emptyList())
            save()
        } catch(e:Exception) {
            state=previous
            save()
            throw e
        }
    }

    fun client() = state.xtream?.takeIf { it.host.isNotBlank() }?.let { XtreamClient(it) }

    private val refreshLock=ReentrantLock()

    @Synchronized internal fun setLogin(login:Xtream) {
        replace(state.copy(xtream=login))
    }

    private fun replace(next:State) {
        val previous=state
        state=next
        try { save() } catch(e:Exception) { state=previous; throw e }
    }

    // Serialise provider work without holding the settings/backup monitor.
    // State replacements (including account changes and restores) invalidate the snapshot.
    internal fun <T> refresh(load:(State)->T, apply:(State,T)->Unit) {
        if(loadingCatalogue) finishCatalogue()
        val before=state
        refreshLock.withLock {
            check(state===before)
            val result=load(before)
            synchronized(this) {
                check(state===before)
                apply(before,result)
            }
        }
    }

    fun importPlaylist(url: String) {
        refresh({ M3u.parse(playlistText(url)).also { check(it.isNotEmpty()) { "No playlist entries" } } }) { previous,rows ->
            if(previous.playlistUrl != url || previous.channels != rows) replace(previous.copy(playlistUrl=url,channels=rows))
        }
    }

    private fun updateType(previous:State,type:String,items:List<Channel>) {
        check(items.isNotEmpty() || previous.channels.none { it.type==type })
        val rows = replaceType(previous.channels,type,items)
        if (rows === previous.channels) return
        if (type != "live") liveSources.preserve(previous.channels,rows)
        replace(previous.copy(channels=rows))
    }

    /** Pulls live, movies, series and EPG from the Xtream account (run off the main thread). */
    fun syncXtream():Unit = refreshLock.withLock {
        finishCatalogue()
        var expected=state
        val login=expected.xtream?.takeIf { it.host.isNotBlank() }
            ?: run { status="Failed: add Xtream login first"; return@withLock }
        val started=System.nanoTime()
        val c=XtreamClient(login)
        val errors=mutableListOf<String>()
        fun fetch(type:String,load:()->List<Channel>) {
            if(state!==expected) return
            status="Fetching $type…"
            try {
                val items=load()
                synchronized(this) {
                    if(Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException()
                    if(state!==expected) return
                    updateType(expected,type,items)
                    expected=state
                }
            } catch(e:java.util.concurrent.CancellationException) { throw e }
            catch(e:Exception) { errors.add(type) }
        }
        fetch("live",c::live); fetch("movie",c::movies); fetch("series",c::series)
        if(state!==expected) return@withLock
        runCatching { Epg.load(c,expected) }.onFailure { errors.add("guide") }
        Perf.mark("refresh_ms",(System.nanoTime()-started)/1000000)
        if(state===expected) status = listOf("live", "movie", "series").joinToString(", ") { t -> "$t: ${expected.channels.count { it.type == t }}" } + if (errors.isEmpty()) "" else "; failed: ${errors.joinToString()} (previous data retained)"
    }
    internal fun refreshVod(account:Xtream,type:String,active:()->Unit = {}) {
        refresh({ previous ->
            check(previous.xtream==account)
            val client=XtreamClient(account,active)
            if(type=="movie") client.movies() else client.series()
        }) { previous,items -> active(); updateType(previous,type,items) }
    }

    fun refreshEpg(onlyIfStale:Boolean=false):Unit = refreshLock.withLock {
        val before=state
        val c=before.xtream?.takeIf { it.host.isNotBlank() }?.let { XtreamClient(it) }
            ?: run { status="Connect an Xtream account first"; return@withLock }
        Epg.load(c,before,onlyIfStale)
        if (!onlyIfStale && state===before) status=Epg.status
    }
    internal val liveSources = LiveSources()
    internal val liveVisibility = androidx.compose.runtime.mutableIntStateOf(0)
    private val keys=GroupKeys()
    private fun key(type:String)=keys.key(state,type)
    fun groupOrder(type: String): List<String> = groups.getString(key(type) + ":order", "").orEmpty().split('\u0001').filter { it.isNotEmpty() }
    fun setGroupOrder(type: String, order: List<String>) { groups.edit().putString(key(type) + ":order", order.joinToString("\u0001")).apply(); if(type=="live") liveVisibility.intValue++ }
    /** Groups in your saved order, otherwise alphabetical. */
    fun allGroups(type: String): List<String> {
        val idx = groupOrder(type).withIndex().associate { it.value to it.index }
        return state.channels.filter { it.type == type }.map { it.group }.distinct().sortedWith(compareBy<String> { idx[it] ?: Int.MAX_VALUE }.thenBy { it })
    }
    fun hidden(type: String): Set<String> = groups.getStringSet(key(type), emptySet()).orEmpty().toSet()
    fun setHidden(type: String, value: Set<String>) { groups.edit().putStringSet(key(type), value).apply(); if(type=="live") liveVisibility.intValue++ }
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
        liveVisibility.intValue++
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

// Keep only the current source. Switching accounts drops all previous entries.
internal class GroupKeys {
    private var source:String?=null
    private var digest=""
    private val values=mutableMapOf<String,String>()

    @Synchronized fun key(state:State,type:String):String {
        val next=state.xtream?.let { it.host.trim().trimEnd('/')+"|"+it.user } ?: state.playlistUrl
        if(source!=next) {
            digest=java.security.MessageDigest.getInstance("SHA-256").digest(next.toByteArray()).joinToString("") { "%02x".format(it) }
            source=next
            values.clear()
        }
        return values.getOrPut(type) { "$digest:$type" }
    }
}
