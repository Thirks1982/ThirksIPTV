package com.thirks.iptv

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.google.gson.JsonObject
import java.security.MessageDigest

internal data class QualityRules(val minimum:Int=720, val hideCam:Boolean=true,
                                 val hideTs:Boolean=true, val hideUnknown:Boolean=false) {
    fun accepts(lines:Int, recording:String) = when {
        hideCam && recording=="CAM" -> false
        hideTs && recording=="TS" -> false
        lines==0 -> !hideUnknown
        else -> lines>=minimum
    }
}

internal object MovieQuality {
    private val label=Regex("""(?i)(?<![a-z0-9])(4320p|8k|2160p|4k|uhd|1080[pi]|fhd|720[pi]|576[pi]|480[pi]|360p|sd)(?![a-z0-9])""")
    private val cam=Regex("""(?i)(?<![a-z0-9])((hd[ ._-]?)?cam(rip)?|cam[ ._-]?rip)(?![a-z0-9])""")
    private val ts=Regex("""(?i)(?<![a-z0-9])(hd[ ._-]?ts|ts|telesync)(?![a-z0-9])""")
    fun recording(title:String)=when {
        cam.containsMatchIn(title) -> "CAM"
        ts.containsMatchIn(title.removeSuffix(".ts")) -> "TS"
        else -> ""
    }
    fun titleLines(title:String)=when(label.find(title)?.value?.lowercase()) {
        "4320p","8k" -> 4320
        "2160p","4k","uhd" -> 2160
        "1080p","1080i","fhd" -> 1080
        "720p","720i" -> 720
        "576p","576i","sd" -> 576
        "480p","480i" -> 480
        "360p" -> 360
        else -> 0
    }
    // Classify content with the cinema letterbox bars cropped off.
    fun lines(w:Int,h:Int)=when {
        h<=0 -> 0
        w>=7680 && h>=3200 -> 4320
        w>=3840 && h>=1600 -> 2160
        w>=1920 && h>=800 -> 1080
        w>=1280 && h>=540 -> 720
        else -> h
    }
    fun display(n:Int)=when(n) { 0->"";4320->"8K";2160->"4K";else->"${n}p" }
    private fun JsonObject.field(key:String)=get(key)?.takeIf{it.isJsonPrimitive}?.asString.orEmpty()
    fun provider(info:JsonObject):Pair<Int,List<String>> {
        fun track(key:String)=info.get(key)?.takeIf{it.isJsonObject}?.asJsonObject ?: JsonObject()
        val v=track("video")
        val a=track("audio")
        val n=lines(v.field("width").toIntOrNull() ?: 0,v.field("height").toIntOrNull() ?: 0)
        fun codec(t:JsonObject)=t.field("codec_name").takeIf{it.matches(Regex("[a-zA-Z0-9_.-]{1,24}"))}?.uppercase()
        return n to listOfNotNull(codec(v),codec(a),when(a.field("channels")) {
            "2"->"2.0"; "6"->"5.1"; "8"->"7.1"; else->null
        })
    }

