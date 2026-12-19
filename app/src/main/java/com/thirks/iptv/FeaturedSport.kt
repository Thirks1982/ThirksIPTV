package com.thirks.iptv

import android.content.Context
import android.graphics.drawable.Drawable
import android.graphics.drawable.BitmapDrawable
import coil.memory.MemoryCache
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

internal fun featuredSport(rows: List<SportEvent>, selected: Set<String>, teams: List<String>, now: Long, explicitSelection: Boolean = false): List<SportEvent> {
    val cards = rows.filter { it.kind == "ufc" && (it.start >= now || it.phase=="in") && !Sports.finished(it,now) &&
        !(it.id.startsWith("tsdb:") && !SportIdentity.validTime(it.start)) }.sortedBy { it.start }
    val major = cards.firstOrNull { numbered.containsMatchIn(it.title) }
    val night = cards.firstOrNull { it.title.contains("Fight Night",ignoreCase=true) }
    val boxing = rows.filter { it.kind=="boxing" && (it.start>=now || it.phase=="in") && !Sports.finished(it,now) }
        .sortedWith(compareByDescending<SportEvent> { it.broadcasts.orEmpty().isNotEmpty() }
            .thenByDescending { event -> event.fights.orEmpty().any { !it.title.isNullOrBlank() } }
            .thenBy { it.start }).take(1)
    val featuredCards = listOfNotNull(night,major).distinctBy { it.id }.ifEmpty { cards.take(1) } + boxing
    val leagues = if (explicitSelection) selected else selected.ifEmpty { Sports.homeLeagues.keys }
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

    private fun identity(e: SportEvent) =
        listOf(e.id,e.kind,e.leagueSlug,e.start,e.home,e.away,e.venue,e.title).joinToString("|")

    fun known(e: SportEvent): SportEvent? = matches[identity(e)]
        ?.takeIf { freshSports(System.currentTimeMillis(),it.first,3600000L) }?.second

    fun memory(ctx: Context, urls: List<String>): Drawable? {
        for (url in urls) {
            val bitmap = ctx.imageLoader.memoryCache?.get(MemoryCache.Key("sport:$url"))?.bitmap ?: continue
            if (bitmap.width>=240 && bitmap.height>=100) return BitmapDrawable(ctx.resources,bitmap)
        }
        return null
    }

    suspend fun resolve(ctx: Context, e: SportEvent): SportEvent? {
        known(e)?.let { return it }
        val key=identity(e)
        val now=System.currentTimeMillis()
        if (freshSports(now,misses[key] ?: 0,900000L)) return null
        val disk=withContext(Dispatchers.IO) { runCatching { SportsMetadata.event(ctx,e,cacheOnly=true,artwork=true) }.getOrNull() }
        if (disk!=null) {
            matches[key]=now to disk
            return disk
        }
        delay(300)
        return metadata.withLock {
            known(e)?.let { return it }
            if (freshSports(now,misses[key] ?: 0,900000L)) return null
            delay((1500L - (System.currentTimeMillis()-lastLookup)).coerceIn(0L,1500L))
            lastLookup=System.currentTimeMillis()
            val row=withContext(Dispatchers.IO) { runCatching { SportsMetadata.event(ctx,e,artwork=true) }.getOrNull() }
            if (row==null) misses[key]=now else matches[key]=now to row
            row
        }
    }

    suspend fun image(ctx: Context, url: String, portrait: Boolean = false): Drawable? =
        downloads[(url.hashCode() and Int.MAX_VALUE)%downloads.size].withLock {
            if (freshSports(System.currentTimeMillis(),misses[url] ?: 0,900000L)) return null
            val request=homeImageRequest(ctx,url).diskCacheKey(url)
                .memoryCacheKey(if (portrait) "fighter:$url" else "sport:$url")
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
    val existing=remember(event,shape,policy) { artChoices(event,shape,policy) }
    // Read Coil synchronously only for memory hits. Disk and provider work stay off the UI thread.
    val sources=listOf(SportField.Thumb,SportField.Banner,SportField.Poster).map { policy.allows(it,DB) }
    var loaded by remember(event.id,event.start,event.title,event.leagueSlug,event.home,event.away,event.venue,shape,safe,sources,existing) {
        val cached=if (safe) EventImages.known(event)?.let { artChoices(it,shape,policy) }.orEmpty() else emptyList()
        mutableStateOf(if (safe) EventImages.memory(ctx,cached+existing) else null)
    }
    var club by remember(event.id,event.homeId,event.home,policy,shape) { mutableStateOf<Drawable?>(null) }
    LaunchedEffect(event,active,shape,safe,policy) {
        if (!active || !safe || listOf(SportField.Thumb,SportField.Banner,SportField.Poster).none { policy.allows(it,DB) }) return@LaunchedEffect
        if (loaded!=null) return@LaunchedEffect
        val extra=if (existing.isEmpty() && !event.id.startsWith("tsdb:") && SportIdentity.validTime(event.start)) EventImages.resolve(ctx,event) else null
        val choices=artChoices(extra ?: event,shape,policy) + existing
        for (url in choices.distinct()) {
            val image=EventImages.image(ctx,url) ?: continue
            loaded=image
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
        val art=loaded
        if (event.kind in setOf("ufc","boxing") && art==null) {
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
                if (caption==null) Badges(event,if (shape==SportShape.Strip) 36.dp else 52.dp)
            }
        }
        caption?.invoke(this)
        if (art==null && caption!=null) {
            BoxWithConstraints(Modifier.align(Alignment.CenterEnd)
                .fillMaxWidth(if (wideHero) .52f else 1f).fillMaxHeight()
                .padding(bottom=if (wideHero) 0.dp else 106.dp),contentAlignment=Alignment.Center) {
                val size=minOf(maxWidth*.38f,maxHeight*.83f,156.dp)
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(maxWidth*.035f)) {
                    Crest(event.home,event.homeBadge,size)
                    Text("V",color=Color.White.copy(alpha=.85f),fontWeight=FontWeight.Bold,
                        style=MaterialTheme.typography.titleMedium)
                    Crest(event.away,event.awayBadge,size)
                }
            }
        }
    }
}

