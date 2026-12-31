package com.thirks.iptv

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.ui.AspectRatioFrameLayout
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.delay
import android.view.KeyEvent as AKeyEvent

/** v0.16.0 player controls: seeking rules, transport keys, aspect ratio and speed. Live streams are never seekable. */
enum class AspectMode(val label: String, val resizeMode: Int, val scaleX:Float=1f,val scaleY:Float=1f) {
    Fit("Fit", AspectRatioFrameLayout.RESIZE_MODE_FIT),
    Zoom("Zoom", AspectRatioFrameLayout.RESIZE_MODE_ZOOM),
    Stretch("Stretch", AspectRatioFrameLayout.RESIZE_MODE_FILL),
    CropBars("Crop 4:3 bars", AspectRatioFrameLayout.RESIZE_MODE_FIT, 4f/3f, 4f/3f),
    WideBars("Stretch 4:3 bars", AspectRatioFrameLayout.RESIZE_MODE_FIT, 4f/3f, 1f);

    fun next(): AspectMode { val all = values(); return all[(ordinal + 1) % all.size] }
}

/** Aspect survives leaving full screen and app restarts. Speed is reset to 1x for every new title. */
object PlayerOptions {
    var aspect by mutableStateOf(AspectMode.Fit)
    var speed by mutableStateOf(1f)
    var minimalControls by mutableStateOf(false)
        private set
    private val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
    private var prefs: SharedPreferences? = null

    /** Loads the saved aspect setting once. Safe to call repeatedly. */
    fun init(ctx: Context) {
        if (prefs != null) return
        val p = ctx.applicationContext.getSharedPreferences("thirks_player_options", Context.MODE_PRIVATE)
        prefs = p
        minimalControls=p.getBoolean("minimal_controls",false)
        aspect = try { AspectMode.valueOf(p.getString("aspect", null) ?: "Fit") } catch (e: Exception) { AspectMode.Fit }
    }

    fun saveMinimalControls(value:Boolean) {
        minimalControls=value
        prefs?.edit()?.putBoolean("minimal_controls",value)?.apply()
    }

    fun setSpeed(player: Player, value: Float) {
        speed = value
        try { player.setPlaybackSpeed(value) } catch (e: Exception) { CrashDiagnostics.record("Playback speed", e) }
    }
    fun cycleSpeed(player: Player) {
        val i = speeds.indexOf(speed)
        setSpeed(player, if (i < 0) 1f else speeds[(i + 1) % speeds.size])
    }
    fun speedLabel(): String = if (speed == speed.toInt().toFloat()) "${speed.toInt()}×" else "$speed×"
    /** Explicit view scaling also works when the black bars are encoded in a widescreen frame. */
    fun applyAspect(view:androidx.media3.ui.PlayerView, mode:AspectMode=aspect) {
        if(view.resizeMode!=mode.resizeMode) view.resizeMode=mode.resizeMode
        val surface=view.videoSurfaceView
        if(surface!=null) {
            if(surface.scaleX!=mode.scaleX) surface.scaleX=mode.scaleX
            if(surface.scaleY!=mode.scaleY) surface.scaleY=mode.scaleY
        }
    }
    fun cycleAspect() = saveAspect(aspect.next())

    fun saveAspect(mode: AspectMode) {
        aspect = mode
        try { prefs?.edit()?.putString("aspect", aspect.name)?.apply() } catch (e: Exception) { CrashDiagnostics.record("Aspect preference", e) }
    }
}

interface PlaybackTransport {
    val currentPosition:Long
    val duration:Long
    val playWhenReady:Boolean
    val isPlaying:Boolean
    fun play()
    fun pause()
    fun seekTo(position:Long)
}

internal class ExoTransport(private val player:Player):PlaybackTransport {
    override val currentPosition get()=player.currentPosition
    override val duration get()=player.duration
    override val playWhenReady get()=player.playWhenReady
    override val isPlaying get()=player.isPlaying
    override fun play() = player.play()
    override fun pause() = player.pause()
    override fun seekTo(position:Long) = player.seekTo(position)
}

