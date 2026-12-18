package com.thirks.iptv

import android.content.Context
import android.graphics.drawable.Drawable
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.SuccessResult
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val numbered = Regex("""(?i)\bUFC\s+\d+\b""")

internal fun featuredSport(rows: List<SportEvent>, selected: Set<String>, teams: List<String>, now: Long): List<SportEvent> {
    val cards = rows.filter { it.kind == "ufc" && (it.start >= now || it.phase=="in") && !Sports.finished(it,now) &&
        !(it.id.startsWith("tsdb:") && !SportIdentity.validTime(it.start)) }.sortedBy { it.start }
    val major = cards.firstOrNull { numbered.containsMatchIn(it.title) }
    val night = cards.firstOrNull { it.title.contains("Fight Night",ignoreCase=true) }
    val featuredCards = listOfNotNull(night,major).distinctBy { it.id }.ifEmpty { cards.take(1) }
    val leagues = selected.ifEmpty { Sports.homeLeagues.keys }
    val favourites = teams.map(SportIdentity::team).toSet()
    fun favourite(e: SportEvent) = SportIdentity.team(e.home) in favourites || SportIdentity.team(e.away) in favourites
    val order = compareByDescending<SportEvent> { it.phase=="in" && favourite(it) }
        .thenBy { it.start }.thenByDescending { it.kind=="football" && favourite(it) }
    val football = upcomingFootball(rows.filter { it.leagueSlug in leagues || (it.phase=="in" && favourite(it)) },now)
        .sortedWith(order).take(3)
    return (football + featuredCards).sortedWith(order)
}

internal enum class SportShape { Landscape, Strip, Portrait }

internal fun artChoices(e: SportEvent, shape: SportShape, policy: SportPolicy): List<String> {
    val thumb=e.thumbnail?.takeIf { policy.allows(SportField.Thumb,DB) }
    val banner=e.banner?.takeIf { policy.allows(SportField.Banner,DB) }
    val poster=e.poster?.takeIf { policy.allows(SportField.Poster,DB) }
    return when (shape) {
        SportShape.Landscape -> listOf(thumb,banner,poster)
        SportShape.Strip -> listOf(banner,thumb,poster)
        SportShape.Portrait -> listOf(poster,thumb,banner)
    }.filterNotNull().filter { it.startsWith("https://") }.distinct()
}

// Serialise metadata only. Coil owns the image memory and disk caches.
internal object EventImages {
    private val metadata = Mutex()
    private val downloads = Array(8) { Mutex() }
    private val misses = boundedSportsMap<String,Long>(128)
    private val matches = boundedSportsMap<String,Pair<Long,SportEvent>>(96)
    private var lastLookup = 0L

    suspend fun resolve(ctx: Context, e: SportEvent): SportEvent? = metadata.withLock {
        val key = listOf(e.id,e.leagueSlug,e.start,e.home,e.away,e.venue,e.title).joinToString("|")
        val now=System.currentTimeMillis()
        matches[key]?.takeIf { freshSports(now,it.first,3600000L) }?.let { return it.second }
        if (freshSports(now,misses[key] ?: 0,900000L)) return null
        delay((1500L - (now-lastLookup)).coerceIn(0L,1500L))
        lastLookup=System.currentTimeMillis()
        val row=withContext(Dispatchers.IO) { runCatching { SportsMetadata.event(ctx,e) }.getOrNull() }
        if (row==null) misses[key]=now else matches[key]=now to row
        row
    }

    suspend fun image(ctx: Context, url: String, portrait: Boolean = false): Drawable? =
        downloads[(url.hashCode() and Int.MAX_VALUE)%downloads.size].withLock {
            if (freshSports(System.currentTimeMillis(),misses[url] ?: 0,900000L)) return null
            val request=homeImageRequest(ctx,url).diskCacheKey(url)
                .size(if (portrait) 480 else 1280, if (portrait) 480 else 1000).build()
            val result=ctx.imageLoader.execute(request) as? SuccessResult
            val image=result?.drawable?.takeIf { it.intrinsicWidth >= (if (portrait) 48 else 240) && it.intrinsicHeight >= (if (portrait) 48 else 100) }
            if (image==null) misses[url]=System.currentTimeMillis()
            image
        }
}

