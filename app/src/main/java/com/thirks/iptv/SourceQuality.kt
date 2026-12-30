package com.thirks.iptv

import android.content.Context
import android.media.MediaCodecList
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.media3.common.Format
import com.google.gson.Gson
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal enum class SourceMode(val label:String) {
    AUTO("Automatic"), QUALITY("Highest available quality"), STABLE("Stability first"),
    IPTV("Prefer IPTV"), ADDONS("Prefer Add ons"), HD("Maximum 1080p"), ASK("Always ask")
}

internal data class Observation(
    val lines:Int=0,val description:String="",val detected:Long=0,val verified:Boolean=false,
    val supported:Boolean?=null,val responseMs:Long=0,val success:Int=0,val stalls:Int=0,val errors:Int=0,
    val attempted:Long=0,val audioLanguages:Set<String>?=null,val unavailableLink:String?=null
) {
    fun label():String {
        val evidence=when {
            verified -> "Playback verified"
            detected>0 -> "Probe detected"
            description.isNotBlank() -> "Advertised"
            else -> "Quality unknown"
        }
        return listOfNotNull(evidence,description.takeIf { it.isNotBlank() },
            "No compatible decoder".takeIf { supported==false },
            "${responseMs} ms".takeIf { responseMs>0 },
            "$success starts · $stalls stalls · $errors errors".takeIf { success+stalls+errors>0 }).joinToString(" · ")
    }
}

internal data class Variant(val item:Channel,val quality:Observation,val key:String=playbackKey(item))

internal fun recommend(variants:List<Variant>,mode:SourceMode,preferred:String?,occupied:Boolean):Variant? {
    val eligible=variants.filter {
        it.quality.supported!=false && (!occupied || it.item.type=="addon") &&
            (mode!=SourceMode.HD || it.quality.lines<=1080)
    }

    eligible.firstOrNull { it.key==preferred }?.let { return it }
    if(mode==SourceMode.ASK && eligible.size>1) return null
    return eligible.maxByOrNull { variant ->
        val q=variant.quality
        val addon=variant.item.type=="addon"
        val bias=when {
            mode==SourceMode.IPTV && !addon || mode==SourceMode.ADDONS && addon -> 10000
            else -> 0
        }
        val confidence=when { q.verified -> 100; q.detected>0 -> 90; else -> 45 }
        val fidelity=q.lines.coerceIn(0,4320)*confidence/100+
            (if(Regex("HDR|Dolby Vision|HLG",RegexOption.IGNORE_CASE).containsMatchIn(q.description)) 120 else 0)+
            (if(Regex("Atmos|7[.]1|5[.]1",RegexOption.IGNORE_CASE).containsMatchIn(q.description)) 75 else 0)
        val reliability=q.success.coerceAtMost(4)*150-q.stalls.coerceAtMost(6)*120-q.errors.coerceAtMost(4)*400
        bias+when(mode) {
            SourceMode.QUALITY -> fidelity+reliability/10
            SourceMode.STABLE -> reliability*4+fidelity/5-q.responseMs.coerceAtMost(5000).toInt()/10
            else -> fidelity+reliability+(if(q.supported==true) 200 else 0)
        }
    }
}

internal class InspectionGate {
    private val mutex=Mutex()
    @Volatile var blocked=false
    suspend fun <T> inspect(allowed:()->Boolean,operation:suspend ()->T):T? = mutex.withLock {
        if(blocked || !allowed()) null else operation()
    }
    suspend fun drain() { mutex.withLock { } }
    val busy get()=mutex.isLocked
}

