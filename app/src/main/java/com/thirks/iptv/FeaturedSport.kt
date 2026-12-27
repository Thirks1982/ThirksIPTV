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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.asImageBitmap
import coil.imageLoader
import coil.request.SuccessResult
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal enum class SportShape { Landscape, Strip, Portrait }

internal fun artChoices(e: SportEvent, shape: SportShape, policy: SportPolicy, landscapeOnly: Boolean = false): List<String> {
    val thumb=e.thumbnail?.takeIf { policy.allows(SportField.Thumb,DB) }
    val banner=e.banner?.takeIf { policy.allows(SportField.Banner,DB) }
    val poster=e.poster?.takeIf { !landscapeOnly && policy.allows(SportField.Poster,DB) }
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

    private fun cacheKey(url: String, portrait: Boolean, small: Boolean) = when {
        portrait -> "fighter:$url"
        small -> "sport-tile:$url"
        else -> "sport:$url"
    }

    fun memory(ctx: Context, urls: List<String>, portrait: Boolean = false, small: Boolean = false): Drawable? {
        for (url in urls) {
            val key = cacheKey(url,portrait,small)
            val bitmap = ctx.imageLoader.memoryCache?.get(MemoryCache.Key(key))?.bitmap ?: continue
            if (bitmap.width >= (if (portrait) 48 else 240) && bitmap.height >= (if (portrait) 48 else 100)) return BitmapDrawable(ctx.resources,bitmap)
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

    suspend fun image(ctx: Context, url: String, portrait: Boolean = false, small: Boolean = false): Drawable? =
        downloads[(url.hashCode() and Int.MAX_VALUE)%downloads.size].withLock {
            if (freshSports(System.currentTimeMillis(),misses[url] ?: 0,900000L)) return null
            memory(ctx,listOf(url),portrait,small)?.let { return it }
            val request=homeImageRequest(ctx,url).diskCacheKey(url)
                .memoryCacheKey(cacheKey(url,portrait,small))
                .size(if (portrait) 480 else if (small) 640 else 1280,
                    if (portrait) 480 else if (small) 500 else 1000).build()
            val result=ctx.imageLoader.execute(request) as? SuccessResult
            val image=result?.drawable?.takeIf { it.intrinsicWidth >= (if (portrait) 48 else 240) && it.intrinsicHeight >= (if (portrait) 48 else 100) }
            if (image==null) misses[url]=System.currentTimeMillis()
            image
        }
}

@Composable
internal fun SportImage(event: SportEvent, shape: SportShape, hideScores: Boolean, active: Boolean, modifier: Modifier,
                        heroTime: Long? = null, wideHero: Boolean = false, composedFight: Boolean = false, composedFootball: Boolean = false, landscapeOnly: Boolean = false, caption: (@Composable BoxScope.() -> Unit)? = null) {
    if (composedFight) {
        Box(modifier.clip(RoundedCornerShape(10.dp))) {
            CombatArtwork(event,heroTime,active,null,featured=true)
        }
        return
    }
    val ctx=LocalContext.current.applicationContext
    val policy=remember(event) { SportPolicy.read(ctx) }
    val safe = !hideScores || (event.phase=="pre" && event.start>System.currentTimeMillis())
    val existing=remember(event,shape,policy,composedFootball,landscapeOnly) { if (composedFootball) emptyList() else artChoices(event,shape,policy,landscapeOnly) }
    // Read Coil synchronously only for memory hits. Disk and provider work stay off the UI thread.
    var pixels by remember { mutableStateOf(IntSize.Zero) }
    val small = !wideHero && pixels.width in 1..640 && pixels.height in 1..500
    val sources=listOf(SportField.Thumb,SportField.Banner,SportField.Poster).map { policy.allows(it,DB) }
    // Artwork belongs to the fixture, not its changing score, metadata or measured size.
    // Policy and spoiler changes deliberately invalidate it immediately.
    val artIdentity = listOf(event.id, event.kind, event.home, event.away)
    var loaded by remember(artIdentity, shape, safe, sources, composedFootball, landscapeOnly) {
        val cached = if (safe && !composedFootball) EventImages.known(event)?.let {
            artChoices(it, shape, policy, landscapeOnly)
        }.orEmpty() else emptyList()
        mutableStateOf(if (safe) EventImages.memory(ctx, cached + existing, small = small) else null)
    }
    var completed by remember(artIdentity, shape, safe, sources, composedFootball, landscapeOnly) {
        mutableStateOf<Pair<List<String>, Boolean>?>(null)
    }
    var club by remember(artIdentity, event.homeId, policy, shape, safe) { mutableStateOf<Drawable?>(null) }
    LaunchedEffect(artIdentity, existing, active, shape, safe, policy, composedFootball, landscapeOnly, small, pixels == IntSize.Zero) {
        if (pixels == IntSize.Zero || !active || !safe || sources.none { it }) return@LaunchedEffect
        val request = existing to small
        if (completed == request) return@LaunchedEffect
        val extra = if (!composedFootball && existing.isEmpty() && !event.id.startsWith("tsdb:") &&
            SportIdentity.validTime(event.start)) EventImages.resolve(ctx, event) else null
        val choices = if (composedFootball) emptyList() else artChoices(extra ?: event, shape, policy, landscapeOnly) + existing
        for (url in choices.distinct()) {
            val image = EventImages.image(ctx, url, small = small) ?: continue
            ensureActive()
            loaded = image
            completed = request
            return@LaunchedEffect
        }
        // A failed replacement never clears an already decoded frame.
        if (loaded == null && event.kind == "football" && policy.allows(SportField.Team, DB) && policy.allows(SportField.Banner, DB)) {
            val urls = withContext(Dispatchers.IO) { SportsMetadata.cachedClubArt(ctx, event, shape) }
            for (url in urls) {
                val image = EventImages.image(ctx, url, small = small) ?: continue
                ensureActive()
                club = image
                break
            }
        }
        ensureActive()
        // Failed attempts are governed by EventImages' existing negative cache; allow retry when re-entered.
        if (loaded == null && club != null) completed = request
    }
    Box(modifier.onSizeChanged { pixels = it }.clip(RoundedCornerShape(10.dp)).background(Color(0xff171c26)),contentAlignment=Alignment.Center) {
        val art=loaded
        if (event.kind=="boxing" && boxingBannerBouts(event).isNotEmpty() || event.kind in setOf("ufc","boxing") && art==null) {
            CombatArtwork(event,heroTime,active,art)
            return@Box
        }
        Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(
            if (wideHero) .64f else 1f
        ),contentAlignment=Alignment.Center) {
            if (art!=null) {
                val ratio=art.intrinsicWidth.toFloat()/art.intrinsicHeight.coerceAtLeast(1)
                val scale = if ((shape==SportShape.Landscape || landscapeOnly) && ratio in 1.5f..2.6f && caption==null) ContentScale.Crop else ContentScale.Fit
                if (art is BitmapDrawable) {
                    val painter = remember(art) { androidx.compose.ui.graphics.painter.BitmapPainter(art.bitmap.asImageBitmap()) }
                    if (ratio<1f) androidx.compose.foundation.Image(painter,null,Modifier.matchParentSize(),alpha=.22f,contentScale=ContentScale.Crop)
                    androidx.compose.foundation.Image(painter,null,Modifier.fillMaxSize(),contentScale=scale)
                } else {
                    if (ratio<1f) AsyncImage(art,null,Modifier.matchParentSize(),alpha=.22f,contentScale=ContentScale.Crop)
                    AsyncImage(art,null,Modifier.fillMaxSize(),contentScale=scale)
                }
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

private fun featuredCardStatus(event: SportEvent, now: Long, hideScores: Boolean): String {
    if (event.kind == "football" && confirmedFootballResult(event)) {
        return if (hideScores || event.score.isBlank()) "FT" else "FT  ${event.score}"
    }
    return kickoff(if (hideScores) event.copy(score = "", liveStatus = "") else event, now)
}

/** Compact Home-only card: data-first football, aspect-safe combat artwork.
 * Keep the existing event destination, identity, and spoiler policy.
 */
@Composable
internal fun CompactHomeSportCard(event:SportEvent, now:Long, active:Boolean, hideScores:Boolean,
                                 modifier:Modifier=Modifier,featuredFight:Boolean=false,open:()->Unit) {
    var focused by remember(event.id) { mutableStateOf(false) }
    val status = featuredCardStatus(event, now, hideScores)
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
                Modifier.fillMaxWidth().height((56 * Theme.tvScale * LocalHomeSize.current.scale).dp),
                composedFight=featuredFight)
            Text(if (featuredFight) event.league.takeIf { event.kind=="boxing" } ?: "UFC" else event.title,
                color=Color.White,fontWeight=FontWeight.SemiBold,
                style=MaterialTheme.typography.labelLarge,minLines=2,maxLines=2,overflow=TextOverflow.Ellipsis)
        }
        Text(status,color=if(event.phase=="in" && event.savedAt==null) Color(0xFF77FFBE) else homeMuted,
            style=MaterialTheme.typography.labelSmall,minLines=2,maxLines=2,overflow=TextOverflow.Ellipsis)
    }
}

@Composable
internal fun FeaturedSportRow(
    events: List<SportEvent>, results: List<SportEvent>, now: Long, active: Boolean, hideScores: Boolean,
    open: (SportEvent) -> Unit
) {
    val gap = CompactTvLayout.gap
    val width = homeTvLandscapeWidth
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Featured Sport", style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold, color = Color.White)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val remaining = maxWidth - width * events.size - gap * events.size - 4.dp
            LazyRow(state = homeRowState("featured-sport"), horizontalArrangement = Arrangement.spacedBy(gap),
                contentPadding = PaddingValues(2.dp)) {
                items(events, key = { it.kind + ":" + it.id }) { event ->
                    FeaturedHomeSportCard(event, now, active, hideScores, open)
                }
                if (events.isNotEmpty() && results.isNotEmpty() && remaining > 0.dp) {
                    item("results-spacing") { Spacer(Modifier.width(remaining)) }
                }
                items(results, key = { "result:" + it.id }) { event ->
                    FeaturedHomeSportCard(event, now, active, hideScores, open)
                }
            }
        }
    }
}

