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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.util.Locale

/** All streaming intents are constrained to an explicit allowlisted service package. */
object NativeStreaming {
    val packages=linkedMapOf(
        "Netflix" to listOf("com.netflix.ninja","com.netflix.mediaclient"),
        "Prime Video" to listOf("com.amazon.firebat","com.amazon.amazonvideo.livingroom","com.amazon.avod.thirdpartyclient","com.amazon.avod"),
        "NOW" to listOf("com.bskyb.nowtv.beta","com.bskyb.nowtv","com.nowtv"),
        "Disney+" to listOf("com.disney.disneyplus"),
        "Apple TV+" to listOf("com.apple.atve.amazon.appletv","com.apple.atve.androidtv.appletv","com.apple.tv"),
        "HBO Max" to listOf("com.wbd.stream","com.hbo.hbonow"),
        "Paramount+" to listOf("com.cbs.ott","com.cbs.app","com.cbs.ca"),
        "BBC iPlayer" to listOf("bbc.iplayer.android","bbc.iplayer","uk.co.bbc.iplayer"),
        "ITVX" to listOf("air.ITVMobilePlayer","com.itv.itvplayer","com.itv.hub"),
        "Channel 4" to listOf("com.channel4.ondemand","com.channel4.ondemand.tv")
    )
    fun installed(ctx:Context,label:String):List<String> = packages[if(label.endsWith(" via Prime")) "Prime Video" else label].orEmpty().filter { pkg ->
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


private data class StreamTest(val service:String,val movie:String,val movieYear:String,val movieId:Int,val series:String,val seriesYear:String,val seriesId:Int)
private val streamingTests=listOf(
    StreamTest("Netflix","The Irishman","2019",398978,"Stranger Things","2016",66732),
    StreamTest("Prime Video","Road House","2024",359410,"The Boys","2019",76479),
    StreamTest("NOW","Drop","2025",0,"The Day of the Jackal","2024",0),
    StreamTest("Disney+","Hocus Pocus 2","2022",642885,"Loki","2021",84958),
    StreamTest("Apple TV+","The Gorge","2025",950396,"Severance","2022",95396),
    StreamTest("HBO Max","The Batman","2022",414906,"House of the Dragon","2022",94997),
    StreamTest("Paramount+","The In Between","2022",818750,"Tulsa King","2022",153312),
    StreamTest("BBC iPlayer","Gladiator","2000",98,"Doctor Who","2005",57243),
    StreamTest("ITVX","Pitch Perfect 3","2017",353616,"Mr Bates vs The Post Office","2024",0),
    StreamTest("Channel 4","Home Alone 2: Lost in New York","1992",772,"The Inbetweeners","2008",7317)
).let{rows->rows+rows.filter{it.service in listOf("Apple TV+","HBO Max","Paramount+")}.map{it.copy(service=it.service+" via Prime")}}

@Composable private fun TestButton(label:String,enabled:Boolean=true,action:()->Unit) {
    var focus by remember{mutableStateOf(false)}
    Button(onClick=action,enabled=enabled,modifier=Modifier.onFocusChanged{focus=it.isFocused},
        colors=ButtonDefaults.buttonColors(containerColor=if(focus) Color.White else Color(0xFF203449),contentColor=if(focus) Color.Black else Color.White),
        border=androidx.compose.foundation.BorderStroke(if(focus) 3.dp else 1.dp,if(focus) Color(0xFF60D8FF) else Color.Gray)){Text(label)}
}

@Composable fun StreamingServiceTester() {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    val region="GB"
    val log=remember{mutableStateListOf<WtwAttempt>()}
    var scan by remember{mutableStateOf(0)}
    var busy by remember{mutableStateOf(false)}
    var status by remember{mutableStateOf("")}
    var selected by remember{mutableStateOf<StreamTest?>(null)}
    var links by remember{mutableStateOf<List<String>>(emptyList())}
    var target by remember{mutableStateOf("")}
    val detected=remember(scan){streamingTests.associate{it.service to NativeStreaming.installed(ctx,it.service)}}
    fun record(label:String,result:String){log.add(WtwAttempt("${LinkTester.stamp()} $label: $result",result.startsWith("Sent")))}
    fun prepare(test:StreamTest,kind:String){
        if(busy)return
        selected=test;target=kind;links=emptyList();busy=true;status="Resolving fixed test title…"
        scope.launch{
            try{
                val movie=kind=="Movie"
                val name=if(movie)test.movie else test.series
                val year=if(movie)test.movieYear else test.seriesYear
                val id=if(movie)test.movieId else test.seriesId
                val media=if(movie)"movie" else "tv"
                val hit=if(id>0) WhereToWatch.TitleHit(id,media,name) else WhereToWatch.findMovie(Ratings.tmdbKey,name,year,media).data
                if(hit==null){status="TMDB ID unavailable for $name";return@launch}
                if(Ratings.watchmodeKey.isBlank()){status="Watchmode key required";return@launch}
                val result=if(kind=="S01E03") WhereToWatch.episodeSources(Ratings.watchmodeKey,hit,region,1,3) else WhereToWatch.watchmodeCached(ctx,Ratings.watchmodeKey,hit,region)
                val matching=result.data.orEmpty().filter{WhereToWatch.serviceLabel(it.name)==test.service && it.type.lowercase(Locale.ROOT) in listOf("sub","free","ads")}
                links=matching.flatMap{NativeStreaming.links(it,isTelevision(ctx))}.distinct()
                status="$name · TMDB ${hit.id} · $kind · "+(result.error ?: if(links.isEmpty())"No matching native link supplied" else "${links.size} candidate links")
                record(test.service+" "+status,"Lookup completed")
            }finally{busy=false}
        }
    }
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(12.dp)){
        Text("Streaming service tester · UK",color=Color.White)
        Text("Fixed titles only. No keyboard or browser. Select Movie, Series or S01E03, then test the returned links.")
        TestButton("Rescan installed apps",!busy){scan++}
        streamingTests.forEach{test->
            val label=test.service
            val apps=detected[label].orEmpty()
            val enabled=label in WhereToWatchPrefs.services(ctx)
            Text(label,color=Theme.accent)
            Text(apps.joinToString().ifBlank{"App not detected"}+" · "+if(enabled)"Enabled" else "Disabled in Services")
            Text(test.movie+" · "+test.series+" S01E03")
            Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    TestButton("App launch",enabled && apps.isNotEmpty() && !busy){record(label+" home",NativeStreaming.home(ctx,label))}
                    TestButton("Movie",!busy){prepare(test,"Movie")}
                    TestButton("Series",!busy){prepare(test,"Series")}
                    TestButton("S01E03",!busy){prepare(test,"S01E03")}
                }
                if(selected==test){
                    Text(status,color=Color.White)
                    links.forEachIndexed{i,url->
                        TestButton("Test $target link ${i+1}",enabled && apps.isNotEmpty() && !busy){
                            record("$label $target link ${i+1} (${Uri.parse(url).scheme}://${Uri.parse(url).host.orEmpty()}${Uri.parse(url).path.orEmpty()})",NativeStreaming.open(ctx,label,url))
                        }
                    }
                }
            }
            HorizontalDivider()
        }
        log.forEach{a->
            Text(a.line())
            if(a.sent && a.seen.isBlank()) Column{
                listOf("Correct title / episode","Series page only","Wrong episode / title","App home only","Subscription or purchase prompt","Nothing happened").chunked(2).forEach{row->
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){row.forEach{seen->TestButton(seen){a.seen=seen}}}
                }
            }
        }
        TestButton("Copy diagnostics report"){
            val report="Streaming service tester · GB\n"+detected.entries.joinToString("\n"){it.key+": "+it.value.joinToString().ifBlank{"not detected"}}+"\n"+log.joinToString("\n"){it.line()}
            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Streaming diagnostics",report))
        }
    }
}