/** Compact Home-only card: data-first football, aspect-safe combat artwork.
 * Keep the existing event destination, identity, and spoiler policy.
 */
@Composable
internal fun CompactHomeSportCard(event:SportEvent, now:Long, active:Boolean, hideScores:Boolean,
                                 modifier:Modifier=Modifier,open:()->Unit) {
    var focused by remember(event.id) { mutableStateOf(false) }
    val status=kickoff(if(hideScores) event.copy(score="",liveStatus="") else event,now)
    Column(modifier.width(homeTvLandscapeWidth)
        .onFocusChanged { focused=it.isFocused }.compactTvFocus(focused,control=true)
        .clickable(onClick=open).padding(6.dp),
        verticalArrangement=Arrangement.spacedBy(3.dp)) {
        if(event.kind=="football") {
            Text(event.league,color=homeMuted,style=MaterialTheme.typography.labelSmall,
                maxLines=1,overflow=TextOverflow.Ellipsis)
            listOf(event.home to event.homeBadge,event.away to event.awayBadge).forEach { (name,badge) ->
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                    Crest(name,badge,(23 * Theme.tvScale * LocalHomeSize.current.scale).dp)
                    Text(name,color=Color.White,fontWeight=FontWeight.SemiBold,
                        style=MaterialTheme.typography.labelLarge,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }
        } else {
            // Strip selects aspect-safe art. A compact fallback shows the headliner;
            // the complete fight card remains in the original details destination.
            SportImage(event,SportShape.Strip,hideScores,active,
                Modifier.fillMaxWidth().height((56 * Theme.tvScale * LocalHomeSize.current.scale).dp))
            Text(event.title,color=Color.White,fontWeight=FontWeight.SemiBold,
                style=MaterialTheme.typography.labelLarge,maxLines=2,overflow=TextOverflow.Ellipsis)
        }
        Text(status,color=if(event.phase=="in" && event.savedAt==null) Color(0xFF77FFBE) else homeMuted,
            style=MaterialTheme.typography.labelSmall,maxLines=2,overflow=TextOverflow.Ellipsis)
    }
}

@Composable
internal fun SportBanner(events: List<SportEvent>, now: Long, active: Boolean, hideScores: Boolean, open: (SportEvent)->Unit) {
    if (events.isEmpty()) {
        Spacer(Modifier.height(1.dp))
        return
    }
    val compact=compactHomeTv()
    Text("Featured Sport",Modifier.padding(start=4.dp,bottom=if(compact) 3.dp else 5.dp),style=MaterialTheme.typography.titleMedium,
        fontWeight=FontWeight.SemiBold,color=Color.White)
    if(compact) {
        LazyRow(state=homeRowState("featured-sport"),horizontalArrangement=Arrangement.spacedBy(CompactTvLayout.gap),
            contentPadding=PaddingValues(2.dp)) {
            items(events,key={it.id}) { event ->
                CompactHomeSportCard(event,now,active,hideScores,homeFocus("sport:${event.id}")) { open(event) }
            }
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide=maxWidth>=600.dp
        val width=maxWidth * (if (events.size==1) .99f else if (wide) .72f else .91f)
        LazyRow(state=homeRowState("featured-sport"),horizontalArrangement=Arrangement.spacedBy(12.dp),
            contentPadding=PaddingValues(5.dp)) {
            items(events,key={it.id}) { event ->
                var focused by remember { mutableStateOf(false) }
                val shape=RoundedCornerShape(21.dp)
                Box(Modifier.width(width*LocalHomeSize.current.scale).height((if(wide) 156.dp else 282.dp)*LocalHomeSize.current.scale).then(homeFocus("sport:${event.id}"))
                    .onFocusChanged { focused=it.isFocused }.focusLift(focused,1.012f).clip(shape)
                    .background(Color(0xff151a22)).border(if(focused) 3.dp else 1.dp,
                        if(focused) Color.White else Color(0x40ffffff),shape).clickable { open(event) }) {
                    SportImage(event,SportShape.Landscape,hideScores,active,Modifier.fillMaxSize(),now,wide) {
                        val shade=if(wide) Brush.horizontalGradient(0f to Color(0xff10141d),.38f to Color(0xf010141d),.8f to Color.Transparent)
                            else Brush.verticalGradient(0f to Color.Transparent,.6f to Color(0xbb10141d),1f to Color(0xff10141d))
                        Box(Modifier.matchParentSize().background(shade))
                        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth(if(wide) .49f else 1f)
                            .padding(if(wide) 22.dp else 15.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                            Text(if (event.kind=="ufc") "UFC" else if(event.kind=="boxing") "Boxing" else event.league, color=Color.White,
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
