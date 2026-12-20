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

internal fun boxingBannerBouts(event: SportEvent): List<UfcBout> {
    val listed = event.fights.orEmpty().filter { bout ->
        !bout.status.orEmpty().contains(Regex("(?i)cancel|postpon")) &&
            listOf(bout.first,bout.second).map(SportIdentity::canonical)
                .let { names -> names[0]!=names[1] && names.none { it in setOf("","tba","tbc","tbd","unknown") } }
    }.distinctBy { setOf(SportIdentity.canonical(it.first),SportIdentity.canonical(it.second)) }
    val main = listed.singleOrNull { it.group=="Main event" || it.billing==1 }
    return (listOfNotNull(main) + listed.filter { it!=main }
        .sortedBy { it.billing ?: Int.MAX_VALUE }).take(3)
}

private val fighterPortraits = boundedSportsMap<Pair<String,String>,Pair<Long,String?>>(96)

@Composable
private fun Portraits(bout: UfcBout, sport: String, active: Boolean, modifier: Modifier) {
    val context = LocalContext.current.applicationContext
    Row(modifier) {
        for ((name,url) in listOf(bout.first to bout.firstImage,bout.second to bout.secondImage)) {
            Box(Modifier.weight(1f).fillMaxHeight(),contentAlignment=Alignment.Center) {
                var photo by remember(name,url,sport) {
                    val matched = fighterPortraits[sport to SportIdentity.canonical(name)]
                        ?.takeIf { freshSports(System.currentTimeMillis(), it.first, 6 * 3600000L) }?.second
                    val sources = listOfNotNull(url, matched.takeIf { SportPolicy.read(context).allows(SportField.Faces, DB) })
                    mutableStateOf(EventImages.memory(context, sources, portrait = true))
                }
                LaunchedEffect(name,url,sport,active) {
                    if (!active || photo!=null || !SportPolicy.read(context).allows(SportField.Faces,DB) && url.isNullOrBlank()) return@LaunchedEffect
                    photo = url?.takeIf { it.startsWith("https://") }?.let { EventImages.image(context,it,portrait=true) }
                    if (photo!=null || !SportPolicy.read(context).allows(SportField.Faces,DB)) return@LaunchedEffect
                    val source = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        val identity = sport to SportIdentity.canonical(name)
                        val cached = fighterPortraits[identity]
                        val now = System.currentTimeMillis()
                        if (cached!=null && freshSports(now,cached.first,6*3600000L)) cached.second
                        else SportsMetadata.fighter(context,name,sport)?.let { row ->
                            row.field("strCutout").ifBlank { row.field("strThumb") }.takeIf { it.startsWith("https://") }
                        }.also { fighterPortraits[identity] = now to it }
                    }
                    photo = source?.let { EventImages.image(context,it,portrait=true) }
                }
                photo?.let {
                    AsyncImage(it,null,Modifier.fillMaxSize(),contentScale=ContentScale.Fit,alignment=Alignment.TopCenter)
                } ?: Text(name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1) },
                    color=Color.White.copy(alpha=.36f),style=MaterialTheme.typography.headlineMedium)
            }
        }
    }
}

@Composable
internal fun CombatArtwork(event: SportEvent, heroTime: Long?, active: Boolean, backdrop: Drawable?,
                           featured: Boolean = false) {
    val boxing = event.kind=="boxing"
    val bouts = remember(event) { if (boxing) boxingBannerBouts(event) else billedBouts(event) }
    val main = bouts.firstOrNull()
    val supporting = if (boxing || heroTime!=null && !featured) bouts.drop(1) else emptyList()
    val unbilled = boxing && main!=null && main.group!="Main event" && main.billing!=1
    val ink = Color(0xff101116)
    val red = Color(0xffa73038)
    val background = remember(event.id,featured,boxing) {
        val colours = if (featured || boxing) when (Math.floorMod(event.id.hashCode(),4)) {
            0 -> Color(0xff5f282f) to Color(0xff37465a)
            1 -> Color(0xff254861) to Color(0xff493460)
            2 -> Color(0xff55422a) to Color(0xff214c4b)
            else -> Color(0xff453454) to Color(0xff572e30)
        } else Color(0xff532329) to Color(0xff353a43)
        Brush.horizontalGradient(listOf(colours.first,ink,colours.second))
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(ink)) {
        val showSupporting = supporting.isNotEmpty() && (!boxing || maxHeight>=100.dp)
        Column(Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.fillMaxWidth().weight(3f).background(background), contentAlignment=Alignment.Center) {
                val hero = heroTime!=null
                val compact = hero && maxHeight<135.dp
                val large = maxWidth>=460.dp && !compact
                if (backdrop!=null) AsyncImage(backdrop,null,Modifier.matchParentSize(),alpha=.24f,contentScale=ContentScale.Crop)
                if (main!=null) Portraits(main,event.kind,active,Modifier.matchParentSize()
                    .padding(top=if (compact) 4.dp else if (hero) 22.dp else 0.dp,bottom=if (compact) 23.dp else if (hero) 32.dp else 8.dp))
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                    0f to Color.Transparent,.57f to Color.Transparent,.87f to ink.copy(alpha=.94f),1f to ink)))
                if (hero && !compact || unbilled) {
                    val label = if (unbilled) "Billing unconfirmed" else if (boxing) "Boxing" else event.title.substringBefore(":")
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
            if (showSupporting) Row(Modifier.fillMaxWidth().weight(1f).padding(4.dp),
                horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                for (bout in supporting) Box(Modifier.weight(1f).fillMaxHeight()
                    .background(Color(0xff292c33),RoundedCornerShape(8.dp)),contentAlignment=Alignment.Center) {
                    Portraits(bout,event.kind,active,Modifier.matchParentSize().padding(bottom=15.dp))
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(.52f to Color.Transparent,.82f to ink)))
                    Text("${bout.first.substringAfterLast(' ')} v ${bout.second.substringAfterLast(' ')}",Modifier.align(Alignment.BottomCenter).padding(3.dp),
                        color=Color.White,textAlign=TextAlign.Center,style=MaterialTheme.typography.labelSmall,
                        fontWeight=FontWeight.Bold,maxLines=2,overflow=TextOverflow.Ellipsis)
                }
            }
        }
    }
}
