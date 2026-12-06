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
    private val fmts = HashMap<String, SimpleDateFormat>()  // reused: creating these per programme was very slow
    private lateinit var file: File
    @Volatile private var data: Map<String,List<Prog>> = emptyMap()
    @Volatile var updated = 0L; private set
    @Volatile var status = "Not refreshed"
        private set
    private fun norm(s:String)=s.trim().lowercase(Locale.ROOT)
    fun init(ctx:Context) {
        file=File(ctx.filesDir,"epg.json")
        if(file.exists()) Thread { runCatching { data=gson.fromJson<Map<String,List<Prog>>>(file.readText(),object:TypeToken<Map<String,List<Prog>>>(){}.type).mapKeys{norm(it.key)}; updated=file.lastModified() } }.start()  // read off the main thread
    }
    fun forChannel(id:String)=data[norm(id)].orEmpty()
    fun forChannel(c:Channel)=forChannel(c.tvgId).ifEmpty{forChannel("stream:${c.streamId}")}.ifEmpty{short[c.streamId]?.second.orEmpty()}
    fun now(id:String,t:Long=System.currentTimeMillis())=forChannel(id).firstOrNull{it.start<=t && t<it.stop}
    fun now(c:Channel,t:Long=System.currentTimeMillis())=forChannel(c).firstOrNull{it.start<=t && t<it.stop}
    fun next(id:String,t:Long=System.currentTimeMillis())=forChannel(id).firstOrNull{it.start>t}
    fun next(c:Channel,t:Long=System.currentTimeMillis())=forChannel(c).firstOrNull{it.start>t}
    fun count()=data.values.sumOf{it.size}
    fun matched(channels:List<Channel>)=channels.count{forChannel(it).isNotEmpty()}
    private fun time(s:String?):Long {
        val raw=s?.trim().orEmpty()
        for(pattern in listOf("yyyyMMddHHmmss Z","yyyyMMddHHmmssZ","yyyyMMddHHmmss")) {
            val f=fmts.getOrPut(pattern){SimpleDateFormat(pattern,Locale.US).apply{isLenient=false;timeZone=TimeZone.getTimeZone("UTC")}}
            val pos=java.text.ParsePosition(0); val d=f.parse(raw,pos)
            if(d!=null && pos.index==raw.length)return d.time
        };return 0
    }
    private val short=java.util.concurrent.ConcurrentHashMap<String,Pair<Long,List<Prog>>>()
    private fun JsonObject.str(k:String)=get(k)?.takeIf{it.isJsonPrimitive}?.asString
    /** On-demand fallback for one channel via Xtream get_short_epg (cached 10 min). True if programmes were found. */
    fun fetchShort(c:Channel):Boolean {
        val x=Store.state.xtream ?: return false
        if(c.streamId.isBlank()) return false
        short[c.streamId]?.let{ if(System.currentTimeMillis()-it.first<600000L) return it.second.isNotEmpty() }
        return try {
            val u="${x.host.trim().trimEnd('/')}/player_api.php?username=${URLEncoder.encode(x.user,"UTF-8")}&password=${URLEncoder.encode(x.pass,"UTF-8")}&action=get_short_epg&stream_id=${c.streamId}&limit=12"
            val conn=URL(u).openConnection() as HttpURLConnection; conn.connectTimeout=10000; conn.readTimeout=15000
            val arr=conn.inputStream.bufferedReader().use{JsonParser.parseString(it.readText())}.asJsonObject.getAsJsonArray("epg_listings")
            fun dec(s:String?)=runCatching{String(Base64.decode(s.orEmpty(),Base64.DEFAULT),Charsets.UTF_8)}.getOrDefault(s.orEmpty())
            val list=arr?.mapNotNull{ val o=it.asJsonObject
                val st=o.str("start_timestamp")?.toLongOrNull() ?: return@mapNotNull null
                val en=o.str("stop_timestamp")?.toLongOrNull() ?: return@mapNotNull null
                Prog(st*1000,en*1000,dec(o.str("title")).trim(),dec(o.str("description")).trim().take(500)) }.orEmpty()
            short[c.streamId]=System.currentTimeMillis() to list; list.isNotEmpty()
        } catch(e:Exception){ short[c.streamId]=System.currentTimeMillis() to emptyList(); false }  // error text omitted: it can contain credentials
    }
    @Synchronized fun load(c:XtreamClient,channels:List<Channel>) {
        val wanted=channels.map{norm(it.tvgId)}.filter{it.isNotBlank()}.toSet()
        val names=channels.groupBy{norm(it.name)}.filterValues{it.size==1}
        val aliases=HashMap<String,String>(); val out=HashMap<String,MutableList<Prog>>()
        val now=System.currentTimeMillis(); val from=now-3*86400000L; val to=now+2*86400000L
        try {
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
                            XmlPullParser.END_TAG->{when(p.name){"display-name"->names[norm(text)]?.singleOrNull()?.let{v->aliases[channel]=norm(v.tvgId).ifBlank{"stream:${v.streamId}"}};"title"->if(title.isBlank())title=text.trim();"desc"->if(desc.isBlank())desc=text.trim().take(500);"programme"->{val key=if(ch in wanted)ch else aliases[ch];if(key!=null && st>0 && en>st && en>from && st<to && title.isNotBlank())out.getOrPut(key){ArrayList()}.add(Prog(st,en,title,desc))}};tag=""}
                        };p.next()
                    }
                }
            }
            if(out.isEmpty()) {status="No matching XMLTV programmes; previous guide retained";return}
            val fresh=out.mapValues{it.value.distinct().sortedBy{p->p.start}}
            val tmp=File(file.parentFile,"epg.tmp");tmp.writeText(gson.toJson(fresh));if(!tmp.renameTo(file))error("Cache write failed")
            data=fresh;updated=System.currentTimeMillis();status="XMLTV refreshed: ${fresh.size} channels, ${count()} programmes"
        }catch(e:Exception){status="XMLTV refresh failed (${e.javaClass.simpleName}); previous guide retained"}
    }
}
