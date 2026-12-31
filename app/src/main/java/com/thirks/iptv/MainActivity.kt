package com.thirks.iptv

import android.os.Bundle
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.blur
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import coil.compose.AsyncImage
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.*
import com.google.gson.JsonObject
import java.text.SimpleDateFormat
import java.util.Locale

private val navy = Color(0xFF091321)
private val panel = Color(0x1FFFFFFF)
private val muted = Color(0xFF9FB4CA)
private val blue: Color get() = Theme.accent
private data class BufferChange(
    val channel:Channel, val position:Long, val autoplay:Boolean,
    val tracks:androidx.media3.common.TrackSelectionParameters,
    val speed:androidx.media3.common.PlaybackParameters
)

class MainActivity : ComponentActivity() {
    var stopPlayback: (() -> Unit)? = null
    var playbackRemote: ((Int, Boolean) -> Boolean)? = null
    private var playbackKeyDown=false
    private var playbackKeyLong=false
    private var backCloseLong=false
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        val back = event.keyCode==android.view.KeyEvent.KEYCODE_BACK
        if (back && isTelevision(this)) {
            val up = event.action==android.view.KeyEvent.ACTION_UP
            if (!up && event.repeatCount==0) backCloseLong=false
            val held = event.isLongPress || backCloseLong ||
                event.eventTime-event.downTime>=android.view.ViewConfiguration.getLongPressTimeout()
            if (held && !up && !event.isCanceled) {
                backCloseLong=true
                return true
            }
            if (up && held) {
                backCloseLong=false
                playbackKeyDown=false
                playbackKeyLong=false
                if (!event.isCanceled && playbackRemote?.invoke(3,back)==true) return true
            }
        }
        if(event.keyCode in listOf(android.view.KeyEvent.KEYCODE_BACK,android.view.KeyEvent.KEYCODE_MENU) && playbackRemote!=null) {
            if(event.action==android.view.KeyEvent.ACTION_DOWN) {
                if(event.repeatCount==0) {
                    playbackKeyDown=playbackRemote?.invoke(0,back)==true
                    playbackKeyLong=false
                } else if(!back && playbackKeyDown && !playbackKeyLong) {
                    playbackKeyLong=true
                    playbackRemote?.invoke(2,back)
                }
                if(playbackKeyDown) return true
            } else if(event.action==android.view.KeyEvent.ACTION_UP && playbackKeyDown) {
                playbackKeyDown=false
                if(!playbackKeyLong && !event.isCanceled) {
                    if(event.eventTime-event.downTime>=android.view.ViewConfiguration.getLongPressTimeout()) playbackRemote?.invoke(2,back)
                    else playbackRemote?.invoke(1,back)
                }
                playbackKeyLong=false
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }
    private var startupMs by mutableStateOf(0L)
    // Coil disk caches must have a single owner across Activity recreation.
    private companion object { var launched=false; @Volatile var imageLoader:coil.ImageLoader?=null }
    private fun configureArtwork() {
        if(imageLoader!=null) return
        val loader=coil.ImageLoader.Builder(applicationContext)
            .bitmapFactoryMaxParallelism(DeviceMemory.budget.workers.coerceAtMost(2))
            .memoryCache { coil.memory.MemoryCache.Builder(applicationContext)
                .maxSizeBytes(DeviceMemory.budget.artMiB*1024*1024).build() }
            .diskCache { SharedArtwork.disk(applicationContext) }.build()
        imageLoader=loader
        coil.Coil.setImageLoader(loader)
    }
    override fun onTrimMemory(level:Int) {
        super.onTrimMemory(level)
        Terminations.trim(level)
        if(level>=TRIM_MEMORY_RUNNING_LOW) trimCaches(level)
    }
    override fun onLowMemory() { super.onLowMemory(); Terminations.trim(null); trimCaches(TRIM_MEMORY_COMPLETE) }
    private fun trimCaches(level:Int) {
        CrashDiagnostics.event("Trim $level")
        imageLoader?.memoryCache?.let { cache ->
            val target=(cache.maxSize*trimFraction(level)).toInt()
            for(key in cache.keys.toList()) { if(cache.size<=target) break; cache.remove(key) }
        }
        if(level<15) return
        trimHomeCache()
        Epg.trimCache()
        Ratings.trimArtwork()
        Stremio.clearIndexCaches()
        TitleStreams.clear()
    }
    private val cold=!launched
    internal val createdAt=if(cold) android.os.Process.getStartElapsedRealtime() else android.os.SystemClock.elapsedRealtime()
    internal var homeReady by mutableStateOf(false)
    internal val liveProgress=kotlinx.coroutines.flow.MutableStateFlow(LiveProgress("Preparing your TV channels",0,0))
    internal var indexReady by mutableStateOf(false)
    internal var launchStage by mutableStateOf(LaunchStage.Library)
    private var resumedAt by mutableLongStateOf(0L)
    private var startedOnce=false

    override fun onUserInteraction() {
        super.onUserInteraction()
        HomeDiagnostics.interacted()
    }
    override fun onResume() { super.onResume(); Terminations.lifecycle(Life.Resumed); AiIdle.start(applicationContext) }
    override fun onPause() { AiIdle.stop(); Terminations.lifecycle(Life.Paused); super.onPause() }
    override fun onStart() { super.onStart()
        LauncherDiscovery.restoreGrant(this)
        WorkloadCoordinator.foreground=true; WorkloadCoordinator.touch()
        Terminations.lifecycle(Life.Started)
        if(startedOnce) {
            resumedAt=android.os.SystemClock.elapsedRealtime()
            CloudSync.foreground()
        }
        startedOnce=true
        CrashDiagnostics.event("Start"); VpnGuard.start(this); MovieProbe.foreground.value=true }
    override fun onStop() {
        WorkloadCoordinator.foreground=false
        Terminations.lifecycle(if(isFinishing) Life.Finished else Life.Stopped)
        if(!isChangingConfigurations) StartupRecovery(this).complete()
        CrashDiagnostics.event("Stop"); MovieProbe.foreground.value=false; MovieProbe.stop(); stopPlayback?.invoke(); CloudSync.exit(); VpnGuard.stop(); window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); super.onStop() }
    var guideRequest by mutableStateOf(false)
    internal var launcherSelection by mutableStateOf<LauncherSelection?>(null)
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        launcherSelection = LauncherDiscovery.selection(this, intent)
        if (intent.action == "com.thirks.iptv.OPEN_GUIDE") guideRequest = true
    }
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        launcherSelection = LauncherDiscovery.selection(this, intent)
        guideRequest = intent.action == "com.thirks.iptv.OPEN_GUIDE"
        GuideReminders.schedule(applicationContext)
        launched=true
        CrashDiagnostics.install(this)
        CrashDiagnostics.screen="Startup"
        Terminations.lifecycle(Life.Created)
        Terminations.start(applicationContext)
        DeviceMemory.init(applicationContext)
        CrashDiagnostics.event("Create")
        val recovery=StartupRecovery(this)
        HomeDiagnostics.previousStage=recovery.previousStage
        if(recovery.interrupted) {
            setContent {
                var settings by remember { mutableStateOf<Boolean?>(null) }
                if(settings==null) StartupRecoveryScreen { settings=it }
                else StartLibrary(recovery,settings==true)
            }
        } else setContent { StartLibrary(recovery,false) }
    }

    @Composable private fun StartLibrary(recovery:StartupRecovery,settings:Boolean) {
        var ready by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        var attempt by remember { mutableIntStateOf(0) }
        var openSettings by remember { mutableStateOf(settings) }
        val prefs=remember { getSharedPreferences("theme",0) }
        val cinematic=remember { showCinema(cold,settings,prefs.getBoolean("cinematic",true)) }
        val quotes=remember { prefs.getBoolean("startupQuotes",true) }
        var step by remember { mutableStateOf(initialStartupStep(cold,settings)) }
        val proceed=step==StartupStep.Library
        if(!proceed) MaterialTheme(colorScheme=darkColorScheme(primary=Theme.accent)) {
            StartupUpdatePrompt(step) { step=it }
        }
        val overlay=cold && !homeReady && !failed && !openSettings
        LaunchedEffect(proceed,attempt,ready,overlay) {
            if(proceed && (!ready || overlay)) {
                if(!ready) delay(20000L)
                else {
                    // Only time out a stationary launch. Channel indexing can outlive the overlay.
                    do {
                        val previous=launchStage to liveProgress.value
                        delay(60000L)
                    } while(previous!=(launchStage to liveProgress.value))
                }
                HomeDiagnostics.marker("startup_timeout_stage",launchStage.percent.toLong())
                failed=true
            }
        }
        if(overlay) DisposableEffect(Unit) {
            val start=android.os.SystemClock.elapsedRealtime()
            onDispose { HomeDiagnostics.marker("startup_screen_duration",android.os.SystemClock.elapsedRealtime()-start) }
        }
        LaunchedEffect(attempt,proceed) {
            if(!proceed) return@LaunchedEffect
            val started=android.os.SystemClock.elapsedRealtime()
            launchStage=LaunchStage.Library
            indexReady=false
            liveProgress.value=LiveProgress("Preparing your TV channels",0,0)
            try {
                withContext(Dispatchers.IO) {
                    recovery.begin()
                    synchronized(MainActivity::class.java) { configureArtwork() }
                    Addons.init(applicationContext)
                    Stremio.initHiding(applicationContext)
                    Stremio.ensureDefault(applicationContext)
                    Ratings.init(applicationContext)
                }
                Theme.init(this@MainActivity)

                withContext(Dispatchers.IO) {
                    recovery.stage("Reading local library")
                    Store.init(applicationContext)
                    listOf("live","movie","series").forEach { Store.visible(it) }
                    MovieQuality.init(applicationContext)
                    SourceQuality.init(applicationContext)
                    recovery.stage("Composing Home")
                }
                CrashDiagnostics.event("Local cache ready")
                Terminations.completed(Stage.Library)
                startupMs=android.os.SystemClock.elapsedRealtime()-started
                launchStage=LaunchStage.Catalogue
                HomeDiagnostics.begin(createdAt,openSettings)
                ready=true
            } catch(cancel:CancellationException) {
                throw cancel
            } catch(error:Exception) {
                CrashDiagnostics.record("Library startup",error)
                failed=true
            }
        }
        if(failed) {
            StartupRecoveryScreen("Startup could not finish · ${launchStage.description}") { openSettings=it; ready=false; failed=false; attempt++ }
        } else if(ready) {
            MaterialTheme(typography=(if(isTelevision(this)) Theme.tvTypography() else Typography()).withTypeface(Theme.typeface),colorScheme = darkColorScheme(primary=blue, onPrimary=navy, secondary=Theme.accent, onSecondary=navy, secondaryContainer=if(Theme.midnight) Theme.midnightSelection else Theme.accent.copy(alpha=0.35f), onSecondaryContainer=Color.White, background=Theme.base, onBackground=Color.White, surface=Theme.panel, onSurface=Color.White, surfaceVariant=Theme.panel.copy(alpha=1f), onSurfaceVariant=Color(0xFFB8C7D6), outline=Color(0x66FFFFFF), outlineVariant=Color(0xFF2A3D55))) { Surface(modifier=Modifier.fillMaxSize(), color=Theme.base, contentColor=Color.White) {
                App(startupMs,openSettings)
                LaunchedEffect(resumedAt) {
                    if(resumedAt>0) withFrameNanos { HomeDiagnostics.resumed(resumedAt) }
                }
                LaunchedEffect(Unit) {
                    withFrameNanos { }
                    recovery.stage("Home frame · loading catalogue")
                    HomeDiagnostics.monitorStartup(recovery)
                }
            } }
        }
        val stage=if(!proceed) LaunchStage.Update else launchStage
        if(overlay && cinematic) Cinema(quotes,stage)
        else if(!failed && (!ready || overlay)) {
            MaterialTheme(colorScheme=darkColorScheme(primary=Theme.accent,background=Theme.base,onBackground=Color.White)) {
                Box(Modifier.fillMaxSize().glassBackdrop(),contentAlignment=Alignment.Center) {
                    Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)) {
                        androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.logo_mark),contentDescription="ThirksIPTV",modifier=Modifier.size(76.dp))
                        Text("ThirksIPTV",style=MaterialTheme.typography.headlineSmall,color=Color.White,fontWeight=FontWeight.SemiBold)
                        StartupProgress(stage)
                    }
                }
            }
        }
    }
}
@Composable private fun PlayerVpnShield() {
    val vpn=VpnGuard.indicator
    if(vpn==VpnGuard.Indicator.Connected) {
        Icon(Icons.Filled.VerifiedUser,contentDescription=vpn.description,tint=vpn.tint,
            modifier=Modifier.padding(end=4.dp).size(19.dp))
    }
}

@Composable private fun AvBadgeRow(badges:List<String>,compact:Boolean=false) {
    if(badges.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical=if(compact) 0.dp else 4.dp),horizontalArrangement=Arrangement.spacedBy(if(compact) 4.dp else 6.dp)) {
        badges.forEach { badge -> Text(badge,color=Color.White,style=if(compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,modifier=Modifier.glass(RoundedCornerShape(6.dp),tint=Color(0x66121B27)).padding(horizontal=if(compact) 5.dp else 9.dp,vertical=if(compact) 1.dp else 4.dp)) }
    }
}
/** Low-height command surface for ten-foot navigation. */
@Composable fun TvCommand(onClick:()->Unit,modifier:Modifier=Modifier,enabled:Boolean=true,content:@Composable RowScope.()->Unit) {
    if (isTelevision(LocalContext.current)) {
        CompactTvControl(onClick, modifier, enabled = enabled, content = content)
        return
    }
    var focused by remember{mutableStateOf(false)}
    Row(modifier.sizeIn(minWidth=48.dp,minHeight=48.dp).onFocusChanged{focused=it.isFocused}.glass(RoundedCornerShape(10.dp),focused,tint=if(focused) Theme.accent.copy(alpha=0.12f) else Theme.panel.copy(alpha=0.45f)).clickable(enabled=enabled,onClick=onClick).padding(horizontal=10.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically) {
        ProvideTextStyle(MaterialTheme.typography.labelLarge) { content(this@Row) }
    }
}
@Composable fun Tile(label: String, action: () -> Unit) {
    if (isTelevision(LocalContext.current)) {
        PaneItem(selected = false, onClick = action, modifier = Modifier.heightIn(min = CompactTvLayout.controlHeight)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
        }
        return
    }
    var focus by remember { mutableStateOf(false) }
    Surface(color=if(focus) Color.White else panel, shape=RoundedCornerShape(16.dp), border=BorderStroke(if(focus) 4.dp else 1.dp, if(focus) blue else Color(0x33FFFFFF)), modifier=Modifier.fillMaxWidth().padding(vertical=3.dp).onFocusChanged { focus=it.isFocused }.clickable(onClick=action)) { Text(label, Modifier.padding(14.dp), color=if(focus) Color.Black else Color.White) }
}
private val cardSuffix=Regex("""\s*\((?:19|20)\d{2}\)\s*$""")
private val cardYear=Regex("""\(((?:19|20)\d{2})\)\s*$""")
private val cardQuality=Regex("""(?i)^\s*(4K|8K|UHD|FHD|HD|SD|1080P|2160P)\b""")
private val episodePrefix=Regex("""(?i)^S\d+E\d+\s*""")
private val vodPrefix=Regex("""(?i)^\s*(?:(?:4K|8K|UHD|FHD|HD|SD|1080P|720P|2160P)(?:-[A-Z0-9]+)?|EN|ENG|UK|US|GB|FR|FRE|DE|GER|IT|ITA|ES|SPA|PT|POR|NL|AR|HI|MULTI|VIP|VOD)\s*[-:|]\s*""")
fun cleanPosterTitle(name: String): String {
    var title=name.trim()
    repeat(5) { title=title.replace(vodPrefix,"").trim() }
    return title.replace(cardSuffix,"").trim().ifBlank { name }
}
@Composable fun MediaCard(c: Channel, poster: Boolean, onFocused: ((Channel)->Unit)?=null, home:Boolean=false, displayName:String?=null, modifier: Modifier = Modifier, compactCatalogue:Boolean=false, notInterested:(()->Unit)?=null, action: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val tv=isTelevision(LocalContext.current)
    val compact=tv && compactCatalogue && poster
    Column(modifier.fillMaxWidth().padding(if(compact) 2.dp else if(tv) 5.dp else 3.dp).onFocusChanged { focused=it.isFocused;if(focused) onFocused?.invoke(c) }
        .then(when {
            tv -> Modifier.compactTvFocus(focused, quiet = true, focusColor=if(compactCatalogue) Color(0xFFC2F3FF) else Theme.focusOutline)
            home -> {
                val shape = RoundedCornerShape(12.dp)
                Modifier.clip(shape).background(homeGlass)
                    .border(if (focused) 3.dp else 1.dp, if (focused) Color.White else Color(0x24FFFFFF), shape)
            }
            poster && !focused -> Modifier
            else -> Modifier.glass(RoundedCornerShape(12.dp), focused, Color.Transparent)
        }).then(if(home) Modifier.homeActions(c,notInterested=notInterested,open=action) else Modifier.clickable(onClick=action)).padding(if(compact) 3.dp else if (home && poster) 6.dp else if (poster) 4.dp else 10.dp)) {
        if(poster) {
            Box(Modifier.fillMaxWidth().aspectRatio(2f/3f).clip(RoundedCornerShape(10.dp)).background(navy), contentAlignment=Alignment.Center) {
                Text(c.name.take(2).uppercase(), color=muted, style=MaterialTheme.typography.headlineMedium)
                if (home) key(Library.id(c)) { HomeCardArtwork(c.logo, Modifier.fillMaxSize(), ContentScale.Fit) }
                else if (c.logo.startsWith("https://") || c.logo.startsWith("http://")) {
                    AsyncImage(model = c.logo, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                }
            }
        } else {
            ChannelLogo(c,Modifier.fillMaxWidth().height(48.dp))
        }
        Text(displayName ?: if(poster) cleanPosterTitle(c.name) else LiveIdentity.displayName(c), color=Color.White, fontWeight=FontWeight.SemiBold, maxLines=2, minLines=if(compact) 2 else 1, overflow=TextOverflow.Ellipsis, style=if(compact) MaterialTheme.typography.labelLarge else LocalTextStyle.current, modifier=Modifier.padding(top=if(compact) 3.dp else 6.dp))
        val year = c.releaseYear?.takeIf { it.length==4 } ?: cardYear.find(c.name)?.groupValues?.get(1).orEmpty()
        val quality = if(c.type=="movie") remember(c,MovieQuality.revision){ MovieQuality.summary(c) } else cardQuality.find(c.name)?.value?.uppercase().orEmpty()
        val detail = if(poster) listOf(year,quality,c.rating.takeIf { it.isNotBlank() && it!="0" && it!="0.0" }?.let { "★ $it" }.orEmpty()).filter { it.isNotBlank() }.joinToString(" · ") else c.group.ifBlank { c.type.uppercase() }
        if(detail.isNotBlank()) Text(detail, color=muted, maxLines=if(compact) 2 else 1, overflow=TextOverflow.Ellipsis, style=MaterialTheme.typography.labelSmall)
    }
}
internal fun navLabel(tab:String)=if(tab=="Series") "TV shows" else tab
internal fun navIcon(tab: String): ImageVector = when(tab) {
    "Search" -> Icons.Filled.Search
    "Streaming Hub" -> Icons.Filled.LiveTv
    "My Library" -> Icons.Filled.VideoLibrary
    "Home" -> Icons.Filled.Home
    "Live TV" -> Icons.Filled.LiveTv
    "Sports Centre" -> Icons.Filled.SportsSoccer
    "Movies" -> Icons.Filled.Movie
    "Series" -> Icons.Filled.VideoLibrary
    "Recordings" -> Icons.Filled.FiberManualRecord
    "Add-ons" -> Icons.Filled.Extension
    else -> Icons.Filled.Settings
}
@Composable private fun NavGlyph(tab: String, tint: Color) {
    if(tab in servicesByName) ServiceGlyph(servicesByName.getValue(tab))
    else if(tab=="Sports Centre") Icon(androidx.compose.ui.res.painterResource(R.drawable.sports_glass_ball),contentDescription="Sports",tint=Color.Unspecified,modifier=Modifier.size(26.dp))
    else Icon(navIcon(tab),contentDescription=navLabel(tab),tint=tint)
}
@Composable private fun NavRail(tabs: List<String>, tab: String, select: (String)->Unit, close:()->Unit) {
    var entered by remember { mutableStateOf(false) }
    var interaction by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { entered=true }
    LaunchedEffect(interaction,Theme.autoHideMenu) { if(Theme.autoHideMenu) { delay(8000);close() } }
    val slide by animateFloatAsState(if(entered) 1f else 0f,animationSpec=tween(220),label="navigationSlide")
    Column(Modifier.width(192.dp).fillMaxHeight().onPreviewKeyEvent { e->if(e.type==KeyEventType.KeyDown) interaction++;false }.graphicsLayer { translationX=-(1f-slide)*size.width*0.35f;alpha=slide }.glass(RoundedCornerShape(20.dp),tint=Theme.panel.copy(alpha=0.98f)).verticalScroll(rememberScrollState()).padding(9.dp),verticalArrangement=Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) { androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.logo_mark),contentDescription=null,modifier=Modifier.size(24.dp));Spacer(Modifier.width(6.dp));Text("ThirksIPTV",color=Color.White,fontWeight=FontWeight.SemiBold,style=MaterialTheme.typography.titleSmall) }
        TvCommand(onClick=close,modifier=Modifier.fillMaxWidth()) { Text("‹ Close menu") }
        Spacer(Modifier.height(4.dp))
        tabs.forEach { t ->
            var focused by remember(t) { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth().padding(vertical=2.dp).onFocusChanged { focused=it.isFocused }.compactTvFocus(focused, selected = tab == t, quiet = true).clickable { select(t); close() }.padding(horizontal=8.dp,vertical=5.dp), verticalAlignment=Alignment.CenterVertically) {
                NavGlyph(t,if(tab==t || focused) blue else muted)
                Spacer(Modifier.width(8.dp)); Text(navLabel(t), color=if(tab==t || focused) Color.White else muted, maxLines=1,overflow=TextOverflow.Ellipsis)
            }
        }
    }
}
@Composable fun App(startupMs:Long=0L,openSettings:Boolean=false) {
    remember { AppSession(openSettings) }.Content(startupMs)
}