@Composable
private fun FeaturedHomeSportCard(
    event: SportEvent, now: Long, active: Boolean, hideScores: Boolean, open: (SportEvent) -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val football = event.kind == "football"
    val label = when (event.kind) {
        "football" -> event.league
        "boxing" -> "Boxing"
        else -> "UFC"
    }
    val headliner = remember(event) {
        when (event.kind) {
            "boxing" -> featuredBoxingMain(event)
            "ufc" -> billedBouts(event).firstOrNull()
            else -> null
        }
    }
    val matchup = if (football) "${event.home} v ${event.away}"
        else headliner?.let { "${it.first} v ${it.second}" } ?: event.title
    val status = featuredCardStatus(event, now, hideScores)
    Column(Modifier.width(homeTvLandscapeWidth).then(homeFocus("sport:${event.id}"))
        .onFocusChanged { focused = it.isFocused }.compactTvFocus(focused, control = true)
        .clickable { open(event) }.padding(5.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        SportImage(event, SportShape.Strip, hideScores, active,
            Modifier.fillMaxWidth().height((65 * Theme.tvScale * LocalHomeSize.current.scale).dp),
            composedFight = !football, landscapeOnly = football)
        Text(label, color = homeMuted, style = MaterialTheme.typography.labelSmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(matchup, color = Color.White, fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.labelLarge, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(status, color = if (event.phase == "in" && event.savedAt == null) Color(0xFF77FFBE) else homeMuted,
            style = MaterialTheme.typography.labelSmall, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