    private lateinit var prefs:android.content.SharedPreferences
    var autoCheck by mutableStateOf(false)
        private set
    var idleScan by mutableStateOf(false)
        private set
    fun setChecks(auto:Boolean, idle:Boolean) {
        autoCheck=auto
        idleScan=idle
        prefs.edit().putBoolean("inspectDetails",auto).putBoolean("idleScan",idle).apply()
    }
    fun measured(movie:Channel)=cached(movie).endsWith("|played")
    var rules by mutableStateOf(QualityRules())
        private set
    var revision by mutableIntStateOf(0)
        private set
    fun init(ctx:Context) {
        prefs=ctx.getSharedPreferences("movie_quality",0)
        autoCheck=prefs.getBoolean("inspectDetails",false)
        idleScan=prefs.getBoolean("idleScan",false)
        rules=QualityRules(prefs.getInt("minimum",720),prefs.getBoolean("cam",true),
            prefs.getBoolean("ts",true),prefs.getBoolean("unknown",false))
    }
    fun change(value:QualityRules) {
        rules=value
        prefs.edit().putInt("minimum",value.minimum).putBoolean("cam",value.hideCam)
            .putBoolean("ts",value.hideTs).putBoolean("unknown",value.hideUnknown).apply()
    }
    // Store only a one-way stream identifier and technical fields.
    private fun key(c:Channel)=android.util.Base64.encodeToString(
        MessageDigest.getInstance("SHA-256").digest(c.url.toByteArray()),android.util.Base64.NO_WRAP)
    private fun cached(c:Channel):String {
        if(prefs.getInt("entries",0)==0) return ""
        return prefs.getString(key(c),"").orEmpty()
    }
    fun save(c:Channel,n:Int,tags:List<String>,played:Boolean) {
        if(c.type!="movie" || c.url.isBlank() || (n==0 && tags.isEmpty())) return
        val id=key(c)
        val old=prefs.getString(id,"").orEmpty()
        if(!played && old.endsWith("|played")) return
        val count=n.takeIf{it>0} ?: old.substringBefore('|').toIntOrNull() ?: 0
        val value=listOf(count.toString(),tags.joinToString(" · "),if(played)"played" else "provider").joinToString("|")
        if(value==old) return
        prefs.edit().putInt("entries",1).putString(id,value).apply()
        revision++
    }
    private fun estimate(c:Channel,raw:String)=raw.substringBefore('|').toIntOrNull()?.takeIf{it>0} ?: titleLines(c.name)
    fun summary(c:Channel,details:Boolean=false):String {
        val raw=cached(c)
        val n=estimate(c,raw)
        val tags=if(details) raw.substringAfter('|',"").substringBefore('|') else ""
        val file=if(details) c.url.substringBefore('?').substringAfterLast('.',"").uppercase()
            .takeIf{it in listOf("MKV","MP4","AVI","WEBM","M4V","MOV")} else null
        return listOfNotNull(recording(c.name),display(n),tags,file).filter{it.isNotBlank()}.joinToString(" · ")
    }
    fun filter(source:List<Channel>,settings:QualityRules):List<Channel> {
        val known=prefs.getInt("entries",0)!=0
        val digest=MessageDigest.getInstance("SHA-256")
        return source.filter { c ->
            val raw=if(known) prefs.getString(android.util.Base64.encodeToString(digest.digest(c.url.toByteArray()),android.util.Base64.NO_WRAP),"").orEmpty() else ""
            settings.accepts(estimate(c,raw),recording(c.name))
        }
    }
}

@Composable internal fun QualitySettings() {
    val r=MovieQuality.rules
    Text("Movie quality • Home and Movies search")
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        listOf(0,720,1080,2160).forEach { n ->
            SettingsChip(r.minimum==n,{ MovieQuality.change(r.copy(minimum=n)) }) {
                Text(if(n==0) "Any resolution" else MovieQuality.display(n)+"+")
            }
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        SettingsChip(r.hideCam,{MovieQuality.change(r.copy(hideCam=!r.hideCam))}) { Text("Hide CAM") }
        SettingsChip(r.hideTs,{MovieQuality.change(r.copy(hideTs=!r.hideTs))}) { Text("Hide telesync") }
        SettingsChip(r.hideUnknown,{MovieQuality.change(r.copy(hideUnknown=!r.hideUnknown))}) { Text("Hide unknown") }
    }
    Text("Uses title labels, provider details and measured streams. Select 1080p+ to hide 720p and lower.")
    SettingsChip(MovieQuality.autoCheck,{MovieQuality.setChecks(!MovieQuality.autoCheck,MovieQuality.idleScan)}) {
        Text("Check quality on movie details")
    }
    SettingsChip(MovieQuality.idleScan,{MovieQuality.setChecks(MovieQuality.autoCheck,!MovieQuality.idleScan)}) {
        Text("Scan while browsing Movies")
    }
    Text("Checks use a provider connection and read up to 2 MiB per movie. Scanning checks up to five titles per visit, 30 seconds apart. Both pause during playback.")
}