// Build 585001 generated an invalid DEX register at the probe flag / Home
// comparison in App. Keep unkeyed session state behind a single receiver.
// Player-, tab- and source-keyed remembers must retain their shorter lifetimes.
internal class AppSession(openSettings:Boolean) {
    var groupType by mutableStateOf("live")
    var groupQuery by mutableStateOf("")
    var groupReturn by mutableStateOf("Settings")
    var streamInfo by mutableStateOf("")
    var audioFormats by mutableStateOf(emptyList<String>())
    var avBadges by mutableStateOf<List<String>>(emptyList())
    var category by mutableStateOf<String?>(null)
    var more by mutableStateOf(false)
    var focusPlayback by mutableStateOf<FocusPlaybackConfig?>(null)
    var openSportsMyTeams by mutableStateOf(false)
    var homeGuideVisible by mutableStateOf(false)
    var tab by mutableStateOf(if(openSettings) "Settings" else "Home")
    var tick by mutableStateOf(0)
    var status by mutableStateOf("")
    var busy by mutableStateOf(false)
    var homeMatch by mutableStateOf<SportEvent?>(null)
    var playing by mutableStateOf<Channel?>(null)
    var suggestedAspect by mutableStateOf<AspectMode?>(null)
    var aspectSuggestionDismissed by mutableStateOf(false)
    var fourThreeVideo by mutableStateOf(false)
    var introDbGeneration by mutableIntStateOf(0)
    var completedBySkip by mutableStateOf(false)
    var sleepDeadline by mutableLongStateOf(0L)
    var sleepAtEnd by mutableStateOf(false)
    var outputSession by mutableIntStateOf(0)
    var stereoPcmOutput by mutableStateOf(false)
    val activeAspect get() = suggestedAspect ?: PlayerOptions.aspect
    var full by mutableStateOf(false)
    var resumedFrom by mutableStateOf(0L)
    var episodes by mutableStateOf<List<Channel>?>(null)
    var query by mutableStateOf("")
    var requestDiagnostic by mutableStateOf("")
    var standardBuffer by mutableStateOf(true)
    var fallbackReason by mutableStateOf<String?>(null)
    var allowRecovery by mutableStateOf(true)
    var engine by mutableStateOf("exo")
    var preferredEngine by mutableStateOf("exo")
    var playbackError by mutableStateOf("")
    var playbackForbidden by mutableStateOf(false)
    var lastPlaybackDiagnostic by mutableStateOf("Not tested this session")
    var connectionReport by mutableStateOf("")
    var providerReport by mutableStateOf("")
    var providerCheckId by mutableStateOf(0)
    var timedOut by mutableStateOf(false)
    var locations by mutableStateOf(false)
    var directAllowed by mutableStateOf(false)
    var episodeContext by mutableStateOf<EpisodePlaybackContext?>(null)
    var successfulAddon by mutableStateOf<Channel?>(null)
    var onSuccessfulSource by mutableStateOf<(() -> Unit)?>(null)
    var changeStream by mutableStateOf(false)
    var transitionCancelled by mutableStateOf(false)
    var rollback by mutableStateOf<Triple<Channel,Long,EpisodePlaybackContext?>?>(null)
    var switchAudio by mutableStateOf<String?>(null)
    var switchText by mutableStateOf<String?>(null)
    var localCaption by mutableStateOf<LocalCaption?>(null)
    var selectExternalCaption by mutableStateOf(false)
    var barCheck by mutableStateOf("")
    var focusDrain by mutableStateOf(false)
    var autoRetries by mutableStateOf(0)
    var recoveryNotice by mutableStateOf("")
    var connectionRevision by mutableIntStateOf(0)
    var playbackConnectionReport by mutableStateOf("")
    var liveGrp by mutableStateOf<String?>(null)
    var liveChan by mutableStateOf<Channel?>(null)
    var playerChannels by mutableStateOf(false)
    var returnHomeFromCatalogue by mutableStateOf(false)
    var movieDetails by mutableStateOf<Channel?>(null)
    var resumeEpisode by mutableStateOf<Channel?>(null)
    var homeDetailOrigin by mutableStateOf(false)
    var addonOrigin by mutableStateOf<Channel?>(null)
    var stremioOpen by mutableStateOf<Channel?>(null)
    var closeAppPrompt by mutableStateOf(false)
    var trailerKey by mutableStateOf<Pair<String,String>?>(null)
    var openItem by mutableStateOf<Channel?>(null)
    var liveRecent by mutableStateOf(true)
    var focusSetup by mutableStateOf(false)
    var focusWatch by mutableStateOf<Pair<SportEvent, Boolean>?>(null)
    var focusLink by mutableStateOf<SportEvent?>(null)
    var focusMainAttempt by mutableStateOf<Pair<SportEvent, Channel>?>(null)
    var focusError by mutableStateOf(false)
    var liveMenu by mutableStateOf<LiveChannelMenu?>(null)
    var guideTarget by mutableStateOf<String?>(null)
    var liveReturnFocus by mutableStateOf<String?>(null)
    var mergeQuery by mutableStateOf("")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun AppSession.Content(startupMs:Long) {
    AlertMonitor()
    val ctx=LocalContext.current; val scope=rememberCoroutineScope()
    var enhancement by remember { mutableStateOf(AudioEnhancement.load(ctx)) }
    var nightOverride by remember { mutableStateOf<NightOverride?>(null) }
    var enhancementStatus by remember { mutableStateOf("Off") }
    var audioEffectDialog by remember { mutableStateOf(false) }
    var sonosDialog by remember { mutableStateOf(false) }
    var sonosLink by remember { mutableStateOf(SonosNight.load(ctx)) }
    var sonosStatus by remember { mutableStateOf("") }
    val sonosForeground = sonosLink != null && MovieProbe.foreground.value
    var sleepDialog by remember { mutableStateOf(false) }
    val effectController = remember { SessionEnhancements() }
    val wallTime = rememberNightTime(enhancement, playing != null || audioEffectDialog || sonosForeground)
    val nightOn = when (enhancement.night) {
        NightMode.Off -> false
        NightMode.On -> true
        NightMode.Scheduled -> nightOverride?.takeIf { wallTime.first < it.until }?.active ?: wallTime.second.active
    }
    LaunchedEffect(sonosLink, sonosForeground, nightOn) {
        val linked = sonosLink
        if (linked != null && sonosForeground) {
            sonosStatus = "Checking Night Sound"
            val applied = SonosNight.apply(ctx, linked, nightOn)
            sonosStatus = if (applied.getOrDefault(false)) "Night Sound " + if (nightOn) "on" else "off"
                else SonosNight.failure(applied.exceptionOrNull())
        } else sonosStatus = ""
    }
    LaunchedEffect(wallTime) {
        nightOverride = nightOverride?.takeIf { wallTime.first < it.until }?.copy(until = wallTime.second.transition)
    }
    fun changeEnhancement(value: AudioEnhancement) {
        if (enhancement.night != value.night || enhancement.start != value.start || enhancement.end != value.end)
            nightOverride = null
        enhancement = value
        value.save(ctx)
    }

    remember(ctx){PlayerOptions.init(ctx)}
    val liveQuality = remember(CloudSync.applied) { LiveQuality(ctx,usePublishedIndex=true) }
    val footballFocus = remember { FootballFocusSession(ctx) }
    val focusLinks=remember(ctx){FocusChannelLinks(ctx)}
    val homeNavigation = remember { HomeNavigation() }
    val prefs=remember { ctx.getSharedPreferences("favourites",0) }; val fav=remember(CloudSync.applied) { prefs.getStringSet("names",emptySet()).orEmpty().toSet() }
    val startup=rememberHomeStartup { tick++ }
    val sourceRows=Store.state.channels
    val liveVisible=remember(tick,HomeInputKey(sourceRows)){Store.visible("live")}
    val liveIndex by produceState(LiveChannelIndex.Empty,startup.loadingCatalogue,liveQuality,HomeInputKey(sourceRows),
        HomeInputKey(liveVisible),fav,liveQuality.mergeRevision,liveQuality.favouriteRevision,Library.historyRevision.intValue) {
        val started=android.os.SystemClock.elapsedRealtime()
        if(startup.loadingCatalogue) return@produceState
        val activity=ctx as? MainActivity
        if(activity?.homeReady==false) activity.launchStage=LaunchStage.Channels
        val worker=LiveQuality(ctx)
        val qualityVersion=liveQuality.qualityRevision
        worker.adopt(liveQuality)
        val next=try {
            WorkloadCoordinator.interactive {
                withContext(Dispatchers.Default) {
                    val buildStart=android.os.SystemClock.elapsedRealtime()
                    val result=worker.build(liveVisible,fav,sourceRows) { progress ->
                        if(isActive) activity?.liveProgress?.value=progress
                    }
                    HomeDiagnostics.marker("live_build_ms",android.os.SystemClock.elapsedRealtime()-buildStart)
                    result
                }
            }
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) {
            CrashDiagnostics.record("Live index",e)
            (ctx as? MainActivity)?.indexReady=true
            return@produceState
        }
        if(sourceRows===Store.state.channels && liveVisible===Store.visible("live")) {
            liveQuality.adopt(worker,qualityVersion==liveQuality.qualityRevision)
            liveQuality.publishBroadcasters()
            value=next
            (ctx as? MainActivity)?.indexReady=true
            HomeDiagnostics.marker("live_index_ms",android.os.SystemClock.elapsedRealtime()-started)
        }
    }
    val legacyFavouriteKeys=liveIndex.legacy
    LaunchedEffect(playing!=null) { CloudSync.playback(playing!=null) }
    var showAllQuality by remember(tab) { mutableStateOf(false) }
    val qualityRules = MovieQuality.rules
    val visibleMovies=remember(tick) { Store.visible("movie") }
    val visibleSeries=remember(tick) { Store.visible("series") }
    val movieCatalogue by produceState(emptyList<Channel>(), tick, qualityRules, MovieQuality.revision, showAllQuality) {
        val source=visibleMovies
        value=if(showAllQuality) source else withContext(Dispatchers.Default) { MovieQuality.filter(source,qualityRules) }
    }
    val cachePrefs=remember { ctx.getSharedPreferences("video_cache",0) }
    var cacheEnabled by remember { mutableStateOf(cachePrefs.getBoolean("enabled",false)) }
    val http = remember { DefaultHttpDataSource.Factory().setConnectTimeoutMs(8000).setReadTimeoutMs(20000).setAllowCrossProtocolRedirects(true) }
    var networkClient by remember { mutableStateOf(cachePrefs.getString("network_client","standard") ?: "standard") }
    val redirectTrace = remember { java.util.concurrent.ConcurrentLinkedQueue<String>() }
    val okClient = remember {
        okhttp3.OkHttpClient.Builder().connectTimeout(8,java.util.concurrent.TimeUnit.SECONDS).readTimeout(20,java.util.concurrent.TimeUnit.SECONDS)
            .addNetworkInterceptor { chain ->
                val response = chain.proceed(chain.request())
                redirectTrace.add("HTTP " + response.code + " (" + chain.request().url.scheme + ")")
                while(redirectTrace.size > 12) redirectTrace.poll()
                response
            }.build()
    }
    var streamAgent by remember { mutableStateOf(cachePrefs.getString("stream_agent","") ?: "") }
    var liveFormat by remember { mutableStateOf(if(cachePrefs.getBoolean("exo_only_migrated",false)) cachePrefs.getString("live_format","m3u8") ?: "m3u8" else "m3u8") }
    LaunchedEffect(Unit) { if(!cachePrefs.getBoolean("hls_default_migrated",false)) cachePrefs.edit().putString("live_format","m3u8").putBoolean("hls_default_migrated",true).apply() }
    val playerMigrated = cachePrefs.getBoolean("exo_only_migrated", false)
    var textureMode by remember { mutableStateOf(playerMigrated && cachePrefs.getBoolean("texture", false)) }
    LaunchedEffect(Unit) {
        if (!playerMigrated) cachePrefs.edit().putString("live_engine", "exo")
            .putBoolean("texture", false).putBoolean("standard_buffer", true)
            .putString("live_format", "m3u8").putBoolean("exo_only_migrated", true).apply()
    }
    var audioLanguage by remember { mutableStateOf(cachePrefs.getString("audio_language","en") ?: "en") }
    var audioFormat by remember { mutableStateOf(cachePrefs.getString("preferred_audio_format", "").orEmpty()) }
    var subtitlePreference by remember { mutableStateOf(cachePrefs.getString("preferred_caption_language", "").orEmpty()) }
    var showExternalCaptions by remember(playing, engine) { mutableStateOf(false) }
    var subtitleNotice by remember(playing) { mutableStateOf("") }

    val fireTv=remember(ctx) { ctx.packageManager.hasSystemFeature("amazon.hardware.fire_tv") || android.os.Build.MODEL.startsWith("AFT",true) }
    var silentTest by remember { mutableStateOf(cachePrefs.getBoolean("silent_test",false)) }
    var pendingBufferChange by remember { mutableStateOf<BufferChange?>(null) }
    val player=remember(standardBuffer) {
        val load = if (standardBuffer) DefaultLoadControl.Builder().build() else PlayerMemory.loadControl(ctx)
        ExoPlayer.Builder(ctx, androidx.media3.exoplayer.DefaultRenderersFactory(ctx).setEnableDecoderFallback(true)).setMediaSourceFactory(DefaultMediaSourceFactory(ctx).setDataSourceFactory(http)).setLoadControl(load).build()
    }
    var audioFallback by remember { mutableStateOf(cachePrefs.getBoolean("native_audio_fallback",true)) }
    // Audio recovery starts on SurfaceView but can still be compared with TextureView.
    var recoveryTexture by remember(fallbackReason) { mutableStateOf<Boolean?>(null) }
    val useTexture=if(fallbackReason==null) focusPlayback?.texture ?: textureMode else recoveryTexture ?: false
    // Fire TV workaround: hand the running decoder to SurfaceView after its first frame.
    var surfaceGeneration by remember(player) { mutableIntStateOf(0) }
    var pendingPrepare by remember(player) { mutableStateOf<(() -> Unit)?>(null) }
    var startingOnTexture by remember(player) { mutableStateOf(false) }
    val renderTexture = useTexture || startingOnTexture
    fun changeSurface(texture:Boolean) {
        startingOnTexture = false
        if(fallbackReason!=null) recoveryTexture=texture
        focusPlayback = focusPlayback?.copy(texture = texture)
        textureMode=texture
        cachePrefs.edit().putBoolean("texture",texture).apply()
    }
    fun newPlayerView(context: android.content.Context): PlayerView =
        if (renderTexture) android.view.LayoutInflater.from(context).inflate(R.layout.player_texture,null) as PlayerView else PlayerView(context)
    val activeView = remember(player) { arrayOfNulls<PlayerView>(1) }
    fun attachView(view: PlayerView) {
        if (activeView[0] !== view || view.player !== player) {
            PlayerView.switchTargetView(player, activeView[0], view)
            activeView[0] = view
        }
    }
    fun detachView(view: PlayerView) {
        if (activeView[0] === view) activeView[0] = null
        view.player = null
    }
    val engineLabel = "ExoPlayer"
    val mediaHandoff = remember { MediaHandoff() }
    val native = remember { NativePlayback(ctx,mediaHandoff) }
    val nativeActive = engine=="native"
    val exoTransport = remember(player) { ExoTransport(player) }
    val transport:PlaybackTransport = if (nativeActive) native else exoTransport
    var providerHistory by remember { mutableStateOf(ProviderStatus.history(ctx)) }
    fun checkProvider(outcome: String, show: Boolean, account: Xtream? = Store.state.xtream) {
        if (account == null) { if(show) providerReport="No Xtream account configured"; return }
        val id = ++providerCheckId
        if(show) providerReport="Checking provider..."
        scope.launch {
            val result = withContext(Dispatchers.IO) { ProviderStatus.record(ctx,account,outcome) }
            providerHistory=ProviderStatus.history(ctx)
            if(show && id == providerCheckId) providerReport=result
        }
    }
    var wantsPlay by remember { mutableStateOf(player.playWhenReady) }
    var playbackState by remember { mutableStateOf(player.playbackState) }
    fun eligible(c: Channel) = liveQuality.variants(c, Store.visible("live"))
    fun liveGuide(c: Channel): List<Prog> =
        eligible(c).firstNotNullOfOrNull { Epg.forChannel(it).takeIf(List<Prog>::isNotEmpty) } ?: Epg.forChannel(c)
    fun liveNow(c: Channel, time: Long = System.currentTimeMillis()) =
        liveGuide(c).firstOrNull { it.start <= time && time < it.stop }

    DisposableEffect(player) {
        val outputListener = object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onAudioSessionIdChanged(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, audioSessionId: Int) {
                outputSession = audioSessionId
            }
            override fun onAudioTrackInitialized(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                audioTrackConfig: androidx.media3.exoplayer.audio.AudioSink.AudioTrackConfig) {
                stereoPcmOutput = stereoEffectRoute(audioTrackConfig.encoding, audioTrackConfig.channelConfig,
                    audioTrackConfig.offload, audioTrackConfig.tunneling)
                outputSession = player.audioSessionId
            }
            override fun onAudioTrackReleased(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                audioTrackConfig: androidx.media3.exoplayer.audio.AudioSink.AudioTrackConfig) {
                stereoPcmOutput = false
                effectController.release()
            }
        }
        player.addAnalyticsListener(outputListener)
        val listener = object : Player.Listener {
            override fun onEvents(sender:Player,events:Player.Events) {
                if (events.contains(Player.EVENT_TRACKS_CHANGED) && selectExternalCaption && localCaption != null) {
                    val group = sender.currentTracks.groups.firstOrNull { candidate ->
                        candidate.type == androidx.media3.common.C.TRACK_TYPE_TEXT &&
                            (0 until candidate.length).any { candidate.getTrackFormat(it).id == EXTERNAL_CAPTION_ID }
                    }
                    if (group != null) {
                        val index = (0 until group.length).first { group.getTrackFormat(it).id == EXTERNAL_CAPTION_ID }
                        selectExternalCaption = false
                        sender.trackSelectionParameters = sender.trackSelectionParameters.buildUpon()
                            .setOverrideForType(androidx.media3.common.TrackSelectionOverride(group.mediaTrackGroup, index)).build()
                    }
                }
                if(events.containsAny(Player.EVENT_TRACKS_CHANGED,Player.EVENT_PLAYBACK_STATE_CHANGED,
                        Player.EVENT_VIDEO_SIZE_CHANGED,Player.EVENT_RENDERED_FIRST_FRAME,Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                    val size = sender.videoSize
                    fourThreeVideo = isFourThreeVideo(size.width, size.height, size.pixelWidthHeightRatio, size.unappliedRotationDegrees)
                    audioFormats=sender.currentTracks.groups.filter { it.type==androidx.media3.common.C.TRACK_TYPE_AUDIO }
                        .flatMap { group -> (0 until group.length).mapNotNull { group.getTrackFormat(it).sampleMimeType } }.distinct()
                    avBadges=if(player.playbackState==Player.STATE_READY) StreamStats.badges(player) else emptyList()
                }
            }
            override fun onRenderedFirstFrame() {
                liveQuality.rendered()
                if (startingOnTexture && pendingPrepare == null &&
                    activeView[0]?.videoSurfaceView is android.view.TextureView) {
                    startingOnTexture = false
                }
            }
            override fun onPlayWhenReadyChanged(playWhenReady:Boolean,reason:Int) { if (!(engine=="native")) wantsPlay=playWhenReady }
            override fun onPlaybackStateChanged(state: Int) { if(engine=="native") return; playbackState = state; if (state == Player.STATE_READY) { CrashDiagnostics.mediaStage="ExoPlayer ready"; lastPlaybackDiagnostic = "Player ready" } }
            override fun onPlayerError(error: PlaybackException) {
                if(engine=="native") return
                liveQuality.finish(failed = true)
                val http = generateSequence<Throwable>(error) { it.cause }.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
                lastPlaybackDiagnostic = error.errorCodeName + (http?.let { " (HTTP ${it.responseCode})" } ?: "")
                val headers = http?.headerFields?.keys?.filterNotNull()?.map { it.lowercase() }?.filter { it in listOf("location","server","via","content-type","www-authenticate") }?.joinToString(", ").orEmpty()
                val trace = redirectTrace.joinToString(" > ")
                val details = requestDiagnostic + " | Headers: " + headers.ifBlank { "none" } + " | Trace: " + trace.ifBlank { "not available" }
                requestDiagnostic = details
                if(http?.responseCode in listOf(404,410)) playing?.takeIf { it.type=="addon" }?.let {
                    SourceQuality.markUnavailable(it,true)
                }
                playbackForbidden = http?.responseCode == 403
                playbackError = when (http?.responseCode) {
                    403 -> "The server refused this stream (HTTP 403)."
                    404 -> "$lastPlaybackDiagnostic — Stream unavailable. Refresh the catalogue."
                    401 -> "$lastPlaybackDiagnostic — Provider authentication required."
                    511 -> "$lastPlaybackDiagnostic — Network authentication required. Check VPN and provider access."
                    else -> lastPlaybackDiagnostic
                }
            }
        }
        player.addListener(listener)
        onDispose { player.removeAnalyticsListener(outputListener); effectController.release(); player.removeListener(listener) }
    }
    LaunchedEffect(player, playing, playbackState, playbackError) {
        timedOut = false
        if (playing != null && playbackState == Player.STATE_BUFFERING && playbackError.isEmpty()) { delay(30000); timedOut = true }
    }
    class VpnWait(val channel: Channel, val position: Long?, val autoplay:Boolean,
                  val location:String?=null, val lost:Boolean=false)
    var vpnWait by remember { mutableStateOf<VpnWait?>(null) }

    val sourceAudioMime = player.audioFormat?.sampleMimeType
    val enhancementSession = if (stereoPcmOutput && !nativeActive && playing != null &&
        playbackError.isBlank() && vpnWait == null && sourceAudioMime in safeStereoEffectSources) outputSession else 0
    LaunchedEffect(enhancementSession, enhancement.voice, enhancement.strength, nightOn, sonosLink) {
        enhancementStatus = effectController.update(enhancementSession, enhancement.voice,
            if (nightOn && sonosLink == null) enhancement.strength else AudioStrength.Off)
    }

    fun holdForVpn(wait:VpnWait) {
        introDbGeneration++
        mediaHandoff.retire(focusDrain)
        pendingPrepare = null
        startingOnTexture = false
        liveQuality.finish()
        SharedHttp.cancelPlayback(okClient)
        native.stop()
        player.stop()
        player.clearMediaItems()
        playbackState=Player.STATE_IDLE
        playbackForbidden=false
        playbackError="Waiting for VPN"
        vpnWait=wait
    }
    fun retryPlayback(position: Long? = null, autoplay:Boolean=true) {
        val c = playing ?: return
        if(vpnWait!=null) return
        introDbGeneration++
        stereoPcmOutput = false
        effectController.release()
        completedBySkip = false
        val mode=VpnGuard.playback(c)
        val needsVpn=protectionNeeded(mode,directAllowed)
        if(needsVpn && !VpnGuard.ready()) {
            holdForVpn(VpnWait(c,position,autoplay))
            return
        }
        SharedHttp.cancelPlayback(okClient)
        playbackForbidden = false
        playbackError = ""; timedOut = false; providerReport=""; providerCheckId++
        pendingPrepare = null
        val url = try { StreamUrl.resolve(c, Store.state.xtream, focusPlayback?.format ?: liveFormat) } catch (_: Exception) {
            playbackError = "Invalid stream address. Refresh the catalogue and retry."; return
        }
        val ticket = mediaHandoff.retire(focusDrain)
        startingOnTexture = false
        native.stop()
        player.stop()
        player.clearMediaItems()

        fun blocked():Boolean {
            if(!mediaHandoff.current(ticket) || playing!=c || vpnWait!=null) return true
            if(!protectionNeeded(VpnGuard.playback(c),directAllowed) || VpnGuard.ready()) return false
            holdForVpn(VpnWait(c,position,autoplay))
            return true
        }
        fun prepare() {
            if(blocked()) return
            try {
                StreamStats.reset()
                liveQuality.start(c)
                val start = if (c.type=="live") 0L else position ?: Library.resumeFrom(c)
                resumedFrom=start
                if(engine=="native") {
                    requestDiagnostic="Android Native | ${c.type}"; playbackState=Player.STATE_BUFFERING; wantsPlay=autoplay
                    val onState:(Int,Boolean)->Unit={ state,active -> playbackState=state; wantsPlay=active }
                    val onError:(String)->Unit={ message -> liveQuality.finish(failed = true); playbackError=message; lastPlaybackDiagnostic=message }
                    native.open(url,streamAgent,silentTest,switchAudio ?: audioLanguage,start,autoplay,onState,onError,
                        switchText ?: subtitlePreference, if (switchAudio == null) audioFormat else "")
                    return
                }
                redirectTrace.clear()
                http.setUserAgent(streamAgent.trim().ifBlank { null })
                requestDiagnostic = "Format: " + (if(url.substringBefore('?').endsWith(".m3u8",true)) "HLS" else if(url.substringBefore('?').endsWith(".ts",true)) "MPEG-TS" else "Auto/other") + " | User-Agent: " + if(streamAgent.isBlank()) "Default" else "Custom"
                requestDiagnostic += " | Client: $networkClient"
                val upstream: androidx.media3.datasource.DataSource.Factory = if(networkClient=="okhttp") androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(okClient).setUserAgent(streamAgent.trim().ifBlank { null }) else http
                val item = MediaItem.Builder().setUri(url).apply {
                    localCaption?.let { caption ->
                        setSubtitleConfigurations(listOf(MediaItem.SubtitleConfiguration.Builder(android.net.Uri.fromFile(caption.file))
                            .setId(EXTERNAL_CAPTION_ID).setMimeType(caption.mime).setLanguage(caption.language.ifBlank { null })
                            .setSelectionFlags(androidx.media3.common.C.SELECTION_FLAG_DEFAULT).build()))
                    }
                }.build()
                val mediaFactory = mediaHandoff.track(if(cacheEnabled && c.type!="live") PlayerMemory.cachedFactory(ctx,upstream) else upstream, ticket) {
                    !protectionNeeded(VpnGuard.playback(c),directAllowed) || VpnGuard.ready()
                }
                val sourceFactory = DefaultMediaSourceFactory(ctx).setDataSourceFactory(
                    if (localCaption == null) mediaFactory else androidx.media3.datasource.DefaultDataSource.Factory(ctx, mediaFactory)
                )
                val text = switchText ?: subtitlePreference
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setPreferredAudioLanguage((switchAudio ?: audioLanguage).ifBlank { null })
                    .setPreferredAudioMimeTypes(*(if (switchAudio == null && audioFormat.isNotBlank()) arrayOf(audioFormat) else emptyArray()))
                    .setPreferredTextLanguage(text.takeIf { it.isNotBlank() && it != AUTO_TEXT })
                    .clearOverridesOfType(androidx.media3.common.C.TRACK_TYPE_TEXT)
                    .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_TEXT, text.isBlank())
                    .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_AUDIO,silentTest).build()
                player.setMediaSource(sourceFactory.createMediaSource(item), start)
                player.playWhenReady = autoplay
                startingOnTexture = fireTv && !(focusPlayback?.texture ?: textureMode)
                if (startingOnTexture) {
                    surfaceGeneration++
                    pendingPrepare = {
                        if(!blocked()) player.prepare()
                    }
                } else player.prepare()
            } catch (e: Exception) { CrashDiagnostics.record("Playback setup", e); liveQuality.finish(failed = true); playbackError = "Playback setup failed (${e.javaClass.simpleName})." }
        }
        if (!focusDrain && mediaHandoff.clear()) {
            prepare()
        } else {
            liveQuality.finish()
            playbackState = Player.STATE_BUFFERING
            wantsPlay = autoplay
            scope.launch {
                val released = mediaHandoff.awaitRelease(ticket)
                if (!mediaHandoff.current(ticket) || playing != c) return@launch
                when {
                    !released -> playbackError = "Previous stream did not close in time. Retry or choose another stream."
                    !canPrepareReplacement(released,needsVpn,!needsVpn || VpnGuard.ready()) -> holdForVpn(VpnWait(c, position, autoplay))
                    else -> {
                        focusDrain = false
                        prepare()
                    }
                }
            }
        }
    }
    val canChangeFormat=playing?.type=="live" && StreamUrl.canChangeFormat(playing,Store.state.xtream)
    fun changeFormat(format:String) {
        if(format==(focusPlayback?.format ?: liveFormat)) return
        focusPlayback = focusPlayback?.copy(format = format)
        liveFormat=format
        cachePrefs.edit().putString("live_format",format).apply()
        if(canChangeFormat) retryPlayback(autoplay=wantsPlay || timedOut || playbackError.isNotBlank())
    }
    fun cycleFormat() = changeFormat(when(focusPlayback?.format ?: liveFormat) { "m3u8" -> "ts"; "ts" -> "auto"; else -> "m3u8" })
    val surfaceLabel=if(nativeActive || !useTexture) "SurfaceView" else "TextureView"
    val bufferLabel=if(standardBuffer) "Standard Media3" else "Custom"
    val formatLabel=when(focusPlayback?.format ?: liveFormat) {"m3u8"->"HLS";"ts"->"MPEG-TS";else->"Original"}
    fun togglePlayback() = PlayerControls.togglePlay(transport)
    fun prepareOnOutput(view: PlayerView, generation: Int) {
        if (generation != surfaceGeneration || activeView[0] !== view || view.player !== player) return
        val prepare = pendingPrepare ?: return
        pendingPrepare = null
        try {
            prepare()
        } catch (e: Exception) {
            CrashDiagnostics.record("Playback setup", e)
            liveQuality.finish(failed = true)
            playbackError = "Playback setup failed (${e.javaClass.simpleName})."
        }
    }
    @Composable fun VideoSurface(mod:Modifier,controller:Boolean=false,aspect:Boolean=false) {
        Box(mod) {
        if(nativeActive) NativeVideo(native)
        else key(player, renderTexture, surfaceGeneration) {
            val generation = surfaceGeneration
            AndroidView(factory = { context ->
                newPlayerView(context).apply {
                    useController = controller
                    if (!controller) {
                        isFocusable = false
                        descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    }
                }
            }, modifier = Modifier.fillMaxSize(), update = {
                attachView(it)
                if (aspect) PlayerOptions.applyAspect(it, suggestedAspect ?: PlayerOptions.aspect)
                prepareOnOutput(it, generation)
            }, onRelease = { detachView(it) })
        }
        playing?.let { channel ->
            PlaybackClock(channel,transport,full,if(nativeActive) 1f else PlayerOptions.speed,
                Modifier.align(Alignment.TopEnd).padding(if(full && isTelevision(ctx)) 12.dp else if(full) 18.dp else 6.dp))
        }
        }
    }
    LaunchedEffect(playing?.url) { autoRetries = 0 }
    var showTracks by remember(playing,engine,full) { mutableStateOf(false) }
    if (showTracks) {
        if (nativeActive) NativeTrackPicker(native.tracks, select = { track ->
            native.select(track).also { selected ->
                if (selected && track?.audio == true) switchAudio = track.language
                else if (selected) switchText = track?.language ?: ""
            }
        }, useExo = {
            showTracks = false
            val position = transport.currentPosition
            engine = "exo"
            retryPlayback(position, wantsPlay)
        }, close = { showTracks = false })
        else TrackPicker(player, selectedText = { switchText = it; selectExternalCaption = false }, selectedAudio = { switchAudio = it.orEmpty() }) { showTracks = false }
    }
    val failedStreamUrl = player.currentMediaItem?.localConfiguration?.uri?.toString().orEmpty()
    val failedAccount = Store.state.xtream?.takeIf { playbackForbidden && StreamUrl.matchesAccount(failedStreamUrl, it) }
    LaunchedEffect(playbackForbidden, failedAccount, playing, connectionRevision) {
        playbackConnectionReport = ""
        val account = failedAccount ?: return@LaunchedEffect
        playbackConnectionReport = "Checking account connections…"
        val requiresVpn = playing?.let { VpnGuard.playback(it)!="Optional" } == true
        val network = if (requiresVpn) VpnGuard.verifiedNetwork() else null
        playbackConnectionReport = if (requiresVpn && network == null) {
            "Connect to a verified VPN, then refresh the account check."
        } else {
            withContext(Dispatchers.IO) { ProviderStatus.check(account, network) }
        }
    }
    @Composable fun PlaybackStatus() {
        if (playing != null) {
            if(nativeActive && native.muted) RemoteButton(onClick={
                silentTest=false
                cachePrefs.edit().putBoolean("silent_test",false).apply()
                native.unmute()
            }) { Text("Video-only diagnostic · Restore sound") }
            fallbackReason?.let { Text("$it · ExoPlayer for this title",color=muted,style=MaterialTheme.typography.labelSmall) }
            if(recoveryNotice.isNotBlank()) Text(recoveryNotice,color=muted)
            when {
                playbackError.isNotEmpty() -> Text(playbackError, color=Color(0xFFFF9999))
                timedOut -> Text("Still waiting for media after 30 seconds. Retry or check your connection.")
                playbackState == Player.STATE_BUFFERING -> Text("Connecting to stream...")
                playbackState == Player.STATE_IDLE -> Text("Player idle. Select Retry to reconnect.")
                playbackState == Player.STATE_ENDED -> Text("Playback ended.")
            }
            if (playbackForbidden && playbackConnectionReport.isNotBlank()) {
                Text(playbackConnectionReport, color = muted, style = MaterialTheme.typography.labelMedium)
            }
            if (playbackError.isNotEmpty() || timedOut || playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED || recoveryNotice.startsWith("Automatic recovery limit")) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DetailCommand({
                        autoRetries = 0
                        recoveryNotice = ""
                        retryPlayback(transport.currentPosition.takeIf { transport.duration > 0 })
                    }) { Text("Retry") }
                    if (failedAccount != null) {
                        DetailCommand({ connectionRevision++ }) { Text("Refresh connections") }
                    }
                }
            }
        }
    }
    var playerDiagnostics by remember(playing) { mutableStateOf(false) }
    var diagnostics by remember(playing) { mutableStateOf(false) }
    LaunchedEffect(player, playing, engine,playerDiagnostics,diagnostics) {
        streamInfo = ""
        var savedFormat=""
        while (playing != null) {
            if(playerDiagnostics || diagnostics || changeStream) {
            streamInfo = try { StreamStats.describe(player) } catch (e: Exception) { CrashDiagnostics.record("Stream statistics", e); "Stream statistics unavailable"; }
            fallbackReason?.let { reason ->
                val audio=player.currentTracks.groups.filter { it.type==androidx.media3.common.C.TRACK_TYPE_AUDIO }
                val formats=audio.flatMap { group -> (0 until group.length).map { i ->
                    val format=group.getTrackFormat(i)
                    (format.sampleMimeType ?: "unknown") + (if(group.isTrackSelected(i)) " (selected)" else if(!group.isTrackSupported(i)) " (unsupported)" else "")
                } }
                streamInfo="$reason · Media3 audio: "+formats.distinct().joinToString().ifEmpty { "none reported" }+" | "+streamInfo
            }
            val tracks=player.currentTracks.groups.filter{it.type==androidx.media3.common.C.TRACK_TYPE_VIDEO}
            if(player.playbackState==Player.STATE_READY && playing?.type=="live") streamInfo += if(tracks.isEmpty()) " | No video tracks detected" else " | Video: "+tracks.flatMap{g->(0 until g.length).map{i->val f=g.getTrackFormat(i); "${f.sampleMimeType ?: "unknown"} ${f.codecs.orEmpty()} ${f.width}x${f.height} supported=${g.isTrackSupported(i)} selected=${g.isTrackSelected(i)}"}}.joinToString("; ")
            }
            val title=playing
            val video=player.videoFormat
            if (title?.type == "live" && nativeActive) {
                val observed = native.observation()
                if (observed != null) liveQuality.rendered()
                liveQuality.sample(observed != null && wantsPlay && playbackState == Player.STATE_READY,
                    wantsPlay && playbackState == Player.STATE_BUFFERING, native.detectedHeight(),
                    observed?.description.orEmpty(), null)
            } else if (title?.type == "live") {
                val audio = audioFormats
                val details = avBadges + listOfNotNull(video?.height?.takeIf { it > 0 }?.let { "${video.width}×$it" },
                    video?.frameRate?.takeIf { it > 0 }?.let { "$it fps" },
                    video?.bitrate?.takeIf { it > 0 }?.let { "%.1f Mbps".format(it / 1e6) }) + audio
                liveQuality.sample(player.isPlaying, wantsPlay && playbackState == Player.STATE_BUFFERING,
                    video?.height ?: 0, details.takeIf { video != null && video.height > 0 && video.width > 0 }
                        ?.joinToString(" · ").orEmpty(), StreamStats.droppedFrames())
            }

            if(title!=null && !nativeActive && playbackState==Player.STATE_READY && title.type in listOf("movie","episode","addon") && video!=null && video.width>0 && video.height>0 && avBadges.isNotEmpty()) {
                val signature=avBadges.joinToString()
                if(signature!=savedFormat) {
                    MovieQuality.save(title,MovieQuality.lines(video.width,video.height),avBadges.drop(1),true)
                    val audioFormat=player.audioFormat
                    withContext(Dispatchers.IO) { SourceQuality.record(title,SourceQuality.measured(video,audioFormat,true)) }
                    savedFormat=signature
                }
            }
            delay(1000)
        }
    }
    val owner = ctx as? MainActivity
    fun resetLiveNav() { /* Keep browsing selection when returning from playback. */ }
    val nextForLibrary by produceState<Pair<EpisodePlaybackContext,EpisodeNumber?>?>(null,episodeContext) {
        value=null
        val session=episodeContext ?: return@produceState
        val current=session.target?.number ?: return@produceState
        if(session.shuffled!=null) return@produceState
        value=withContext(Dispatchers.Default) {
            val available=session.details?.availableEpisodes() ?: session.meta?.videos.orEmpty()
                .filter { releasedEpisode(it.released) }.map { EpisodeNumber(it.season,it.episode) }
            session to nextEpisodeNumber(current,available)
        }
    }
    fun introDbIdentity(item: Channel): IntroDbTitle? {
        val source = episodeContext
        val series = source?.details?.card ?: openItem?.takeIf { item.seriesId.isNotBlank() && it.seriesId == item.seriesId }
        return introDbTitle(item, source?.target, series, source?.meta)
    }
    fun savePosNow() {
        if (completedBySkip) return
        val c=playing ?: return
        if(c.type=="live" || c.type=="addon" && successfulAddon==null || transport.duration<=0) return
        try {
            Library.saveLibraryPosition(successfulAddon ?: c,
                if(playbackState==Player.STATE_ENDED) transport.duration else transport.currentPosition,
                transport.duration,episodeContext?.shuffled!=null,nextForLibrary?.takeIf { it.first===episodeContext }?.second,
                keepUntilEnd = libraryKind(c) == "movie" && introDbIdentity(c) != null)
        } catch(e:Exception) { CrashDiagnostics.record("Save playback position",e) }
    }
    val guidePosition=remember { GuidePosition() }
    val browserPosition=remember { GuidePosition() }
    val pickerPosition=remember { GuidePosition() }
    var pickerMode by remember { mutableStateOf("Groups") }
    var openBrowserGroups by remember { mutableStateOf(false) }
    fun openPlayerChannels(mode:String="Groups") {
        pickerMode=mode
        full = false
        playerChannels = true
        resetLiveNav()
    }
    fun stopPlayback() { localCaption?.file?.delete(); localCaption=null; selectExternalCaption=false; barCheck=""; sleepDeadline=0L; sleepAtEnd=false; stereoPcmOutput=false; effectController.release(); onSuccessfulSource=null;transitionCancelled=true;changeStream=false;rollback=null;playerChannels=false; mediaHandoff.retire(focusDrain); focusPlayback=null; startingOnTexture=false; pendingPrepare=null; liveQuality.finish(); vpnWait=null; locations=false; directAllowed=false; homeMatch=null; savePosNow(); successfulAddon=null; SharedHttp.cancelPlayback(okClient); native.stop(); player.stop(); player.clearMediaItems(); playing=null; completedBySkip=false; introDbGeneration++; suggestedAspect=null; aspectSuggestionDismissed=false; fourThreeVideo=false; episodeContext=null; engine=preferredEngine; fallbackReason=null; full=false; playbackForbidden=false; playbackError=""; timedOut=false; resetLiveNav() }
    val sleepStop by rememberUpdatedState(newValue = { stopPlayback() })
    LaunchedEffect(sleepDeadline) {
        val deadline = sleepDeadline
        if (deadline > 0) {
            delay((deadline - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0))
            if (sleepDeadline == deadline) sleepStop()
        }
    }
    val latestSave by rememberUpdatedState(newValue={ savePosNow() })
    LaunchedEffect(wantsPlay,playbackState) {
        if(!wantsPlay || playbackState==Player.STATE_ENDED) latestSave()
    }
    val latestStop by rememberUpdatedState(newValue = { stopPlayback() })
    DisposableEffect(player, owner) {
        StreamStats.attach(player)
        owner?.stopPlayback = { latestStop() }
        onDispose {
            latestSave()
            mediaHandoff.retire(focusDrain)
            liveQuality.finish()
            pendingPrepare = null
            owner?.stopPlayback=null
            activeView[0]?.let { detachView(it) }
            SharedHttp.cancelPlayback(okClient)
            StreamStats.detach(player)
            player.release()
        }
    }
    DisposableEffect(native) { onDispose { native.stop() } }
    if(pendingBufferChange!=null) LaunchedEffect(player) {
        val pending=pendingBufferChange ?: return@LaunchedEffect
        pendingBufferChange=null
        if(!nativeActive && playing==pending.channel) {
            player.trackSelectionParameters=pending.tracks
            player.playbackParameters=pending.speed
            retryPlayback(pending.position,pending.autoplay)
        }
    }
    DisposableEffect(playing, owner) {
        if (playing != null) owner?.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { owner?.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    LaunchedEffect(playing,playbackState,playbackError,vpnWait,engine) {
        val source=playing ?: return@LaunchedEffect
        if(playbackState!=Player.STATE_READY || playbackError.isNotEmpty() || vpnWait!=null) return@LaunchedEffect
        if(source.type!="addon" && onSuccessfulSource==null) return@LaunchedEffect
        do {
            while(!transport.isPlaying) delay(250)
            delay(1500)
        } while(!transport.isPlaying)
        if(source.type=="addon") {
            if(successfulAddon==null) {
                val confirmed=source.copy(playedAt=System.currentTimeMillis())
                successfulAddon=confirmed
                Library.addRecent(confirmed)
                SourceQuality.markUnavailable(source,false)
            }
            val languages=if(nativeActive) native.tracks.filter { it.audio }.map { it.language }
                else player.currentTracks.groups.filter { it.type==androidx.media3.common.C.TRACK_TYPE_AUDIO }
                    .flatMap { group -> (0 until group.length).map { group.getTrackFormat(it).language.orEmpty() } }
            SourceQuality.recordAudio(source,languages)
        }
        onSuccessfulSource?.invoke()
        onSuccessfulSource=null
    }

    fun play(requested: Channel, startOver:Boolean=false, position:Long?=null, exact:Boolean=false, focusConfig: FocusPlaybackConfig?=null, focusTransfer: Boolean=false, nextContext: EpisodePlaybackContext?=null, switching:Boolean=false) {
        val visible = if(requested.type=="live") Store.visible("live") else emptyList()
        val c = if(requested.type=="live" && !exact && liveQuality.containsUrl(visible,requested.url)) liveQuality.preferred(requested, eligible(requested)) else requested
        if (c.type == "live" && c.url.isNotBlank() && Library.showRecentLive(liveQuality.key(c))) tick++
        if(c.url.isBlank()) return
        if(c.type=="live" && playing?.let { liveQuality.sameSource(it,c) }==true &&
            playbackState in listOf(Player.STATE_READY,Player.STATE_BUFFERING) && playbackError.isEmpty()) { full=true;return }
        if(c.type!="live") playerChannels=false
        if (playing != c) {
            localCaption?.file?.delete()
            localCaption = null
            selectExternalCaption = false
            barCheck = ""
        }
        changeStream=false
        transitionCancelled=false
        if(!switching) {
            rollback=null
            switchAudio=null
            switchText=null
            PlayerOptions.setSpeed(player,1f)
        }
        homeMatch=null
        savePosNow()
        successfulAddon=null
        if (playing?.let { !sameLibraryItem(it, c, true) } == true) sleepAtEnd = false
        episodeContext=nextContext
        onSuccessfulSource=if(nextContext?.filters?.remember==true && nextContext.details!=null)
            ({rememberSource(ctx,nextContext.details.group,playbackKey(c))}) else null
        player.trackSelectionParameters=player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(androidx.media3.common.C.TRACK_TYPE_AUDIO).build()
        focusDrain=focusDrain || focusTransfer || switching || playing!=null
        focusPlayback=focusConfig
        if(!switching) engine=focusConfig?.engine ?: preferredEngine
        fallbackReason=null
        allowRecovery=true
        vpnWait=null
        directAllowed=false
        if (playing != c) {
            suggestedAspect = null
            aspectSuggestionDismissed = false
        }
        fourThreeVideo = false
        playing=c
        playbackState=Player.STATE_IDLE
        retryPlayback(position ?: if(startOver) 0L else null)
        if(c.type!="addon") Library.addRecent(c)
        if(c.type!="live") full=true
    }
    fun suspendStream(c:Channel,location:String?=null) {
        val pos=if(c.type=="live") 0L else transport.currentPosition.takeIf { it>0 } ?: resumedFrom
        savePosNow()
        directAllowed=false
        holdForVpn(VpnWait(c,pos,wantsPlay,location,lost=location==null))
    }
    val vpnMode=playing?.let { VpnGuard.playback(it) } ?: "Optional"
    LaunchedEffect(playing,vpnMode,vpnWait,player,directAllowed) {
        val channel=playing ?: return@LaunchedEffect
        if(vpnWait!=null || !protectionNeeded(vpnMode,directAllowed)) return@LaunchedEffect
        while(isActive && !completedBySkip) {
            if(!VpnGuard.ready()) {
                suspendStream(channel)
                break
            }
            delay(500)
        }
    }
    if(locations) PlayerLocations({locations=false}) { id ->
        locations=false
        playing?.let { c ->
            val previous=vpnWait
            if(previous==null) suspendStream(c,id)
            else holdForVpn(VpnWait(c,previous.position,previous.autoplay,id))
        }
    }
    vpnWait?.let { request ->
        var waiting by remember(request) { mutableStateOf(true) }
        val strict=vpnMode=="Require" || request.location!=null
        fun resumeStream(direct:Boolean) {
            if(playing!=request.channel || vpnWait!==request || (direct && VpnGuard.playback(request.channel)=="Require")) return
            vpnWait=null
            directAllowed=direct
            retryPlayback(request.position,request.autoplay)
        }
        LaunchedEffect(request) {
            val connected=when {
                request.location!=null -> VpnGuard.switchTo(request.location)
                request.lost && !VpnGuard.reconnect -> false
                vpnMode=="Ask" && !request.lost -> VpnGuard.ready()
                else -> VpnGuard.ensure()
            }
            if(connected && VpnGuard.ready()) resumeStream(false) else waiting=false
        }
        if(!locations) AlertDialog(
            onDismissRequest={stopPlayback()},
            title={Text(if(waiting) "Checking VPN…" else if(strict) "Playback blocked" else "VPN unavailable")},
            text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text(VpnGuard.status)
                if(waiting) LinearProgressIndicator(Modifier.fillMaxWidth())
                else {
                    Text(if(strict) "A working WireGuard connection is needed. Choose a saved location or check permission in Settings → VPN."
                        else "You can choose a location or allow this stream to play without VPN protection.")
                    RemoteButton(onClick={locations=true}) { Text("Choose location") }
                    if(!strict) RemoteButton(onClick={resumeStream(true)}) { Text("Allow without VPN for this stream") }
                }
            }},
            confirmButton={if(!waiting && (vpnMode!="Ask" || strict)) TextButton(onClick={
                vpnWait=VpnWait(request.channel,request.position,request.autoplay,request.location)
            }) { Text("Retry") }},
            dismissButton={TextButton(onClick={stopPlayback()}) { Text("Stop playback") }})
    }
    fun step(d: Int) { val c = playing ?: return; if (c.type != "live") return; val l = liveIndex.merged; val i = liveIndex.positions[liveQuality.key(c)] ?: -1; if (i >= 0) play(l[(i + d + l.size) % l.size]) }
    LaunchedEffect(playing?.streamId) { val c = playing; if (c != null && c.type == "live" && Epg.now(c) == null) { if (withContext(Dispatchers.IO) { Epg.fetchShort(c) }) tick++ } }
    fun work(block: () -> Unit) { if(!busy) scope.launch { busy=true; status="Working..."; try { withContext(Dispatchers.IO) { block() }; status=Store.status; tick++ } catch(e: Exception) { status="Request failed. Check your source and connection." } finally { tick++; busy=false } } }
    val guideVisible = startup.firstFrame && !startup.loadingCatalogue && MovieProbe.foreground.value && playing==null && !full &&
        (tab in setOf("Live TV", "Sports Centre", "Catch-up") || tab == "Home" && homeGuideVisible)
    LaunchedEffect(guideVisible) {
        if (!guideVisible) return@LaunchedEffect
        while (true) {
            delay(2000)
            if (!busy && Store.client() != null && Epg.claimAutomaticRefresh()) {
                val fromHome = tab == "Home"
                withContext(Dispatchers.IO) {
                    refreshing(Refresh.Guide) { homeRow(Refresh.Guide, Unit) {
                        if (fromHome) HomeDiagnostics.track { Store.refreshEpg(onlyIfStale = true) }
                        else Store.refreshEpg(onlyIfStale = true)
                    } }
                }
                tick++
            }
            delay(15 * 60_000L)
        }
    }
    val catalogues=remember { mapOf("Movies" to CatalogueState(),"Series" to CatalogueState()) }
    val catalogueIndex=remember { CatalogueIndex(ctx.applicationContext,catalogues) }
    val movieState=catalogues.getValue("Movies")
    val seriesState=catalogues.getValue("Series")
    if(!startup.loadingCatalogue) {
        PrepareCatalogue(movieState,catalogueIndex,visibleMovies,movieCatalogue)
        PrepareCatalogue(seriesState,catalogueIndex,visibleSeries)
    }
    RefreshAfterStartup(startup,catalogueIndex,tab,playing!=null) { tick++ }
    fun libraryGroup(c:Channel):TitleGroup? {
        val id=watchTitleKey(c)
        return movieState.byId[id] ?: seriesState.byId[id]
    }
    val otherCatalogue=remember { CatalogueState() }
    val addonBrowseState=remember { TvBrowseState() }
    val catalogue=catalogues[tab] ?: otherCatalogue
    val embedded=catalogue.detail
    LaunchedEffect(tab,embedded,full,playing,engine) {
        WorkloadCoordinator.playing=playing!=null; WorkloadCoordinator.full=full
        if(tab!="Home") { WorkloadCoordinator.ready=true; (ctx as? MainActivity)?.homeReady=true }
        CrashDiagnostics.screen=when {
            full -> "Player"
            embedded!=null -> "Title details"
            else -> safeScreen(tab)
        }
        Terminations.changed()
        CrashDiagnostics.playback=if(playing==null) "Idle" else engine
        CrashDiagnostics.event(CrashDiagnostics.screen)

    }
    var playbackMenu by remember(playing) { mutableStateOf(false) }
    val youtube = rememberYouTube(startup.firstFrame && !startup.loadingCatalogue && MovieProbe.foreground.value && playing==null && trailerKey==null && !full)
    SideEffect { youtube.stop = { if (playing != null) stopPlayback() } }
    val hubs = rememberHubs(startup.firstFrame && !startup.loadingCatalogue && MovieProbe.foreground.value && playing==null && trailerKey==null && !full)
    val navigationByService=remember { mutableMapOf<String,HubNavigation>() }
    val searchNav=remember { SearchNavigation() }
    var searchOrigin by remember { mutableStateOf("Home") }
    var hubReturn by remember { mutableStateOf<String?>(null) }
    var hubService by remember { mutableStateOf(netflix.name) }
    val enabledServices=hubs.values.map { it.service }.filter { Theme.prefs(it).enabled }
    val activeHub=hubs[hubService]?.takeIf { state -> enabledServices.any { it.name==state.service.name } }
        ?: enabledServices.firstOrNull()?.let { hubs[it.name] }
    val hubNav=activeHub?.takeIf { tab=="Streaming Hub" }?.let {
        navigationByService.getOrPut(it.service.key) { HubNavigation() }
    }
    DisposableEffect(hubNav) { onDispose { hubNav?.releaseCatalogue() } }
    val libraryBrowse=remember { LibraryNavigation() }
    val releases = rememberReleases(startup.firstFrame && !startup.loadingCatalogue && MovieProbe.foreground.value && playing==null && trailerKey==null && !full, tab=="Settings")
    LaunchedEffect(playbackState) {
        if (playbackState == Player.STATE_ENDED && sleepAtEnd) {
            stopPlayback()
            return@LaunchedEffect
        }
        if(playbackState==Player.STATE_ENDED) savePosNow()
        if (playbackState==Player.STATE_ENDED) playing?.takeIf { it.type=="movie" }?.let { Library.setWatched(it,true) }
    }
    LaunchedEffect(player,playing,engine) { val c = playing; if (c != null && c.type != "live") { while (true) { delay(15000); if (transport.isPlaying) savePosNow() } } }
    SideEffect {
        owner?.playbackRemote = { phase, back ->
            when {
                !isTelevision(ctx) || closeAppPrompt -> false
                phase==3 -> { playbackMenu=false; closeAppPrompt=true; true }
                playing==null || trailerKey!=null || playbackMenu || (back && playerChannels) -> false
                else -> {
                    if (phase==1) { full=!full; playerChannels=false; resetLiveNav() }
                    else if (phase==2) playbackMenu=true
                    true
                }
            }
        }
    }
    DisposableEffect(owner) { onDispose { owner?.playbackRemote=null } }
    data class DetailOrigin(
        val tab: String, val movie: Channel?, val series: Channel?, val episodes: List<Channel>?,
        val resume: Channel?, val query: String, val fromHome: Boolean,val details:TitleDetails?
    )
    val detailTrail = remember { mutableStateListOf<DetailOrigin>() }

    fun openRelated(item: Channel) {

        detailTrail.add(DetailOrigin(tab, movieDetails, openItem, episodes, resumeEpisode, query, homeDetailOrigin,embedded))
        if (detailTrail.size > 8) detailTrail.removeAt(0)
        val group=libraryGroup(item) ?: groupTitles(listOf(homeListing(item))).single()
        val dest=if(group.listings.first().identity.type=="series") "Series" else "Movies"
        catalogue.detail=null
        tab=dest
        movieDetails=null
        episodes=null
        catalogues.getValue(dest).detail=TitleDetails(group,group.listings.first())
    }
    fun closeDetails() {

        if (movieDetails?.type == "episode") movieDetails = null
        else if (detailTrail.isNotEmpty()) {
            val origin = detailTrail.removeAt(detailTrail.lastIndex)
            tab = origin.tab
            (catalogues[origin.tab] ?: otherCatalogue).detail=origin.details
            movieDetails = origin.movie
            openItem = origin.series
            episodes = origin.episodes
            resumeEpisode = origin.resume
            query = origin.query
            homeDetailOrigin = origin.fromHome
        } else if (movieDetails != null) movieDetails = null
        else {
            episodes = null
            resumeEpisode = null
            if (homeDetailOrigin) { tab = "Home"; homeDetailOrigin = false }
        }
    }
    BackHandler(playerChannels || homeMatch!=null || trailerKey!=null || full || movieDetails!=null || episodes!=null || tab!="Home") {
        if (trailerKey != null) trailerKey = null
        else if (playerChannels) playerChannels = false
        else if (full) { full = false; resetLiveNav() }
        else if (homeMatch!=null) homeMatch=null
        else if (movieDetails != null || episodes != null) closeDetails()
        else if (tab=="Streaming Hub" && hubReturn!=null) { tab=hubReturn ?: "Home";hubReturn=null }
        else if (tab=="Search") tab=searchOrigin
        else if (tab == "Manage Groups") tab = groupReturn else tab = "Home"
    }
    var guideMode by remember { mutableStateOf(isTelevision(ctx)) }
    val requestedGuide = owner?.guideRequest == true
    LaunchedEffect(requestedGuide, playing) {
        if (requestedGuide && playing == null && owner != null) {
            owner.guideRequest = false
            catalogue.detail = null
            movieDetails = null
            episodes = null
            tab = "Live TV"
            liveRecent = false
            guideMode = true
        }
    }

    var launcherEvent by remember { mutableStateOf<SportEvent?>(null) }
    val launcherSelection = owner?.launcherSelection
    LaunchedEffect(launcherSelection, playing) {
        val selection = launcherSelection ?: return@LaunchedEffect
        if (selection.service in setOf("sport", "resume")) {
            val token = selection.id ?: return@LaunchedEffect
            val resume = selection.service == "resume"
            val progress = if (resume) withContext(Dispatchers.IO) { LauncherExtras.resume(ctx, token) } else null
            val event = if (!resume) withContext(Dispatchers.IO) { LauncherExtras.match(ctx, token) } else null
            owner?.launcherSelection = null
            if (progress == null && event == null) {
                android.widget.Toast.makeText(ctx, "This item is no longer available", android.widget.Toast.LENGTH_SHORT).show()
                return@LaunchedEffect
            }
            catalogue.detail = null
            movieDetails = null
            episodes = null
            more = false
            if (progress != null) {
                play(progress.item, position = progress.pos)
                full = true
            } else {
                launcherEvent = event
                full = false
                tab = "Sports Centre"
            }
            return@LaunchedEffect
        }
        if (playing == null && enabledServices.any { it.name == selection.service }) {
            catalogue.detail = null
            if (selection.id == null) {
                val service = enabledServices.first { it.name == selection.service }
                navigationByService[service.key]?.apply {
                    clearFilter()
                    tab = 0
                    restore = null
                }
                owner?.launcherSelection = null
            }
            hubService = selection.service
            tab = "Streaming Hub"
        }
    }

    var watch by remember(CloudSync.applied) { mutableStateOf(Library.watch()) }
    val account = Store.state.xtream
    var acct by remember(account) { mutableStateOf<Map<String, String>?>(null) }
    LaunchedEffect(account, tab, busy) {
        if (tab == "Settings" && account != null && account.host.isNotBlank() && !busy) {
            acct = withContext(Dispatchers.IO) { runCatching { Account.fetch(account) }.getOrNull() } ?: acct
        }
    }
    val tabs=Theme.visibleMenu
    fun isLiveFavourite(c: Channel) = liveQuality.favourite(c, liveQuality.key(c) in legacyFavouriteKeys)
    fun toggleLiveFavourite(c: Channel) {
        liveQuality.setFavourite(c, !isLiveFavourite(c))
        tick++
    }
    val focusForeground = MovieProbe.foreground.value
    val focusPlaying by rememberUpdatedState(playing != null)
    LaunchedEffect(focusForeground, footballFocus.active, footballFocus.selection) {
        if (!focusForeground || !footballFocus.active) {
            footballFocus.clearAlerts()
            footballFocus.pollStatus=footballFocus.pollStatus.copy(next=0)
            return@LaunchedEffect
        }
        val ledger = FocusIncidentLedger()
        FootballFocusScores.monitor(ctx.applicationContext, footballFocus.selection, { footballFocus.seconds }, { footballFocus.pollStatus=it }) { matches, waiting ->
            footballFocus.waiting = waiting
            footballFocus.updateMatches(matches,waiting)
            footballFocus.liveCount = matches.count { it.event.phase == "in" }
            matches.forEach { match ->
                val alerts = ledger.update(match, footballFocus.incidents)
                if (focusPlaying) {
                    alerts.forEach(footballFocus::enqueue)
                    ledger.enrichedGoal?.let(footballFocus::enrichGoal)
                }
            }
        }
    }
    LaunchedEffect(footballFocus.alert, playing != null) {
        if (playing == null) footballFocus.clearAlerts()
        else if (footballFocus.alert != null) {
            delay(10_000L)
            footballFocus.dismiss()
        }
    }
    fun focusConfig() = FocusPlaybackConfig(engine, focusPlayback?.format ?: liveFormat, useTexture)
    fun focusSwitch(c: Channel, config: FocusPlaybackConfig? = null): Boolean {
        if (c.type != "live" || c.url.isBlank() ||
            runCatching { StreamUrl.resolve(c, Store.state.xtream, config?.format ?: liveFormat) }.getOrNull().isNullOrBlank()) {
            focusError = true
            return false
        }
        val main = footballFocus.main
        val current = playing
        if (main?.channel != null && current != null && liveQuality.sameSource(main.channel, current) &&
            liveQuality.isPlayingSource(current)) {
            footballFocus.main = main.copy(config = focusConfig())
        }
        play(c, exact = true, focusConfig = config, focusTransfer = true)
        full = true
        return true
    }
    fun returnToFocusMain() {
        val main = footballFocus.main ?: return
        val visible=Store.visible("live")
        val channel = main.channel?.let { saved -> visible.firstOrNull { liveQuality.sameSource(saved, it) } }
            ?: footballFocus.boundSource?.let { liveQuality.linkedSource(visible,it) }
        val failedMain = channel != null && playing?.let { liveQuality.sameSource(it, channel) } == true &&
            (timedOut || playbackError.isNotBlank()) && vpnWait == null
        if (channel == null || failedMain) focusWatch = main.event to true
        else if (!focusSwitch(channel, main.config)) focusWatch = main.event to true
    }
    val renderedLive = playing?.takeIf { it.type == "live" && liveQuality.isPlayingSource(it) }
    fun focusLinked(event:SportEvent):Boolean {
        FocusChannelLinks.revision.intValue
        return focusLinks.has(event,null) || focusLinks.has(event,event.home) || focusLinks.has(event,event.away)
    }
    fun flipToFocus(event:SportEvent) {
        val link=focusLinks.autoLinked(event,Store.visible("live"),liveQuality)
        if(link!=null && event.phase=="in" && focusSwitch(link)) focusSetup=false
        else focusWatch=event to false
    }
    // Explicit opt-in only; never flip away from VOD or a different game. No new provider requests.
    val autoAlert=footballFocus.alert
    LaunchedEffect(autoAlert?.event?.let(::footballFocusMatchId),autoAlert?.event?.score,autoAlert?.kind) {
        val alert=autoAlert ?: return@LaunchedEffect
        val main=footballFocus.main ?: return@LaunchedEffect
        val original=renderedLive ?: return@LaunchedEffect
        val bound=main.channel ?: return@LaunchedEffect
        if(!footballFocus.active || !footballFocus.autoFlip || !full || !liveQuality.sameSource(bound,original) ||
            alert.kind!=FocusIncident.Goal || alert.event.phase!="in" || sameFocusMatch(main.event,alert.event) ||
            focusSetup || focusWatch!=null || focusLink!=null || playbackMenu || locations || vpnWait!=null) return@LaunchedEffect
        val live=Store.visible("live")
        val linked=focusLinks.autoLinked(alert.event,live,liveQuality)
        val selected=linked ?: run {
            val confirmed=withContext(Dispatchers.Default) {
                SportsChannelMatching.candidates(alert.event,live,alert.event.broadcasts.orEmpty(),emptyList(),Epg::forChannel)
                    .filter{it.evidence==ChannelEvidence.Guide || it.evidence==ChannelEvidence.Broadcaster}
            }
            SportsChannelMatching.rank(confirmed,liveQuality).firstOrNull()?.channel
        }
        if(selected!=null && footballFocus.active && footballFocus.autoFlip && playing==original &&
            footballFocus.main==main && !focusSetup && focusWatch==null && focusLink==null && !playbackMenu &&
            !locations && vpnWait==null && !liveQuality.sameSource(original,selected)) focusSwitch(selected)
    }
    LaunchedEffect(renderedLive, focusMainAttempt) {
        val attempt = focusMainAttempt ?: return@LaunchedEffect
        val main = footballFocus.main ?: return@LaunchedEffect
        val current = renderedLive ?: return@LaunchedEffect
        if (sameFocusMatch(main.event, attempt.first) && liveQuality.sameSource(current, attempt.second)) {
            footballFocus.main = main.copy(channel = current, config = focusConfig())
            focusMainAttempt = null
        }
    }
    if (focusSetup) {
        val fixtures by produceState(emptyList<SportEvent>()) {
            value = withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                (FootballFocusScores.recent(now) + Sports.cachedCentre(ctx))
                    .filter { it.kind == "football" && !Sports.finished(it, now) }
                    .distinctBy(::footballFocusMatchId).sortedBy(SportEvent::start).take(1500)
            }
        }
        val focusCompetitions by produceState(Sports.catalogue) {
            value = withContext(Dispatchers.IO) { Sports.cachedCatalogue(ctx) }
        }
        val leagues = focusCompetitions + fixtures.filter { it.leagueSlug.isNotBlank() }.associate { it.leagueSlug to it.league }
        FootballFocusSetup(footballFocus.active, footballFocus.selection, fixtures, leagues,
            footballFocus.main, renderedLive != null, footballFocus.seconds, footballFocus.incidents,
            footballFocus.showScorer, footballFocus.rememberLeagues, footballFocus.waiting, footballFocus.liveCount,
            footballFocus.matches,footballFocus.autoFlip,footballFocus::saveAutoFlip,::focusLinked,{focusLink=it},{focusWatch=it to false},::flipToFocus, {focusSetup=false;returnToFocusMain()},
            footballFocus::setInterval, footballFocus::setOptions, footballFocus::setScorer, footballFocus::setRemember,
            save = { footballFocus.start(it); focusSetup = false },
            applyAlerts = footballFocus::start,
            pin = { event ->
                if (event == null) footballFocus.main = null
                else if (footballFocus.main?.event?.let { sameFocusMatch(it, event) } != true) {
                    footballFocus.main = FocusMainGame(event)
                }
                focusMainAttempt = null
            }, bind = {
                renderedLive?.let { current ->
                    footballFocus.main?.let { main ->
                        footballFocus.main = main.copy(channel = current, config = focusConfig())
                    }
                    focusMainAttempt = null
                }
            }, pinCurrentChannel = { event ->
                renderedLive?.takeIf { event.phase=="in" }?.let { current ->
                    footballFocus.main=FocusMainGame(event,current,focusConfig())
                    focusMainAttempt=null
                    LiveIdentity.displayName(current)
                }
            }, findMain = { footballFocus.main?.let { focusWatch = it.event to true } },
            stop = { footballFocus.stop(); focusMainAttempt = null; focusSetup = false },
            close = { focusSetup = false })
    }
    focusLink?.let{event->FocusLinkDialog(event,remember(tick){Store.visible("live")},liveQuality,focusLinks){focusLink=null}}
    focusWatch?.let { (event, isMain) ->
        FixtureChannels(event, Store.visible("live"), play = { channel ->
            if (focusSwitch(channel)) {
                if (isMain) focusMainAttempt = event to channel
                else focusMainAttempt = null
                focusSetup = false
            }
        }, close = { focusWatch = null })
    }
    if (focusError) AlertDialog(onDismissRequest = { focusError = false },
        title = { Text("Channel unavailable") },
        text = { Text("Choose another channel in Where to watch, or return to the main game.") },
        confirmButton = { TextButton(onClick = { focusError = false }) { Text("Close") } })

    @Composable fun FocusPlayerBanner() {
        footballFocus.alert?.let { FootballFocusBanner(it, footballFocus.showScorer) }
    }
    @Composable fun FocusPlayerCommands() {
        if (footballFocus.main != null) {
            TvCommand(onClick = ::returnToFocusMain) { Text("Return to main game") }
        }
        if (footballFocus.active) {
            val event = footballFocus.flipEvent
            TvCommand(onClick = { if (event != null) flipToFocus(event) }, enabled = event != null) {
                Text("Flip to game")
            }
        }
        if (playing!=null || footballFocus.active) TvCommand(onClick = { focusSetup = true }) { Text("Football Focus") }
    }

    var voiceSeekNote by remember(playing) { mutableStateOf("") }
    val continueLive = remember(liveIndex,tick,playing) {
        visibleHistory(liveIndex.recent,liveIndex.recentKeys,Library.hiddenRecentLive())
    }
    fun openLive(c: Channel, fullScreen: Boolean) {
        if (tab == "Live TV" && !liveRecent && !guideMode && !fullScreen) liveChan = c
        val wasFull = full
        play(c, exact = true)
        if (fullScreen) full = true
        if (!wasFull && full && tab == "Live TV") {
            liveReturnFocus = liveQuality.key(c)
            if (!liveRecent && guideMode) guideTarget = liveReturnFocus
        }
    }
    fun selectLive(c: Channel, fullScreen: Boolean) {
        val sources = eligible(c)
        if (sources.size > 1) liveMenu = LiveChannelMenu(c, LiveChannelPage.Quality, fullScreen)
        else openLive(sources.firstOrNull() ?: c, fullScreen)
    }
    fun channelActions(c: Channel) {
        liveMenu = LiveChannelMenu(c, LiveChannelPage.Actions, fullScreen = true)
    }
    fun watchArchive(c:Channel,p:Prog) {
        if(!archiveAvailable(c,p,System.currentTimeMillis())) return
        val client=Store.client() ?: return
        val url=client.catchupUrl(c.streamId,p.start,((p.stop-p.start)/60000).coerceAtLeast(1))
        playerChannels=false
        play(c.copy(url=url),exact=true)
        full=true
    }
    @Composable fun RowScope.MiniCommands() {
        DetailCommand({
            if(tab=="Live TV") playing?.let { liveReturnFocus=liveQuality.key(it) }
            playerChannels=false
            full=true
        }) { Text("Full screen") }
        DetailCommand({stopPlayback()}) { Text("Close") }
    }
    @Composable fun LiveChannelOverlays() {
        liveMenu?.let { menu ->
            val channel = menu.channel
            val options = eligible(channel).ifEmpty { listOf(channel) }
            val manual = liveQuality.manualPreference(channel, options)
            val ranked = liveQuality.ranked(options)
            val current = playing?.takeIf { it.type == "live" && liveQuality.isPlayingSource(it) }
            val title = when (menu.page) {
                LiveChannelPage.Actions -> LiveIdentity.displayName(channel)
                LiveChannelPage.Quality -> "Choose quality"
                LiveChannelPage.Merging -> "Manage merging"
                LiveChannelPage.MergeTarget -> "Merge with channel"
            }
            key(menu.page) {
                LiveChannelDialog(title, onDismiss = { liveMenu = null }) { initialFocus ->
                    when (menu.page) {
                        LiveChannelPage.Actions -> {
                            PaneItem(false, {
                                liveMenu = null
                                openLive(manual ?: ranked.first(), true)
                            }, initialFocus) { Text("Watch") }
                            PaneItem(false, { liveMenu = menu.copy(page = LiveChannelPage.Quality) }) { Text("Choose quality") }
                            PaneItem(false, {
                                liveMenu = null
                                full = false
                                tab = "Live TV"
                                liveRecent = false
                                guideMode = !menu.channelGuide
                                category = null
                                liveReturnFocus = null
                                if (menu.channelGuide) {
                                    liveChan = channel
                                } else {
                                    guideTarget = liveQuality.key(channel)
                                }
                            }) { Text("View guide") }
                            PaneItem(false, { toggleLiveFavourite(channel); liveMenu = null }) {
                                Text(if (isLiveFavourite(channel)) "Remove from favourites" else "Favourite")
                            }
                            if (continueLive.any { liveQuality.key(it) == liveQuality.key(channel) }) {
                                PaneItem(false, {
                                    val key = liveQuality.key(channel)
                                    Library.hideRecentLive(key)
                                    if (tab == "Live TV" && liveRecent && !full) {
                                        val index = continueLive.indexOfFirst { liveQuality.key(it) == key }
                                        liveReturnFocus = (continueLive.getOrNull(index + 1) ?: continueLive.getOrNull(index - 1))
                                            ?.let(liveQuality::key) ?: key
                                    }
                                    tick++
                                    liveMenu = null
                                }) { Text("Remove from Continue Watching") }
                            }
                            PaneItem(false, { liveMenu = menu.copy(page = LiveChannelPage.Merging) }) { Text("Manage merging") }
                        }
                        LiveChannelPage.Quality -> {
                            Text(LiveIdentity.displayName(channel), color = Color.LightGray)
                            PaneItem(false, {
                                liveQuality.useAutomatic(channel)
                                tick++
                                liveMenu = null
                                openLive(ranked.first(), menu.fullScreen)
                            }, initialFocus) {
                                Column {
                                    Text("Automatic · quality and stability")
                                    Text(liveQualityLabel(ranked.first(), liveQuality.result(ranked.first()),
                                        liveQuality.hasCurrentFormat(ranked.first())), style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            ranked.forEach { source ->
                                val active = current?.let { liveQuality.sameSource(it, source) } == true
                                val result = liveQuality.result(source)
                                PaneItem(active, {
                                    liveQuality.prefer(source)
                                    tick++
                                    liveMenu = null
                                    openLive(source, menu.fullScreen)
                                }) {
                                    Column(Modifier.weight(1f)) {
                                        Text(liveQualityLabel(source, result, liveQuality.hasCurrentFormat(source)),
                                            fontWeight = FontWeight.SemiBold)
                                        Text(source.name + source.group.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty(),
                                            color = Color.LightGray, style = MaterialTheme.typography.labelSmall)
                                        val advertised=LiveIdentity.labels(source).joinToString(" · ")
                                        if(advertised.isNotEmpty() && result!=null && (result.height>0 || result.format.isNotBlank()))
                                            Text("Advertised · $advertised",color=Theme.accent,style=MaterialTheme.typography.labelSmall)
                                        if(result?.outcome=="Played") Text("Successful playback"+(result.startupMs?.let { " · $it ms to start" } ?: ""),style=MaterialTheme.typography.labelSmall)
                                        if (source == manual) Text("Preferred", style = MaterialTheme.typography.labelSmall)
                                        if (result.hasRecentFailure()) Text("Recent playback failure", style = MaterialTheme.typography.labelSmall)
                                    }
                                    if (active) Text("✓ Playing", modifier = Modifier.padding(start = 6.dp), color = Color.White)
                                }
                            }
                        }
                        LiveChannelPage.Merging -> {
                            PaneItem(false, {
                                liveQuality.enabled = !liveQuality.enabled
                                tick++
                            }, initialFocus) { Text(if (liveQuality.enabled) "Disable merging" else "Enable merging") }
                            if (liveQuality.enabled) {
                                PaneItem(false, { mergeQuery = ""; liveMenu = menu.copy(page = LiveChannelPage.MergeTarget) }) {
                                    Text("Merge with another channel")
                                }
                                PaneItem(false, {
                                    val favourite = isLiveFavourite(channel)
                                    liveQuality.separate(channel)
                                    if (favourite) liveQuality.setFavourite(channel, true)
                                    tick++
                                    liveMenu = null
                                }) { Text("Unmerge this source") }
                                PaneItem(false, { liveQuality.reset(channel); tick++; liveMenu = null }) {
                                    Text("Use automatic matching for this source")
                                }
                            }
                        }
                        LiveChannelPage.MergeTarget -> {
                            PaneItem(false, { liveMenu = menu.copy(page = LiveChannelPage.Merging) }, initialFocus) { Text("Back") }
                            ProviderField(mergeQuery, { mergeQuery = it }, "Search channels")
                            Store.visible("live").asSequence().filter {
                                liveQuality.key(it) != liveQuality.key(channel) && it.name.contains(mergeQuery, true)
                            }.distinctBy(liveQuality::key).take(40).forEach { target ->
                                PaneItem(false, {
                                    val favourite = isLiveFavourite(channel) || isLiveFavourite(target)
                                    liveQuality.merge(channel, target)
                                    if (favourite) liveQuality.setFavourite(target, true)
                                    tick++
                                    liveMenu = null
                                }) { Text(LiveIdentity.displayName(target) + " · " + target.group) }
                            }
                        }
                    }
                }
            }
        }

    }
    LiveChannelOverlays()

    fun returnPlayerDetails() {
        if(embedded!=null) {
            embedded.alternatives=playbackError.isNotBlank() || timedOut
            stopPlayback()
        } else if(playing?.type=="addon" && addonOrigin!=null) {
            stopPlayback(); tab="Add-ons"; stremioOpen=addonOrigin
        } else if(playing?.type=="movie") {
            val c=playing; stopPlayback(); movieDetails=c
        } else if(playing?.type=="episode" && episodes!=null) {
            stopPlayback(); tab="Series"
        }
    }
    val hasPlayerDetails=embedded!=null || playing?.type=="addon" && addonOrigin!=null || playing?.type=="movie" || playing?.type=="episode" && episodes!=null
    fun playerAspect() {
        val next = activeAspect.next()
        suggestedAspect = null
        aspectSuggestionDismissed = true
        PlayerOptions.saveAspect(next)
        if(!nativeActive) activeView[0]?.let { PlayerOptions.applyAspect(it, next) }
    }
    fun playerRetry() {
        autoRetries=0; recoveryNotice=""
        retryPlayback(transport.currentPosition.takeIf{transport.duration>0})
    }
    val favouriteTitles by produceState<FavouriteTitles?>(null,CloudSync.applied,LibraryFavourites.revision.intValue) {
        value=withContext(Dispatchers.Default) { LibraryFavourites.snapshot(ctx) }
    }
    fun favouriteGroup(c:Channel)=libraryGroup(c)
    fun vodFavourite(c:Channel):Boolean {
        val group=favouriteGroup(c)
        return favouriteTitles?.isFavourite(group?.card(group.listings.first()) ?: libraryDetailsSeed(c).channel,
            group?.listings.orEmpty().map { it.channel }+c)==true
    }
    fun playerFavourite(c:Channel) {
        if(c.type=="live") toggleLiveFavourite(c)
        else {
            val group=favouriteGroup(c)
            LibraryFavourites.toggle(ctx,group?.card(group.listings.first()) ?: libraryDetailsSeed(c).channel,
                group?.listings.orEmpty().map { it.channel }+c)
        }
    }
    val canVoiceSeek=playing?.type!="live" && (if(nativeActive) native.duration>0 else PlayerControls.canSeek(player,playing?.type))
    @Composable fun PlaybackVoiceControls() {
        val voiceEpisodeList=remember(playing,episodeContext) { episodeContext?.details?.episodes?.values?.flatten()?.filter { it.seriesId==playing?.seriesId } ?: episodes.orEmpty() }
        val voiceEpisodeIndex=voiceEpisodeList.indexOfFirst{it.type=="episode" && it.url==playing?.url}
        val previousVoiceEpisode=if(voiceEpisodeIndex>0) voiceEpisodeList.getOrNull(voiceEpisodeIndex-1)?.takeIf{it.type=="episode"} else null
        val nextVoiceEpisode=if(voiceEpisodeIndex>=0) voiceEpisodeList.getOrNull(voiceEpisodeIndex+1)?.takeIf{it.type=="episode"} else null
        if(MovieProbe.foreground.value && trailerKey==null && vpnWait==null && playbackError.isBlank() &&
            supportsVoicePlayback(playbackState)) playing?.let{c->
            PlayerVoiceSession(ctx,c,transport,playbackState,canVoiceSeek,
                previousVoiceEpisode?.let{ep->{play(ep)}},nextVoiceEpisode?.let{ep->{play(ep)}},
                onSeek={pos->transport.seekTo(pos);voiceSeekNote="Jumped to "+PlayerControls.clock(pos)})
        }
        LaunchedEffect(voiceSeekNote){if(voiceSeekNote.isNotBlank()){delay(1600);voiceSeekNote=""}}
    }
    PlaybackVoiceControls()

    val endedEpisode = playing?.takeIf {
        !sleepAtEnd && playbackState==Player.STATE_ENDED && playbackError.isBlank() && !timedOut &&
            (it.type=="episode" || it.type=="addon" && it.streamId.startsWith("series:"))
    }
    val activeVod=playing?.takeIf { it.type in listOf("movie","episode","addon") }
    val introTitle = activeVod?.let(::introDbIdentity)
    val captionKey = introTitle?.key()
    if (showExternalCaptions && captionKey != null && !nativeActive) {
        val expected = playing
        ExternalCaptionPicker(
            captionKey.episode?.let { "${captionKey.imdb}:${it.season}:${it.episode}" } ?: captionKey.imdb,
            if (captionKey.episode == null) "movie" else "series",
            close = { showExternalCaptions = false }
        ) { link ->
            val generation = introDbGeneration
            showExternalCaptions = false
            subtitleNotice = "Loading subtitles…"
            scope.launch {
                val result = downloadCaption(ctx.cacheDir, link)
                if (playing != expected || generation != introDbGeneration) {
                    result?.file?.delete()
                    return@launch
                }
                if (result == null) {
                    subtitleNotice = "Subtitle unavailable or unsupported. Choose a UTF-8 SRT or WebVTT subtitle."
                    return@launch
                }
                localCaption?.file?.delete()
                localCaption = result
                selectExternalCaption = true
                switchText = result.language.ifBlank { AUTO_TEXT }
                subtitleNotice = ""
                retryPlayback(transport.currentPosition, wantsPlay)
            }
        }
    }
    val introReady = introTitle != null && playbackState == Player.STATE_READY && vpnWait == null &&
        playbackError.isBlank() && !timedOut && !playbackForbidden
    val introSegments by key(introTitle, introReady, introDbGeneration) {
        produceState(emptyList<IntroDbSegment>()) {
            if (introReady && introTitle != null) value = IntroDb.load(introTitle)
        }
    }

    fun finishFromCredits(duration: Long) {
        val source = playing ?: return
        if (completedBySkip || duration <= 0) return
        val completed = if (source.type == "addon") successfulAddon ?: return else source
        val movie = libraryKind(completed) == "movie"
        val next = nextForLibrary?.takeIf { it.first === episodeContext }?.second
        Library.addRecent(completed)
        Library.saveLibraryPosition(completed, duration, duration, episodeContext?.shuffled != null, next)
        if (movie) Library.setWatched(completed, true)
        completedBySkip = true
        if (movie) {
            if (hasPlayerDetails) returnPlayerDetails()
            else {
                val group = episodeContext?.details?.group ?: libraryGroup(completed)
                val title = episodeContext?.target?.title
                stopPlayback()
                if (group != null) catalogue.detail = TitleDetails(group, group.listings.first())
                else if (title != null) openRelated(title)
                else completed.streamId.substringAfter(':').takeIf { Regex("""tt[0-9]{7,8}""").matches(it) }?.let { id ->
                    tab = "Add-ons"
                    stremioOpen = stremioChannel(StMeta(id, "movie", completed.catalogueTitle ?: completed.name))
                }
            }
        } else if (sleepAtEnd) stopPlayback()
        else {
            mediaHandoff.retire(true)
            pendingPrepare = null
            startingOnTexture = false
            SharedHttp.cancelPlayback(okClient)
            native.stop()
            player.stop()
            player.clearMediaItems()
            wantsPlay = false
            playbackState = Player.STATE_ENDED
        }
    }
    if(!full && changeStream) LaunchedEffect(Unit) { changeStream=false }
    if(!full && endedEpisode!=null) LaunchedEffect(endedEpisode) { transitionCancelled=true }
    if(endedEpisode!=null && full && !transitionCancelled && !changeStream && vpnWait==null) key(endedEpisode,episodeContext?.shuffled) {
        EpisodeTransition(endedEpisode,episodeContext ?: EpisodePlaybackContext(filters=VodFilters.load(ctx)),
            episodes.orEmpty(),cachePrefs.getBoolean("vod_autoplay",true),{transitionCancelled=true}) { next,session ->
            if(canAdvanceEpisode(playing==endedEpisode,full,playbackState==Player.STATE_ENDED,transitionCancelled))
                play(next,startOver=true,exact=true,nextContext=session)
        }
    }
    if(changeStream && full && activeVod!=null) {
        val current=activeVod
        val session=episodeContext
        val target=remember(current,session) {
            session?.target ?: fallbackTarget(current,libraryGroup(current),episodes.orEmpty())
        }
        if(target==null) AlertDialog(onDismissRequest={changeStream=false},title={Text("Episode identity unavailable")},
            text={Text("Open the exact episode from TV shows to find alternatives.")},
            confirmButton={DetailCommand({changeStream=false}) { Text("Close") }})
        else FindStreams(target,session?.filters ?: VodFilters.load(ctx),current,
            if(playbackState!=Player.STATE_READY) "" else if(nativeActive) native.observation()?.description.orEmpty() else streamInfo,close={changeStream=false}) { replacement,f ->
            val pos=replacementPosition(transport.currentPosition,rollback?.second,playbackError.isNotBlank() || timedOut)
            rollback=Triple(current,pos,session)
            switchAudio=if(nativeActive) native.tracks.firstOrNull { it.audio && it.selected }?.language else player.audioFormat?.language
            switchText=if (switchText == "") "" else if(nativeActive) native.tracks.firstOrNull { !it.audio && it.selected }?.language
                else player.currentTracks.groups.firstNotNullOfOrNull { group ->
                    if(group.type!=androidx.media3.common.C.TRACK_TYPE_TEXT) null
                    else (0 until group.length).firstOrNull { group.isTrackSelected(it) }?.let { group.getTrackFormat(it).language }
                }
            val updated=(session ?: EpisodePlaybackContext()).copy(target=target,filters=f,choice=replacement)
            play(target.bind(replacement.item),position=pos,exact=true,nextContext=updated,switching=true)
        }
    }

    @Composable fun PlaybackOverlays() {
        if(playerDiagnostics && playing!=null) {
            LiveChannelDialog("AV information",{playerDiagnostics=false}) { first ->
                Text(streamInfo,color=Color.LightGray,style=MaterialTheme.typography.labelSmall)
                playing?.fileSize?.let { Text("File size (reported) · "+formatBytes(it)) }
                if(nativeActive) Text("Resume and buffering times can overlap.",color=muted,style=MaterialTheme.typography.labelSmall)
                Text("HDR / Atmos source metadata · TV and soundbar output not confirmed",color=muted,style=MaterialTheme.typography.labelSmall)
                Text("Video: $surfaceLabel"+if(nativeActive) "" else " · Buffer: $bufferLabel",color=muted)
                if(playing?.type=="live") Text("Format: $formatLabel",color=muted)
                if(!fireTv) DetailCommand({
                    val report=if(nativeActive) native.diagnostics() else StreamStats.report(ctx,player,streamInfo)
                    (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("AV diagnostics",report))
                },modifier=first){Text("Copy AV diagnostics")}
                else DetailCommand({playerDiagnostics=false},modifier=first){Text("Done")}
            }
        }
        if (closeAppPrompt) {
            val cancelFocus = remember { FocusRequester() }
            AlertDialog(
                onDismissRequest={closeAppPrompt=false},
                title={Text("Close ThirksIPTV?")},
                confirmButton={
                    DetailCommand({
                        closeAppPrompt=false
                        stopPlayback()
                        owner?.finishAndRemoveTask()
                    }) { Text("Close app") }
                },
                dismissButton={
                    DetailCommand({closeAppPrompt=false},modifier=Modifier.focusRequester(cancelFocus)) { Text("Cancel") }
                }
            )
            LaunchedEffect(Unit) { withFrameNanos { }; runCatching { cancelFocus.requestFocus() } }
        }
        if (sonosDialog) SonosLinkDialog(sonosLink, onLink = {
            SonosNight.save(ctx, it)
            sonosLink = it
        }, close = { sonosDialog = false })
        else if (audioEffectDialog) AudioEnhancementDialog(enhancement, enhancementStatus, nightOn,
            close = { audioEffectDialog = false }, change = ::changeEnhancement,
            overrideNight = { nightOverride = NightOverride(it, wallTime.second.transition) },
            sonos = sonosLink, sonosStatus = sonosStatus, openSonos = { sonosDialog = true })
        if (sleepDialog && playing != null) {
            val remaining = (sleepDeadline - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0)
            val label = when {
                sleepAtEnd -> "End of current item"
                remaining > 0 -> "${(remaining + 59_999) / 60_000} min remaining"
                else -> "Off"
            }
            SleepTimerDialog(label, activeVod != null, { sleepDialog = false }) { minutes ->
                sleepAtEnd = minutes == null
                sleepDeadline = if (minutes == null || minutes == 0) 0L else
                    android.os.SystemClock.elapsedRealtime() + minutes * 60_000L
                sleepDialog = false
            }
        }
        if (playbackMenu && playing!=null && !full) {
            val initial = remember { FocusRequester() }
            AlertDialog(
                onDismissRequest={playbackMenu=false},
                title={Text("Mini player")},
                confirmButton={
                    DetailCommand({
                        playbackMenu=false
                        full=true
                        playerChannels=false
                        resetLiveNav()
                    },modifier=Modifier.focusRequester(initial)) { Text("Return to full screen") }
                },
                dismissButton={
                    DetailCommand({
                        playbackMenu=false
                        stopPlayback()
                    }) { Text("Close content") }
                }
            )
            LaunchedEffect(Unit) { withFrameNanos { }; runCatching { initial.requestFocus() } }
        } else if (playbackMenu && playing!=null) {
            val c = playing!!
            val live = c.type=="live"
            PlaybackOptionsRail(
                close={playbackMenu=false},
                minimise={playbackMenu=false;full=false;resetLiveNav()},
                playback={
                    PlaybackRailAction("Aspect",activeAspect.label) { playerAspect() }
                    if (live && !nativeActive && !fourThreeVideo && activeAspect == AspectMode.Fit && playbackState == Player.STATE_READY &&
                        player.videoFormat?.drmInitData == null) {
                        PlaybackRailAction("Check for black side bars") {
                            val surface = activeView[0]?.videoSurfaceView ?: return@PlaybackRailAction
                            val generation = introDbGeneration
                            barCheck = "Checking…"
                            scope.launch {
                                val found = detectEmbeddedSideBars(surface)
                                if (playing == c && generation == introDbGeneration)
                                    barCheck = if (found) "Black side bars detected" else "No reliable side bars detected"
                            }
                        }
                        if (barCheck.isNotBlank()) Text(barCheck, style = MaterialTheme.typography.labelSmall)
                        if (barCheck == "Black side bars detected") {
                            PlaybackRailAction("Crop to fill") { suggestedAspect = AspectMode.CropBars; barCheck = "" }
                            PlaybackRailAction("Stretch to fill") { suggestedAspect = AspectMode.WideBars; barCheck = "" }
                            PlaybackRailAction("Dismiss") { barCheck = "" }
                        }
                    }
                    if (!nativeActive) PlaybackRailAction("Video surface",surfaceLabel) { changeSurface(!useTexture) }
                    if (live) {
                        PlaybackRailAction("Quality") { playbackMenu=false;liveMenu=LiveChannelMenu(c,LiveChannelPage.Quality,full) }
                        PlaybackRailAction("Stream format",formatLabel,enabled=canChangeFormat) { cycleFormat() }
                        Text(if (canChangeFormat) "Changing format reconnects the stream." else "This source supplies a fixed live format.",
                            style=MaterialTheme.typography.labelSmall,color=Color.LightGray)
                    }
                    PlaybackRailAction("Audio / CC") { playbackMenu=false;showTracks=true }
                    if (captionKey != null && !nativeActive && Addons.saved().isNotEmpty()) {
                        PlaybackRailAction("Find external subtitles") { playbackMenu = false; showExternalCaptions = true }
                    }
                    if (subtitleNotice.isNotBlank()) Text(subtitleNotice, style = MaterialTheme.typography.labelSmall)
                    PlaybackRailAction("Audio enhancement", enhancementStatus) { playbackMenu = false; audioEffectDialog = true }
                    val sleepLabel = when {
                        sleepAtEnd -> "End of current item"
                        sleepDeadline > 0 -> "On"
                        else -> "Off"
                    }
                    PlaybackRailAction("Sleep timer", sleepLabel) { playbackMenu = false; sleepDialog = true }
                    PlaybackRailAction("AV info") { playbackMenu=false;playerDiagnostics=true }
                    PlaybackRailAction("Retry") { playbackMenu=false;playerRetry() }
                    if (!live && canVoiceSeek) PlaybackRailAction("Start over") {
                        transport.seekTo(0);resumedFrom=0L;playbackMenu=false
                    }
                    if (hasPlayerDetails) PlaybackRailAction(
                        if (embedded!=null && (playbackError.isNotBlank()||timedOut)) "Review sources" else "Return to details"
                    ) { playbackMenu=false;returnPlayerDetails() }
                },
                channels={
                    if (live) {
                        PlaybackRailAction("Channel Lists") { playbackMenu=false;openPlayerChannels() }
                        PlaybackRailAction("Channel options") { playbackMenu=false;channelActions(c) }
                    }
                    val favourite = if (live) isLiveFavourite(c) else vodFavourite(c)
                    PlaybackRailAction(if (favourite) "★ Favourite" else "☆ Favourite") { playerFavourite(c) }
                    if (footballFocus.main!=null) PlaybackRailAction("Return to main game") {
                        playbackMenu=false;returnToFocusMain()
                    }
                    if (footballFocus.active && footballFocus.flipEvent!=null) PlaybackRailAction("Flip to game") {
                        playbackMenu=false;footballFocus.flipEvent?.let { flipToFocus(it) }
                    }
                    PlaybackRailAction("Football Focus") { playbackMenu=false;focusSetup=true }
                },
                vpnAndLayout={
                    Text("Built-in WireGuard",style=MaterialTheme.typography.labelMedium,color=Theme.accent)
                    Text(VpnGuard.indicator.description+" · "+VpnGuard.status,
                        style=MaterialTheme.typography.labelSmall,color=VpnGuard.indicator.tint)
                    VpnGuard.currentName?.let { Text(it,style=MaterialTheme.typography.labelLarge) }
                    Text("Playback protection: "+VpnGuard.playback(c),style=MaterialTheme.typography.labelSmall,color=Color.LightGray)
                    PlaybackRailAction(
                        if (VpnGuard.currentName==null) "Connect / choose location" else "Change location",
                        enabled=VpnGuard.canChooseLocation
                    ) { playbackMenu=false;locations=true }
                    if (VpnGuard.currentName!=null) PlaybackRailAction("Disconnect & stop playback",enabled=VpnGuard.canDisconnect) {
                        playbackMenu=false
                        stopPlayback()
                        VpnGuard.disconnectOwned()
                    }
                    HorizontalDivider(color=Color(0x406F8499))
                    Text("Control layout",style=MaterialTheme.typography.labelMedium,color=Theme.accent)
                    Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                        DetailCommand({PlayerOptions.saveMinimalControls(false)},Modifier.weight(1f),selected=!PlayerOptions.minimalControls) { Text("Compact") }
                        DetailCommand({PlayerOptions.saveMinimalControls(true)},Modifier.weight(1f),selected=PlayerOptions.minimalControls) { Text("Minimal") }
                    }
                }
            )
        }
    }
    PlaybackOverlays()

    var showContinue by remember { mutableStateOf(prefs.getBoolean("showContinue", true)) }
    val activity = ctx as? android.app.Activity
    DisposableEffect(full, activity) {
        val window = activity?.window
        if (full && window != null) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            WindowInsetsControllerCompat(window, window.decorView).apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            if (full && window != null) {
                WindowInsetsControllerCompat(window, window.decorView).show(WindowInsetsCompat.Type.systemBars())
                WindowCompat.setDecorFitsSystemWindows(window, true)
            }
        }
    }
    trailerKey?.let { (key,title) -> TrailerPlayer(key, title) { trailerKey = null } }
    var lastPlayerControl by remember(playing) { mutableStateOf("play") }
    @OptIn(ExperimentalLayoutApi::class)
    @Composable fun FullScreenPlayer() {
        val compactPlayer=isTelevision(ctx)
        var controls by remember { mutableStateOf(true) }
        var interaction by remember { mutableStateOf(0) }

        var programme by remember(playing) { mutableStateOf<Pair<Channel,Prog>?>(null) }
        programme?.let { (c,p) -> ProgrammeInfo(c,p,System.currentTimeMillis(),{programme=null},{programme=null},watchLabel="Return to live") }
        var terminalSkip by remember(introDbGeneration) { mutableStateOf<IntroDbAction?>(null) }
        val dialogOpen=terminalSkip!=null || showExternalCaptions || audioEffectDialog || sonosDialog || sleepDialog || programme!=null || changeStream || playbackMenu || playerDiagnostics || playerChannels || locations || showTracks || liveMenu!=null || focusSetup || focusWatch!=null || focusLink!=null || vpnWait!=null
        var focusLabel by remember { mutableStateOf("") }
        var lastControl by remember { mutableStateOf(lastPlayerControl) }
        val iconFocus=remember { mutableMapOf<String,FocusRequester>() }

        val rootFocus = remember { FocusRequester() }
        val exitFocus = remember { FocusRequester() }
        @Composable fun MediaIcon(id:String,icon:ImageVector,label:String,selected:Boolean=false,onClick:()->Unit) {
            val requester=remember(id){if(id=="play") exitFocus else FocusRequester()}
            SideEffect{iconFocus[id]=requester}
            PlayerIconCommand(icon,label,{onClick();interaction++},Modifier.focusRequester(requester),selected){focusLabel=it;lastControl=id;lastPlayerControl=id;interaction++}
        }
        val seekFocus = remember { FocusRequester() }
        var seekMode by remember { mutableStateOf(false) }      // remote left/right keep seeking while the timeline is in use
        var barFocused by remember { mutableStateOf(false) }
        var seekNote by remember { mutableStateOf("") }
        val seekableNow = remember(player,playing, playbackState,engine) { if(nativeActive) playing?.type!="live" && native.duration>0 else PlayerControls.canSeek(player, playing?.type) }
        LaunchedEffect(seekNote) { if (seekNote.isNotEmpty()) { delay(1200); seekNote = "" } }
        LaunchedEffect(controls) { if (!controls) { seekMode = false; barFocused = false } }
        val transportKey: (KeyEvent) -> Boolean = { e ->
            val code = e.nativeKeyEvent.keyCode; val rep = e.nativeKeyEvent.repeatCount
            when (code) {
                android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN -> { seekMode = false; false }
                android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT ->
                    if (seekableNow && (!controls || seekMode || barFocused)) {
                        val delta = PlayerControls.holdDelta(rep)
                        if (delta > 0L) seekNote = PlayerControls.seekBy(transport, if (code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) delta else -delta)
                        seekMode = true; controls = true; interaction++; true
                    } else false
                android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER ->
                    if (controls && barFocused && rep == 0) { PlayerControls.togglePlay(transport); interaction++; true } else false
                else -> { val handled = PlayerControls.mediaKey(transport, code, seekableNow, rep) { seekNote = it }; if (handled) { controls = true; interaction++ }; handled }
            }
        }
        LaunchedEffect(controls,dialogOpen,PlayerOptions.minimalControls) { if(!dialogOpen){ delay(200); runCatching { if (controls) { val target=if(seekMode && seekableNow) seekFocus else if(PlayerOptions.minimalControls && lastControl !in listOf("play","streams","options","close")) exitFocus else iconFocus[lastControl] ?: exitFocus; runCatching{target.requestFocus()}.onFailure{runCatching{exitFocus.requestFocus()}} } else rootFocus.requestFocus() } } }

        LaunchedEffect(interaction,controls,playbackError,timedOut,playbackState,wantsPlay,dialogOpen) {
            if(controls && wantsPlay && !dialogOpen && playbackError.isEmpty() && !timedOut && playbackState==Player.STATE_READY) {delay(6500);controls=false}
        }
        LaunchedEffect(playbackError, timedOut, playbackState) { if (playbackError.isNotEmpty() || timedOut || playbackState == Player.STATE_IDLE) controls=true }
        Box(Modifier.fillMaxSize().background(Color.Black).focusRequester(rootFocus).onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) false else if (transportKey(e)) true else when(e.key) {
                Key.DirectionCenter, Key.Enter -> if (!controls) { controls=true; interaction++; true } else { interaction++; false }
                Key.DirectionUp, Key.DirectionDown -> if (!controls && playing?.type=="live") { step(if(e.key==Key.DirectionUp) -1 else 1); controls=true; interaction++; true } else { interaction++; false }
                Key.Menu -> { full = false; resetLiveNav(); true }
                Key.ChannelUp, Key.ChannelDown -> { step(if(e.key==Key.ChannelUp) 1 else -1); controls=true; interaction++; true }
                else -> { if(controls) interaction++; false }
            }
        }.focusable()) {
            VideoSurface(Modifier.fillMaxSize(),aspect=true)
            Box(Modifier.fillMaxSize().pointerInput(seekableNow,transport) {
                detectTapGestures(
                    onDoubleTap = { o ->
                        if (seekableNow) {
                            val third = size.width / 3f
                            val d = if (o.x < third) -PlayerControls.SKIP_MS else if (o.x > 2 * third) PlayerControls.SKIP_MS else 0L
                            if (d != 0L) { seekNote = PlayerControls.seekBy(transport, d); controls = true; interaction++ }
                            else { PlayerControls.togglePlay(transport); controls = true; interaction++ }
                        }
                    },
                    onTap = { controls = !controls; interaction++ }
                )
            })
            if (voiceSeekNote.isNotEmpty() || seekNote.isNotEmpty()) Text(voiceSeekNote.ifBlank{seekNote}, color=Color.White, style=MaterialTheme.typography.headlineSmall, modifier=Modifier.align(Alignment.Center).background(Color(0x99000000), RoundedCornerShape(12.dp)).padding(horizontal=18.dp, vertical=10.dp))
            val showOverlay=!playbackMenu && (controls || playbackError.isNotEmpty() || timedOut)
            val minimal=PlayerOptions.minimalControls
            val minimalVod = minimal && playing?.type in listOf("movie", "episode", "addon")
            val mediaTitle = remember(playing, episodeContext) {
                playing?.let { playbackTitle(it, episodeContext) }.orEmpty()
            }
            if(showOverlay && !minimalVod) {
                Row(Modifier.align(Alignment.TopCenter).fillMaxWidth(if(compactPlayer) .78f else .74f).padding(12.dp)
                    .glass(RoundedCornerShape(10.dp),tint=Theme.base.copy(alpha=.88f)).padding(horizontal=9.dp,vertical=5.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    if(!minimal) {
                        val vpn=VpnGuard.indicator
                        Icon(if(vpn==VpnGuard.Indicator.Connected) Icons.Filled.VerifiedUser else Icons.Filled.Security,
                            contentDescription=vpn.description,tint=vpn.tint,modifier=Modifier.size(19.dp))
                    }
                    Text(mediaTitle,color=Color.White,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f))
                    if(playing?.type=="live") Text("LIVE",color=Theme.accent,style=MaterialTheme.typography.labelSmall)
                    if(!minimal) AvBadgeRow(avBadges,compact=true)
                }
            }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .padding(horizontal=if(compactPlayer) 12.dp else 8.dp,vertical=6.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                val skipSource = playing
                val skipGeneration = introDbGeneration
                fun currentSkip(action: IntroDbAction): IntroDbAction? {
                    val source = skipSource ?: return null
                    if (playing != source || introDbGeneration != skipGeneration || playbackState != Player.STATE_READY ||
                        playbackError.isNotBlank() || timedOut || playbackForbidden || vpnWait != null ||
                        protectionNeeded(VpnGuard.playback(source), directAllowed) && !VpnGuard.ready() ||
                        (!nativeActive && !PlayerControls.canSeek(player, source.type))) return null
                    return introDbActions(introSegments, transport.currentPosition, transport.duration).firstOrNull { it == action }
                }
                if (!dialogOpen && introReady && seekableNow && introSegments.isNotEmpty()) {
                    IntroDbCommands(transport, introSegments, skipGeneration, Modifier.align(Alignment.End), onFocus = {
                        if (!controls) controls = true
                        interaction++
                    }) { action ->
                        val current = currentSkip(action) ?: return@IntroDbCommands
                        if (current.terminal) {
                            if (skipSource?.type != "addon" || successfulAddon != null) terminalSkip = current
                        } else current.target?.let {
                            if (controls) runCatching { exitFocus.requestFocus() }
                            transport.seekTo(it)
                            interaction++
                        }
                    }
                }
                terminalSkip?.let { action ->
                    val keepWatchingFocus = remember { FocusRequester() }
                    AlertDialog(onDismissRequest = { terminalSkip = null }, title = { Text("Finish playback?") },
                        text = { Text("These credits timings reach the end of this stream. IntroDB may be missing a post-credit scene. Continue watching if you are unsure.") },
                        confirmButton = { DetailCommand({
                            val current = currentSkip(action)
                            terminalSkip = null
                            if (current?.terminal == true) finishFromCredits(transport.duration)
                        }) { Text("Finish playback") } },
                        dismissButton = { DetailCommand({ terminalSkip = null }, Modifier.focusRequester(keepWatchingFocus)) { Text("Keep watching") } })
                    LaunchedEffect(Unit) { runCatching { keepWatchingFocus.requestFocus() } }
                }
                if(showOverlay) Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(12.dp),
                    tint=Theme.base.copy(alpha=if (minimalVod && playbackError.isBlank() && !timedOut) .76f else .90f))
                    .padding(horizontal=8.dp,vertical=5.dp),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                    PlaybackStatus()
                    if(episodeContext?.shuffled!=null) DetailCommand({episodeContext=episodeContext?.copy(shuffled=null)},selected=true) {
                        Text("Shuffle mode · Return to sequential")
                    }
                    val oldStream=rollback
                    if(oldStream!=null && vpnWait==null && (playbackError.isNotEmpty() || timedOut)) DetailActions {
                        DetailCommand({rollback=null;play(oldStream.first,position=oldStream.second,exact=true,nextContext=oldStream.third,switching=true)}) { Text("Previous stream") }
                        DetailCommand({changeStream=true}) { Text("Find streams") }
                    }
                    val channel=playing
                    if(channel?.type=="addon" && oldStream==null && playbackError.isNotBlank()) {
                        DetailCommand({changeStream=true}) { Text("Find streams") }
                    }
                    val live=channel?.type=="live"
                    val liveTime=if(live) guideClock() else 0L
                    val schedule=if(live && channel!=null) guideWindow(listOf(channel),tick,::eligible)[channel].orEmpty() else emptyList()
                    val currentShow=schedule.firstOrNull { liveTime in it.start until it.stop }
                    if(live) {
                        Text("Now: ${currentShow?.title ?: "No guide data"} · Next: ${schedule.firstOrNull { it.start>liveTime }?.title ?: "—"}",
                            style=MaterialTheme.typography.labelMedium,maxLines=1,overflow=TextOverflow.Ellipsis)
                        if(currentShow!=null) LinearProgressIndicator(progress={guideFraction(currentShow,liveTime)},modifier=Modifier.fillMaxWidth().height(2.dp),color=Theme.accent)
                    }
                    if (live && !nativeActive && fourThreeVideo && activeAspect == AspectMode.Fit &&
                        !aspectSuggestionDismissed && playbackState == Player.STATE_READY && playbackError.isBlank() &&
                        !timedOut && LocalConfiguration.current.screenWidthDp > LocalConfiguration.current.screenHeightDp) {
                        fun applySuggestion(mode: AspectMode?) {
                            runCatching { exitFocus.requestFocus() }
                            suggestedAspect = mode
                            aspectSuggestionDismissed = true
                            interaction++
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            DetailCommand({ applySuggestion(AspectMode.Zoom) }) { Text("Crop to fill") }
                            DetailCommand({ applySuggestion(AspectMode.Stretch) }) { Text("Stretch to fill") }
                            DetailCommand({ applySuggestion(null) }) { Text("Keep 4:3") }
                        }
                    }
                    val heading: (@Composable RowScope.() -> Unit)? = if (minimalVod) {
                        {
                            Text(mediaTitle, Modifier.weight(1f), color = Color.White,
                                style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (compactPlayer && avBadges.isNotEmpty()) {
                                Text(avBadges.take(2).joinToString(" · "), Modifier.widthIn(max = 135.dp),
                                    style = MaterialTheme.typography.labelSmall, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                        }
                    } else null
                    if(!live) SeekBar(transport,seekableNow,false,seekFocus,{barFocused=it;if(it)focusLabel="Seek"},{interaction++},
                        Modifier.fillMaxWidth(), compact = minimalVod, heading = heading)
                    @Composable fun PrimaryIcons() {
                        if(!minimal && live) MediaIcon("prev",Icons.Filled.SkipPrevious,"Previous channel"){step(-1)}
                        else if(!minimal && seekableNow) MediaIcon("rewind",Icons.Filled.Replay10,"Rewind 10 seconds"){seekNote=PlayerControls.seekBy(transport,-PlayerControls.SKIP_MS)}
                        MediaIcon("play",if(wantsPlay) Icons.Filled.Pause else Icons.Filled.PlayArrow,if(wantsPlay) "Pause" else "Play",selected=true){togglePlayback()}
                        if(!minimal && live) MediaIcon("next",Icons.Filled.SkipNext,"Next channel"){step(1)}
                        else if(!minimal && seekableNow) {
                            MediaIcon("forward",Icons.Filled.Forward30,"Forward 30 seconds"){seekNote=PlayerControls.seekBy(transport,30_000L)}
                            MediaIcon("restart",Icons.Filled.Replay,"Restart"){transport.seekTo(0);resumedFrom=0L}
                        }
                        if(!minimal && live) {
                            MediaIcon("channels",Icons.Filled.List,"EPG · Favourites · Groups"){openPlayerChannels("EPG")}
                            if(channel!=null && currentShow!=null) MediaIcon("programme",Icons.Filled.Schedule,"Programme information"){programme=channel to currentShow}
                            MediaIcon("quality",Icons.Filled.HighQuality,"Choose quality"){channel?.let{liveMenu=LiveChannelMenu(it,LiveChannelPage.Quality,true)}}
                        }
                        if(!live && activeVod!=null) MediaIcon("streams",Icons.Filled.SwapHoriz,"Change stream"){changeStream=true}
                        if(!minimal) MediaIcon("football",Icons.Filled.SportsSoccer,"Football Focus"){focusSetup=true}
                    }
                    @Composable fun SecondaryIcons() {
                        if(!minimal) {
                            channel?.let{c->MediaIcon("fav",if(if(live)isLiveFavourite(c) else vodFavourite(c)) Icons.Filled.Star else Icons.Filled.StarBorder,"Favourite",selected=if(live)isLiveFavourite(c) else vodFavourite(c)){playerFavourite(c)}}
                            MediaIcon("audio",Icons.Filled.ClosedCaption,"Audio / CC"){showTracks=true}
                            MediaIcon("av",Icons.Filled.Info,"AV info"){playerDiagnostics=true}
                        }
                        MediaIcon("options",Icons.Filled.Settings,"Options"){playbackMenu=true}
                        if(!minimal) MediaIcon("mini",Icons.Filled.PictureInPictureAlt,"Minimise"){full=false;resetLiveNav()}
                        MediaIcon("close",Icons.Filled.Close,"Close"){stopPlayback()}
                    }
                    FlowRow(horizontalArrangement=Arrangement.spacedBy(5.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        PrimaryIcons()
                        SecondaryIcons()
                        if (minimalVod && compactPlayer && focusLabel.isNotBlank()) {
                            Text(focusLabel, Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.labelSmall,
                                color = muted, maxLines = 1)
                        }
                    }
                    if(compactPlayer && !minimalVod) Text(focusLabel,style=MaterialTheme.typography.labelSmall,color=muted,maxLines=1,modifier=Modifier.height(15.dp))
                }
            }
        }
    }
    // Give each layout its own slots when returning from fullscreen playback.
    if (full) key("fullscreen-playback") { FullScreenPlayer() }
    else key("app-navigation") {
    CompositionLocalProvider(LocalYouTube provides youtube) {
    BoxWithConstraints(Modifier.fillMaxSize().glassBackdrop().onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.Menu && playing != null && !isTelevision(ctx)) { full = !full; true } else if (e.type == KeyEventType.KeyDown && e.key == Key.Menu && isTelevision(ctx)) { more=!more;true } else false }) {
        val tvLayout=isTelevision(ctx)
        val wide=tvLayout || maxWidth>=720.dp
        @Composable fun LiveSwitch(recentFocus: Modifier = Modifier) { Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp), verticalAlignment=Alignment.CenterVertically) { BrowseChip(modifier=recentFocus,selected=liveRecent,onClick={liveRecent=true},label={Text("Continue Watching")}); BrowseChip(selected=!guideMode && !liveRecent,onClick={liveRecent=false;guideMode=false},label={Text("Channels")}); BrowseChip(selected=guideMode && !liveRecent,onClick={liveRecent=false;guideMode=true},label={Text("Guide")}) } }
        fun openSearch() {
            if(tab=="Search") return
            searchOrigin=tab
            returnHomeFromCatalogue=false
            homeDetailOrigin=false
            hubReturn=null
            detailTrail.clear()
            catalogue.detail=null
            movieDetails=null
            episodes=null
            tab="Search"
            more=false
        }
        fun select(t:String) {
            if(t=="Search") { openSearch();return }
            hubReturn=null
            openSportsMyTeams=false; catalogue.detail=null; catalogues[t]?.detail=null; returnHomeFromCatalogue=false; homeMatch=null; detailTrail.clear();  if(t=="Live TV") liveRecent=true; homeDetailOrigin=false; resumeEpisode=null; movieDetails=null; tab=t; episodes=null; query=""; category=null; more=false }
        val artworkBrowse=embedded==null && tvLayout && tab in listOf("Movies","Series") && movieDetails==null && episodes==null
        var addonBrowsing by remember(tab) { mutableStateOf(true) }
        val detailChannel=movieDetails ?: openItem.takeIf{tab=="Series" && episodes!=null}
        var detailArt by remember(detailChannel){mutableStateOf("")}
        var addonArt by remember(tab,movieDetails){mutableStateOf("")}
        var addonDetail by remember(tab,movieDetails){mutableStateOf(false)}
        val isDetail=embedded!=null || detailChannel!=null || (tab=="Add-ons" && addonDetail)
        val homeArt = remember(tab) { mutableStateOf(emptyList<String>()) }
        var headerFocused by remember { mutableStateOf(false) }
        val homeActive = MovieProbe.foreground.value && tab == "Home" && !isDetail &&
            !full && !more && trailerKey == null && homeMatch == null
        val showHomeArt = wide && tab == "Home" && !isDetail && !full && homeMatch == null
        val screenArt = when {
            showHomeArt -> ""
            detailChannel != null -> detailArt.ifBlank { detailChannel.logo }
            embedded != null || tab == "Add-ons" -> addonArt
            else -> ""
        }
        val cinematicHome = tvLayout && showHomeArt && trailerKey == null
        val tvBrowse = when {
            !tvLayout || full || trailerKey != null -> null
            artworkBrowse -> catalogue.browse
            tab=="Add-ons" && addonBrowsing && !isDetail && movieDetails==null -> addonBrowseState
            else -> null
        }
        val hubRail=tvLayout && (tab in setOf("Streaming Hub","My Library","Search")) && !isDetail && !full && trailerKey==null
        val sportsRail = tvLayout && !full && trailerKey == null && tab == "Sports Centre"
        var sportsPicker by remember(tab) { mutableStateOf(false) }
        val railVisible = cinematicHome || tvBrowse != null || hubRail || sportsRail
        val homeContent = remember { FocusRequester() }
        Box(Modifier.fillMaxSize().then(if (railVisible) Modifier.background(Color(0xFF060F20)) else Modifier)) {
            ScreenArtwork(homeArt, showHomeArt, homeActive, screenArt, tvLayout, isDetail, artworkBrowse)
        Column(Modifier.fillMaxSize().then(if(railVisible)
            Modifier.padding(start=62.dp,end=10.dp,top=4.dp).focusRequester(homeContent).focusGroup()
            else Modifier.padding(12.dp))) {
            if(cinematicHome) {
                Box(Modifier.fillMaxWidth().padding(end=6.dp),contentAlignment=Alignment.CenterEnd) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        IconButton(onClick=::openSearch,modifier=Modifier.size(32.dp)) { Icon(Icons.Filled.Search,"Search") }
                        HeaderClock(true)
                    }
                }
            } else if(tvBrowse!=null) {
                CompactCatalogueHeader(navLabel(tab),tvBrowse) {
                    IconButton(onClick=::openSearch,modifier=Modifier.size(32.dp)) { Icon(Icons.Filled.Search,"Search") }
                    HeaderClock(true)
                }
            } else if(wide && !full && !hubRail && !sportsRail) {
                var headerIdle by remember(tab){mutableStateOf(false)}
                LaunchedEffect(tab,headerFocused,more,Theme.fadeHeader) {
                    headerIdle=false
                    if(tvLayout && Theme.fadeHeader && !headerFocused && !more){delay(5000);headerIdle=true}
                }
                val headerAlpha by animateFloatAsState(if(headerIdle) 0.16f else 1f,animationSpec=tween(450),label="headerFade")
                Row(Modifier.fillMaxWidth().padding(bottom=if(tvLayout) 3.dp else 8.dp),verticalAlignment=Alignment.CenterVertically) {
                    TvCommand(onClick={more=true},modifier=Modifier.onFocusChanged{headerFocused=it.hasFocus}.graphicsLayer{alpha=headerAlpha}) { Icon(Icons.Filled.Menu,contentDescription="Open navigation",modifier=Modifier.size(19.dp)); Spacer(Modifier.width(8.dp)); Text(navLabel(tab)) }
                    Spacer(Modifier.weight(1f))
                    if(tab!="Search") IconButton(onClick=::openSearch,modifier=Modifier.size(32.dp)) { Icon(Icons.Filled.Search,"Search") }
                    androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.logo_mark),contentDescription="ThirksIPTV",modifier=Modifier.size(24.dp).graphicsLayer{alpha=headerAlpha})
                    Spacer(Modifier.width(10.dp)); HeaderClock(tvLayout)
                }
            }
            if(!full && !wide) { Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically) { androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.logo_mark), contentDescription="ThirksIPTV", modifier=Modifier.size(34.dp)); Spacer(Modifier.width(8.dp)); Text("ThirksIPTV", style=MaterialTheme.typography.headlineSmall, fontWeight=FontWeight.Bold, color=blue); Spacer(Modifier.weight(1f)); if(tab!="Search") IconButton(onClick=::openSearch) { Icon(Icons.Filled.Search,"Search") }; FilledTonalButton(onClick={select("Settings")}) { Text("Settings") } } }
            @Composable fun PlayerPane(mod: Modifier) {
                if(playing?.type=="live" && tab=="Live TV") {
                    Column(mod,verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center) {
                            VideoSurface(Modifier.aspectRatio(16f/9f))
                        }
                        Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) { MiniCommands() }
                        FocusPlayerBanner()
                        PlaybackStatus()
                    }
                    return
                }
                Column(mod,verticalArrangement=Arrangement.spacedBy(5.dp)) {
                    VideoSurface(Modifier.weight(1f).fillMaxWidth(),controller=true)
                    playing?.let { c ->

                        Row(verticalAlignment=Alignment.CenterVertically) {
                            if(c.type=="live") { ChannelLogo(c,Modifier.size(42.dp)); Spacer(Modifier.width(8.dp)) }
                            PlayerVpnShield()
                            Text(LiveIdentity.displayName(c),color=Color.White,fontWeight=FontWeight.Bold,maxLines=2,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f))
                        }
                        FocusPlayerBanner()
                        AvBadgeRow(avBadges)
                        PlaybackStatus()
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                            if(c.type=="live") RemoteButton(onClick={step(-1)}) { Text("‹ Ch") }
                            RemoteButton(onClick={togglePlayback()}) { Text(if(wantsPlay) "Pause" else "Play") }
                            if(c.type=="live") RemoteButton(onClick={step(1)}) { Text("Ch ›") }
                            FocusPlayerCommands()
                            if (c.type == "live") {
                                TvCommand(onClick={liveMenu=LiveChannelMenu(c,LiveChannelPage.Quality,full)}) { Text("Choose quality") }
                                TvCommand(onClick={channelActions(c)}) { Text("Channel options") }
                                TvCommand(onClick={toggleLiveFavourite(c)}) { Text(if(isLiveFavourite(c)) "★ Favourite" else "☆ Favourite") }
                            }
                            RemoteButton(onClick={playbackMenu=true}) { Text("Options") }
                            RemoteButton(onClick={locations=true}) { Text("VPN location") }
                            RemoteButton(onClick={showTracks=true}) { Text("Audio / CC") }
                            if(nativeActive) RemoteButton(onClick={PlayerOptions.cycleAspect()}) { Text("Aspect: ${PlayerOptions.aspect.label}") }
                            RemoteButton(onClick={full=!full}) { Text(if(full) "Minimise" else "Full screen") }
                            RemoteButton(onClick={stopPlayback()}) { Text("Close") }
                        }
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                            if(c.type!="live") TextButton(onClick={playerFavourite(c)}) { Text(if(vodFavourite(c)) "★ Favourite" else "☆ Favourite") }
                            if(c.type=="movie"||c.type=="episode") { val w=if(c.type=="episode") openItem else c; if(w!=null) TextButton(onClick={Library.toggleWatch(w);watch=Library.watch()}) { Text(if(Library.inWatch(watch,w)) "✓ Watchlist" else "＋ Watchlist") } }
                            TextButton(onClick={diagnostics=!diagnostics}) { Text(if(diagnostics) "Hide diagnostics" else "Diagnostics") }
                        }
                        if(diagnostics) {
                            if(streamInfo.isNotBlank()) Text(streamInfo,color=Color.LightGray,style=MaterialTheme.typography.labelSmall)
                    playing?.fileSize?.let { Text("File size (reported) · "+formatBytes(it)) }
                            if(!fireTv) TextButton(onClick={val report=if(nativeActive) native.diagnostics() else StreamStats.report(ctx,player,streamInfo); (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("AV diagnostics",report))}) { Text("Copy AV diagnostics") }
                        }
                        if(c.type=="live") {
                            Text("Now: ${liveNow(c)?.title ?: "No guide data"}",color=Color.White,maxLines=2,overflow=TextOverflow.Ellipsis)
                            liveNow(c)?.let { n -> LinearProgressIndicator(progress={((System.currentTimeMillis()-n.start).toFloat()/(n.stop-n.start).coerceAtLeast(1L)).coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth()) }
                            Text("Next: ${liveGuide(c).firstOrNull { it.start > System.currentTimeMillis() }?.title ?: "—"}",color=muted,maxLines=1,overflow=TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            fun playHomeMatch(event:SportEvent, channel:Channel) {
                if (channel.url.isBlank()) return
                play(channel)
                homeMatch=event
                full=true
            }
            val appSettings: @Composable ColumnScope.() -> Unit = {
                var url by remember { mutableStateOf(Store.state.playlistUrl) }
                var host by remember { mutableStateOf(Store.state.xtream?.host.orEmpty()) }
                var user by remember { mutableStateOf(Store.state.xtream?.user.orEmpty()) }
                var pass by remember { mutableStateOf(Store.state.xtream?.pass.orEmpty()) }
                var netText by remember { mutableStateOf("") }; var netBusy by remember { mutableStateOf(false) }
                val tv = isTelevision(ctx)
                var section by remember { mutableStateOf("Appearance") }
                fun fieldMod(i:Int):Modifier=Modifier
                val sections=listOf("Appearance","Streaming Service Hubs","Updates","Provider","VPN","Dropbox Sync & Backup","Playback","Sonos","Storage","API settings","Release discovery","Google AI","Sports","Diagnostics","Library","History")
                val sectionScroll=key(section) { rememberScrollState() }
                Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        Text("Settings",style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
                        Text("v"+remember(ctx){installedVersion(ctx)},color=Theme.accent,style=MaterialTheme.typography.titleMedium,modifier=Modifier.glass(RoundedCornerShape(10.dp)).padding(horizontal=10.dp,vertical=5.dp))
                        Spacer(Modifier.width(6.dp)); TvCommand(onClick={section="Updates"}){Text("Updates")}
                    }
                    Row(Modifier.fillMaxWidth().weight(1f),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    if(wide) Column(Modifier.width(170.dp).fillMaxHeight().then(if(tv) Modifier else Modifier.glass(RoundedCornerShape(20.dp))).verticalScroll(rememberScrollState()).padding(8.dp),verticalArrangement=Arrangement.spacedBy(if(tv) 2.dp else 4.dp)) {
                        sections.forEach { name -> PaneItem(section==name,{section=name}) { Text(name,color=Color.White,fontWeight=if(section==name) FontWeight.SemiBold else FontWeight.Normal) } }
                    }
                    Column(Modifier.weight(1f).fillMaxHeight(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    if(!wide) Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        sections.forEach { name -> SettingsChip(selected=section==name,onClick={section=name},label={Text(name)}) }
                    }
                    Column(Modifier.fillMaxWidth().weight(1f).then(if(tv) Modifier else Modifier.glass(RoundedCornerShape(18.dp))).tvScroll(sectionScroll).verticalScroll(sectionScroll).padding(if(tv) 10.dp else 14.dp),verticalArrangement=Arrangement.spacedBy(if(tv) 6.dp else 10.dp)) {
                    if(wide) Text(section,style=MaterialTheme.typography.titleLarge,color=Color.White,fontWeight=FontWeight.SemiBold)
                    if(section=="Updates") { AppUpdatesScreen() }
                    if(section=="Streaming Service Hubs") HubSettings(hubs)
                    if(section=="Release discovery") ReleaseSettings(releases)
                    if(section=="VPN") { VpnSettings() }
                    if(section=="Dropbox Sync & Backup") { DropboxSettings() }
                    if (section == "Sonos") {
                        Text(sonosLink?.name ?: "No soundbar linked", style = MaterialTheme.typography.titleMedium)
                        sonosLink?.let { link ->
                            Text(if (link.directLan) "Direct LAN for soundbar commands" else "Default network route")
                            if (sonosStatus.isNotBlank()) Text(sonosStatus)
                        }
                        DetailCommand({ sonosDialog = true }) { Text("Set up soundbar") }
                        DetailCommand({ audioEffectDialog = true }) { Text("Night Sound schedule") }
                    }
                    if(section=="Playback") {
                    Text("Player controls",style=MaterialTheme.typography.titleMedium,color=blue)
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        SettingsChip(!PlayerOptions.minimalControls,{PlayerOptions.saveMinimalControls(false)}){Text("Compact")}
                        SettingsChip(PlayerOptions.minimalControls,{PlayerOptions.saveMinimalControls(true)}){Text("Minimal")}
                    }
                    Text("Minimal hides secondary icons; remote and voice commands remain available.",style=MaterialTheme.typography.labelSmall,color=muted)
                    DetailCommand({ audioEffectDialog = true }) { Text("Audio enhancement") }
                    Text("Preferred audio language",style=MaterialTheme.typography.titleLarge,color=blue)
                    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        listOf("en" to "English","" to "Automatic","it" to "Italian","fr" to "French","de" to "German","es" to "Spanish","pt" to "Portuguese","hi" to "Hindi","ar" to "Arabic").forEach { (code,label) -> SettingsChip(selected=audioLanguage==code,onClick={audioLanguage=code;cachePrefs.edit().putString("audio_language",code).apply();player.trackSelectionParameters=player.trackSelectionParameters.buildUpon().clearOverridesOfType(androidx.media3.common.C.TRACK_TYPE_AUDIO).setPreferredAudioLanguage(code.ifBlank { null }).build()},label={Text(label)}) }
                    }
                    Text("Preferred audio format", style = MaterialTheme.typography.titleMedium, color = blue)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        audioFormatsForPreference.forEach { (mime, label) ->
                            SettingsChip(selected = audioFormat == mime, onClick = {
                                audioFormat = mime
                                cachePrefs.edit().putString("preferred_audio_format", mime).apply()
                            }) { Text(label) }
                        }
                    }
                    Text("Subtitles by default", style = MaterialTheme.typography.titleMedium, color = blue)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("" to "Off", AUTO_TEXT to "Automatic", "en" to "English", "fr" to "French",
                            "de" to "German", "es" to "Spanish", "it" to "Italian", "pt" to "Portuguese",
                            "hi" to "Hindi", "ar" to "Arabic").forEach { (code, label) ->
                            SettingsChip(selected = subtitlePreference == code, onClick = {
                                subtitlePreference = code
                                cachePrefs.edit().putString("preferred_caption_language", code).apply()
                            }) { Text(label) }
                        }
                    }
                    QualitySettings()
                    ScanningSettings()
                    var autoNext by remember { mutableStateOf(cachePrefs.getBoolean("vod_autoplay",true)) }
                    SettingsCheckRow("Autoplay next episode after 10 seconds",autoNext) {
                        autoNext=it
                        cachePrefs.edit().putBoolean("vod_autoplay",it).apply()
                    }
                    Text("Playback compatibility", style=MaterialTheme.typography.titleLarge, color=blue)
                     Text("Network client",color=muted)
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        listOf("standard" to "Standard","okhttp" to "OkHttp").forEach { (id,label) -> SettingsChip(networkClient==id,{networkClient=id;cachePrefs.edit().putString("network_client",id).apply()}) { Text(label) } }
                    }
                    Text("HTTP User-Agent (blank = Media3 default)",color=muted)
                    ProviderField(streamAgent,{streamAgent=it;cachePrefs.edit().putString("stream_agent",it).apply()},"Custom User-Agent",Modifier)
                    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        listOf("" to "Default","VLC/3.0.21" to "VLC","ThirksIPTV/0.2" to "ThirksIPTV").forEach { (agent,label) ->
                            SettingsChip(selected=streamAgent==agent,onClick={streamAgent=agent;cachePrefs.edit().putString("stream_agent",agent).apply()},label={Text(label)})
                        }
                    }
                    Text("Live stream format (Xtream only)",color=muted)
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        listOf("auto" to "Original","ts" to "MPEG-TS","m3u8" to "HLS").forEach { (format,label) ->
                            SettingsChip(selected=liveFormat==format,onClick={changeFormat(format)},label={Text(label)})
                        }
                    }
                    Text("Changing format reconnects the current Xtream channel. HLS and the Default user-agent are recommended for normal playback.",color=muted)
                    SettingsCheckRow("Alternate video surface (TextureView)", useTexture) { changeSurface(it) }
                    SettingsCheckRow("Video-only diagnostic (no audio)", silentTest) {
                        silentTest = it
                        cachePrefs.edit().putBoolean("silent_test", it).apply()
                    }
                    Text("ExoPlayer with SurfaceView is recommended. Try TextureView for display problems. HDR source detection does not confirm HDR display output. Surface changes apply immediately to ExoPlayer. Video-only applies to next stream.",color=muted)
                    Text("Memory & storage", style=MaterialTheme.typography.titleLarge, color=blue)
                    Text(PlayerMemory.describe())
                    Text(DeviceMemory.describe())
                    SettingsCheckRow("Experimental video disk cache", cacheEnabled) {
                        cacheEnabled = it
                        cachePrefs.edit().putBoolean("enabled", it).apply()
                    }
                    Text("Applies to next movie or episode playback. Live TV bypasses cache.")
                    Text("Heap used: ${(Runtime.getRuntime().totalMemory()-Runtime.getRuntime().freeMemory())/1048576} MB · Free storage: ${ctx.filesDir.usableSpace/1048576} MB")
                    Text("EPG: ${Epg.storageBytes()/1024} KB · Catalogue: ${Store.storageBytes(ctx)/1024} KB"); Text("Startup local cache ready: $startupMs ms")
                    }
                    if(section=="Storage") { StorageScreen(canClearVideo=playing==null && !busy,externalBusy=busy,startupMs=startupMs,videoEnabled=cacheEnabled) }
                    if(section=="Provider") {
                        CatalogueMaintenance(catalogueIndex)
                    Text("IPTV provider", style=MaterialTheme.typography.titleLarge, color=blue)
                    if (tv) Text("Use Up/Down to select a field. Press OK to edit, then Save.", color=muted)
                    ProviderField(host,{host=it},"Xtream server URL",fieldMod(0),uri=true)
                    ProviderField(user,{user=it},"Username",fieldMod(1))
                    ProviderField(pass,{pass=it},"Password",fieldMod(2),password=true)
                    SettingsButton(modifier=fieldMod(3),enabled=!busy,onClick={work { val x=Xtream(host.trim(),user.trim(),pass); XtreamClient(x).account(); Store.setLogin(x); Store.syncXtream() }}) {Text("Connect and sync")}
                    SettingsButton(modifier=fieldMod(4), enabled=!busy, onClick={
                        val entered = Xtream(host.trim(),user.trim(),pass)
                        val saved = Store.state.xtream
                        val last = lastPlaybackDiagnostic
                        scope.launch {
                            busy=true; connectionReport="Testing connection..."
                            try { connectionReport=withContext(Dispatchers.IO) { ConnectionDiagnostics.run(entered,saved,last) } }
                            catch (e: CancellationException) { throw e }
                            catch (e: Exception) { connectionReport=ConnectionDiagnostics.safeError(e) }
                            finally { busy=false }
                        }
                    }) { Text("Test connection (read only)") }
                    if(connectionReport.isNotBlank()) {
                        Text(connectionReport, color=muted)
                        SettingsButton(onClick={ val clipboard=ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager; clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Connection diagnostics",connectionReport)) }) { Text("Copy safe diagnostic report") }
                    }
                    Store.state.xtream?.let { account ->
                        CheckProviderConnections(account, requiresVpn = VpnGuard.policy("live") != "Optional")
                    }
                    Text("Provider status and IP history",color=blue)
                    Text("Public IP lookup uses api.ipify.org; history stays on this device.",color=muted)
                    SettingsButton(onClick={checkProvider("Manual provider check",true,Xtream(host.trim(),user.trim(),pass))}) { Text("Check provider status") }
                    if(providerReport.isNotBlank()) Text(providerReport,color=muted)
                    SettingsButton(onClick={section="History"}) { Text("Connection history") }
                    Text("M3U playlist",color=blue)
                    ProviderField(url,{url=it},"M3U playlist URL",fieldMod(5),uri=true)
                    SettingsButton(modifier=fieldMod(6),enabled=!busy,onClick={work { Store.importPlaylist(url.trim()); Store.status="Playlist imported" }}) {Text("Import playlist")}
                    Text(status,color=muted)
                    acct?.let { a -> Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(18.dp)).padding(12.dp)) { Text("Account",fontWeight=FontWeight.Bold,color=blue); a.entries.forEach { e -> Text("${e.key}: ${e.value}") } } }
                    }
                    if(section=="History") {
                        SettingsButton(onClick={ val clipboard=ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager; clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Connection history",providerHistory)) }) { Text("Copy history (includes IP addresses)") }
                        SettingsButton(onClick={ProviderStatus.clear(ctx); providerHistory=""}) { Text("Clear connection history") }
                        if(providerHistory.isBlank()) Text("No connection history yet.")
                        providerHistory.split("\n\n").filter { it.isNotBlank() }.forEach { entry ->
                            var expanded by remember(entry) { mutableStateOf(false) }
                            SettingsButton(onClick={expanded=!expanded},modifier=Modifier.fillMaxWidth()) { Text(entry.substringBefore('\n'),maxLines=3) }
                            if(expanded) Text(entry,color=muted)
                        }
                    }
                    if(section=="Appearance") {
                    Text("Appearance",color=blue); Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) { listOf("aurora" to "Aurora Glass", "cinema" to "Cinema Glass", "adaptive" to "Adaptive Glass", "grey" to "Grey Glass", "dark" to "Dark Glass", Theme.MIDNIGHT to "Midnight Blue").forEach { (id,label) -> SettingsChip(selected=Theme.mode==id,onClick={Theme.set(id)},label={Text(label)}) } }
                    TypefaceSetting()
                    Text("TV interface density",color=blue)
                    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) { listOf("Compact","Standard","Large").forEach { size -> SettingsChip(selected=Theme.tvDensity==size,onClick={Theme.changeTvDensity(size)},label={Text(size)}) } }
                    Text("Adjusts TV text and channel/guide spacing. Phone layout is unchanged.",color=muted,style=MaterialTheme.typography.bodySmall)
                    Text("Poster size",color=blue); Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) { listOf("Small","Medium","Large").forEach { size -> SettingsChip(selected=Theme.posterSize==size,onClick={Theme.changePosterSize(size)},label={Text(size)}) } }
                    Text("TV clock size",color=blue); Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) { Theme.clockSizes.forEach { size -> SettingsChip(selected=Theme.clockSize==size,onClick={Theme.changeClockSize(size)},label={Text(size)}) } }
                    val cinemaPrefs=remember { ctx.getSharedPreferences("theme",0) }
                    for((key,label) in listOf("cinematic" to "Cinematic startup screen","startupQuotes" to "Movie and TV quotes on startup")) {
                        var enabled by remember(key,CloudSync.applied) { mutableStateOf(cinemaPrefs.getBoolean(key,true)) }
                        SettingsCheckRow(label,enabled) { enabled=it; cinemaPrefs.edit().putBoolean(key,it).apply() }
                    }
                    SettingsCheckRow("Auto-hide TV menu", Theme.autoHideMenu, Theme::changeAutoHideMenu)
                    SettingsCheckRow("Fade inactive TV header", Theme.fadeHeader, Theme::changeFadeHeader)
                    SettingsCheckRow("Show Continue watching on Home", showContinue) { enabled ->
                        showContinue = enabled
                        prefs.edit().putBoolean("showContinue", enabled).apply()
                    }
                    SettingsCheckRow("Hide Recordings", Theme.hideRecordings, Theme::changeHideRecordings)
                    Text("Menu order",style=MaterialTheme.typography.titleLarge,color=blue)
                    Text("Move items up or down. The order is saved on this device.",style=MaterialTheme.typography.bodySmall,color=muted)
                    Theme.menuOrder.forEachIndexed { index,id -> key(id) { Row(Modifier.fillMaxWidth().glass(RoundedCornerShape(10.dp)).padding(horizontal=8.dp,vertical=3.dp),verticalAlignment=Alignment.CenterVertically){Text(navLabel(id)+(if(id=="Recordings" && Theme.hideRecordings) " (hidden)" else ""),Modifier.weight(1f));TvCommand(onClick={Theme.moveMenu(id,-1)},enabled=index>0){Text("↑ Up")};Spacer(Modifier.width(5.dp));TvCommand(onClick={Theme.moveMenu(id,1)},enabled=index<Theme.menuOrder.lastIndex){Text("↓ Down")} } } }
                    TextButton(onClick={Theme.resetMenu()}){Text("Reset menu order")}
                    }
                    if(section=="API settings") ApiSettings()
                    if(section=="Google AI") GeminiSettings()
                    if(section=="Sports") AlertList()
                    if(section=="Diagnostics") {
                        Text(HomeDiagnostics.describe())
                        Text(footballFocus.diagnostics())
                    Text("Diagnostics & testing",style=MaterialTheme.typography.titleLarge,color=blue)
                    var diagnostic by remember { mutableStateOf("Crash log") }
                    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) { listOf("Crash log","Streaming services","Network").forEach { name -> SettingsChip(selected=diagnostic==name,onClick={diagnostic=name},label={Text(name)}) } }
                    if(diagnostic=="Streaming services") StreamingServiceTester()
                    if(diagnostic=="Crash log") {
                    Text("Local crash diagnostics",color=blue)
                    val reports by Terminations.reports.collectAsState()
                    val crashReport = remember(reports) {
                        listOfNotNull(reports.takeIf { it.isNotBlank() }?.let { "Recent process exits\n$it" },
                            CrashDiagnostics.read().takeIf { it.isNotBlank() }).joinToString("\n---\n")
                    }
                    if(crashReport.isBlank()) Text("No recorded crashes or guarded playback failures.",color=muted)
                    else CrashPages(crashReport)
                    if (crashReport.isNotBlank()) TextButton(onClick={ val clipboard=ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager; clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Crash diagnostics",crashReport)) }) { Text("Copy safe crash report") }
                    }
                    if(diagnostic=="Network") {
                    Text("Network tools",color=blue); Text("Check your connection before blaming a stream.",color=muted)
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        SettingsButton(enabled=!netBusy,onClick={ netBusy=true; netText="Checking your IP address..."; scope.launch { netText=withContext(Dispatchers.IO){ NetTools.ipInfo() }; netBusy=false } }) { Text("IP address check") }
                        SettingsButton(enabled=!netBusy,onClick={ netBusy=true; netText="Testing speed (about 10 seconds)..."; scope.launch { netText=withContext(Dispatchers.IO){ NetTools.speedTest() }; netBusy=false } }) { Text("Speed test") }
                    }
                    if(netText.isNotBlank()) Text(netText)
                    }
                    }
                    if(section=="Library") {
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text("Hide channel placeholders"); Text("Hide live channel headings beginning or ending with ##. Does not delete channels.",color=muted,style=MaterialTheme.typography.bodySmall) }
                        Switch(checked=remember(tick){Store.hideChannelPlaceholders()},onCheckedChange={Store.setHideChannelPlaceholders(it);tick++})
                    }
                    Tile("Manage groups") { groupQuery="";groupReturn="Settings";tab="Manage Groups" }; Tile("EPG management") { select("Live TV"); liveRecent=false; guideMode=true }; Text("Live TV profile: ${Store.state.active}"); (listOf("All channels")+Store.state.profiles.map{it.name}).distinct().forEach { p -> Tile(p) {Store.state.active=p;Store.save();tick++} }; Text(status) }
                    }
                    }
                    }
                    }
            }

            @Composable fun ColumnScope.LiveGuidePane() {
                LiveSwitch()
                val cats=liveIndex.groups
                var showGroups by remember { mutableStateOf(false) }
                if(tvLayout) {
                    if(showGroups) androidx.compose.ui.window.Dialog(onDismissRequest={showGroups=false},properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)) {
                        Box(Modifier.fillMaxWidth(0.94f).fillMaxHeight(0.88f),contentAlignment=Alignment.CenterStart) {
                            Column(Modifier.width(280.dp).fillMaxHeight().glass(RoundedCornerShape(20.dp),tint=Theme.panel.copy(alpha=1f)).padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                                Text("Channel groups",style=MaterialTheme.typography.titleLarge)
                                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) { TvCommand(onClick={showGroups=false}) { Text("Close") }; TvCommand(onClick={showGroups=false;groupType="live";groupQuery="";groupReturn="Live TV";tab="Manage Groups"}) { Text("Manage groups") } }
                                LazyColumn(Modifier.weight(1f)) {
                                    item { PaneItem(category==null,{category=null;showGroups=false}) { Text("All channels") } }
                                    item { PaneItem(category=="★",{category="★";showGroups=false}) { Text("★ Favourites") } }
                                    items(cats,key={it},contentType={"category"}){g->PaneItem(category==g,{category=g;showGroups=false}){Text(g.ifBlank{"Uncategorised"},maxLines=2,overflow=TextOverflow.Ellipsis)}}
                                }
                            }
                        }
                    }
                } else {
                    androidx.compose.foundation.lazy.LazyRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        item { FilterChip(selected=category==null,onClick={category=null},label={Text("All")}) }
                        item { FilterChip(selected=category=="★",onClick={category="★"},label={Text("Favourites")}) }
                        items(cats,key={it}) { g -> FilterChip(selected=category==g,onClick={category=g},label={Text(g.ifBlank{"Uncategorised"})}) }
                    }
                }
                GuideScreen(liveIndex.filterGroup(category),tick,busy,{work{Store.refreshEpg()}},{selectLive(it, true)},
                    position=guidePosition,positions=if(category==null) liveIndex.positions else emptyMap(),catchUp=if(Store.state.xtream!=null) ::watchArchive else null,
                    tv=tvLayout,playing=playing?.takeIf{it.type=="live"},onPreview={c->selectLive(c, false)},
                    preview={mod->if(playing?.type=="live") VideoSurface(mod) else Box(mod,contentAlignment=Alignment.Center){Text("OK to preview",style=MaterialTheme.typography.labelMedium,color=muted)}},
                    groupCommand={if(tvLayout) TvCommand(onClick={showGroups=true}){Text("Groups: "+when(category){null->"All";"★"->"Favourites";else->category.orEmpty().ifBlank{"Uncategorised"}},maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.widthIn(max=180.dp))}},isFavourite=::isLiveFavourite,onFavourite=::toggleLiveFavourite,sources=::eligible,onChannelActions=::channelActions,channelKey=liveQuality::key,guideTarget=guideTarget,onGuideTargetReached={guideTarget=null; liveReturnFocus=null},previewAlert={ FocusPlayerBanner() }, previewCommands={ playing?.takeIf { it.type == "live" }?.let { MiniCommands() } },onManageGroups={groupType="live";groupQuery="";groupReturn="Live TV";tab="Manage Groups"})
            }

            @Composable fun ColumnScope.GroupsPane() {
                Text("Manage groups", style=MaterialTheme.typography.headlineSmall, fontWeight=FontWeight.Bold, color=Color.White)
                Row(Modifier.horizontalScroll(rememberScrollState())) { listOf("live" to "Live TV", "movie" to "Movies", "series" to "TV shows").forEach { (t,n) -> FilterChip(selected=groupType==t,onClick={groupType=t;groupQuery=""},label={Text(n)}) } }
                ProviderField(groupQuery,{groupQuery=it},"Search groups")
                val all=remember(groupType,tick){Store.allGroups(groupType)}; val hidden=remember(groupType,tick){Store.hidden(groupType)}
                Row { TextButton(onClick={Store.setHidden(groupType,emptySet());if(groupType=="live"){Store.state.active="All channels";Store.save()};tick++}){Text("Show all")}; TextButton(onClick={Store.setHidden(groupType,all.toSet());tick++}){Text("Hide all")}; Button(onClick={tab=groupReturn}){Text("Done")}; TextButton(onClick={Store.setGroupOrder(groupType,emptyList());tick++}){Text("Reset order")} }
                Text("${all.count { it !in hidden }} of ${all.size} groups enabled", color=muted)
                if(groupQuery.isNotBlank()) { val m=all.filter{it.contains(groupQuery,true)}; Row { Button(onClick={Store.setHidden(groupType,hidden-m.toSet());tick++}){Text("Show all in these ${m.size}")}; TextButton(onClick={Store.setHidden(groupType,hidden+m);tick++}){Text("Hide all in these")} } }
                var moving by remember(groupType){mutableStateOf<String?>(null)}; var posText by remember{mutableStateOf("")}
                fun moveGroup(g:String,index:Int) {
                    val list=Store.allGroups(groupType).toMutableList()
                    if(!list.remove(g))return
                    list.add(index.coerceIn(0,list.size),g)
                    Store.setGroupOrder(groupType,list)
                    tick++
                }
                moving?.let{ g ->
                    val current=all.indexOf(g)
                    AlertDialog(onDismissRequest={moving=null},containerColor=Theme.panel.copy(alpha=1f), title={Text("Move "+g.ifBlank{"Uncategorised"})},
                        text={ Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                            Text("Position ${current+1} of ${all.size}",color=muted)
                            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                                TvCommand(onClick={moveGroup(g,current-1);posText=current.toString()},enabled=current>0){Text("↑ Up")}
                                TvCommand(onClick={moveGroup(g,current+1);posText=(current+2).toString()},enabled=current in 0 until all.lastIndex){Text("↓ Down")}
                            }
                            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                                TvCommand(onClick={moveGroup(g,0);posText="1"},enabled=current>0){Text("Move to top")}
                                TvCommand(onClick={moveGroup(g,all.lastIndex);posText=all.size.toString()},enabled=current in 0 until all.lastIndex){Text("Move to bottom")}
                            }
                            ProviderField(posText,{posText=it.filter{ch->ch.isDigit()}},"New position",compact=tvLayout)
                            Text("Arrow and top/bottom moves save immediately.",color=muted,style=MaterialTheme.typography.labelSmall)
                        }},
                        confirmButton={ Button(enabled=posText.toIntOrNull()?.let{it in 1..all.size}==true,onClick={posText.toIntOrNull()?.let{moveGroup(g,it-1)};moving=null}){Text("Apply position")} },
                        dismissButton={ TextButton(onClick={moving=null}){Text("Done")} })
                }
                LazyColumn(Modifier.weight(1f)) {
                    items(all.withIndex().filter{it.value.contains(groupQuery,true)}.toList(),key={it.value}) { iv ->
                        val g=iv.value
                        Row(Modifier.fillMaxWidth().padding(horizontal=6.dp,vertical=if(tvLayout) 2.dp else 6.dp),verticalAlignment=Alignment.CenterVertically) {
                            Text("${iv.index+1}. "+g.ifBlank{"Uncategorised"},Modifier.weight(1f),maxLines=2,overflow=TextOverflow.Ellipsis)
                            TvCommand(onClick={moveGroup(g,iv.index-1)},enabled=iv.index>0){Text("↑")}
                            Spacer(Modifier.width(3.dp))
                            TvCommand(onClick={moveGroup(g,iv.index+1)},enabled=iv.index<all.lastIndex){Text("↓")}
                            Spacer(Modifier.width(3.dp))
                            TvCommand(onClick={moving=g;posText=(iv.index+1).toString()}){Text("Move")}
                            Switch(checked=g !in hidden,onCheckedChange={Store.setHidden(groupType,if(it) hidden-g else hidden+g);tick++})
                        }
                    }
                }
            }

            @Composable fun ColumnScope.HomePane() {
                val visibleLive=liveIndex.visible
                val homeSources=rememberHomeSources(movieCatalogue,visibleSeries,visibleLive,movieState,seriesState)
                val favouriteChannels=liveIndex.favourites
                val releaseHistory = if(liveIndex===LiveChannelIndex.Empty) produceState<List<Channel>>(emptyList(),Library.historyRevision.intValue) {
                    value=withContext(Dispatchers.Default) {
                        Library.recent().filter { it.type!="live" && (!Store.hideChannelPlaceholders() || !Store.isChannelPlaceholder(it)) }
                    }
                }.value else liveIndex.recent
                HomeScreen(Store.state.channels.size, remember(releaseHistory,liveIndex,movieState.byId,seriesState.byId){
                    releaseHistory.distinctBy { if(it.type=="live") liveIndex.recentKeys[it] ?: it else libraryGroup(it) ?: watchTitleKey(it) }
                }, if (!showContinue) emptyList() else remember(tick,playing,Library.progressRevision.intValue,movieState.byId,seriesState.byId){
                    Library.continuing().filter { it.showOnHome() }.sortedByDescending { it.ts }.distinctBy { libraryGroup(it.item) ?: watchTitleKey(it.item) }
                }, remember(watch,movieState.byId,seriesState.byId) {
                    watch.distinctBy { libraryGroup(it) ?: Library.id(it) }.map { c ->
                        libraryGroup(c)?.let { it.card(it.listings.first()) } ?: c
                    }
                }, liveIndex.visible, movieState.homeRows ?: movieCatalogue, seriesState.homeRows ?: visibleSeries,
                { if (it.type == "live") selectLive(it, false) else play(it) },
                { c ->
                    val series=c.type in listOf("series","episode") || c.group=="series" && c.type=="stremio" ||
                        c.type=="addon" && c.streamId.startsWith("series:")
                    val dest=if(series) "Series" else "Movies"
                    val state=catalogues.getValue(dest)
                    val identity=watchTitleKey(c)
                    val found=libraryGroup(c)
                    val parent=when(c.type) {
                        "episode" -> Store.visible("series").firstOrNull { it.seriesId==c.seriesId }
                        "addon","stremio" -> {
                            val id=identity.substringAfter("stremio:").substringAfter(':')
                            c.copy(url="",type="stremio",group=if(series) "series" else "movie",streamId=id)
                        }
                        else -> c
                    }
                    if(c.type=="live") selectLive(c, false)
                    else if(found==null && parent==null) movieDetails=c
                    else {
                        select(dest)
                        returnHomeFromCatalogue=true
                        val group=found ?: groupTitles(listOf(homeListing(parent!!))).single()
                        state.detail=TitleDetails(group,group.listings.first()).also {
                            if(c.type=="episode") it.episode=episodeNumber(c.name)
                            if(c.type=="addon") it.episode=c.catalogueEpisode?.let(::episodeNumber)
                        }
                    }
                },
                { select(it) },wide=wide,onHomeArt={ homeArt.value=it },onFixturePlay=::playHomeMatch,
                    active=startup.firstFrame && homeActive && playing==null, navigationFocused=wide && headerFocused,
                    catalogueLoading=startup.loadingCatalogue || movieState.homeRows==null || seriesState.homeRows==null,
                    navigation=homeNavigation, liveQuality=liveQuality, playing=playing, guideRevision=tick, releaseRowsFor={ layout -> rememberReleaseRows(releases, movieState, seriesState, watch, releaseHistory, layout) }, hideRelease=releases::hide,
                    openRelease={ card ->
                        // Keep the precise match. A second lookup by provider ID alone
                        // could select a different group after a conflict or a refresh.
                        val dest=if(card.item.movie) "Movies" else "Series"
                        val state=catalogues.getValue(dest)
                        val match=card.group?.takeIf { it in state.knownGroups }
                        val group=match ?: groupTitles(listOf(homeListing(card.item.channel()))).single()
                        select(dest)
                        returnHomeFromCatalogue=true
                        state.detail=TitleDetails(group,group.listings.first(), discoveryOnly=match==null)
                    },
                    guideSources=::eligible, onGuideVisible={ homeGuideVisible=it },homeSources=homeSources,favouriteLive=favouriteChannels,onPinOpen={ pin ->
                        if(pin.kind=="addon") homeSources.catalogue(pin)?.let { cat ->
                            val dest=if(cat.type=="movie") "Movies" else "Series"
                            select(dest)
                            if (tvLayout) catalogues.getValue(dest).browse.apply { reset(); this.category=null; this.query="" }
                            catalogues.getValue(dest).source=CatalogueSource.ADDONS;catalogues.getValue(dest).selected=cat
                        } else homeSources.group(pin)?.let { group ->
                            if(pin.kind=="live") { select("Live TV");liveRecent=false;guideMode=false;liveGrp=group }
                            else {
                                val dest=if(pin.kind=="movie") "Movies" else "Series"
                                select(dest)
                                val pinned=catalogues.getValue(dest)
                                pinned.source=CatalogueSource.IPTV
                                pinned.selected=null
                                if (tvLayout) pinned.browse.apply { reset(); this.category=group; this.query="" }
                                else category=group
                            }
                        }
                    }, openMyTeams = { select("Sports Centre"); openSportsMyTeams = true })
            }

            val browsePane: @Composable ColumnScope.() -> Unit = {
                if(tab=="Home") { Box(Modifier.fillMaxWidth().glass(RoundedCornerShape(26.dp), tint=Color(0x2238BDF8)).padding(16.dp)) { Column { Text("YOUR ENTERTAINMENT CENTRE",color=blue,style=MaterialTheme.typography.labelSmall); Text("Live. Sport. Cinema.",style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold); Text("${Store.state.channels.size} items in your library"+(acct?.get("Expires")?.let{" · Expires $it"}?:""),color=muted); Row { TextButton(onClick={select("Live TV")}){Text("Watch live")}; TextButton(onClick={select("Sports Centre")}){Text("Sports Centre")} } } }; if(Store.state.channels.isEmpty()) Tile("Connect your IPTV source") {tab="Settings"}
                val recent=liveIndex.recent
                if(tab=="Home" && recent.isNotEmpty()) { Text("Recently watched",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold); androidx.compose.foundation.lazy.LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) { items(recent) { c -> Box(Modifier.width(150.dp)) { MediaCard(c,c.type!="live") { if(c.type=="movie") movieDetails=c else if(c.type=="live") selectLive(c, false) else play(c) } } } } }
                if(tab=="Home" && watch.isNotEmpty()) { Text("Watchlist",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold); androidx.compose.foundation.lazy.LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) { items(watch) { c -> Box(Modifier.width(120.dp)) { MediaCard(c,true) { select(if(c.type=="series") "Series" else "Movies"); category="＋" } } } } } }
                if(!artworkBrowse) Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically) { if(tab!="Home" && !(tvLayout && tab in listOf("Movies","Series"))) Text(navLabel(tab), style=MaterialTheme.typography.headlineSmall, fontWeight=FontWeight.Bold); Spacer(Modifier.weight(1f)); IconButton(onClick=::openSearch) { Icon(Icons.Filled.Search, contentDescription="Search", tint=blue) }; if(tab in listOf("Movies","Series") && episodes==null) IconButton(onClick={groupType=if(tab=="Movies") "movie" else "series";groupQuery="";groupReturn=tab;tab="Manage Groups"}) { Icon(Icons.Filled.Settings,contentDescription="Manage groups",tint=blue) } }
                fun open(c:Channel) {
                    when(c.type) {
                        "movie","series","stremio" -> openRelated(c)
                        "episode" -> movieDetails=c
                        else -> play(c)
                    }
                }
                if(episodes==null && (tab=="Movies" || tab=="Series")) {
                    val kind=if(tab=="Movies") "movie" else "series"
                    key(kind) { CatalogueGrid(catalogue,catalogueIndex,kind,if(kind=="movie") movieCatalogue else visibleSeries,
                        if (artworkBrowse) catalogue.browse.category else category,
                        { if (artworkBrowse) catalogue.browse.category=it else category=it },
                        if (artworkBrowse) catalogue.browse.query else query,
                        fav,watch,showAllQuality,{showAllQuality=!showAllQuality},
                        { catalogue.browse.query=it }, {
                            groupType=kind;groupQuery="";groupReturn=tab;tab="Manage Groups"
                        },compactTv=artworkBrowse,openSearch=::openSearch) }
                    if(status=="Could not load episodes") Text(status)
                } else {
                val list=remember(tab,tick,episodes,query,fav,liveIndex) { (episodes ?: when(tab) { "Favourites"->liveIndex.favourites + Store.state.channels.filter { it.type != "live" && it.name in fav }; "Catch-up"->Store.visible("live").filter{it.archiveDays>0}; else->Store.visible("live") }).filter{it.name.contains(query,true)} }
                if(tab=="Live TV") LiveSwitch()
                if(tab=="Live TV" && episodes==null) OutlinedButton(onClick={groupType="live";groupQuery="";groupReturn="Live TV";tab="Manage Groups"}) { Text("⚙  Manage groups") }
                val episodeList = androidx.compose.foundation.lazy.rememberLazyListState()
                val categories=remember(list,tick){ val present=list.map{it.group}.toSet(); Store.allGroups("live").filter{it in present} }
                if(episodes==null && tab=="Live TV") {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {

                        FilterChip(selected=category==null,onClick={category=null},label={Text("All")})
                        FilterChip(selected=category=="★",onClick={category="★"},label={Text("★ Favourites")})
                        categories.forEach { g -> FilterChip(selected=category==g,onClick={category=g},label={Text(g.ifBlank{"Uncategorised"})}) }
                    }
                }
                val shown=if(category=="★") list.filter{if(it.type=="live") isLiveFavourite(it) else it.name in fav} else if(category==null || category !in categories) list else list.filter{it.group==category}

                Text("${shown.size} results",color=muted,style=MaterialTheme.typography.labelSmall)
                if(tab=="Home") {

                    LazyVerticalGrid(columns=GridCells.Adaptive(155.dp),modifier=Modifier.weight(1f),contentPadding=PaddingValues(vertical=6.dp)) { items(shown){c->MediaCard(c,false){open(c)}} }
                } else LazyColumn(Modifier.weight(1f), state = episodeList) {
                    items(shown) { c ->
                        Tile(c.name + if(tab=="Live TV") "  |  ${liveNow(c)?.title ?: "No guide data"}" else "") { open(c) }
                    }
                }
                if(episodes==null && shown.isEmpty()) Text(if(category=="new") "No provider addition dates available. Sync your provider in Settings." else "No matching content. Check group visibility or sync your provider in Settings.",color=muted)
                if(tab=="Catch-up") playing?.let { c -> if(c.archiveDays>0) { val past=Epg.forChannel(c).filter{it.stop<System.currentTimeMillis()}.takeLast(20); LazyColumn(Modifier.heightIn(max=160.dp)) {items(past){g->Tile(SimpleDateFormat("EEE HH:mm",Locale.UK).format(g.start)+"  "+g.title){Store.client()?.let{play(c.copy(url=it.catchupUrl(c.streamId,g.start,(g.stop-g.start)/60000)))}}}} } }; Text(status) }
            }
            @Composable fun Content(mod: Modifier) { Column(mod) {
                val match = homeMatch
                if (match!=null && tab=="Home" && playing?.type=="live" && movieDetails==null) {
                    MiniMatchPane(match,remember(tick){Store.visible("live")},::playHomeMatch) { homeMatch=null }
                } else if(tab=="Live TV" && embedded==null && movieDetails==null &&
                    liveIndex===LiveChannelIndex.Empty && (ctx as? MainActivity)?.indexReady==false) {
                    Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) { StartupProgress(LaunchStage.Channels) }
                } else
                when(if(embedded!=null) "CatalogueDetails" else if(movieDetails!=null) "MovieDetails" else if(tab=="Live TV" && liveRecent) "LiveRecent" else if(tab=="Live TV" && guideMode) "LiveGuide" else if(tab=="Live TV") "LivePanes" else tab) {
                    "CatalogueDetails" -> embedded?.let { details ->
                        UnifiedDetails(details,playing==null && trailerKey==null && !full,streamAgent,close={
                            catalogue.detail=null
                            if(detailTrail.isNotEmpty()) closeDetails()
                            else if(returnHomeFromCatalogue) { returnHomeFromCatalogue=false; tab="Home" }
                        },artwork={addonArt=it},changed={watch=Library.watch()},openRelated=::openRelated,video={id,name->trailerKey=id to name}) { item,pos,session ->
                            addonOrigin=null
                            play(item,position=pos,nextContext=session)
                        }
                    }
                    "MovieDetails" -> {
                        val movie = movieDetails!!
                        if(movie.type=="movie") {
                            val details=remember(movie) {
                                val group=libraryGroup(movie) ?: groupTitles(listOf(Listing(movie))).single()
                                TitleDetails(group,group.listings.first())
                            }
                            UnifiedDetails(details,playing==null,streamAgent,::closeDetails,{detailArt=it},{watch=Library.watch()},::openRelated,
                                {id,name->trailerKey=id to name}) { item,pos,session -> play(item,position=pos,nextContext=session) }
                        } else key(movie) { MovieDetailsScreen(movie, ::closeDetails, { play(movie); full=true }, { watch = Library.watch() }, { k -> trailerKey = k to movie.name }, onArtworkChanged={detailArt=it},openTitle=::openRelated, playVideo={id,name -> trailerKey=id to name}, canInspect=MovieProbe.foreground.value && playing==null && trailerKey==null && !full && VpnGuard.canProbe(), agent=streamAgent, onStartOver={play(movie,true);full=true}) }
                    }
                    "Settings" -> appSettings()
                    "Sports Centre" -> SportsCentre(remember(tick) { Store.visible("live") }, startInMyTeams = openSportsMyTeams, picker = sportsPicker, setPicker = { sportsPicker=it }, onFootballFocus = { focusSetup = true }, launcherEvent = launcherEvent, consumed = { launcherEvent = null }) { play(it) }
                    "LiveRecent" -> {
                        val tabFocus = remember { FocusRequester() }
                        LiveSwitch(Modifier.focusRequester(tabFocus))
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            DetailCommand({liveGrp=null;openBrowserGroups=wide;browserPosition.query="";liveChan=null;guideMode=false;liveRecent=false}) { Text("Groups") }
                            DetailCommand({liveGrp="★";browserPosition.query="";liveChan=null;guideMode=false;liveRecent=false}) { Text("★ Favourites") }
                            DetailCommand({category=null;guidePosition.search=true;guidePosition.query="";guideMode=true;liveRecent=false}) { Text("Search channels") }
                        }
                        LaunchedEffect(continueLive.isEmpty(), liveReturnFocus) {
                            if (continueLive.isEmpty() && liveReturnFocus != null) {
                                withFrameNanos { }
                                tabFocus.requestFocus()
                                liveReturnFocus = null
                            }
                        }
                        if (continueLive.isEmpty()) Text("Recently watched live channels appear here.", color = muted)
                        RecentLiveGuide(continueLive, Modifier.weight(1f),
                            playing?.takeIf { it.type == "live" && liveQuality.isPlayingSource(it) }, liveQuality,
                            ::eligible, { selectLive(it, true) }, ::channelActions,
                            liveReturnFocus.takeIf { continueLive.isNotEmpty() }, { liveReturnFocus = null })
                    }
                    "LiveGuide" -> LiveGuidePane()
                    "Manage Groups" -> GroupsPane()
                    "LivePanes" -> LiveBrowser(liveIndex, ::isLiveFavourite, tick, wide, liveGrp, {liveGrp=it}, liveChan, {liveChan=it}, { selectLive(it, true) },
                        ::watchArchive,
                        ::toggleLiveFavourite,
                        { c -> selectLive(c, !wide) },
                        { c -> liveMenu = LiveChannelMenu(c, LiveChannelPage.Actions, fullScreen = true, channelGuide = !wide) },
                        playing?.takeIf { it.type=="live" }, browserPosition,
                        { mod -> if(playing?.type=="live") VideoSurface(mod) else Box(mod, contentAlignment=Alignment.Center) { Text("Select a channel to watch",color=muted) } },
                        channelKey=liveQuality::key, variants=::eligible,openGroups=openBrowserGroups,onGroupsOpened={openBrowserGroups=false},
                        qualitySources={ channel ->
                            val options = eligible(channel)
                            val source = playing?.takeIf { it in options && liveQuality.isPlayingSource(it) }
                                ?: liveQuality.preferred(channel, options)
                            listOf(source) + options.filterNot { it == source }
                        }, qualityResult=liveQuality::result, isPlayingSource=liveQuality::hasCurrentFormat,
                        returnFocus=liveReturnFocus, onFocusRestored={liveReturnFocus=null},
                        previewAlert={ FocusPlayerBanner() }, previewCommands={ playing?.takeIf { it.type == "live" }?.let { MiniCommands() } }) {
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp), verticalAlignment=Alignment.CenterVertically) { Box(Modifier.weight(1f)) { LiveSwitch() }; OutlinedButton(onClick={groupType="live";groupQuery="";groupReturn="Live TV";tab="Manage Groups"}) { Text("⚙  Manage groups") } } }
                    "Catch-up" -> CatchUpScreen(remember(tick){Store.visible("live")}) { play(it) }
                    "Home" -> HomePane()
                    "My Library" -> LibraryCatalogue(libraryBrowse,watch,movieState,seriesState,liveIndex,
                        liveQuality::key,::toggleLiveFavourite,::channelActions,{watch=Library.watch()}) { catalogue.detail=it }
                    "Search" -> {
                        UniversalSearch(searchNav,movieState,seriesState,catalogueIndex,liveIndex,hubs,liveQuality::key) { hit ->
                            when(hit.kind) {
                                SearchKind.Movie,SearchKind.Show -> hit.group?.let { group ->
                                    catalogue.detail=TitleDetails(group,group.listings.first(),group.listings.none {
                                        it.catalog!=null || it.channel.type!="stremio"
                                    }).also { hit.service?.let { service -> it.service=service }
                                        it.hub=hit.hub
                                        it.serviceOptions=hit.serviceOptions }
                                }
                                SearchKind.Live -> searchNav.live=hit.live
                                SearchKind.Person -> searchNav.person=hit.person
                                SearchKind.Service,SearchKind.Collection -> hit.service?.let { service ->
                                    hubReturn="Search"
                                    hubService=service.name
                                    navigationByService.getOrPut(service.key) { HubNavigation() }.apply {
                                        clearFilter()
                                        this.tab=0
                                        browse.category=hit.collection?.name
                                    }
                                    tab="Streaming Hub"
                                }
                                SearchKind.All -> Unit
                            }
                        }
                        searchNav.live?.let { channel ->
                            AlertDialog(onDismissRequest={searchNav.live=null},title={Text(channel.name)},
                                text={Text(channel.group.ifBlank { "Live TV" })},
                                confirmButton={TextButton({ searchNav.live=null;selectLive(channel,true) }) { Text("Watch live") }},
                                dismissButton={TextButton({searchNav.live=null}) { Text("Back") }})
                        }
                        searchNav.person?.let { person ->
                            Profile(person,Channel(person.name,"",""),Ratings.tmdbKey,{searchNav.person=null}) { credit ->
                                searchNav.person=null
                                val channel=credit.local ?: HubTitle((if(credit.series) "tv/" else "movie/")+credit.id,
                                    credit.title,credit.year,credit.poster,"","",0.0,overview=credit.overview).channel()
                                val group=libraryGroup(channel) ?: groupTitles(listOf(homeListing(channel))).single()
                                catalogue.detail=TitleDetails(group,group.listings.first(),credit.local==null)
                            }
                        }
                    }
                    "Streaming Hub" -> {
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Text("Streaming Hub",style=MaterialTheme.typography.titleMedium)
                            SettingsChip(Theme.hubUkOnly,{Theme.setHubUkOnly(!Theme.hubUkOnly)}) { Text("UK only") }
                            Text(if(Theme.hubUkOnly) "United Kingdom" else "Worldwide",style=MaterialTheme.typography.labelSmall)
                        }
                        if(activeHub!=null && hubNav!=null) {
                            ServiceSelector(enabledServices,activeHub.service.name) { hubService=it }
                            key(activeHub.service.key) {
                                HubScreen(activeHub,hubNav,movieState,seriesState,watch,{watch=Library.watch()},releases,
                                    MovieProbe.foreground.value && !more && playing==null && trailerKey==null && !full,::openSearch,
                                    launcherSelection?.takeIf { it.service == activeHub.service.name }?.id,
                                    { owner?.launcherSelection = null }) {
                                    catalogue.detail=it
                                }
                            }
                        } else Text("Enable a service in Settings → Streaming Service Hubs.")
                    }
                    "Add-ons" -> StremioScreen(addonBrowseState, {addonBrowsing=it}, { watch = Library.watch() }, stremioOpen, { stremioOpen = null }, onPlaybackOrigin={addonOrigin=it},onArtworkChanged={art,isDetails->addonArt=art;addonDetail=isDetails},openRelated=::openRelated,resolve=::libraryGroup) { item,pos,session -> play(item,position=pos,nextContext=session); full = true }
                    "Recordings" -> Text("Recording support is planned for a future build.")
                    else -> browsePane()
                }
            } }
            val browsingChannel = playing?.takeIf { playerChannels && it.type=="live" }
            if (browsingChannel!=null) {
                @Composable fun Picker(mod: Modifier) {
                    fun choose(channel: Channel) {
                        if (liveQuality.key(channel)==liveQuality.key(browsingChannel)) {
                            playerChannels=false
                            full=true
                        } else {
                            play(channel)
                            full = false
                        }
                    }
                    PlayerChannelPicker(liveIndex,browsingChannel,liveQuality,pickerMode,
                        ::eligible,::choose,{playerChannels=false},mod) { groupRows, groupsButton ->
                        GuideScreen(groupRows,tick,busy,{ work { Store.refreshEpg() } },::choose,
                            tv=tvLayout,onPreview=::choose,isFavourite=::isLiveFavourite,onFavourite=::toggleLiveFavourite,
                            sources=::eligible,channelKey=liveQuality::key,showPreview=false,groupCommand=groupsButton,position=pickerPosition,catchUp=if(Store.state.xtream!=null) ::watchArchive else null,
                            onChannelActions={ liveMenu=LiveChannelMenu(it,LiveChannelPage.Actions,fullScreen=false) },
                            onManageGroups={ playerChannels=false;groupType="live";groupQuery="";groupReturn=tab;tab="Manage Groups" })
                    }
                }
                @Composable fun Preview(mod: Modifier, video: Modifier) {
                    Column(mod,verticalArrangement=Arrangement.spacedBy(5.dp)) {
                        VideoSurface(video)
                        Text(LiveIdentity.displayName(browsingChannel),maxLines=1,overflow=TextOverflow.Ellipsis)
                        Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) { MiniCommands() }
                    }
                }
                if (wide) Row(Modifier.weight(1f),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Picker(Modifier.weight(1.25f).fillMaxHeight())
                    Preview(Modifier.weight(1f),Modifier.fillMaxWidth().aspectRatio(16f/9f))
                } else Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    Preview(Modifier.fillMaxWidth(),Modifier.fillMaxWidth().height(156.dp))
                    Picker(Modifier.weight(1f).fillMaxWidth())
                }
            } else if(full) PlayerPane(Modifier.weight(1f)) else if(wide && tab=="Live TV" && !liveRecent && (!guideMode || tvLayout)) Content(Modifier.weight(1f).fillMaxWidth()) else if(wide && playing!=null && tab!="Settings") Row(Modifier.weight(1f),horizontalArrangement=Arrangement.spacedBy(12.dp)) { Content(Modifier.weight(if (tab == "Live TV" && liveRecent) 2f else 1f).fillMaxHeight()); PlayerPane(Modifier.weight(1f).fillMaxHeight()) } else { if(playing!=null && tab!="Settings") PlayerPane(Modifier.height(240.dp).fillMaxWidth()); Content(Modifier.weight(1f).fillMaxWidth()) }
            if(!full && !wide) MobileNavigation(tabs,tab,more,::select) { more=it }
        }
        if(railVisible) key(tab) {
            TvRail(tabs, if (cinematicHome) homeNavigation else null,homeContent,more,{ more=it },::select,tab,tvBrowse, if (sportsRail) ({ sportsPicker=true }) else null)
        }
        else if(wide && !full && more) WideNavigation(tabs,tab,::select) { more=it }
        }
        }
    }
    }
}