internal object SourceQuality {
    private lateinit var prefs:android.content.SharedPreferences
    private val gson=Gson()
    var revision by mutableIntStateOf(0)
    var mode by mutableStateOf(SourceMode.AUTO)
    var automatic by mutableStateOf(false)
    var iptv by mutableStateOf(true)
    var addons by mutableStateOf(true)
    var timeout by mutableIntStateOf(5)
    var days by mutableIntStateOf(7)
    fun init(ctx:Context) {
        prefs=ctx.getSharedPreferences("source_inspection",0)
        mode=SourceMode.values().getOrNull(prefs.getInt("mode",0)) ?: SourceMode.AUTO
        automatic=prefs.getBoolean("optIn50",false)
        iptv=prefs.getBoolean("iptv",true)
        addons=prefs.getBoolean("addons",true)
        timeout=prefs.getInt("timeout",5).coerceIn(2,15)
        days=prefs.getInt("days",7).coerceIn(1,30)
    }
    fun save() {
        prefs.edit().putBoolean("optIn50",automatic).putBoolean("iptv",iptv).putBoolean("addons",addons)
            .putInt("mode",mode.ordinal).putInt("timeout",timeout).putInt("days",days).apply()
    }
    private fun key(c:Channel)=qualityKey(c)
    fun readAudio(c:Channel):Set<String>? = read(c).audioLanguages

    fun recordAudio(c:Channel,languages:List<String>) {
        if(!::prefs.isInitialized || languages.isEmpty() || languages.any { it.isBlank() || it=="und" }) return
        val labels=languages.flatMap { code ->
            val normalized=code.substringBefore('-').substringBefore('_')
            audioEvidence(normalized,"",null).languages.ifEmpty {
                setOf(java.util.Locale.forLanguageTag(code).getDisplayLanguage(java.util.Locale.ENGLISH).ifBlank { code })
            }
        }.toSet()
        if(readAudio(c)!=labels) update(c) { it.copy(audioLanguages=labels) }
    }

    fun unavailable(c:Channel)=read(c).unavailableLink==streamKey(c.url)

    fun markUnavailable(c:Channel,value:Boolean) {
        if(unavailable(c)!=value) update(c) { it.copy(unavailableLink=streamKey(c.url).takeIf { value }) }
    }

    fun read(c:Channel):Observation {
        if(!::prefs.isInitialized) return Observation()
        val raw=prefs.getString(key(c),null)
            ?: prefs.getString(streamKey(c.type+"|"+c.url),null) ?: return Observation()
        return runCatching { gson.fromJson(raw,Observation::class.java) }.getOrNull() ?: Observation()
    }
    fun fresh(q:Observation,now:Long=System.currentTimeMillis())=
        !stale(q.detected,now,days*86400000L) || !stale(q.attempted,now,15*60000L)
    @Synchronized fun update(c:Channel,change:(Observation)->Observation) {
        prefs.edit().putString(key(c),gson.toJson(change(read(c)))).apply()
        revision++
    }
    fun measured(v:Format,a:Format?,verified:Boolean,size:Long=0,response:Long=0):Observation {
        val labels=StreamStats.formatBadges(v,a).toMutableList()
        if(v.width>0 && v.height>0) labels+="${v.width}×${v.height}"
        if(v.colorInfo?.colorTransfer==androidx.media3.common.C.COLOR_TRANSFER_ST2084 && v.colorInfo?.hdrStaticInfo!=null)
            labels+="PQ · static HDR metadata"
        v.containerMimeType?.let { labels+=it }
        v.sampleMimeType?.let { labels+=it }
        a?.sampleMimeType?.let { labels+=it }
        if(v.frameRate>0) labels+="${v.frameRate} fps"
        if(v.bitrate>0) labels+="${v.bitrate/1000} kbps"
        if(size>0) labels+="%.2f GiB".format(java.util.Locale.ROOT,size/1073741824.0)
        if(a!=null && a.channelCount>0) labels+="${a.channelCount} channels"
        val compatible=if(verified) true else v.sampleMimeType?.let { mime ->
            runCatching {
                MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { codec ->
                    !codec.isEncoder && mime in codec.supportedTypes &&
                        codec.getCapabilitiesForType(mime).videoCapabilities?.isSizeSupported(v.width,v.height)!=false
                }
            }.getOrNull()
        }
        return Observation(MovieQuality.lines(v.width,v.height),labels.joinToString(" · "),System.currentTimeMillis(),verified,compatible,response)
    }
    fun outcome(success:Boolean) {
        val item=MovieProbe.handoff.outcome(success) ?: return
        update(item) { old ->
            old.copy(success=old.success+(if(success) 1 else 0),errors=old.errors+(if(success) 0 else 1),
                attempted=System.currentTimeMillis())
        }
    }
    fun record(c:Channel,result:Observation?) {
        update(c) { old ->
            val now=System.currentTimeMillis()
            if(result==null || old.verified && !result.verified)
                old.copy(attempted=now)
            else result.copy(success=old.success,errors=old.errors,stalls=old.stalls,attempted=now,
                audioLanguages=old.audioLanguages,unavailableLink=old.unavailableLink)
        }
    }
}

