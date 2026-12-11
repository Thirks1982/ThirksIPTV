package com.thirks.iptv

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.delay

@Composable fun GuideScreen(channels:List<Channel>,revision:Int,busy:Boolean,refresh:()->Unit,play:(Channel)->Unit){
    var query by remember{mutableStateOf("")}
    var offset by remember{mutableStateOf(0)}
    var now by remember{mutableStateOf(System.currentTimeMillis())}
    LaunchedEffect(Unit){while(true){delay(30000);now=System.currentTimeMillis()}}
    val start=(now/1800000L)*1800000L+offset*3600000L
    val end=start+3*3600000L
    val fmt=remember{SimpleDateFormat("HH:mm",Locale.UK)}
    val date=remember{SimpleDateFormat("EEE d MMM HH:mm",Locale.UK)}
    val matched=remember(channels,revision,Epg.updated){Epg.matched(channels)}
    val visible=remember(channels,query){channels.filter{it.name.contains(query,true)}}
    var selected by remember{mutableStateOf<Pair<Channel,Prog>?>(null)}
    Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(5.dp)){
        Row(verticalAlignment=Alignment.CenterVertically){
            Text("TV Guide",style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text(date.format(start),color=Theme.accent)
        }
        Row(Modifier.horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)){
            RemoteButton(onClick={offset=(offset-24).coerceAtLeast(-72)}){Text("‹ Day")}
            RemoteButton(onClick={offset=(offset-3).coerceAtLeast(-72)}){Text("‹ 3h")}
            RemoteButton(onClick={offset=0}){Text("Now")}
            RemoteButton(onClick={offset=(offset+3).coerceAtMost(48)}){Text("3h ›")}
            RemoteButton(onClick={offset=(offset+24).coerceAtMost(48)}){Text("Day ›")}
            Button(onClick=refresh,enabled=!busy){Text(if(busy)"Refreshing…" else "Refresh EPG")}
        }
        Text("$matched / ${channels.size} channels matched · ${if(Epg.updated>0) "Updated "+date.format(Epg.updated) else Epg.status}",style=MaterialTheme.typography.labelSmall,color=Color.LightGray)
        ProviderField(query,{query=it},"Find channel")
        if(matched==0)Text("No matching guide data. Refresh EPG to check your provider.",color=Theme.accent)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()){
            val nameWidth=if(maxWidth>=600.dp) 170.dp else 112.dp
            val timeline=(maxWidth-nameWidth).coerceAtLeast(240.dp)
            val unit=timeline/6
            val scroll=rememberScrollState()
            Column(Modifier.fillMaxSize()){
                Row(Modifier.fillMaxWidth().glass(RoundedCornerShape(12.dp),tint=Theme.panel.copy(alpha=0.55f))){
                    Text("CHANNEL",Modifier.width(nameWidth).padding(6.dp),color=Theme.accent,style=MaterialTheme.typography.labelSmall)
                    Row(Modifier.horizontalScroll(scroll)){repeat(6){Text(fmt.format(start+it*1800000L),Modifier.width(unit).padding(6.dp),color=Theme.accent)}}
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(3.dp)){
                    items(visible){c->
                        Row(verticalAlignment=Alignment.CenterVertically){
                            var channelFocus by remember(c){mutableStateOf(false)}
                            Row(Modifier.width(nameWidth).height(72.dp).onFocusChanged{channelFocus=it.isFocused}.glass(RoundedCornerShape(8.dp),channelFocus).clickable{play(c)}.padding(5.dp),verticalAlignment=Alignment.CenterVertically){
                                ChannelLogo(c,Modifier.size(40.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(c.name,maxLines=3,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.labelSmall,modifier=Modifier.weight(1f))
                            }
                            Row(Modifier.horizontalScroll(scroll)){
                                Box(Modifier.width(timeline).height(72.dp).background(Theme.base.copy(alpha=0.50f))){
                                    val programmes=remember(c,revision,start,Epg.updated){Epg.forChannel(c).filter{it.stop>start && it.start<end}}
                                    if(programmes.isEmpty())Text("No programme data",Modifier.padding(8.dp),style=MaterialTheme.typography.labelSmall,color=Color.LightGray)
                                    programmes.forEach{p->
                                        val x=unit*((maxOf(p.start,start)-start)/1800000f)
                                        val w=unit*((minOf(p.stop,end)-maxOf(p.start,start))/1800000f)
                                        var focused by remember(c,p){mutableStateOf(false)}
                                        Column(Modifier.offset(x=x).width(w).fillMaxHeight().padding(1.dp).onFocusChanged{focused=it.isFocused}.glass(RoundedCornerShape(6.dp),focused,if(now in p.start until p.stop) Theme.accent.copy(alpha=0.22f) else Color.Transparent).clickable{selected=c to p}.padding(5.dp)){
                                            Text(p.title,maxLines=2,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.labelSmall,fontWeight=if(focused) FontWeight.Bold else FontWeight.Normal)
                                            Text("${fmt.format(p.start)} – ${fmt.format(p.stop)}",maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.labelSmall,color=Theme.accent)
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
    selected?.let{(c,p)->AlertDialog(onDismissRequest={selected=null},containerColor=Theme.panel.copy(alpha=1f),title={Text(p.title)},text={Text("${c.name}\n${date.format(p.start)} – ${fmt.format(p.stop)}\n\n${p.desc.ifBlank{"No description available"}}")},confirmButton={TextButton(onClick={selected=null;play(c)}){Text("Watch channel")}},dismissButton={TextButton(onClick={selected=null}){Text("Close")}})}
}