@Composable
internal fun HeaderClock(tvLayout: Boolean) {
    val formatter = remember { SimpleDateFormat("HH:mm", Locale.UK) }
    var clock by remember { mutableStateOf(formatter.format(java.util.Date())) }
    val foreground = MovieProbe.foreground.value
    LaunchedEffect(foreground) {
        if (!foreground) return@LaunchedEffect
        while (true) {
            clock = formatter.format(java.util.Date())
            delay(60000L-System.currentTimeMillis()%60000L)
        }
    }
    Text(clock, modifier=if(tvLayout) Modifier.offset(x=3.dp,y=(-3).dp) else Modifier, color = VpnGuard.indicator.tint, fontWeight = FontWeight.Medium,
        fontSize = if (tvLayout) Theme.clockSp else MaterialTheme.typography.titleMedium.fontSize)
}

@Composable
private fun BoxScope.ScreenArtwork(
    homeArtwork: androidx.compose.runtime.State<List<String>>, showHomeArt: Boolean, homeActive: Boolean,
    detailArt: String, tvLayout: Boolean, isDetail: Boolean, compactCatalogue:Boolean=false
) {
    val ctx = LocalContext.current
    val homeArt = if (showHomeArt) homeArtwork.value else emptyList()
    var artIndex by remember(homeArt) { mutableIntStateOf(0) }
    var lastImage by remember(showHomeArt) { mutableStateOf<coil.memory.MemoryCache.Key?>(null) }
    val screenArt = if (showHomeArt) homeArt.getOrNull(artIndex).orEmpty() else detailArt
    if((tvLayout || showHomeArt) && screenArt.startsWith("http")) {
        val soft = tvLayout && !isDetail
        val gpu=soft && android.os.Build.VERSION.SDK_INT>=31 && androidx.compose.ui.platform.LocalView.current.isHardwareAccelerated
        val image=remember(ctx,screenArt,showHomeArt,soft,gpu) {
            when {
                soft -> softBackdropRequest(ctx, screenArt,gpu)
                    .placeholderMemoryCacheKey(lastImage.takeIf { showHomeArt }).build()
                showHomeArt -> homeImageRequest(ctx, screenArt, 260).size(1280, 720)
                    .placeholderMemoryCacheKey(lastImage).build()
                else -> coil.request.ImageRequest.Builder(ctx).data(screenArt).crossfade(300).build()
            }
        }
        AsyncImage(model=image,contentDescription=null,modifier=Modifier.matchParentSize().then(if(gpu) Modifier.blur(12.dp) else Modifier),
            alpha=if(Theme.midnight && !isDetail) 0.55f else 1f,
            contentScale=ContentScale.Crop,alignment=if(showHomeArt) Alignment.CenterEnd else Alignment.TopCenter,
            onSuccess={ if(showHomeArt) lastImage=it.result.memoryCacheKey },
            onError={ if(showHomeArt && homeActive && artIndex<homeArt.lastIndex) artIndex++ })
        if (showHomeArt && Theme.midnight) {
            Box(Modifier.matchParentSize()
                .background(Brush.horizontalGradient(listOf(Theme.base.copy(alpha=0.87f),Color.Transparent)))
                .background(Brush.verticalGradient(listOf(Theme.glow.copy(alpha=0.14f),Theme.base.copy(alpha=0.94f)))))
        } else if (showHomeArt) {
            Box(Modifier.matchParentSize()
                .background(Brush.horizontalGradient(
                    0f to Color(0xE308101C), 0.36f to Color(0x9208101C), 0.72f to Color.Transparent))
                .background(Brush.verticalGradient(
                    0f to Color(0x7507101D), 0.25f to Color.Transparent,
                    0.53f to Color(0x3607101D), 0.83f to Color(0xDA07101D), 1f to Color(0xFA07101D))))
        } else {
            val shades = if (isDetail) listOf(0.44f, 0.64f, 0.86f) else if(compactCatalogue) listOf(0.70f,0.83f,0.94f) else if(Theme.midnight) listOf(0.40f,0.56f,0.83f) else listOf(0.72f, 0.83f, 0.95f)
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(shades.map { Theme.base.copy(alpha = it) })))
        }
    }
}

