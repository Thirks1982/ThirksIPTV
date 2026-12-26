package com.thirks.iptv

import android.content.Context
import android.util.Xml
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.util.zip.GZIPInputStream
import java.text.SimpleDateFormat
import java.util.Locale
import android.util.Base64
import java.net.URL
import java.net.URLEncoder
import java.util.TimeZone

object Epg {
    private val gson = Gson()
    private val fmts = object : ThreadLocal<HashMap<String, SimpleDateFormat>>() {
        override fun initialValue() = HashMap<String, SimpleDateFormat>()
    }
    internal val generation = androidx.compose.runtime.mutableIntStateOf(0)
    private data class CachedWindow(val id: String, val range: GuideWindow)
    private lateinit var file: File
    @Volatile private var db: android.database.sqlite.SQLiteDatabase? = null
    @Volatile private var programmeCount=0
    @Volatile private var channelKeys:Set<String> = emptySet()
    @Volatile var updated = 0L; private set
    @Volatile var status = "Not refreshed"; private set
    // Small bounded hot cache; never retain the entire XMLTV guide.
    private fun newCache():MutableMap<CachedWindow,List<Prog>> = object:LinkedHashMap<CachedWindow,List<Prog>>(128,0.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<CachedWindow,List<Prog>>?)=size>DeviceMemory.budget.channels
    }
    // Readers that started before publication can only populate the old cache.
    @Volatile private var hot = newCache()
    internal fun trimCache() { hot = newCache() }
    private fun norm(s:String)=s.trim().lowercase(Locale.ROOT)
    private fun open(ctx:Context):android.database.sqlite.SQLiteDatabase {
        val d=android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(File(ctx.filesDir,"epg.db"),null)
        d.enableWriteAheadLogging()
        d.execSQL("CREATE TABLE IF NOT EXISTS programmes (channel TEXT NOT NULL, start INTEGER NOT NULL, stop INTEGER NOT NULL, title TEXT NOT NULL, description TEXT NOT NULL, PRIMARY KEY(channel,start,stop,title,description))")
        d.execSQL("CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY,value INTEGER NOT NULL)")
        return d
    }
    private fun metadata(d:android.database.sqlite.SQLiteDatabase) {
        programmeCount=d.rawQuery("SELECT count(*) FROM programmes",null).use { if(it.moveToFirst()) it.getInt(0) else 0 }
        channelKeys=d.rawQuery("SELECT DISTINCT channel FROM programmes",null).use { c -> buildSet { while(c.moveToNext()) add(c.getString(0)) } }
        updated=d.rawQuery("SELECT value FROM meta WHERE key='updated'",null).use { if(it.moveToFirst()) it.getLong(0) else 0L }
        trimCache()
    }
    private fun insert(stmt:android.database.sqlite.SQLiteStatement,key:String,p:Prog) {
        stmt.clearBindings()
        stmt.bindString(1,key);stmt.bindLong(2,p.start);stmt.bindLong(3,p.stop);stmt.bindString(4,p.title);stmt.bindString(5,p.desc)
        stmt.executeInsert()
    }
    @Synchronized private fun ensureDb(ctx:Context):android.database.sqlite.SQLiteDatabase {
        db?.let{return it}
        val d=open(ctx)
        file=File(ctx.filesDir,"epg.json")
        if(file.exists() && d.rawQuery("SELECT count(*) FROM meta WHERE key='updated'",null).use{it.moveToFirst() && it.getInt(0)==0}) {
            // Stream the old JSON one channel at a time; rollback on malformed cache.
            runCatching {
                d.beginTransaction()
                try {
                    d.compileStatement("INSERT OR IGNORE INTO programmes VALUES(?,?,?,?,?)").use { stmt ->
                        com.google.gson.stream.JsonReader(file.reader()).use { reader ->
                            reader.beginObject()
                            while(reader.hasNext()) {
                                val key=norm(reader.nextName())
                                reader.beginArray()
                                while(reader.hasNext()) {
                                    val p=gson.fromJson<Prog>(reader,Prog::class.java)
                                    if(key.isNotBlank() && p!=null && p.stop>p.start) insert(stmt,key,p)
                                }
                                reader.endArray()
                            }
                            reader.endObject()
                        }
                    }
                    d.execSQL("INSERT OR REPLACE INTO meta VALUES('updated',?)",arrayOf<Any>(file.lastModified()))
                    d.setTransactionSuccessful()
                } finally {d.endTransaction()}
            }.onFailure {status="Legacy guide migration failed; refresh guide"}
        }
        metadata(d)
        db=d
        generation.intValue++
        if(programmeCount>0) status="SQLite guide: ${channelKeys.size} channels, $programmeCount programmes"
        return d
    }
    @Volatile private var appContext:Context?=null
    fun init(ctx:Context) {
        appContext=ctx.applicationContext
        Thread { runCatching { ensureDb(ctx.applicationContext) }.onFailure { status="Guide database unavailable; refresh to retry" } }.start()
    }
    private val all = GuideWindow(Long.MIN_VALUE, Long.MAX_VALUE)
    private fun read(ids: Set<String>, range: GuideWindow): Map<String, List<Prog>> {
        val cache = hot
        val d = db ?: return emptyMap()
        val result = mutableMapOf<String, List<Prog>>()
        synchronized(cache) {
            for (id in ids) cache[CachedWindow(id,range)]?.let { result[id] = it }
        }
        for (missing in (ids - result.keys).chunked(96)) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val placeholders = missing.joinToString(",") { "?" }
            val rows = missing.associateWith { mutableListOf<Prog>() }
            val args = missing + listOf(range.until.toString(), range.from.toString())
            d.rawQuery("SELECT channel,start,stop,title,description FROM programmes WHERE channel IN ($placeholders) AND start<? AND stop>? ORDER BY channel,start", args.toTypedArray()).use { cursor ->
                while (cursor.moveToNext()) rows.getValue(cursor.getString(0)).add(
                    Prog(cursor.getLong(1), cursor.getLong(2), cursor.getString(3), cursor.getString(4)))
            }
            synchronized(cache) { rows.forEach { (id, values) -> cache[CachedWindow(id,range)] = values } }
            result.putAll(rows)
        }
        return result
    }
    internal fun window(channels: List<Channel>, range: GuideWindow): Map<Channel, List<Prog>> {
        val keys = channelKeys
        val routes = channels.associateWith { c ->
            norm(c.tvgId).takeIf { it.isNotBlank() && it in keys }
                ?: norm("stream:${c.streamId}").takeIf { it in keys }
        }
        val rows = try { read(routes.values.filterNotNull().toSet(), range) }
        catch (_: android.database.sqlite.SQLiteException) { Terminations.failed(Refresh.Guide); emptyMap() }
        val fallback = short
        return routes.mapValues { (c, id) ->
            if (id == null) fallback[c.streamId].filter(range::overlaps) else rows[id].orEmpty()
        }
    }
    fun forChannel(id:String):List<Prog> {
        val key = norm(id)
        if (key.isBlank() || key !in channelKeys) return emptyList()
        return read(setOf(key), all)[key].orEmpty()
    }
    fun forChannel(c:Channel)=window(listOf(c),all)[c].orEmpty()
    internal fun eventGuide(event: SportEvent, channels: List<Channel>): (Channel) -> List<Prog> {
        val range = GuideWindow(event.start, event.start + Sports.duration(event))
        val rows = window(channels, range)
        return { rows[it].orEmpty() }
    }
    fun now(id:String,t:Long=System.currentTimeMillis())=forChannel(id).firstOrNull{it.start<=t && t<it.stop}
    fun now(c:Channel,t:Long=System.currentTimeMillis())=forChannel(c).firstOrNull{it.start<=t && t<it.stop}
    fun next(id:String,t:Long=System.currentTimeMillis())=forChannel(id).firstOrNull{it.start>t}
    fun next(c:Channel,t:Long=System.currentTimeMillis())=forChannel(c).firstOrNull{it.start>t}
    fun count()=programmeCount
    fun matched(channels:List<Channel>)=channels.count{norm(it.tvgId) in channelKeys || norm("stream:${it.streamId}") in channelKeys || short[it.streamId].isNotEmpty()}
    fun storageBytes():Long=appContext?.filesDir?.let { dir -> listOf("epg.db","epg.db-wal","epg.db-shm","epg.json").sumOf{File(dir,it).length()} } ?: 0L
    private fun time(s:String?):Long {
        val raw=s?.trim().orEmpty()
        for(pattern in listOf("yyyyMMddHHmmss Z","yyyyMMddHHmmssZ","yyyyMMddHHmmss")) {
            val f=fmts.get()!!.getOrPut(pattern){SimpleDateFormat(pattern,Locale.US).apply{isLenient=false;timeZone=TimeZone.getTimeZone("UTC")}}
            val pos=java.text.ParsePosition(0); val d=f.parse(raw,pos)
            if(d!=null && pos.index==raw.length)return d.time
        };return 0
    }
    private val shortRoutes = Any()
    private var provider: Xtream? = null
    private var fallback = ShortGuide()
    private val short get() = synchronized(shortRoutes) {
        val current = Store.state.xtream
        if (current != provider) {
            provider = current
            fallback = ShortGuide()
        }
        fallback
    }
    /** On-demand fallback for one channel via Xtream get_short_epg (cached 10 min). True if programmes were found. */
    fun fetchShort(c:Channel):Boolean {
        val x=Store.state.xtream ?: return false
        if(c.streamId.isBlank()) return false
        val fetched = short.fetch(c.streamId) {
            val u="${x.host.trim().trimEnd('/')}/player_api.php?username=${URLEncoder.encode(x.user,"UTF-8")}&password=${URLEncoder.encode(x.pass,"UTF-8")}&action=get_short_epg&stream_id=${c.streamId}&limit=12"
            val conn=HttpExchange(URL(u)); conn.connectTimeout=10000; conn.readTimeout=15000
            conn.use {
                conn.inputStream.bufferedReader().use { reader ->
                    shortListings(reader) { value ->
                        runCatching { String(Base64.decode(value,Base64.DEFAULT),Charsets.UTF_8) }.getOrDefault(value)
                    }.also { check(Store.state.xtream == x) }
                }
            }
        }
        if (fetched) generation.intValue++
        return fetched
    }
    private const val refreshInterval = 6 * 60 * 60_000L
    private val automaticAttempt = java.util.concurrent.atomic.AtomicLong()

    fun claimAutomaticRefresh(): Boolean {
        val now = System.currentTimeMillis()
        val last = automaticAttempt.get()
        return stale(updated, now, refreshInterval) && stale(last, now, 15 * 60_000L) &&
            automaticAttempt.compareAndSet(last, now)
    }

    internal fun load(c:XtreamClient,source:State,onlyIfStale:Boolean=false) {
        val channels=source.channels.filter { it.type=="live" }
        if (onlyIfStale && !stale(updated, System.currentTimeMillis(), refreshInterval)) {
            HomeDiagnostics.trackedHit()
            return
        }
        val wanted=channels.map{norm(it.tvgId)}.filter{it.isNotBlank()}.toSet()
        val names=channels.groupBy{norm(it.name)}.filterValues{it.size==1}
        val aliases=HashMap<String,String>()
        val ctx=appContext ?: return
        val d=try{ensureDb(ctx)}catch(e:Exception){status="Guide database unavailable";return}
        val now=System.currentTimeMillis(); val from=now-3*86400000L; val to=now+2*86400000L
        try {
            d.execSQL("DROP TABLE IF EXISTS retired")
            d.execSQL("DROP TABLE IF EXISTS incoming")
            d.execSQL("CREATE TABLE incoming (channel TEXT NOT NULL,start INTEGER NOT NULL,stop INTEGER NOT NULL,title TEXT NOT NULL,description TEXT NOT NULL,PRIMARY KEY(channel,start,stop,title,description))")
            d.compileStatement("INSERT OR IGNORE INTO incoming VALUES(?,?,?,?,?)").use { stmt ->
                val batch=GuideBatch { rows ->
                    check(Store.state===source && !Thread.currentThread().isInterrupted)
                    d.beginTransactionNonExclusive()
                    try {
                        for ((key,programme) in rows) insert(stmt,key,programme)
                        d.setTransactionSuccessful()
                    } finally { d.endTransaction() }
                }
                c.epgStream().use { raw ->
                    val ins=raw.buffered()
                    ins.mark(2)
                    val gzip=ins.read()==31 && ins.read()==139
                    ins.reset()
                    val decoded=if(gzip) GZIPInputStream(ins) else ins
                    decoded.use { stream ->
                        val p=Xml.newPullParser();p.setInput(stream,null)
                        var ch="";var channel="";var st=0L;var en=0L;var title="";var desc="";var tag="";var text=""
                        while(p.eventType!=XmlPullParser.END_DOCUMENT){
                            when(p.eventType){
                                XmlPullParser.START_TAG->{tag=p.name;text="";when(tag){"channel"->channel=norm(p.getAttributeValue(null,"id").orEmpty());"programme"->{ch=norm(p.getAttributeValue(null,"channel").orEmpty());st=time(p.getAttributeValue(null,"start"));en=time(p.getAttributeValue(null,"stop"));title="";desc=""}}}
                                XmlPullParser.TEXT->if(tag in listOf("title","desc","display-name"))text+=p.text
                                XmlPullParser.END_TAG->{when(p.name){"display-name"->names[norm(text)]?.singleOrNull()?.let{v->aliases[channel]=norm(v.tvgId).ifBlank{"stream:${v.streamId}"}};"title"->if(title.isBlank())title=text.trim();"desc"->if(desc.isBlank())desc=text.trim().take(500);"programme"->{val key=if(ch in wanted)ch else aliases[ch];if(key!=null && st>0 && en>st && en>from && st<to && title.isNotBlank())batch.add(key,Prog(st,en,title,desc))}};tag=""}
                            };p.next()
                        }
                    }
                }
                batch.flush()
            }
            val n=d.rawQuery("SELECT count(*) FROM incoming",null).use{if(it.moveToFirst())it.getInt(0) else 0}
            if(n==0){status="No matching XMLTV programmes; previous guide retained";return}
            val keys=d.rawQuery("SELECT DISTINCT channel FROM incoming",null).use { cursor ->
                buildSet { while(cursor.moveToNext()) add(cursor.getString(0)) }
            }
            // Store.refreshLock serializes writers. Only the source check and atomic
            // swap need the Store monitor. No guide reader/cache lock is acquired.
            synchronized(Store) {
                if(Store.state!==source || Thread.currentThread().isInterrupted) return
                val stamp=System.currentTimeMillis()
                d.beginTransactionNonExclusive()
                try {
                    d.execSQL("ALTER TABLE programmes RENAME TO retired")
                    d.execSQL("ALTER TABLE incoming RENAME TO programmes")
                    d.execSQL("INSERT OR REPLACE INTO meta VALUES('updated',?)",arrayOf<Any>(stamp))
                    d.setTransactionSuccessful()
                } finally { d.endTransaction() }
                trimCache()
                programmeCount=n
                channelKeys=keys
                updated=stamp
                generation.intValue++
            }
            status="XMLTV refreshed: ${channelKeys.size} channels, ${count()} programmes"
        }catch(e:Exception){status="XMLTV refresh failed (${e.javaClass.simpleName}); previous guide retained"}
        finally {
            runCatching { d.execSQL("DROP TABLE IF EXISTS incoming") }
            runCatching { d.execSQL("DROP TABLE IF EXISTS retired") }
        }
    }
}