internal fun finishAt(now:Long, duration:Long, position:Long, speed:Float):Long? {
    if (duration<=0 || position !in 0 until duration || speed<=0 || !speed.isFinite()) return null
    val remaining=((duration-position)/speed.toDouble()).toLong()
    return if (remaining>Long.MAX_VALUE-now) null else now+remaining
}

object PlayerControls {
    const val SKIP_MS = 10_000L

    /** Seeking is allowed only for non-live items whose timeline is known and seekable. */
    fun canSeek(player: Player, type: String?): Boolean {
        if (type == "live") return false
        return try {
            player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) &&
                player.isCurrentMediaItemSeekable && !player.isCurrentMediaItemLive &&
                player.duration != C.TIME_UNSET && player.duration > 0L
        } catch (e: Exception) { false }
    }

    fun clock(ms: Long): String {
        val s = ms.coerceAtLeast(0L) / 1000L
        val h = s / 3600L; val m = (s % 3600L) / 60L; val sec = s % 60L
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec) else String.format(Locale.US, "%d:%02d", m, sec)
    }

    /** Platform voice seeks supply an absolute position in milliseconds. */
    fun voiceSeekTarget(position:Long,duration:Long):Long? =
        if(duration<=0L || duration==C.TIME_UNSET) null else position.coerceIn(0L,(duration-1000L).coerceAtLeast(0L))

    /** A tap skips 10 s. Holding the key skips on every 6th repeat (about 300 ms) in growing steps. 0 means "do nothing on this repeat". */
    fun holdDelta(repeat: Int): Long = when {
        repeat == 0 -> SKIP_MS
        repeat % 6 != 0 -> 0L
        repeat < 18 -> SKIP_MS
        repeat < 48 -> 2 * SKIP_MS
        else -> 4 * SKIP_MS
    }

    /** Seeks relative to the current position, staying clear of the very end. Returns a short on-screen note, or "" if nothing happened. */
    fun seekBy(player: PlaybackTransport, deltaMs: Long): String {
        val dur = player.duration
        if (dur == C.TIME_UNSET || dur <= 0L) return ""
        return try {
            val target = (player.currentPosition + deltaMs).coerceIn(0L, (dur - 1000L).coerceAtLeast(0L))
            player.seekTo(target)
            (if (deltaMs >= 0) "+" else "−") + (abs(deltaMs) / 1000L) + "s  ·  " + clock(target)
        } catch (e: Exception) { CrashDiagnostics.record("Seek", e); "" }
    }

    fun togglePlay(player: PlaybackTransport) { if (player.playWhenReady) player.pause() else player.play() }

    /** Remote media keys. Returns true if the key was a transport key and has been handled. */
    fun mediaKey(player: PlaybackTransport, code: Int, seekable: Boolean, repeat: Int, note: (String) -> Unit): Boolean {
        fun skip(sign: Int) { if (seekable) { val d = holdDelta(repeat); if (d > 0L) note(seekBy(player, sign * d)) } }
        return when (code) {
            AKeyEvent.KEYCODE_MEDIA_PLAY -> { if (repeat == 0) player.play(); true }
            AKeyEvent.KEYCODE_MEDIA_PAUSE -> { if (repeat == 0) player.pause(); true }
            AKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, AKeyEvent.KEYCODE_HEADSETHOOK -> { if (repeat == 0) togglePlay(player); true }
            AKeyEvent.KEYCODE_MEDIA_FAST_FORWARD, AKeyEvent.KEYCODE_MEDIA_SKIP_FORWARD, AKeyEvent.KEYCODE_MEDIA_STEP_FORWARD -> { skip(1); true }
            AKeyEvent.KEYCODE_MEDIA_REWIND, AKeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD, AKeyEvent.KEYCODE_MEDIA_STEP_BACKWARD -> { skip(-1); true }
            else -> false
        }
    }
}