@Composable
internal fun SportImage(event: SportEvent, shape: SportShape, hideScores: Boolean, active: Boolean, modifier: Modifier,
                        heroTime: Long? = null, wideHero: Boolean = false, caption: (@Composable BoxScope.() -> Unit)? = null) {
    val ctx=LocalContext.current.applicationContext
    val policy=remember(event) { SportPolicy.read(ctx) }
    val safe = !hideScores || (event.phase=="pre" && event.start>System.currentTimeMillis())
    var loaded by remember(event.id,event.start,event.title,event.leagueSlug,event.home,event.away,event.venue,shape,safe,policy) {
        mutableStateOf<Pair<String,Drawable>?>(null)
    }
    var club by remember(event.id,event.homeId,event.home,policy,shape) { mutableStateOf<Drawable?>(null) }
    LaunchedEffect(event,active,shape,safe,policy) {
        if (!active || !safe || listOf(SportField.Thumb,SportField.Banner,SportField.Poster).none { policy.allows(it,DB) }) return@LaunchedEffect
        delay(300)
        val existing=artChoices(event,shape,policy)
        val preferred=when(shape) {
            SportShape.Landscape -> event.thumbnail
            SportShape.Strip -> event.banner
            SportShape.Portrait -> event.poster
        }
        val extra=if (preferred !in existing && !event.id.startsWith("tsdb:") && SportIdentity.validTime(event.start)) EventImages.resolve(ctx,event) else null
        val choices=artChoices(extra ?: event,shape,policy) + existing
        for (url in choices.distinct()) {
            val image=EventImages.image(ctx,url) ?: continue
            loaded=url to image
            return@LaunchedEffect
        }
        if (event.kind=="football" && policy.allows(SportField.Team,DB) && policy.allows(SportField.Banner,DB)) {
            val urls=withContext(Dispatchers.IO) { SportsMetadata.cachedClubArt(ctx,event,shape) }
            for (url in urls) {
                club=EventImages.image(ctx,url) ?: continue
                break
            }
        }
    }
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xff171c26)),contentAlignment=Alignment.Center) {
        val art=loaded?.second
        if (event.kind=="ufc" && (art==null || (heroTime!=null && billedBouts(event).isNotEmpty()))) {
            CombatArtwork(event,heroTime,active,art)
            return@Box
        }
        Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(
            if (wideHero) .64f else 1f
        ),contentAlignment=Alignment.Center) {
            if (art!=null) {
                val ratio=art.intrinsicWidth.toFloat()/art.intrinsicHeight.coerceAtLeast(1)
                if (ratio<1f) AsyncImage(art,null,Modifier.matchParentSize(),alpha=.22f,contentScale=ContentScale.Crop)
                AsyncImage(art,null,Modifier.fillMaxSize(),contentScale=
                    if (shape==SportShape.Landscape && ratio in 1.5f..2.1f && caption==null) ContentScale.Crop else ContentScale.Fit)
            } else {
                Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(
                    clubColour(event.homeColour,Color(0xff215478)),clubColour(event.awayColour,Color(0xff583a65))
                ))))
                if (safe) club?.let { AsyncImage(it,null,Modifier.matchParentSize(),alpha=.48f,contentScale=ContentScale.Crop) }
                Box(Modifier.matchParentSize().background(Color(0x65080c14)))
                Box(Modifier.padding(bottom=if (caption!=null && !wideHero) 96.dp else 0.dp)) {
                    Badges(event,if (shape==SportShape.Strip) 36.dp else 52.dp)
                }
            }
        }
        caption?.invoke(this)
    }
}

@Composable
internal fun SportBanner(events: List<SportEvent>, now: Long, active: Boolean, hideScores: Boolean, open: (SportEvent)->Unit) {
    if (events.isEmpty()) {
        Spacer(Modifier.height(1.dp))
        return
    }
    Text("Featured Sport",Modifier.padding(start=4.dp,bottom=5.dp),style=MaterialTheme.typography.titleMedium,
        fontWeight=FontWeight.SemiBold,color=Color.White)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide=maxWidth>=600.dp
        val width=maxWidth * (if (events.size==1) .99f else if (wide) .72f else .91f)
        LazyRow(state=homeRowState("featured-sport"),horizontalArrangement=Arrangement.spacedBy(12.dp),
            contentPadding=PaddingValues(5.dp)) {
            items(events,key={it.id}) { event ->
                var focused by remember { mutableStateOf(false) }
                val shape=RoundedCornerShape(21.dp)
                Box(Modifier.width(width).height(if(wide) 248.dp else 282.dp).then(homeFocus("sport:${event.id}"))
                    .onFocusChanged { focused=it.isFocused }.focusLift(focused,1.012f).clip(shape)
                    .background(Color(0xff151a22)).border(if(focused) 3.dp else 1.dp,
                        if(focused) Color.White else Color(0x40ffffff),shape).clickable { open(event) }) {
                    SportImage(event,SportShape.Landscape,hideScores,active,Modifier.fillMaxSize(),now,wide) {
                        val shade=if(wide) Brush.horizontalGradient(0f to Color(0xff10141d),.38f to Color(0xf010141d),.8f to Color.Transparent)
                            else Brush.verticalGradient(0f to Color.Transparent,.6f to Color(0xbb10141d),1f to Color(0xff10141d))
                        Box(Modifier.matchParentSize().background(shade))
                        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth(if(wide) .57f else 1f)
                            .padding(if(wide) 22.dp else 15.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                            Text(if (event.kind=="ufc") "UFC" else event.league, color=Color.White,
                                modifier=Modifier.background(Color(0x553d495e),RoundedCornerShape(8.dp)).padding(6.dp,3.dp),
                                style=MaterialTheme.typography.labelMedium,maxLines=1,overflow=TextOverflow.Ellipsis)
                            Text(if(event.kind=="football") "${event.home} v ${event.away}" else event.title,color=Color.White,fontWeight=FontWeight.Bold,maxLines=2,overflow=TextOverflow.Ellipsis,
                                style=if(wide) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium)
                            Text(kickoff(if(hideScores) event.copy(score="",liveStatus="") else event,now),color=Color(0xffdee6f0),
                                style=MaterialTheme.typography.labelLarge,maxLines=1)
                        }
                    }
                }
            }
        }
    }
}
