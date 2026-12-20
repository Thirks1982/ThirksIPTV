package com.thirks.iptv

import android.graphics.drawable.Drawable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage

// ESPN lists the headliner last. Trust the reversed order only when the title confirms it.
// Older ESPN snapshots already store this order but lack explicit billing numbers.
internal fun billedBouts(event: SportEvent): List<UfcBout> {
    val fights = event.fights.orEmpty()
    fun matches(name: String, label: String): Boolean {
        val key = SportIdentity.canonical(label).removeSuffix(" 2").removeSuffix(" 3")
        return key.isNotBlank() && (" " + SportIdentity.canonical(name)).endsWith(" $key")
    }
    val main = fights.singleOrNull {
        (matches(it.first,event.home) && matches(it.second,event.away)) ||
            (matches(it.first,event.away) && matches(it.second,event.home))
    } ?: return emptyList()
    val legacy = event.id.startsWith("ufc-espn:") && fights.all { it.billing==null } && fights.first()==main
    if (!legacy && main.billing != 1) return emptyList()
    val used = mutableSetOf<String>()
    return (1..3).mapNotNull { rank ->
        val bout = (if (legacy) fights.getOrNull(rank-1) else fights.singleOrNull { it.billing==rank })
            ?: return@mapNotNull null
        if (bout.group in listOf("Prelims","Early prelims") ||
            bout.status.orEmpty().contains(Regex("(?i)cancel|postpon"))) return@mapNotNull null
        val names = listOf(bout.first,bout.second).map(SportIdentity::canonical)
        bout.takeIf { names[0]!=names[1] && names.none { it in used || it.endsWith(" tba") || it in setOf("","tba","tbc","tbd","unknown") } }
            ?.also { used.addAll(names) }
    }.takeIf { it.firstOrNull()==main }.orEmpty()
}

@Composable
private fun Portraits(bout: UfcBout, modifier: Modifier) {
    val context = LocalContext.current.applicationContext
    Row(modifier) {
        for (url in listOf(bout.firstImage,bout.secondImage)) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                if (url?.startsWith("https://")==true) key(url) {
                    val photo by produceState<Drawable?>(null) {
                        value = EventImages.image(context,url,portrait=true)
                    }
                    photo?.let {
                        AsyncImage(it,null,Modifier.fillMaxSize(),contentScale=ContentScale.Fit,alignment=Alignment.TopCenter)
                    }
                }
            }
        }
    }
}

@Composable
internal fun CombatArtwork(event: SportEvent, heroTime: Long?, active: Boolean, backdrop: Drawable?,
                           featured: Boolean = false) {
    val bouts = remember(event) { billedBouts(event) }
    val main = if (featured && event.kind=="boxing") featuredBoxingMain(event) else bouts.firstOrNull()
    val supporting = if (heroTime!=null && !featured) bouts.drop(1) else emptyList()
    val ink = Color(0xff101116)
    val red = Color(0xffa73038)
    val background = remember(event.id,featured) {
        val colours = if (featured) when (Math.floorMod(event.id.hashCode(),4)) {
            0 -> Color(0xff5f282f) to Color(0xff37465a)
            1 -> Color(0xff254861) to Color(0xff493460)
            2 -> Color(0xff55422a) to Color(0xff214c4b)
            else -> Color(0xff453454) to Color(0xff572e30)
        } else Color(0xff532329) to Color(0xff353a43)
        Brush.horizontalGradient(listOf(colours.first,ink,colours.second))
    }
    Column(Modifier.fillMaxSize().background(ink)) {
        BoxWithConstraints(Modifier.fillMaxWidth().weight(3f).background(background), contentAlignment=Alignment.Center) {
            val hero = heroTime!=null
            val compact = hero && maxHeight<135.dp
            val large = maxWidth>=460.dp && !compact
            if (backdrop!=null) AsyncImage(backdrop,null,Modifier.matchParentSize(),alpha=.24f,contentScale=ContentScale.Crop)
            if (active && main!=null) Portraits(main,Modifier.matchParentSize()
                .padding(top=if (compact) 4.dp else if (hero) 22.dp else 0.dp,bottom=if (compact) 23.dp else if (hero) 32.dp else 8.dp))
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                0f to Color.Transparent,.57f to Color.Transparent,.87f to ink.copy(alpha=.94f),1f to ink)))
            if (hero && !compact) {
                val label = if (featured && event.kind=="boxing") "Boxing" else event.title.substringBefore(":")
                Text(label.uppercase(),Modifier.align(Alignment.TopCenter)
                    .background(red,RoundedCornerShape(bottomStart=8.dp,bottomEnd=8.dp)).padding(12.dp,3.dp),
                    color=Color.White,fontWeight=FontWeight.Black,style=MaterialTheme.typography.labelLarge,
                    maxLines=1,overflow=TextOverflow.Ellipsis)
            }
            Column(Modifier.align(Alignment.BottomCenter).padding(horizontal=8.dp,vertical=if(hero && !compact) 10.dp else 2.dp),
                horizontalAlignment=Alignment.CenterHorizontally) {
                Text(if (main==null) event.title else "${main.first}  v  ${main.second}",
                    color=Color.White,fontWeight=FontWeight.Black,textAlign=TextAlign.Center,
                    style=when { !hero -> MaterialTheme.typography.labelMedium
                        large -> MaterialTheme.typography.headlineSmall
                        else -> MaterialTheme.typography.titleMedium },
                    maxLines=if (compact) 1 else 2,overflow=TextOverflow.Ellipsis)
                if (heroTime!=null) Text(listOfNotNull(kickoff(event.copy(score="",liveStatus=""),heroTime),
                    event.venue?.takeIf(String::isNotBlank)).joinToString("  ·  "),
                    style=MaterialTheme.typography.labelMedium,color=Color(0xffe0e0e4),
                    maxLines=1,overflow=TextOverflow.Ellipsis)
            }
        }
        if (supporting.isNotEmpty()) Row(Modifier.fillMaxWidth().weight(1f).padding(4.dp),
            horizontalArrangement=Arrangement.spacedBy(4.dp)) {
            for (bout in supporting) Box(Modifier.weight(1f).fillMaxHeight()
                .background(Color(0xff292c33),RoundedCornerShape(8.dp)),contentAlignment=Alignment.Center) {
                if (active) Portraits(bout,Modifier.matchParentSize().padding(bottom=15.dp))
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(.52f to Color.Transparent,.82f to ink)))
                Text("${bout.first.substringAfterLast(' ')} v ${bout.second.substringAfterLast(' ')}",Modifier.align(Alignment.BottomCenter).padding(3.dp),
                    color=Color.White,textAlign=TextAlign.Center,style=MaterialTheme.typography.labelSmall,
                    fontWeight=FontWeight.Bold,maxLines=2,overflow=TextOverflow.Ellipsis)
            }
        }
    }
}