@Composable internal fun ScanningSettings() {
    val config=SourceQuality
    Text("Stream checks paused. Quality is recorded during playback.")
    Text("Playback source preference")
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        SourceMode.values().forEach { option -> SettingsChip(config.mode==option,{config.mode=option; config.save()}) { Text(option.label) } }
    }
}

// A full account can be the previous session still closing. Recheck once.
// Unknown status must never veto a normal player request.
internal suspend fun providerBusy(grace:Long=1000L,fetch:suspend ()->String?):Boolean {
    suspend fun full()=try { occupied(fetch()) }
        catch(e:CancellationException) { throw e }
        catch(_:Exception) { false }
    if(!full()) return false
    delay(grace)
    return full()
}

internal fun probeSlotAvailable(connection:String?):Boolean {
    val parts=connection?.split(" ") ?: return false
    val used=parts.firstOrNull()?.toIntOrNull() ?: return false
    val limit=parts.getOrNull(2)?.toIntOrNull() ?: return false
    return parts.getOrNull(1)=="of" && used in 0 until limit
}

internal fun occupied(connection:String?):Boolean {
    val fields=connection?.split(" ") ?: return false
    val used=fields.firstOrNull()?.toIntOrNull() ?: return false
    val max=fields.getOrNull(2)?.toIntOrNull() ?: return false
    return max>0 && used>=max
}

internal class ScanProgress {
    var checked by mutableIntStateOf(0)
    var total by mutableIntStateOf(0)
    var status by mutableStateOf("")
    var busy by mutableStateOf(false)
    var current by mutableStateOf("")
    var skipped by mutableIntStateOf(0)
    var cancelled by mutableStateOf(false)
    var recheck by mutableIntStateOf(0)
    var handled=0
}

@Composable internal fun scanSources(items:List<Channel>,enabled:Boolean,agent:String,selection:Any?):ScanProgress {
    val state=remember(selection) { ScanProgress() }
    val config=SourceQuality
    val active=enabled && MovieProbe.foreground.value
    LaunchedEffect(items,state,active,state.recheck,state.cancelled,config.automatic,config.iptv,config.addons) {
        state.busy=false
        if(state.cancelled) { state.status="Cancelled"; return@LaunchedEffect }
        state.checked=0
        state.skipped=0
        val force=state.recheck!=state.handled
        state.handled=state.recheck
        val queue=items.distinctBy { it.url }.filter {
            (if(it.type=="addon") config.addons else config.iptv) && (force || !config.fresh(config.read(it)))
        }
        state.total=queue.size
        state.status=""
        if(queue.isEmpty() || !config.automatic && !force) return@LaunchedEffect
        if(!active) { state.status="Checks paused"; return@LaunchedEffect }
        state.busy=true
        var incomplete=0

        try {
            delay(250)
            for(item in queue) {
                ensureActive()
                state.current=if(item.type=="addon") "Add ons" else "IPTV · "+item.name.take(44)
                if(!MovieProbe.permitted(item)) { state.skipped++; state.status="Checks paused · playback or VPN"; continue }
                var skipped=false
                val observation=MovieProbe.scan(item,agent) { reason -> state.status=reason; skipped=true }
                if(skipped) { state.skipped++; continue }
                ensureActive()
                config.record(item,observation)
                if(observation==null) { incomplete++; state.skipped++ }
                state.checked++
            }
            if(state.status.isBlank()) state.status=if(incomplete==0) "Checks complete" else "$incomplete incomplete"
        } finally { state.busy=false }
    }
    return state
}
