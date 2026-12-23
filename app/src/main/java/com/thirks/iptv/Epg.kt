package com.thirks.iptv

import android.content.Context
import android.util.Xml
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.PushbackInputStream
import java.util.zip.GZIPInputStream
import java.text.SimpleDateFormat
import java.util.Locale
import android.util.Base64
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.TimeZone

object Epg {
    private val gson = Gson()
    private val fmts = HashMap<String, SimpleDateFormat>()
    private lateinit var file: File
    @Volatile private var db: android.database.sqlite.SQLiteDatabase? = null
    @Volatile private var programmeCount=0
    @Volatile private var channelKeys:Set<String> = emptySet()
    @Volatile var updated = 0L; private set
    @Volatile var status = "Not refreshed"; private set
    // Small bounded hot cache; never retain the entire XMLTV guide.
    private val hot=object:LinkedHashMap<String,List<Prog>>(128,0.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<String,List<Prog>>?)=size>DeviceMemory.budget.channels
    }
    internal fun trimCache()=synchronized(hot){ hot.clear() }
    private val lock=Any()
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
        synchronized(hot){hot.clear()}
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
        synchronized(lock){ metadata(d);db=d }
        if(programmeCount>0) status="SQLite guide: ${channelKeys.size} channels, $programmeCount programmes"
        return d
    }
    @Volatile private var appContext:Context?=null
    fun init(ctx:Context) {
        appContext=ctx.applicationContext
        Thread { runCatching { ensureDb(ctx.applicationContext) }.onFailure { status="Guide database unavailable; refresh to retry" } }.start()
    }
    fun forChannel(id:String):List<Prog> {
        val key=norm(id)
        if(key.isBlank() || key !in channelKeys) return emptyList()
        synchronized(lock) {
            synchronized(hot){hot[key]?.let{return it}}
            val d=db ?: return emptyList()
            val rows=runCatching { d.rawQuery("SELECT start,stop,title,description FROM programmes WHERE channel=? ORDER BY start",arrayOf(key)).use { c ->
                buildList {while(c.moveToNext()) add(Prog(c.getLong(0),c.getLong(1),c.getString(2),c.getString(3)))}
            } }.getOrDefault(emptyList())
            synchronized(hot){hot[key]=rows}
            return rows
        }
    }
    fun forChannel(c:Channel)=forChannel(c.tvgId).ifEmpty{forChannel("stream:${c.streamId}")}.ifEmpty{short[c.streamId]?.second.orEmpty()}
    fun now(id:String,t:Long=System.currentTimeMillis())=forChannel(id).firstOrNull{it.start<=t && t<it.stop}
    fun now(c:Channel,t:Long=System.currentTimeMillis())=forChannel(c).firstOrNull{it.start<=t && t<it.stop}
    fun next(id:String,t:Long=System.currentTimeMillis())=forChannel(id).firstOrNull{it.start>t}
    fun next(c:Channel,t:Long=System.currentTimeMillis())=forChannel(c).firstOrNull{it.start>t}
    fun count()=programmeCount
    fun matched(channels:List<Channel>)=channels.count{norm(it.tvgId) in channelKeys || norm("stream:${it.streamId}") in channelKeys || short[it.streamId]?.second?.isNotEmpty()==true}
    fun storageBytes():Long=appContext?.filesDir?.let { dir -> listOf("epg.db","epg.db-wal","epg.db-shm","epg.json").sumOf{File(dir,it).length()} } ?: 0L
    private fun time(s:String?):Long {
        val raw=s?.trim().orEmpty()
        for(pattern in listOf("yyyyMMddHHmmss Z","yyyyMMddHHmmssZ","yyyyMMddHHmmss")) {
            val f=fmts.getOrPut(pattern){SimpleDateFormat(pattern,Locale.US).apply{isLenient=false;timeZone=TimeZone.getTimeZone("UTC")}}
            val pos=java.text.ParsePosition(0); val d=f.parse(raw,pos)
            if(d!=null && pos.index==raw.length)return d.time
        };return 0
    }
    private val short=java.util.concurrent.ConcurrentHashMap<String,Pair<Long,List<Prog>>>()
    private fun rememberShort(id:String,rows:List<Prog>) {
        val now=System.currentTimeMillis()
        if(short.size>=256) {
            short.entries.removeAll { now-it.value.first>=600000L }
            if(short.size>=256) short.entries.sortedBy { it.value.first }.take(short.size-255).forEach { short.remove(it.key,it.value) }
        }
        short[id]=now to rows
    }
    private fun JsonObject.str(k:String)=get(k)?.takeIf{it.isJsonPrimitive}?.asString
    /** On-demand fallback for one channel via Xtream get_short_epg (cached 10 min). True if programmes were found. */
    fun fetchShort(c:Channel):Boolean {
        val x=Store.state.xtream ?: return false
        if(c.streamId.isBlank()) return false
        short[c.streamId]?.let{ if(System.currentTimeMillis()-it.first<600000L) return it.second.isNotEmpty() }
        return try {
            val u="${x.host.trim().trimEnd('/')}/player_api.php?username=${URLEncoder.encode(x.user,"UTF-8")}&password=${URLEncoder.encode(x.pass,"UTF-8")}&action=get_short_epg&stream_id=${c.streamId}&limit=12"
            val conn=URL(u).openConnection() as HttpURLConnection; conn.connectTimeout=10000; conn.readTimeout=15000
            val arr=try { conn.inputStream.bufferedReader().use{JsonParser.parseString(it.readText())}.asJsonObject.getAsJsonArray("epg_listings") } finally { conn.disconnect() }
            fun dec(s:String?)=runCatching{String(Base64.decode(s.orEmpty(),Base64.DEFAULT),Charsets.UTF_8)}.getOrDefault(s.orEmpty())
            val list=arr?.mapNotNull{ val o=it.asJsonObject
                val st=o.str("start_timestamp")?.toLongOrNull() ?: return@mapNotNull null
                val en=o.str("stop_timestamp")?.toLongOrNull() ?: return@mapNotNull null
                Prog(st*1000,en*1000,dec(o.str("title")).trim(),dec(o.str("description")).trim().take(500)) }.orEmpty()
            rememberShort(c.streamId,list); list.isNotEmpty()
        } catch(e:Exception){ rememberShort(c.streamId,emptyList()); false }  // error text omitted: it can contain credentials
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
            d.execSQL("DROP TABLE IF EXISTS incoming")
            d.execSQL("CREATE TABLE incoming (channel TEXT NOT NULL,start INTEGER NOT NULL,stop INTEGER NOT NULL,title TEXT NOT NULL,description TEXT NOT NULL,PRIMARY KEY(channel,start,stop,title,description))")
            d.beginTransaction()
            try {
            d.compileStatement("INSERT OR IGNORE INTO incoming VALUES(?,?,?,?,?)").use { stmt ->
            c.epgStream().use { raw ->
                val ins=PushbackInputStream(raw,2);val b=ByteArray(2);val n=ins.read(b);if(n>0)ins.unread(b,0,n)
                val decoded=if(n==2 && (b[0].toInt() and 255)==31 && (b[1].toInt() and 255)==139) GZIPInputStream(ins) else ins
                decoded.use { stream ->
                    val p=Xml.newPullParser();p.setInput(stream,null)
                    var ch="";var channel="";var st=0L;var en=0L;var title="";var desc="";var tag="";var text=""
                    while(p.eventType!=XmlPullParser.END_DOCUMENT){
                        when(p.eventType){
                            XmlPullParser.START_TAG->{tag=p.name;text="";when(tag){"channel"->channel=norm(p.getAttributeValue(null,"id").orEmpty());"programme"->{ch=norm(p.getAttributeValue(null,"channel").orEmpty());st=time(p.getAttributeValue(null,"start"));en=time(p.getAttributeValue(null,"stop"));title="";desc=""}}}
                            XmlPullParser.TEXT->if(tag in listOf("title","desc","display-name"))text+=p.text
                            XmlPullParser.END_TAG->{when(p.name){"display-name"->names[norm(text)]?.singleOrNull()?.let{v->aliases[channel]=norm(v.tvgId).ifBlank{"stream:${v.streamId}"}};"title"->if(title.isBlank())title=text.trim();"desc"->if(desc.isBlank())desc=text.trim().take(500);"programme"->{val key=if(ch in wanted)ch else aliases[ch];if(key!=null && st>0 && en>st && en>from && st<to && title.isNotBlank())insert(stmt,key,Prog(st,en,title,desc))}};tag=""}
                        };p.next()
                    }
                }
            }
            }
            d.setTransactionSuccessful()
            } finally {d.endTransaction()}
            val n=d.rawQuery("SELECT count(*) FROM incoming",null).use{if(it.moveToFirst())it.getInt(0) else 0}
            if(n==0){status="No matching XMLTV programmes; previous guide retained";return}
            synchronized(Store) {
                if(Store.state!==source) return
                synchronized(lock) {
                    d.beginTransaction()
                    try {
                        d.execSQL("DELETE FROM programmes")
                        d.execSQL("INSERT INTO programmes SELECT * FROM incoming")
                        d.execSQL("INSERT OR REPLACE INTO meta VALUES('updated',?)",arrayOf<Any>(System.currentTimeMillis()))
                        d.setTransactionSuccessful()
                    } finally {d.endTransaction()}
                    metadata(d)
                }
            }
            status="XMLTV refreshed: ${channelKeys.size} channels, ${count()} programmes"
        }catch(e:Exception){status="XMLTV refresh failed (${e.javaClass.simpleName}); previous guide retained"}
        finally {runCatching{d.execSQL("DROP TABLE IF EXISTS incoming")}}
    }
}
