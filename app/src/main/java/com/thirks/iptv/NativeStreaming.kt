package com.thirks.iptv

import android.content.Context
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.util.Locale

/** All streaming intents are constrained to an explicit allowlisted service package. */
object NativeStreaming {
    val packages=linkedMapOf(
        "Netflix" to listOf("com.netflix.ninja","com.netflix.mediaclient"),
        "Prime Video" to listOf("com.amazon.amazonvideo.livingroom","com.amazon.avod.thirdpartyclient","com.amazon.avod"),
        "NOW" to listOf("com.bskyb.nowtv.beta","com.bskyb.nowtv","com.nowtv"),
        "Disney+" to listOf("com.disney.disneyplus"),
        "Apple TV+" to listOf("com.apple.atve.amazon.appletv","com.apple.atve.androidtv.appletv","com.apple.tv"),
        "HBO Max" to listOf("com.wbd.stream","com.hbo.hbonow"),
        "Paramount+" to listOf("com.cbs.ott","com.cbs.app","com.cbs.ca"),
        "BBC iPlayer" to listOf("bbc.iplayer.android","bbc.iplayer","uk.co.bbc.iplayer"),
        "ITVX" to listOf("air.ITVMobilePlayer","com.itv.itvplayer","com.itv.hub"),
        "Channel 4" to listOf("com.channel4.ondemand","com.channel4.ondemand.tv")
    )
    fun installed(ctx:Context,label:String):List<String> = packages[label].orEmpty().filter { pkg ->
        runCatching { ctx.packageManager.getApplicationInfo(pkg,0).enabled }.getOrDefault(false)
    }
    fun available(ctx:Context,label:String)=label in WhereToWatchPrefs.services(ctx) && installed(ctx,label).isNotEmpty()
    private fun send(ctx:Context,intent:Intent):Boolean=runCatching{ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));true}.getOrDefault(false)
    fun home(ctx:Context,label:String):String {
        if(!available(ctx,label)) return "Service not enabled or app not detected"
        for(pkg in installed(ctx,label)) {
            val pm=ctx.packageManager
            val intent=pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg) ?: continue
            if(intent.component?.packageName!=pkg) continue
            if(send(ctx,intent)) return "Sent to $pkg (app home)"
        }
        return "Native app launch unavailable"
    }
    fun open(ctx:Context,label:String,url:String):String {
        if(!available(ctx,label)) return "Service not enabled or app not detected"
        val uri=Uri.parse(url.trim())
        if(uri.scheme.isNullOrBlank() || uri.scheme?.lowercase(Locale.ROOT) in listOf("file","content","javascript","intent","data")) return "Unsupported link"
        for(pkg in installed(ctx,label)) {
            val intent=Intent(Intent.ACTION_VIEW,uri).setPackage(pkg)
            if(send(ctx,intent)) return "Sent to $pkg (title link)"
        }
        return "No native app accepts this title link"
    }
    fun links(source:WhereToWatch.WmSource,tv:Boolean):List<String> =
        (if(tv) listOf(source.tvUrl,source.androidUrl,source.webUrl) else listOf(source.androidUrl,source.tvUrl,source.webUrl)).filterNotNull().distinct()
}