// Keep the dialog branches outside the capture-heavy layout lambda. In 0.21.50
// ART rejected a move from an undefined high register before DialogProperties.
@Composable private fun MobileNavigation(tabs:List<String>,tab:String,more:Boolean,select:(String)->Unit,onMenu:(Boolean)->Unit) {
    if(more) androidx.compose.ui.window.Dialog(onDismissRequest={onMenu(false)}, properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(color=Theme.panel.copy(alpha=1f),shape=RoundedCornerShape(16.dp),modifier=Modifier.fillMaxWidth(0.9f).fillMaxHeight(0.85f)) {
            Column(Modifier.fillMaxHeight().verticalScroll(rememberScrollState()).padding(12.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.logo_mark),contentDescription="ThirksIPTV",modifier=Modifier.size(40.dp))
                    Spacer(Modifier.width(10.dp)); Text("ThirksIPTV",style=MaterialTheme.typography.titleLarge,color=blue)
                }
                Spacer(Modifier.height(16.dp))
                tabs.forEach { t -> NavigationDrawerItem(label={Text(navLabel(t))},selected=tab==t,onClick={select(t);onMenu(false)},icon={NavGlyph(t,MaterialTheme.colorScheme.onSurface)}) }
                TextButton(onClick={onMenu(false)}) { Text("Close menu") }
            }
        }
    }
    NavigationBar(containerColor=Theme.panel.copy(alpha=1f)) {
        listOf("Home","Live TV","Sports Centre","Movies","More").forEach { t -> NavigationBarItem(selected=if(t=="More") more || tab !in listOf("Home","Live TV","Sports Centre","Movies") else tab==t,onClick={if(t=="More") onMenu(!more) else {select(t);onMenu(false)}},icon={if(t=="More") Icon(Icons.Filled.Menu,contentDescription=t) else NavGlyph(t,MaterialTheme.colorScheme.onSurface)},label={Text(if(t=="Sports Centre") "Sports" else t,maxLines=1)}) }
    }
}

