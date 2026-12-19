package com.thirks.iptv

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage

internal fun detailsYear(raw:String):String=Regex("""\b(?:19|20)\d{2}\b""").find(raw)?.value.orEmpty()
internal fun detailsScore(raw:String):String=raw.trim().let { value -> value.toDoubleOrNull()?.let { if(it>0.0 && it<=10.0) String.format(java.util.Locale.UK,"%.1f",it) else "" } ?: value }
internal fun detailsRuntime(raw:String):String {
    val v=raw.trim()
    if(v.isBlank() || v=="0") return ""
    val clock=v.split(':').map{it.toIntOrNull()}
    val minutes=when {
        clock.size==3 && clock.all{it!=null} -> clock[0]!!*60+clock[1]!!
        clock.size==2 && clock.all{it!=null} -> clock[0]!! // MM:SS
        else -> Regex("""^(\d+)\s*(?:min(?:utes?)?|m)?$""",RegexOption.IGNORE_CASE).matchEntire(v)?.groupValues?.get(1)?.toIntOrNull()
    }
    return if(minutes!=null && minutes>0) (if(minutes>=60) "${minutes/60}h " else "")+"${minutes%60}m" else v.take(40)
}
@Composable internal fun DetailCommand(onClick:()->Unit,modifier:Modifier=Modifier,selected:Boolean?=null,enabled:Boolean=true,content:@Composable RowScope.()->Unit) {
    if(isTelevision(LocalContext.current)) CompactTvControl(onClick,modifier,selected,enabled,content)
    else TvCommand(onClick=onClick,modifier=modifier,enabled=enabled,content=content)
}
@Composable internal fun DetailActions(content:@Composable RowScope.()->Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp),verticalAlignment=Alignment.CenterVertically,content=content)
}
@Composable internal fun DetailSynopsis(text:String) {
    if(text.isBlank())return
    var expanded by remember(text){mutableStateOf(false)}
    var overflow by remember(text){mutableStateOf(false)}
    Text(text,color=Color.White,style=MaterialTheme.typography.bodySmall,maxLines=if(expanded) Int.MAX_VALUE else 3,
        overflow=TextOverflow.Ellipsis,onTextLayout={if(!expanded)overflow=it.hasVisualOverflow})
    if(expanded || overflow) DetailCommand({expanded=!expanded}){Text(if(expanded) "Show less" else "Full synopsis")}
}
@Composable internal fun DetailEpisodeCard(number:String,name:String,art:String,runtime:String,progress:WatchProgress?,selected:Boolean=false,onClick:()->Unit) {
    var focused by remember{mutableStateOf(false)}
    val tv=isTelevision(LocalContext.current)
    val shape=RoundedCornerShape(9.dp)
    Column(Modifier.width(if(tv) (124*Theme.tvScale).dp else 152.dp).onFocusChanged{focused=it.isFocused}
        .compactTvFocus(focused,selected,control=true).clickable(onClick=onClick).padding(4.dp),
        verticalArrangement=Arrangement.spacedBy(3.dp)) {
        if(art.startsWith("http")) {
            AsyncImage(model=art,contentDescription=null,modifier=Modifier.fillMaxWidth().aspectRatio(16f/9f).clip(shape).background(Theme.panel),contentScale=ContentScale.Crop)
        }
        Text((if(selected) "✓ " else "")+number,style=MaterialTheme.typography.labelMedium,color=Theme.accent,maxLines=1)
        Text(name.ifBlank{number},style=MaterialTheme.typography.labelLarge,fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
        val done=progress!=null && progress.dur>0 && progress.pos>=progress.dur*0.95
        val status=listOf(runtime,if(done) "Watched" else progress?.takeIf{it.pos>0}?.let{fmtTime(it.pos)}.orEmpty()).filter{it.isNotBlank()}.joinToString(" · ")
        if(status.isNotBlank())Text(status,style=MaterialTheme.typography.labelSmall,color=homeMuted,maxLines=1,overflow=TextOverflow.Ellipsis)
        if(progress!=null && progress.dur>0) LinearProgressIndicator(progress={ (progress.pos.toFloat()/progress.dur).coerceIn(0f,1f) },modifier=Modifier.fillMaxWidth().height(2.dp),color=Theme.accent)
    }
}
