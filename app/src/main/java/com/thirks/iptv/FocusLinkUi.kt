package com.thirks.iptv

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun FocusLinkDialog(
    event:SportEvent,live:List<Channel>,quality:LiveQuality,links:FocusChannelLinks,
    close:()->Unit
) {
    val ctx=LocalContext.current.applicationContext
    var team by remember(event){mutableStateOf<String?>(null)}
    var query by remember{mutableStateOf("")}
    var all by remember{mutableStateOf(false)}
    var options by remember(event,live){mutableStateOf<List<SportsChannelMatch>>(emptyList())}
    var loading by remember(event,live){mutableStateOf(true)}
    val revision=FocusChannelLinks.revision.intValue
    val current=remember(event,team,revision,live){links.linked(event,team,live,quality)}
    val first=remember{FocusRequester()}
    LaunchedEffect(event,live){
        options=withContext(Dispatchers.Default){SportsChannelMatching.candidates(event,live,event.broadcasts.orEmpty(),emptyList(),Epg.eventGuide(event,live))}
        try {
            options=withContext(Dispatchers.IO){
                val listings=SportsMetadata.broadcasters(ctx,event)
                val rights=SportsMetadata.rights(ctx,event)
                SportsChannelMatching.candidates(event,live,listings,rights,Epg.eventGuide(event,live))
            }
        } catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}
        catch(_:Exception){} finally {loading=false}
    }
    val candidates=remember(options,revision,live){SportsChannelMatching.rank(
        links.candidates(event,live,quality)+options,quality).distinctBy{quality.key(it.channel)}}
    val shown=remember(query,all,candidates,live){
        val selected=if(query.isNotBlank() || all) {
            val known=candidates.associateBy{quality.key(it.channel)}
            live.asSequence().filter{it.type=="live" && it.url.isNotBlank() &&
                (query.isBlank() || (it.name+" "+it.group).contains(query,true))}
                .distinctBy(quality::key).map{known[quality.key(it)] ?: SportsChannelMatch(it,ChannelEvidence.Suggestion,"Manual channel selection",SportsChannelMatching.channelTerritory(it))}
                .toList()
        } else candidates.sortedWith(compareBy<SportsChannelMatch>{it.evidence}.thenBy{it.evidence==ChannelEvidence.Suggestion && !SportsChannelMatching.teamChannel(event,it.channel)}).take(80)
        selected
    }
    AlertDialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false),
        modifier=Modifier.fillMaxWidth(.92f).widthIn(max=720.dp),containerColor=Theme.panel,
        title={Text("Link channel · "+event.title,style=MaterialTheme.typography.titleMedium)},text={
            Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
                Text("Link for",style=MaterialTheme.typography.labelMedium,color=Theme.accent)
                FlowRow(horizontalArrangement=Arrangement.spacedBy(5.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
                    DetailCommand({team=null},modifier=Modifier.focusRequester(first),selected=team==null){Text("This match")}
                    listOf(event.home,event.away).filter{it.isNotBlank()}.distinct().forEach{t->
                        DetailCommand({team=t},selected=team==t){Text("Always: $t")}
                    }
                }
                if(links.has(event,team)){
                    Text(current?.let{ "Linked: "+LiveIdentity.displayName(it)} ?: "Saved channel is no longer available.",style=MaterialTheme.typography.labelSmall)
                    DetailCommand({links.remove(event,team)}){Text("Remove link")}
                }
                ProviderField(query,{query=it},"Search channels or groups",compact=true)
                DetailCommand({all=!all},selected=all){Text(if(all)"Show suggested only" else "Browse all channels")}
                if(loading)Text("Checking broadcaster listings…",style=MaterialTheme.typography.labelSmall)
                LazyColumn(Modifier.heightIn(max=280.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
                    items(shown,key={quality.key(it.channel)}){row->
                        val c=row.channel
                        PaneItem(current?.let{quality.key(it)==quality.key(c)}==true,{
                            links.save(event,team,c,quality);close()
                        }){
                            ChannelLogo(c,Modifier.size(30.dp))
                            Column(Modifier.weight(1f).padding(start=5.dp)){
                                Text(LiveIdentity.displayName(c),maxLines=1,overflow=TextOverflow.Ellipsis)
                                Text(c.group+" · "+row.evidence.label+" · "+row.reason,style=MaterialTheme.typography.labelSmall,maxLines=2,overflow=TextOverflow.Ellipsis)
                            }
                        }
                    }
                    if(shown.isEmpty()&&!loading)item{Text("No matching channels. Search all channels or groups.")}
                }
            }
        },confirmButton={DetailCommand(close){Text("Close")}})
    LaunchedEffect(Unit){withFrameNanos{};runCatching{first.requestFocus()}}
}
