package com.thirks.iptv

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*

@Composable private fun StreamSurface(close:()->Unit,content:@Composable ColumnScope.()->Unit) {
    Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxWidth(.94f).fillMaxHeight(.92f),shape=RoundedCornerShape(14.dp),color=Theme.panel) {
            Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(5.dp),content=content)
        }
    }
}

@Composable private fun Facts(name:String,values:List<Pair<String,String>>) {
    Text(name,style=MaterialTheme.typography.titleMedium,color=Theme.accent)
    values.forEach { (field,value) ->
        Row(Modifier.fillMaxWidth().padding(vertical=3.dp)) {
            Text(field,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium)
            Text(value.ifBlank { "Unknown" },Modifier.weight(1f),fontWeight=FontWeight.SemiBold,style=MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable private fun StreamInspector(row:VodRow,verified:String,close:()->Unit) {
    StreamSurface(close) {
        val focus=remember { FocusRequester() }
        val scroll=rememberScrollState()
        val scope=rememberCoroutineScope()
        Text("Stream details · advertised by source",style=MaterialTheme.typography.titleLarge)
        BoxWithConstraints(Modifier.weight(1f)) {
            val wide=maxWidth>=640.dp
            val groups=listOf(
                "Video" to listOf("Resolution" to row.resolution,"Codec" to row.video,"HDR" to row.hdr,
                    "Dolby Vision" to if(row.dv)"Advertised" else "","Frame rate" to row.fps,"File size" to row.size,"Release" to row.release),
                "Audio & subtitles" to listOf("Languages" to row.language,"Codec" to row.codec,"Channels" to row.channels,
                    "Dolby Atmos" to if(row.atmos)"Advertised" else "","Subtitles" to row.subs),
                "Source" to listOf("Provider" to row.info.provider.ifBlank { if(row.family=="IPTV") "IPTV" else "" },
                    "Cache status" to row.info.cache,"Release info" to row.choice.label))
            Column(Modifier.verticalScroll(scroll),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                if(wide) Row(horizontalArrangement=Arrangement.spacedBy(18.dp)) {
                    groups.forEach { (name,list) -> Column(Modifier.weight(1f)) { Facts(name,list) } }
                } else groups.forEach { (name,list) -> Facts(name,list) }
                for((name,value) in listOf("Original filename" to row.info.file,"Original title" to row.info.rawTitle,
                    "Raw description" to row.info.description,"Verified playback · current source only" to verified)) {
                    Text(name,color=Theme.accent)
                    Text(value.ifBlank { "Unknown" },style=MaterialTheme.typography.bodyMedium)
                }
            }
        }
        ScrollClose(close,focus,scroll,scope)
    }
}

@Composable internal fun CrashPages(report:String) {
    var open by remember { mutableStateOf(false) }
    DetailCommand({open=true}) { Text("Read full crash report") }
    if(open) StreamSurface({open=false}) {
        val focus=remember { FocusRequester() }
        val scroll=rememberScrollState()
        Text("Crash report · Up / Down to scroll",style=MaterialTheme.typography.titleMedium)
        Text(report,Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll),style=MaterialTheme.typography.bodyMedium)
        ScrollClose({open=false},focus,scroll,rememberCoroutineScope())
    }
}

@Composable private fun ScrollClose(close:()->Unit,focus:FocusRequester,scroll:ScrollState,scope:CoroutineScope) {
        DetailCommand(close,Modifier.focusRequester(focus).onPreviewKeyEvent { e ->
            if(e.type!=KeyEventType.KeyDown || e.key !in listOf(Key.DirectionDown,Key.DirectionUp)) false
            else { scope.launch { scroll.scrollBy(scroll.viewportSize*.65f*(if(e.key==Key.DirectionUp) -1 else 1)) };true }
        }) { Text("Close") }
        LaunchedEffect(Unit) { focus.requestFocus() }
}

@Composable private fun FilterOptions(name:String,options:List<String>,value:String,change:(String)->Unit) {
    Text(name,color=Theme.accent,style=MaterialTheme.typography.labelLarge)
    DetailActions { options.forEach { option -> DetailCommand({change(option)},selected=option==value) { Text(option) } } }
}

@Composable private fun StreamSizeOptions(label:String,value:Double,change:(Double)->Unit) {
    val presets=listOf(5,10,15,20,30,50,75,100).associate { "$it GB" to it.toDouble() } + ("Unlimited" to 0.0)
    var custom by remember { mutableStateOf(value !in presets.values) }
    var input by remember { mutableStateOf(value.toString()) }
    val selected=if(custom) "Custom" else presets.entries.firstOrNull { it.value==value }?.key.orEmpty()
    FilterOptions(label,presets.keys.toList()+"Custom",selected) {
        custom=it=="Custom"
        presets[it]?.let(change)
    }
    if(custom) {
        ProviderField(input,{ input=it;parseLimit(it)?.takeIf { size -> size>0 }?.let(change) },"Custom maximum in GB",compact=true)
        if(parseLimit(input)?.let { it>0 }!=true) Text("Enter a positive GB value. The previous limit still applies.")
    }
}

@Composable internal fun FindStreams(target:VodTarget,initial:VodFilters,current:Channel?=null,verified:String="",
    message:String="",close:()->Unit,select:(StreamChoice,VodFilters)->Unit) = key(target) {
    val ctx=LocalContext.current
    var filters by remember { mutableStateOf(initial) }
    var applied by remember { mutableStateOf(initial) }
    var editing by remember { mutableStateOf(false) }
    var inspect by remember { mutableStateOf<VodRow?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var errors by remember { mutableIntStateOf(0) }
    var all by remember { mutableStateOf(emptyList<VodRow>()) }
    val list=rememberLazyListState()
    LaunchedEffect(refresh) {
        loading=true
        try {
            if(refresh==0) all=target.resolve(discover=false).first
            val (result,failed)=target.resolve(refresh>0)
            all=if(failed==0) result else (result+all).distinctBy { it.item.url }
            errors=failed
        } finally { loading=false }
    }
    val rules=MovieQuality.rules
    val rows by produceState(emptyList<VodRow>(),all,filters,rules,current,loading) {
        value=withContext(Dispatchers.Default) {
            val active=current?.let { c -> all.firstOrNull { it.item.url==c.url } ?: VodRow(StreamChoice(c,c.name)) }
            val alternatives=all.filter { it.item.url!=current?.url }
            listOfNotNull(active)+ranked(alternatives,if(loading) filters.copy(strictResolution=true) else filters,rules)
        }
    }
    fun exit() { if(editing) { filters=applied;editing=false } else close() }
    StreamSurface(::exit) {
        val focus=remember { FocusRequester() }
        Text("Find streams · "+target.label,style=MaterialTheme.typography.titleLarge,maxLines=2,overflow=TextOverflow.Ellipsis)
        if(editing) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                FilterOptions("Audio language",audioModes,filters.language) { filters=filters.copy(language=it) }
                SettingsCheckRow("Include inferred English in English only",filters.includeInferredEnglish) {
                    filters=filters.copy(includeInferredEnglish=it)
                }
                StreamSizeOptions("Maximum movie file size",filters.movieMaxGb) { filters=filters.copy(movieMaxGb=it) }
                StreamSizeOptions("Maximum episode file size",filters.episodeMaxGb) { filters=filters.copy(episodeMaxGb=it) }
                SettingsCheckRow("Allow unknown file sizes with a maximum",filters.allowUnknownSize) {
                    filters=filters.copy(allowUnknownSize=it)
                }
                FilterOptions("Resolution",resolutions,filters.resolution) { filters=filters.copy(resolution=it) }
                SettingsCheckRow("Strict resolution only",filters.strictResolution) { filters=filters.copy(strictResolution=it) }
                FilterOptions("HDR",priorities,filters.hdr) { filters=filters.copy(hdr=it) }
                FilterOptions("Dolby Vision",priorities,filters.dv) { filters=filters.copy(dv=it) }
                FilterOptions("Audio format",audioFormats,filters.format) { filters=filters.copy(format=it) }
                FilterOptions("Atmos",priorities,filters.atmos) { filters=filters.copy(atmos=it) }
                FilterOptions("Sort by file size or quality",streamSorts,filters.sort) { filters=filters.copy(sort=it) }
            }
            DetailActions {
                DetailCommand({ctx.getSharedPreferences("video_cache",0).edit().putString("vod_filters",filters.encode()).apply();editing=false}) { Text("Save defaults") }
                DetailCommand({editing=false},Modifier.focusRequester(focus)) { Text("Apply") }
            }
        } else {
            DetailActions {
                listOf("All","IPTV","Add ons").forEach { family ->
                    DetailCommand({filters=filters.copy(family=family)},selected=filters.family==family) { Text(family) }
                }
                DetailCommand({applied=filters;editing=true},Modifier.focusRequester(focus)) { Text("Filters") }
                DetailCommand({refresh++},enabled=!loading) { Text("Refresh") }
            }
            Text(listOf(filters.language,filters.resolution,filters.sort).joinToString(" · "),style=MaterialTheme.typography.labelMedium,color=Theme.accent)
            val shown=rows.firstOrNull { it.item.url!=current?.url }?.resolution
            if(!loading && !filters.strictResolution && filters.resolution!="Any" && !shown.isNullOrBlank() && shown!=filters.resolution)
                Text("No matching ${filters.resolution} streams. Showing $shown.",color=Theme.accent)
            if(message.isNotBlank()) Text(message,style=MaterialTheme.typography.bodySmall)
            if(loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if(errors>0) Text("Some Add ons were unavailable.")
            if(!loading && rows.none { it.item.url!=current?.url }) Text("No streams meet the current filters. Open Filters to adjust language, quality or file size.")
            LazyColumn(Modifier.weight(1f),state=list,verticalArrangement=Arrangement.spacedBy(4.dp)) {
                items(rows,key={it.item.url}) { row ->
                    val playing=row.item.url==current?.url
                    Row(Modifier.fillMaxWidth()) {
                        DetailCommand({ if(playing) close() else select(row.choice,filters) },Modifier.weight(1f),selected=playing) {
                            Column(Modifier.fillMaxWidth().padding(vertical=4.dp)) {
                                Text((if(playing)"Playing · " else "")+"Audio · "+row.language,color=Theme.accent,fontWeight=FontWeight.Bold,maxLines=2)
                                Text(row.family+" · "+row.choice.label,maxLines=2,overflow=TextOverflow.Ellipsis)
                                Text(row.summary,style=MaterialTheme.typography.bodySmall)
                            }
                        }
                        DetailCommand({inspect=row}) { Text("Info") }
                    }
                }
            }
            DetailActions {
                DetailCommand({filters=filters.copy(remember=!filters.remember)},selected=filters.remember) { Text("Remember on success") }
                DetailCommand(close) { Text("Close") }
            }
        }
        LaunchedEffect(editing) { focus.requestFocus() }
    }
    inspect?.let { row -> StreamInspector(row,if(row.item.url==current?.url) verified else "") { inspect=null } }
}