@Composable fun StreamingServiceTester() {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    val region=Locale.getDefault().country.ifBlank{"GB"}.uppercase(Locale.ROOT)
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<WhereToWatch.TitleHit>>(emptyList()) }
    var chosen by remember { mutableStateOf<WhereToWatch.TitleHit?>(null) }
    var availability by remember { mutableStateOf<WhereToWatch.Availability?>(null) }
    var sources by remember { mutableStateOf<List<WhereToWatch.WmSource>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var season by remember { mutableStateOf("1") }
    var episode by remember { mutableStateOf("1") }
    var episodeMode by remember { mutableStateOf(false) }
    val log=remember { mutableStateListOf<WtwAttempt>() }
    var scan by remember { mutableStateOf(0) }
    val detected=remember(scan){NativeStreaming.packages.keys.associateWith{NativeStreaming.installed(ctx,it)}}
    fun record(label:String,result:String){log.add(WtwAttempt("${LinkTester.stamp()} $label: $result",result.startsWith("Sent")))}
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Text("Streaming service tester",color=Theme.accent)
        Text("Native apps only. No browser fallback. Search a real TMDB title, select it, then test its actual Watchmode links. Sent means Android accepted the intent, not that the title opened.")
        RemoteButton(onClick={scan++}){Text("Rescan installed apps")}
        ProviderField(query,{query=it},"Movie or series title")
        Button(enabled=!busy && query.isNotBlank(),onClick={scope.launch{
            busy=true;chosen=null;availability=null;sources=emptyList();hits=emptyList();episodeMode=false
            try{val r=WhereToWatch.search(Ratings.tmdbKey,query);hits=r.data.orEmpty();status=r.error ?: if(hits.isEmpty()) "No titles found" else "Select a title"}finally{busy=false}
        }}){Text("Search TMDB")}
        hits.forEach{hit->RemoteButton(onClick={if(!busy)scope.launch{
            busy=true;chosen=hit;availability=null;sources=emptyList();episodeMode=false
            try{val a=WhereToWatch.availability(Ratings.tmdbKey,hit,region);availability=a.data
                if(Ratings.watchmodeKey.isNotBlank()){val w=WhereToWatch.watchmodeCached(ctx,Ratings.watchmodeKey,hit,region);sources=w.data.orEmpty();status=listOfNotNull(a.error,w.error).joinToString("; ").ifBlank{"Title selected: "+hit.label}}
                else status="Watchmode key needed for direct title links"
            }finally{busy=false}
        }}){Text(hit.label)}}
        if(chosen?.media=="tv"){
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                androidx.compose.material3.OutlinedTextField(season,{season=it.filter{c->c.isDigit()}.take(3)},label={Text("Season")},modifier=Modifier.weight(1f),singleLine=true)
                androidx.compose.material3.OutlinedTextField(episode,{episode=it.filter{c->c.isDigit()}.take(3)},label={Text("Episode")},modifier=Modifier.weight(1f),singleLine=true)
            }
            Button(enabled=!busy && season.toIntOrNull()!=null && episode.toIntOrNull()!=null && Ratings.watchmodeKey.isNotBlank(),onClick={val hit=chosen; if(hit!=null)scope.launch{
                busy=true;sources=emptyList();episodeMode=true
                try{val r=WhereToWatch.episodeSources(Ratings.watchmodeKey,hit,region,season.toInt(),episode.toInt());sources=r.data.orEmpty();status=r.error ?: "Episode sources loaded"}finally{busy=false}
            }}){Text("Load episode links")}
        }
        if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(status)
        NativeStreaming.packages.keys.forEach{label->
            val enabled=label in WhereToWatchPrefs.services(ctx)
            val apps=detected[label].orEmpty()
            val confirmed=availability?.let{a->(a.subscription+a.free).any{WhereToWatch.serviceLabel(it)==label}}==true
            val matches=sources.filter{WhereToWatch.serviceLabel(it.name)==label && it.type.lowercase(Locale.ROOT) in listOf("sub","free","ads")}
            val urls=matches.flatMap{NativeStreaming.links(it,isTelevision(ctx))}.distinct()
            Text(label,color=Theme.accent)
            Text((if(enabled) "Enabled" else "Disabled")+" · "+apps.joinToString().ifBlank{"App not detected"}+if(chosen!=null) " · "+(if(confirmed && !episodeMode) "TMDB available" else if(matches.isNotEmpty()) "Source available" else "No confirmed matching source") else "")
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                Button(enabled=enabled && apps.isNotEmpty(),onClick={record(label+" home",NativeStreaming.home(ctx,label))}){Text("Test app launch")}
                urls.forEachIndexed{i,url->Button(enabled=enabled && apps.isNotEmpty(),onClick={record(label+" link "+(i+1)+" · "+chosen?.label,NativeStreaming.open(ctx,label,url))}){Text("Test "+(if(episodeMode) "episode" else "title")+" link "+(i+1))}}
            }
            if(chosen!=null && urls.isEmpty()) Text("No direct link supplied")
        }
        log.forEach{a->
            Text(a.line())
            if(a.sent && a.seen.isBlank()) Row(Modifier.horizontalScroll(rememberScrollState())){
                listOf("Correct title","App home","Wrong title","Nothing happened").forEach{seen->TextButton(onClick={a.seen=seen}){Text(seen)}}
            }
        }
        RemoteButton(onClick={
            val report="Streaming service tester · "+region+"\n"+detected.entries.joinToString("\n"){it.key+": "+it.value.joinToString().ifBlank{"not detected"}}+"\n"+log.joinToString("\n"){it.line()}
            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Streaming diagnostics",report))
        }){Text("Copy diagnostics report")}
    }
}
