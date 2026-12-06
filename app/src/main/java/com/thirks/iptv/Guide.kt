package com.thirks.iptv

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.delay

@Composable fun GuideScreen(channels:List<Channel>,revision:Int,busy:Boolean,refresh:()->Unit,play:(Channel)->Unit){
    var query by remember{mutableStateOf("")};var offset by remember{mutableStateOf(0)}
    var now by remember{mutableStateOf(System.currentTimeMillis())}
    LaunchedEffect(Unit){while(true){delay(30000);now=System.currentTimeMillis()}}
    val start=(now/1800000L)*1800000L+offset*3600000L;val end=start+3*3600000L
    val fmt=remember{SimpleDateFormat("HH:mm",Locale.UK)}
    val date=remember{SimpleDateFormat("EEE d MMM HH:mm",Locale.UK)}
    val accent=Color(0xFF38BDF8);val panel=Color(0xFF14263C)
    val matched=remember(channels,revision){Epg.matched(channels)}
    var selected by remember{mutableStateOf<Prog?>(null)}
    Text("TV Guide",style=MaterialTheme.typography.headlineSmall,color=accent)
    Text("Xtream XMLTV · $matched / ${channels.size} visible channels matched · ${Epg.count()} programmes",style=MaterialTheme.typography.labelSmall)
    Text(if(Epg.updated>0) "Last refresh: ${date.format(Epg.updated)} · ${Epg.status}" else Epg.status,style=MaterialTheme.typography.labelSmall)
    Row(verticalAlignment=Alignment.CenterVertically){TextButton(onClick=refresh,enabled=!busy){Text(if(busy)"Refreshing…" else "Refresh EPG")};TextButton(onClick={offset--}){Text("−1h")};TextButton(onClick={offset=0}){Text("Now")};TextButton(onClick={offset++}){Text("+1h")}}
    OutlinedTextField(query,{query=it},label={Text("Find channel")},singleLine=true,modifier=Modifier.fillMaxWidth())
    if(matched==0)Text("No matching guide data. Refresh EPG to check your provider.",color=accent)
    val scroll=rememberScrollState()
    Row(Modifier.fillMaxWidth()){
        Text("Channel",Modifier.width(112.dp).padding(6.dp))
        Row(Modifier.horizontalScroll(scroll)){repeat(6){Text(fmt.format(start+it*1800000L),Modifier.width(100.dp).padding(6.dp),color=accent)}}
    }
    LazyColumn(Modifier.fillMaxWidth().weightForGuide(),verticalArrangement=Arrangement.spacedBy(3.dp)){
        items(channels.filter{it.name.contains(query,true)}){c->
            Row(verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.width(112.dp).height(66.dp).background(panel).clickable{play(c)}.padding(4.dp)){
                    if(c.logo.startsWith("http"))AsyncImage(c.logo,null,Modifier.height(24.dp).fillMaxWidth())
                    Text(c.name,maxLines=2,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.labelSmall)
                }
                Row(Modifier.horizontalScroll(scroll)){
                    Box(Modifier.width(600.dp).height(66.dp).background(Color(0xFF0D1A2B))){
                        val programmes=Epg.forChannel(c).filter{it.stop>start && it.start<end}
                        if(programmes.isEmpty())Text("No programme data",Modifier.padding(8.dp),style=MaterialTheme.typography.labelSmall)
                        programmes.forEach{p->
                            val x=((maxOf(p.start,start)-start)/1800000f*100).dp
                            val w=((minOf(p.stop,end)-maxOf(p.start,start))/1800000f*100).dp
                            Column(Modifier.offset(x=x).width(w).fillMaxHeight().padding(1.dp).background(if(now in p.start until p.stop)Color(0xFF155D91) else panel).clickable{selected=p}.padding(4.dp)){
                                Text(p.title,maxLines=2,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.labelSmall)
                                Text(fmt.format(p.start),style=MaterialTheme.typography.labelSmall,color=accent)
                            }
                        }
                        if(now in start until end)Box(Modifier.offset(x=((now-start)/1800000f*100).dp).width(2.dp).fillMaxHeight().background(accent))
                    }
                }
            }
        }
    }
    selected?.let{p->AlertDialog(onDismissRequest={selected=null},title={Text(p.title)},text={Text("${date.format(p.start)} – ${fmt.format(p.stop)}\n\n${p.desc.ifBlank{"No description available"}}")},confirmButton={TextButton(onClick={selected=null}){Text("Close")}})}
}
private fun Modifier.weightForGuide()=this.heightIn(max=700.dp)