private val barTrack = Color(0x44FFFFFF)
private val barFill: Color get() = Theme.accent
private val barFocus: Color get() = Theme.accent

/** Timeline: elapsed, remaining, focusable for the remote (left/right handled by the player screen), draggable by touch. Shows LIVE for live streams. */
internal fun isFourThreeVideo(width: Int, height: Int, pixelRatio: Float, rotation: Int): Boolean {
    if (width <= 0 || height <= 0 || !pixelRatio.isFinite() || pixelRatio <= 0f) return false
    if (rotation !in listOf(0, 90, 180, 270)) return false
    val ratio = width * pixelRatio / height
    val displayRatio = if (rotation == 90 || rotation == 270) 1f / ratio else ratio
    return abs(displayRatio - 4f / 3f) < .035f
}

@Composable
fun SeekBar(player: PlaybackTransport, seekable: Boolean, live: Boolean, focusRequester: FocusRequester, onFocus: (Boolean) -> Unit, onUse: () -> Unit, modifier: Modifier = Modifier,
    compact: Boolean = false,
    heading: (@Composable RowScope.() -> Unit)? = null
) {
    var pos by remember { mutableStateOf(0L) }
    var dur by remember { mutableStateOf(0L) }
    var scrub by remember { mutableStateOf<Float?>(null) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(player) {
        while (true) {
            pos = player.currentPosition
            dur = player.duration.let { if (it == C.TIME_UNSET || it < 0L) 0L else it }
            delay(500)
        }
    }
    if (!seekable || dur <= 0L) {
        Column(modifier) {
            if (heading != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, content = heading)
            Text(if (live) "LIVE" else "Seeking unavailable for this stream", color = barFocus)
        }
        return
    }
    val scrubbing = scrub
    val fraction = scrubbing ?: (pos.toFloat() / dur).coerceIn(0f, 1f)
    val shownPos = if (scrubbing != null) (scrubbing * dur).toLong() else pos
    Column(modifier) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = if (compact) Arrangement.spacedBy(6.dp) else Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            heading?.invoke(this)
            val style = if (compact) MaterialTheme.typography.labelSmall else LocalTextStyle.current
            Text(PlayerControls.clock(shownPos), color = Color.White, style = style)
            Text("−" + PlayerControls.clock(dur - shownPos), color = Color.White, style = style)
        }
        Box(
            Modifier.fillMaxWidth().height(if (compact && !isTelevision(LocalContext.current)) 48.dp else 22.dp)
                .focusRequester(focusRequester)
                .onFocusChanged { focused = it.isFocused; onFocus(it.isFocused) }
                .then(if (compact) Modifier.compactTvFocus(focused, false, control = true) else Modifier)
                .focusable()
                .pointerInput(player,dur) {
                    detectTapGestures { o ->
                        player.seekTo((o.x / size.width * dur).toLong().coerceIn(0L, dur)); onUse()
                    }
                }
                .pointerInput(player,dur) {
                    detectHorizontalDragGestures(
                        onDragStart = { o -> scrub = (o.x / size.width).coerceIn(0f, 1f); onUse() },
                        onDragEnd = { scrub?.let { player.seekTo((it * dur).toLong().coerceIn(0L, dur)) }; scrub = null; onUse() },
                        onDragCancel = { scrub = null },
                        onHorizontalDrag = { change, _ -> scrub = (change.position.x / size.width).coerceIn(0f, 1f); change.consume() }
                    )
                }
        ) {
            val thickness = if (compact) 3.dp else if (focused) 9.dp else 5.dp
            Box(Modifier.align(Alignment.Center).fillMaxWidth().height(thickness).background(barTrack, RoundedCornerShape(5.dp)))
            Box(Modifier.align(Alignment.CenterStart).fillMaxWidth(fraction).height(thickness).background(if (focused) barFocus else barFill, RoundedCornerShape(5.dp)))
        }
    }
}
