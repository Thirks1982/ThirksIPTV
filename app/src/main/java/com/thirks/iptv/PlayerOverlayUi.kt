package com.thirks.iptv

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.shape.RoundedCornerShape

@Composable internal fun PlayerIconCommand(
    icon:ImageVector,label:String,onClick:()->Unit,modifier:Modifier=Modifier,
    selected:Boolean=false,onFocus:(String)->Unit={}
) {
    val tv=isTelevision(LocalContext.current)
    var focused by remember{mutableStateOf(false)}
    val size=if(tv) (34*Theme.tvScale).dp else 48.dp
    Box(modifier.size(size).onFocusChanged {
        focused=it.isFocused
        if(focused)onFocus(label)
    }.compactTvFocus(focused,selected,control=true).clickable(role=Role.Button,onClick=onClick),
        contentAlignment=Alignment.Center) {
        Icon(icon,contentDescription=label,tint=if(selected) Theme.accent else Color.White,modifier=Modifier.size(if(tv) 18.dp else 23.dp))
    }
}

/** In-player channel browsing, one logical row per group and no extra stream/probe requests. */
@Composable internal fun PlayerChannelPicker(
    channels:List<Channel>, playing:Channel, quality:LiveQuality,
    favourite:(Channel)->Boolean, currentProgramme:(Channel)->String?,
    select:(Channel)->Unit, close:()->Unit
) {
    var mode by remember { mutableStateOf("All") }
    var group by remember { mutableStateOf<String?>(null) }
    var groupsOpen by remember { mutableStateOf(false) }
    val groups=remember(channels){channels.map{it.group}.distinct()}
    val rows=remember(channels,mode,group) {
        channels.filter { when(mode) {"Favourites"->favourite(it); "Group"->it.group==group; else->true} }
            .distinctBy(quality::key)
    }
    val state=rememberLazyListState()
    val focus=remember{FocusRequester()}
    val tv=isTelevision(LocalContext.current)
    Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=!tv)) {
        Column(Modifier.fillMaxWidth(if(tv) .70f else 1f).widthIn(max=740.dp).heightIn(max=440.dp)
            .glass(RoundedCornerShape(14.dp),tint=Theme.panel.copy(alpha=1f)).padding(10.dp),
            verticalArrangement=Arrangement.spacedBy(5.dp)) {
            Text("Switch channel",style=MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                DetailCommand({mode="All";groupsOpen=false},modifier=Modifier.focusRequester(focus),selected=mode=="All"){Text("All")}
                DetailCommand({mode="Favourites";groupsOpen=false},selected=mode=="Favourites"){Text("Favourites")}
                DetailCommand({groupsOpen=!groupsOpen},selected=groupsOpen||mode=="Group"){Text("Groups")}
            }
            if(groupsOpen) LazyColumn(Modifier.weight(1f,false)) {
                items(groups){g->PaneItem(group==g,{group=g;mode="Group";groupsOpen=false}){Text(g.ifBlank{"Uncategorised"})}}
            } else {
                group?.takeIf{mode=="Group"}?.let{Text(it.ifBlank{"Uncategorised"},style=MaterialTheme.typography.labelSmall)}
                LazyColumn(Modifier.weight(1f,false),state=state,verticalArrangement=Arrangement.spacedBy(2.dp)) {
                    items(rows,key=quality::key){c->
                        val current=quality.key(c)==quality.key(playing)
                        PaneItem(current,{select(c)}) {
                            ChannelLogo(c,Modifier.size(31.dp))
                            Column(Modifier.weight(1f).padding(start=6.dp)) {
                                Text(LiveIdentity.displayName(c),fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
                                Text(currentProgramme(c).orEmpty().ifBlank{"No guide data"},style=MaterialTheme.typography.labelSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
                            }
                            if(current)Text("Playing",color=Theme.accent,style=MaterialTheme.typography.labelSmall)
                        }
                    }
                    if(rows.isEmpty())item{Text("No channels")}
                }
            }
            DetailCommand(close){Text("Close")}
        }
        LaunchedEffect(Unit){withFrameNanos{};runCatching{focus.requestFocus()}}
        LaunchedEffect(mode,group,groupsOpen){if(!groupsOpen){val i=rows.indexOfFirst{quality.key(it)==quality.key(playing)};if(i>=0)state.scrollToItem(i) else if(rows.isNotEmpty())state.scrollToItem(0)}}
    }
}
