package com.thirks.iptv

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.delay

@Composable fun GuideScreen(channels:List<Channel>,revision:Int,busy:Boolean,refresh:()->Unit,play:(Channel)->Unit,
    tv:Boolean=false,playing:Channel?=null,onPreview:(Channel)->Unit=play,onStopPreview:()->Unit={},
    preview:@Composable (Modifier)->Unit={ mod -> Box(mod,contentAlignment=Alignment.Center){Text("Press OK to watch")} },
    groupCommand:@Composable ()->Unit={},isFavourite:(Channel)->Boolean = { false },onFavourite:(Channel)->Unit={},onManageGroups:()->Unit={},
    sources:(Channel)->List<Channel> = { listOf(it) }, previewAlert:@Composable ()->Unit = {}, previewCommands:@Composable RowScope.()->Unit = {},
    onChannelActions: (Channel) -> Unit = {}, channelKey: (Channel) -> String = LiveIdentity::source,
    guideTarget: String? = null, onGuideTargetReached: () -> Unit = {}, showPreview: Boolean = true
){
    var query by remember{mutableStateOf("")}
    var offset by remember{mutableStateOf(0)}
    var now by remember{mutableStateOf(System.currentTimeMillis())}
    LaunchedEffect(Unit){while(true){delay(30000);now=System.currentTimeMillis()}}
    val start=(now/1800000L)*1800000L+offset*3600000L
    val end=start+3*3600000L
    val fmt=remember{SimpleDateFormat("HH:mm",Locale.UK)}
    val date=remember{SimpleDateFormat("EEE d MMM HH:mm",Locale.UK)}
    val matched=remember(channels,revision,Epg.updated){Epg.matched(channels)}

    val visible=remember(channels,query){channels.filter{it.name.contains(query,true) || LiveIdentity.displayName(it).contains(query,true)}}
    val listState = rememberLazyListState()
    val first by remember { derivedStateOf { listState.firstVisibleItemIndex/8*8 } }
    val window=remember(visible,first) { visible.drop(first).take(32) }
    val schedules=guideWindow(window,revision,sources)
    fun nowFor(c:Channel,time:Long)=schedules[c].orEmpty().firstOrNull { it.start<=time && time<it.stop }
    val targetFocus = remember { FocusRequester() }
    LaunchedEffect(guideTarget) {
        if (guideTarget != null) {
            offset = 0
            query = ""
            val index = channels.indexOfFirst { channelKey(it) == guideTarget }
            if (index >= 0) {
                withFrameNanos { }
                listState.scrollToItem(index)
                withFrameNanos { }
                runCatching { targetFocus.requestFocus() }
            }
            onGuideTargetReached()
        }
    }
    var selected by remember{mutableStateOf<Pair<Channel,Prog>?>(null)}
    var highlighted by remember(channels,start,query){mutableStateOf<Pair<Channel,Prog?>?>(null)}
    var searchOpen by remember{mutableStateOf(false)}
    val fallback=remember(visible,now,revision,schedules,tv){if(tv) visible.firstOrNull()?.let{it to nowFor(it,now)} else null}
    val active=if(tv) highlighted ?: fallback else null
    var optionsOpen by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(if(tv) 3.dp else 5.dp)){
        if(tv && showPreview) {
            Row(Modifier.fillMaxWidth().glass(RoundedCornerShape(12.dp)).padding(8.dp),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                    val c=active?.first; val p=active?.second
                    Text(p?.title ?: c?.let(LiveIdentity::displayName) ?: "TV Guide",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Medium,maxLines=1,overflow=TextOverflow.Ellipsis)
                    if(c!=null) Text(LiveIdentity.displayName(c)+if(p!=null) " · ${fmt.format(p.start)} – ${fmt.format(p.stop)}" else "",color=Theme.accent,style=MaterialTheme.typography.labelMedium,maxLines=1,overflow=TextOverflow.Ellipsis)
                    if(p!=null && now in p.start until p.stop) LinearProgressIndicator(progress={((now-p.start).toFloat()/(p.stop-p.start).coerceAtLeast(1L)).coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth(0.8f).height(2.dp),color=Theme.accent)
                    Text(p?.desc?.takeIf{it.isNotBlank()} ?: if(c!=null) "No programme description" else "Select a channel",style=MaterialTheme.typography.bodySmall,color=Color.LightGray,maxLines=2,overflow=TextOverflow.Ellipsis)
                }
                Column(Modifier.fillMaxWidth(0.27f).widthIn(max=260.dp),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                    Box(Modifier.fillMaxWidth().aspectRatio(16f/9f).clip(RoundedCornerShape(8.dp)).background(Color(0xCC000000))) { preview(Modifier.matchParentSize()) }
                    previewAlert()
                    Row(Modifier.horizontalScroll(rememberScrollState()), content = previewCommands)
                    Text(playing?.let(LiveIdentity::displayName) ?: "OK to preview",color=Color.LightGray,style=MaterialTheme.typography.labelSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }
        } else if (!tv && showPreview) Row(verticalAlignment=Alignment.CenterVertically){
            Text("TV Guide",style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text(date.format(start),color=Theme.accent)
        }
        Row(Modifier.horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)){
            groupCommand()
            if(tv) {
                TvCommand(onClick={offset=(offset-3).coerceAtLeast(-72)}){Text("‹ 3h")}
                TvCommand(onClick={offset=0}){Text("Now")}
                TvCommand(onClick={offset=(offset+3).coerceAtMost(48)}){Text("3h ›")}
                TvCommand(onClick={searchOpen=!searchOpen;if(!searchOpen)query=""}) { Text(if(searchOpen) "Close search" else "Search") }
                TvCommand(onClick={optionsOpen=true}) { Text("Options") }
                if(playing!=null) TvCommand(onClick=onStopPreview){Text("Stop")}
            } else {
            RemoteButton(onClick={offset=(offset-24).coerceAtLeast(-72)}){Text("‹ Day")}
            RemoteButton(onClick={offset=(offset-3).coerceAtLeast(-72)}){Text("‹ 3h")}
            RemoteButton(onClick={offset=0}){Text("Now")}
            RemoteButton(onClick={offset=(offset+3).coerceAtMost(48)}){Text("3h ›")}
            RemoteButton(onClick={offset=(offset+24).coerceAtMost(48)}){Text("Day ›")}
            Button(onClick=refresh,enabled=!busy){Text(if(busy)"Refreshing…" else "Refresh EPG")}
            }
        }
        if(tv) Text("${date.format(start)} · $matched / ${channels.size} matched · OK to watch · Hold for options",style=MaterialTheme.typography.labelSmall,color=Color.LightGray,maxLines=1)
        else Text("$matched / ${channels.size} channels matched · ${if(Epg.updated>0) "Updated "+date.format(Epg.updated) else Epg.status}",style=MaterialTheme.typography.labelSmall,color=Color.LightGray)
        if(!tv || searchOpen) ProviderField(query,{query=it},"Find channel",compact=tv)
        if(matched==0)Text("No matching guide data. Refresh EPG to check your provider.",color=Theme.accent)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()){
            val nameWidth=if(tv) (maxWidth*0.23f).coerceIn(150.dp,240.dp) else if(maxWidth>=600.dp) 170.dp else 112.dp
            val targetRows=when(Theme.tvDensity){"Compact"->10;"Large"->7;else->9}
            val rowHeight=if(tv) ((maxHeight-24.dp-(targetRows*2).dp)/targetRows).coerceIn((if(Theme.tvDensity=="Large") 42 else if(Theme.tvDensity=="Compact") 29 else 34).dp,(if(Theme.tvDensity=="Large") 56 else 44).dp) else 72.dp
            val timeline=(maxWidth-nameWidth).coerceAtLeast(240.dp)
            val unit=timeline/6
            val scroll=rememberScrollState()
            Column(Modifier.fillMaxSize()){
                Row(Modifier.fillMaxWidth().glass(RoundedCornerShape(12.dp),tint=Theme.panel.copy(alpha=0.55f))){
                    Text("CHANNEL",Modifier.width(nameWidth).padding(6.dp),color=Theme.accent,style=MaterialTheme.typography.labelSmall)
                    Row(Modifier.horizontalScroll(scroll)){repeat(6){Text(fmt.format(start+it*1800000L),Modifier.width(unit).padding(6.dp),color=Theme.accent)}}
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(),state=listState,verticalArrangement=Arrangement.spacedBy(if(tv) 2.dp else 3.dp)){
                    items(visible, key=channelKey,contentType={"timeline"}){c->
                        Row(verticalAlignment=Alignment.CenterVertically){
                            var channelFocus by remember(c){mutableStateOf(false)}
                            Row(Modifier.width(nameWidth).height(rowHeight).then(if (guideTarget == channelKey(c)) Modifier.focusRequester(targetFocus) else Modifier).onFocusChanged{channelFocus=it.isFocused;if(tv && it.isFocused) highlighted=c to nowFor(c,now)}.then(if(tv) Modifier.compactTvFocus(channelFocus, quiet = true, cornerRadius = 6.dp)
                                else Modifier.glass(RoundedCornerShape(6.dp),channelFocus)).selectWithHold({ if(tv) onPreview(c) else play(c) }, "Channel options", { onChannelActions(c) }).padding(if(tv) 3.dp else 5.dp),verticalAlignment=Alignment.CenterVertically){
                                ChannelLogo(c,Modifier.size(if(tv) (rowHeight-8.dp).coerceIn(20.dp,Theme.tvLogoSize.dp) else 40.dp))
                                Spacer(Modifier.width(5.dp))
                                Text((if(tv && isFavourite(c)) "★ " else "")+LiveIdentity.displayName(c),maxLines=if(tv) 2 else 3,overflow=TextOverflow.Ellipsis,style=if(tv) MaterialTheme.typography.bodySmall else MaterialTheme.typography.labelSmall,modifier=Modifier.weight(1f))
                            }
                            Row(Modifier.horizontalScroll(scroll)){
                                Box(Modifier.width(timeline).height(rowHeight).background(Theme.base.copy(alpha=0.50f))){
                                    val timeline=remember(c,start,schedules){schedules[c].orEmpty().filter{it.stop>start && it.start<end}}
                                    if(timeline.isEmpty())Text("No programme data",Modifier.padding(8.dp),style=MaterialTheme.typography.labelSmall,color=Color.LightGray)
                                    timeline.forEach{p->
                                        val x=unit*((maxOf(p.start,start)-start)/1800000f)
                                        val w=unit*((minOf(p.stop,end)-maxOf(p.start,start))/1800000f)
                                        var focused by remember(c,p){mutableStateOf(false)}
                                        val onNow = now in p.start until p.stop
                                        Column(Modifier.offset(x=x).width(w).fillMaxHeight().clipToBounds().padding(1.dp).onFocusChanged{focused=it.isFocused;if(tv && it.isFocused) highlighted=c to p}.then(if(tv) Modifier.compactTvFocus(focused, selected = onNow, quiet = true, cornerRadius = 5.dp)
                                            else Modifier.glass(RoundedCornerShape(5.dp),focused,if(onNow) Theme.accent.copy(alpha=0.16f) else Color.Transparent)).selectWithHold({ if(tv && now in p.start until p.stop) onPreview(c) else selected=c to p }, "Channel options", { onChannelActions(c) }).padding(if(tv) 3.dp else 5.dp)){
                                            if(w>=36.dp) Text(p.title,maxLines=if(tv) 1 else 2,overflow=TextOverflow.Ellipsis,style=if(tv) MaterialTheme.typography.bodySmall else MaterialTheme.typography.labelSmall,fontWeight=if(focused) FontWeight.Medium else FontWeight.Normal)
                                            if(w>=100.dp && (!tv || Theme.tvDensity=="Large")) Text("${fmt.format(p.start)} – ${fmt.format(p.stop)}",maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.labelSmall,color=Theme.accent)
                                        }
                                    }
                                    if(now in start until end)Box(Modifier.offset(x=unit*((now-start)/1800000f)).width(2.dp).fillMaxHeight().background(Theme.accent))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if(optionsOpen) AlertDialog(onDismissRequest={optionsOpen=false},containerColor=Theme.panel.copy(alpha=1f),title={Text("Live TV options")},text={Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
        active?.first?.let { c -> Tile(if(isFavourite(c)) "Remove from favourites" else "Add to favourites") { onFavourite(c);optionsOpen=false } }
        Tile("Previous day") {offset=(offset-24).coerceAtLeast(-72);optionsOpen=false}
        Tile("Next day") {offset=(offset+24).coerceAtMost(48);optionsOpen=false}
        Tile(if(busy) "EPG refreshing…" else "Refresh EPG") {if(!busy)refresh();optionsOpen=false}
        Tile("Manage groups") {optionsOpen=false;onManageGroups()}
    }},confirmButton={TextButton(onClick={optionsOpen=false}){Text("Close")}})
    selected?.let{(c,p)->AlertDialog(onDismissRequest={selected=null},containerColor=Theme.panel.copy(alpha=1f),title={Text(p.title)},text={Text("${LiveIdentity.displayName(c)}\n${date.format(p.start)} – ${fmt.format(p.stop)}\n\n${p.desc.ifBlank{"No description available"}}")},confirmButton={TextButton(onClick={selected=null;play(c)}){Text("Watch channel")}},dismissButton={TextButton(onClick={selected=null}){Text("Close")}})}
}

internal fun guideBatches(ids:List<String>)=ids.distinct().chunked(64)

@Composable internal fun guideWindow(rows:List<Channel>,revision:Any,sources:(Channel)->List<Channel>):Map<Channel,List<Prog>> {
    val data by produceState(emptyMap<Channel,List<Prog>>(),rows,revision,Epg.revision.intValue) {
        val options=rows.associateWith { c -> sources(c)+c }
        try {
            value=WorkloadCoordinator.interactive {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Epg.window(options) }
            }
        } catch(e:android.database.sqlite.SQLiteException) { CrashDiagnostics.record("Guide window",e) }
    }
    return data
}

internal fun guideFallback(options:List<Channel>,found:Map<String,List<Prog>>,short:(String)->List<Prog>) =
    options.firstNotNullOfOrNull { c ->
        found[c.tvgId.trim().lowercase()].orEmpty()
            .ifEmpty { found["stream:${c.streamId}".trim().lowercase()].orEmpty() }
            .ifEmpty { short(c.streamId) }.takeIf { it.isNotEmpty() }
    }.orEmpty()