@Composable private fun WideNavigation(tabs:List<String>,tab:String,select:(String)->Unit,onMenu:(Boolean)->Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest={onMenu(false)},properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)) {
        Box(Modifier.fillMaxWidth(0.94f).fillMaxHeight(0.92f),contentAlignment=Alignment.CenterStart) {
            NavRail(tabs,tab,select,{onMenu(false)})
        }
    }
}

/** Shared by fullscreen and mini players, including Native playback. */
@Composable
private fun PlaybackClock(channel:Channel, transport:PlaybackTransport, full:Boolean, speed:Float, modifier:Modifier) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(full) {
        while (true) {
            delay(if (full) 60000L - now % 60000L else 2000L)
            now=System.currentTimeMillis()
        }
    }
    val format=remember { SimpleDateFormat("HH:mm",Locale.UK) }
    val end=when {
        full -> null
        channel.type=="live" -> Epg.now(channel,now)?.stop
        else -> finishAt(now,transport.duration,transport.currentPosition,speed)
    }
    val clock=format.format(java.util.Date(now))
    val vpn=VpnGuard.indicator
    Row(modifier.background(Color(0xCE080F18),RoundedCornerShape(10.dp))
        .padding(horizontal=8.dp,vertical=4.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
        Text(clock,color=vpn.tint,fontWeight=FontWeight.SemiBold,maxLines=1,
            fontSize=if(full) Theme.clockSp else MaterialTheme.typography.labelMedium.fontSize)
        if(end!=null) Text("· Ends ${format.format(java.util.Date(end))}",color=Color.White,
            style=MaterialTheme.typography.labelMedium,maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}

@Composable
private fun NativeVideo(native:NativePlayback) {
    LaunchedEffect(native.caption) {
        while(native.caption.isNotEmpty()) { delay(150); native.expireCaption() }
    }
    BoxWithConstraints(Modifier.fillMaxSize().clip(androidx.compose.ui.graphics.RectangleShape).background(Color.Black),
        contentAlignment=Alignment.Center) {
        val mode=PlayerOptions.aspect
        val ratio=native.videoRatio
        val fit=ratio>0f && mode!=AspectMode.Stretch && mode!=AspectMode.Zoom
        val width=if(fit) minOf(maxWidth,maxHeight*ratio) else maxWidth
        val height=if(fit) minOf(maxHeight,maxWidth/ratio) else maxHeight
        AndroidView(factory={ native.makeView(it) },
            modifier=Modifier.requiredSize(width*mode.scaleX,height*mode.scaleY),
            update={ native.scaling(mode) },onRelease={native.detach(it)})
        if(native.caption.isNotBlank()) Text(native.caption,Modifier.align(Alignment.BottomCenter)
            .padding(bottom=maxHeight*0.1f).background(Color(0xBA000000)).padding(5.dp),
            color=Color.White, textAlign=androidx.compose.ui.text.style.TextAlign.Center,maxLines=4)
    }
}

private class NativePlayback(private val context: android.content.Context,private val handoff:MediaHandoff): PlaybackTransport {
    private var media: android.media.MediaPlayer? = null
    private var view: android.view.SurfaceView? = null
    private var ready = false
    private var desired = true
    private var bufferPercent:Int?=null
    private var buffering=false
    var tracks by mutableStateOf(emptyList<NativeTrack>())
        private set
    var muted by mutableStateOf(false)
        private set
    var videoRatio by mutableFloatStateOf(0f)
        private set
    var caption by mutableStateOf("")
        private set
    private var preparedMs:Long?=null
    private var openedAt=0L
    fun stalled()=media!=null && desired && startup.firstFrameMs==null && nowMs()-openedAt>=12000L &&
        (!ready || !isPlaying || currentPosition==0L)
    private var startup=StartupTiming()
    private var nextAudioCheck=0L
    private val rejectedAudio=mutableSetOf<Int>()
    private var nativeAudioIndex=-1
    private var audioRejected=false
    private var lastAudioAttempt:Int?=null
    private var audioChecks=0
    private var preferredLanguage=""
    private fun nowMs()=android.os.SystemClock.elapsedRealtime()
    fun fallbackReason(live:Boolean)=audioFallbackReason(audioRejected,nativeAudioIndex>=0 || tracks.any { it.audio },
        audioMime,audioChecks,startup.firstFrameMs!=null,muted,live)

    private fun recoverNativeTrack() {
        // Do not retry the failed stream indefinitely when an OEM keeps reporting the old selection.
        while(true) {
            val alternate=nextNativeAudio(tracks,rejectedAudio,preferredLanguage) ?: return
            if(select(alternate)) return
            rejectedAudio.add(alternate.index)
        }
    }
    fun checkLateAudio() {
        val p=media ?: return
        if(!ready || muted || audioChecks>=3 || nowMs()<nextAudioCheck) return
        if(!audioRejected && tracks.any { it.audio && it.selected }) return
        audioChecks++
        nextAudioCheck=nowMs()+3000L
        refreshTracks(p)
        if(audioRejected) recoverNativeTrack()
        else if(tracks.none { it.audio && it.selected })
            preferredSound(tracks,preferredLanguage)?.let { select(it) }
    }
    private var audioMime:String?=null
    private var videoMime:String?=null
    private var resolution:String?=null
    private var captionIndex=-1
    private var captionEnd=Long.MAX_VALUE

    fun scaling(mode:AspectMode) {
        if(ready) runCatching { media?.setVideoScalingMode(if(mode==AspectMode.Zoom)
            android.media.MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
            else android.media.MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT) }
    }
    fun unmute() {
        runCatching { media?.setVolume(1f,1f) }.onSuccess { muted=false }
    }
    private fun refreshTracks(p:android.media.MediaPlayer) {
        nativeAudioIndex=runCatching { p.getSelectedTrack(android.media.MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO) }.getOrDefault(-1)
        tracks=p.nativeTracks()
        audioMime=tracks.firstOrNull { it.audio && it.selected }?.mime
        if(android.os.Build.VERSION.SDK_INT>=26) runCatching {
            val metrics=p.metrics
            videoMime=metrics?.getString(android.media.MediaPlayer.MetricsConstants.MIME_TYPE_VIDEO)
            audioMime=audioMime ?: metrics?.getString(android.media.MediaPlayer.MetricsConstants.MIME_TYPE_AUDIO)
        }
    }
    fun select(track:NativeTrack?):Boolean {
        val p=media ?: return false
        if(!ready || track?.readable==false) return false
        val ok=runCatching {
            if(track?.audio!=true) {
                caption=""
                captionIndex=-1
                tracks.filter { !it.audio && it.selected && it!=track }.forEach { p.deselectTrack(it.index) }
            }
            if(track!=null && !track.selected) p.selectTrack(track.index)
            if(track!=null && !track.audio) captionIndex=track.index
        }.isSuccess
        if(ok && track?.audio==true) {
            lastAudioAttempt=track.index
            audioRejected=false
        }
        refreshTracks(p)
        return ok
    }
    fun observation():Observation? {
        val player=media ?: return null
        if(!ready || startup.firstFrameMs==null) return null
        return runCatching {
            val w=player.videoWidth
            val h=player.videoHeight
            if(w<=0 || h<=0) null else Observation(MovieQuality.lines(w,h),
                (badges().filterNot { it=="Muted" }+"$w×$h").joinToString(" · "),System.currentTimeMillis(),true,true)
        }.getOrNull()
    }
    private fun size(w:Int,h:Int) {
        if(w<=0 || h<=0) return
        videoRatio=w.toFloat()/h
        resolution=when { w>=3840 && h>=1600->"4K"; w>=1920 && h>=800->"1080p"; w>=1280 && h>=540->"720p"; else->"${w}×$h" }
    }
    fun detectedHeight(): Int = runCatching { media?.videoHeight ?: 0 }.getOrDefault(0)
    fun badges():List<String> = buildList {
        resolution?.let { add(it) }
        videoMime?.let { add(when(it) { "video/hevc"->"HEVC"; "video/avc"->"H.264"; else->it }) }
        if(muted) add("Muted") else audioMime?.let {
            add(when { atmosSource(it)->"Dolby Atmos source"; it=="audio/eac3"->"Dolby Digital Plus"
                it=="audio/ac3"->"Dolby Digital"; it=="audio/mp4a-latm"->"AAC"; else->it })
        }
    }
    fun diagnostics():String = buildList {
        add("Android Native")
        addAll(badges())
        add(if(buffering) "BUFFERING" else if(ready) "READY" else "Preparing")
        preparedMs?.let { add("Prepared in $it ms") }
        startup.firstFrameMs?.let { add("First frame in $it ms") }
        startup.seekMs?.let { add("Resume seek $it ms") }
        add("Startup buffering: "+(startup.bufferMs(nowMs())?.let { "$it ms" } ?: "not reported"))
        if(rejectedAudio.isNotEmpty() || audioRejected) add("Native audio error 804 · rejected tracks: "+rejectedAudio.size)
        add("Audio tracks: "+tracks.count { it.audio })
        add(tracks.firstOrNull { it.audio && it.selected }?.label ?:
            if(nativeAudioIndex>=0) "Selected audio index $nativeAudioIndex" else "Audio selection unreported")
        add("Buffer: "+(bufferPercent?.let{"$it% reported"} ?: "not reported"))
    }.joinToString(" | ")
    fun expireCaption() {
        if(caption.isNotEmpty() && captionEnd!=Long.MAX_VALUE && currentPosition>=captionEnd) caption=""
    }
    private var state: ((Int,Boolean)->Unit)? = null
    fun makeView(ctx: android.content.Context): android.view.SurfaceView {
        val v=android.view.SurfaceView(ctx)
        v.isFocusable=false
        view=v
        v.holder.addCallback(object: android.view.SurfaceHolder.Callback {
            override fun surfaceCreated(holder:android.view.SurfaceHolder) { if(view===v) runCatching { media?.setDisplay(holder) } }
            override fun surfaceChanged(holder:android.view.SurfaceHolder,format:Int,width:Int,height:Int) {}
            override fun surfaceDestroyed(holder:android.view.SurfaceHolder) { if(view===v) runCatching { media?.setDisplay(null) } }
        })
        return v
    }
    fun detach(v:android.view.SurfaceView) { if(view===v) { view=null; runCatching { media?.setDisplay(null) } } }
    fun stop() {
        tracks=emptyList(); caption=""; captionIndex=-1; captionEnd=Long.MAX_VALUE
        rejectedAudio.clear(); nativeAudioIndex=-1; audioRejected=false; lastAudioAttempt=null
        preparedMs=null; startup=StartupTiming(); audioChecks=0; resolution=null; videoRatio=0f; audioMime=null; videoMime=null; muted=false
        val old=media; media=null; ready=false; state=null; bufferPercent=null;buffering=false; if(old!=null) handoff.releaseNative { runCatching { old.release() } } }
    override val currentPosition:Long get() = if(ready) runCatching { media?.currentPosition?.toLong() }.getOrNull() ?: 0L else 0L
    override val duration:Long get() = if(ready) runCatching { media?.duration?.toLong() }.getOrNull() ?: 0L else 0L
    override val isPlaying:Boolean get() = ready && runCatching { media?.isPlaying==true }.getOrDefault(false)
    override val playWhenReady get()=desired
    override fun seekTo(position:Long) {
        val limit=duration
        if (limit<=0) return
        caption=""
        val target=position.coerceIn(0L,limit)
        runCatching {
            if (android.os.Build.VERSION.SDK_INT>=26) media?.seekTo(target,android.media.MediaPlayer.SEEK_CLOSEST)
            else media?.seekTo(target.toInt())
        }
    }
    override fun play() { if(!desired) toggle() }
    override fun pause() { if(desired) toggle() }
    fun open(url:String,agent:String,silent:Boolean,language:String,start:Long,autoplay:Boolean,onState:(Int,Boolean)->Unit,onError:(String)->Unit,textLanguage:String="",preferredFormat:String="") {
        stop()
        val p=android.media.MediaPlayer()
        media=p; desired=autoplay; state=onState;buffering=true
        try {
            p.setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).setContentType(android.media.AudioAttributes.CONTENT_TYPE_MOVIE).build())
            preferredLanguage=language
            muted=silent
            val volume=if(silent) 0f else 1f
            p.setVolume(volume,volume)
            val opened=nowMs(); openedAt=opened
            p.setOnVideoSizeChangedListener { _,w,h -> if(media===p) size(w,h) }
            p.setOnTimedTextListener { _,text ->
                if(media===p && captionIndex>=0) {
                    captionEnd=Long.MAX_VALUE
                    caption=text?.text.orEmpty()
                }
            }
            if(android.os.Build.VERSION.SDK_INT>=28) p.setOnSubtitleDataListener { _,data ->
                if(media===p && data.trackIndex==captionIndex) {
                    captionEnd=(data.startTimeUs+data.durationUs)/1000
                    caption=data.data.toString(Charsets.UTF_8).replace(Regex("<[^>]+>"),"").trim()
                }
            }
            view?.holder?.takeIf{it.surface.isValid}?.let{p.setDisplay(it)}
            p.setOnPreparedListener {
                if(media===p) {
                    preparedMs=android.os.SystemClock.elapsedRealtime()-opened
                    ready=true
                    buffering=false
                    scaling(PlayerOptions.aspect)
                    size(p.videoWidth,p.videoHeight)
                    refreshTracks(p)
                    if(audioRejected) recoverNativeTrack()
                    else preferredSound(tracks,language,preferredFormat)?.takeUnless { it.selected }?.let { select(it) }
                    val text = tracks.firstOrNull {
                        !it.audio && it.readable && (it.language.equals(textLanguage, true) || textLanguage == AUTO_TEXT && it.selected)
                    }.takeIf { textLanguage.isNotBlank() }
                    select(text)
                    nextAudioCheck=nowMs()+1500L
                    if(start>0 && start<duration) {
                        startup.seeking(nowMs())
                        p.setOnSeekCompleteListener { if(media===p) startup.sought(nowMs()) }
                        // Resume on a nearby keyframe, avoiding a long exact decode on remote 4K files.
                        if(android.os.Build.VERSION.SDK_INT>=26)
                            p.seekTo(start,android.media.MediaPlayer.SEEK_CLOSEST_SYNC)
                        else seekTo(start)
                    }
                    if(desired) p.start()
                    onState(Player.STATE_READY,desired)
                }
            }
            p.setOnCompletionListener { if(media===p) { desired=false; onState(Player.STATE_ENDED,false) } }
            p.setOnErrorListener { _,what,extra -> if(media===p) { ready=false; onState(Player.STATE_IDLE,false); onError("Android Native error ($what / $extra)"); stop() }; true }
            p.setOnBufferingUpdateListener { _,percent->if(media===p) bufferPercent=percent }
            p.setOnInfoListener { _,what,_ -> if(media===p) {
                if(what==android.media.MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START && startup.firstFrameMs==null) {
                    startup.rendered(nowMs(),opened)
                    audioChecks=0
                    nextAudioCheck=nowMs()+1500L
                    refreshTracks(p)
                }
                if(what==android.media.MediaPlayer.MEDIA_INFO_AUDIO_NOT_PLAYING && !muted) {
                    audioRejected=true
                    audioChecks=0
                    nextAudioCheck=nowMs()+1000L
                    if(ready) {
                        refreshTracks(p)
                        (lastAudioAttempt ?: tracks.firstOrNull { it.audio && it.selected }?.index)?.let { rejectedAudio.add(it) }
                        recoverNativeTrack()
                    }
                }
                if(ready && what==android.media.MediaPlayer.MEDIA_INFO_METADATA_UPDATE) refreshTracks(p)
                if(what==android.media.MediaPlayer.MEDIA_INFO_BUFFERING_START) {startup.buffering(nowMs(),true);buffering=true;onState(Player.STATE_BUFFERING,desired)}; if(what==android.media.MediaPlayer.MEDIA_INFO_BUFFERING_END) {startup.buffering(nowMs(),false);buffering=false;onState(Player.STATE_READY,desired)} }; false }
            val headers=if(agent.isBlank()) emptyMap<String,String>() else mapOf("User-Agent" to agent.trim())
            if(headers.isEmpty() && (url.startsWith("https://") || url.startsWith("http://"))) p.setDataSource(url)
            else p.setDataSource(context,android.net.Uri.parse(url),headers)
            p.prepareAsync()
        } catch(e:Exception) { stop(); onState(Player.STATE_IDLE,false); onError("Android Native setup failed (${e.javaClass.simpleName})") }
    }
    private fun toggle() { desired=!desired; val p=media ?: return; if(ready) { runCatching { if(desired) p.start() else p.pause() }; state?.invoke(Player.STATE_READY,desired) } else state?.invoke(Player.STATE_BUFFERING,desired) }
}
