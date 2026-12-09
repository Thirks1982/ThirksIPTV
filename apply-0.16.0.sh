#!/usr/bin/env bash
# ThirksIPTV v0.16.0 player controls. Self-contained: run from anywhere inside the repo.
# Branches from your CURRENT branch (ideally fix/v0.15.3-oom). Never touches main, never commits or pushes.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
git diff --quiet && git diff --cached --quiet || { echo "STOP: uncommitted changes to tracked files"; exit 1; }
[ -f app/build.gradle.kts ] || { echo "STOP: app/build.gradle.kts not found"; exit 1; }
base=$(git rev-parse --abbrev-ref HEAD)
echo "Repository: $PWD"; echo "Branching from: $base ($(grep -oP 'versionCode = \K\d+' app/build.gradle.kts) = current version code)"
git switch -c feature/v0.16.0-player
cat > app/src/main/java/com/thirks/iptv/PlayerControls.kt <<'KOTLIN_EOF'
package com.thirks.iptv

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
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.ui.AspectRatioFrameLayout
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.delay
import android.view.KeyEvent as AKeyEvent

/** v0.16.0 player controls: seeking rules, transport keys, aspect ratio and speed. Live streams are never seekable. */
enum class AspectMode(val label: String, val resizeMode: Int) {
    Fit("Fit", AspectRatioFrameLayout.RESIZE_MODE_FIT),
    Zoom("Zoom", AspectRatioFrameLayout.RESIZE_MODE_ZOOM),
    Stretch("Stretch", AspectRatioFrameLayout.RESIZE_MODE_FILL);

    fun next(): AspectMode { val all = values(); return all[(ordinal + 1) % all.size] }
}

/** Options that survive leaving and re-entering full screen. Speed is reset to 1x for every new title. */
object PlayerOptions {
    var aspect by mutableStateOf(AspectMode.Fit)
    var speed by mutableStateOf(1f)
    private val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

    fun setSpeed(player: Player, value: Float) {
        speed = value
        try { player.setPlaybackSpeed(value) } catch (e: Exception) { CrashDiagnostics.record("Playback speed", e) }
    }
    fun cycleSpeed(player: Player) {
        val i = speeds.indexOf(speed)
        setSpeed(player, if (i < 0) 1f else speeds[(i + 1) % speeds.size])
    }
    fun speedLabel(): String = if (speed == speed.toInt().toFloat()) "${speed.toInt()}×" else "$speed×"
    fun cycleAspect() { aspect = aspect.next() }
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

    /** A tap skips 10 s. Holding the key skips on every 6th repeat (about 300 ms) in growing steps. 0 means "do nothing on this repeat". */
    fun holdDelta(repeat: Int): Long = when {
        repeat == 0 -> SKIP_MS
        repeat % 6 != 0 -> 0L
        repeat < 18 -> SKIP_MS
        repeat < 48 -> 2 * SKIP_MS
        else -> 4 * SKIP_MS
    }

    /** Seeks relative to the current position, staying clear of the very end. Returns a short on-screen note, or "" if nothing happened. */
    fun seekBy(player: Player, deltaMs: Long): String {
        val dur = player.duration
        if (dur == C.TIME_UNSET || dur <= 0L) return ""
        return try {
            val target = (player.currentPosition + deltaMs).coerceIn(0L, (dur - 1000L).coerceAtLeast(0L))
            player.seekTo(target)
            (if (deltaMs >= 0) "+" else "−") + (abs(deltaMs) / 1000L) + "s  ·  " + clock(target)
        } catch (e: Exception) { CrashDiagnostics.record("Seek", e); "" }
    }

    fun togglePlay(player: Player) { if (player.isPlaying) player.pause() else player.play() }

    /** Remote media keys. Returns true if the key was a transport key and has been handled. */
    fun mediaKey(player: Player, code: Int, seekable: Boolean, repeat: Int, note: (String) -> Unit): Boolean {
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
private val barFill = Color(0xFF38BDF8)
private val barFocus = Color(0xFF22D3EE)

/** Timeline: elapsed, remaining, focusable for the remote (left/right handled by the player screen), draggable by touch. Shows LIVE for live streams. */
@Composable
fun SeekBar(player: Player, seekable: Boolean, live: Boolean, focusRequester: FocusRequester, onFocus: (Boolean) -> Unit, onUse: () -> Unit, modifier: Modifier = Modifier) {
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
        Text(if (live) "LIVE" else "Seeking unavailable for this stream", color = barFocus, modifier = modifier)
        return
    }
    val scrubbing = scrub
    val fraction = scrubbing ?: (pos.toFloat() / dur).coerceIn(0f, 1f)
    val shownPos = if (scrubbing != null) (scrubbing * dur).toLong() else pos
    Column(modifier) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(PlayerControls.clock(shownPos), color = Color.White)
            Text("−" + PlayerControls.clock(dur - shownPos), color = Color.White)
        }
        Box(
            Modifier.fillMaxWidth().height(22.dp)
                .focusRequester(focusRequester)
                .onFocusChanged { focused = it.isFocused; onFocus(it.isFocused) }
                .focusable()
                .pointerInput(dur) {
                    detectTapGestures { o ->
                        player.seekTo((o.x / size.width * dur).toLong().coerceIn(0L, dur)); onUse()
                    }
                }
                .pointerInput(dur) {
                    detectHorizontalDragGestures(
                        onDragStart = { o -> scrub = (o.x / size.width).coerceIn(0f, 1f); onUse() },
                        onDragEnd = { scrub?.let { player.seekTo((it * dur).toLong().coerceIn(0L, dur)) }; scrub = null; onUse() },
                        onDragCancel = { scrub = null },
                        onHorizontalDrag = { change, _ -> scrub = (change.position.x / size.width).coerceIn(0f, 1f); change.consume() }
                    )
                }
        ) {
            val thickness = if (focused) 9.dp else 5.dp
            Box(Modifier.align(Alignment.Center).fillMaxWidth().height(thickness).background(barTrack, RoundedCornerShape(5.dp)))
            Box(Modifier.align(Alignment.CenterStart).fillMaxWidth(fraction).height(thickness).background(if (focused) barFocus else barFill, RoundedCornerShape(5.dp)))
        }
    }
}
KOTLIN_EOF
cat > /tmp/apply_v0160.py <<'PY_EOF'
"""Run from the repository root. Adds the v0.16.0 player controls. All-or-nothing: if any anchor is not found, nothing is written."""
import pathlib, re, sys

main = pathlib.Path('app/src/main/java/com/thirks/iptv/MainActivity.kt')
gradle = pathlib.Path('app/build.gradle.kts')
s = main.read_text()
if 'PlayerControls.' in s:
    sys.exit('MainActivity.kt already has the v0.16.0 player controls. Nothing changed.')
if 'CrashDiagnostics' not in s:
    sys.exit('STOP: MainActivity.kt does not look like v0.15.2 or later (no CrashDiagnostics). Nothing changed.')

edits = []
def edit(name, old, new): edits.append((name, old, new))

edit('state and key handling', '        val exitFocus = remember { FocusRequester() }\n',
'''        val exitFocus = remember { FocusRequester() }
        val seekFocus = remember { FocusRequester() }
        var seekMode by remember { mutableStateOf(false) }      // remote left/right keep seeking while the timeline is in use
        var barFocused by remember { mutableStateOf(false) }
        var seekNote by remember { mutableStateOf("") }
        val seekableNow = remember(playing, playbackState) { PlayerControls.canSeek(player, playing?.type) }
        LaunchedEffect(seekNote) { if (seekNote.isNotEmpty()) { delay(1200); seekNote = "" } }
        LaunchedEffect(controls) { if (!controls) { seekMode = false; barFocused = false } }
        val transportKey: (KeyEvent) -> Boolean = { e ->
            val code = e.nativeKeyEvent.keyCode; val rep = e.nativeKeyEvent.repeatCount
            when (code) {
                android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN -> { seekMode = false; false }
                android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT ->
                    if (seekableNow && (!controls || seekMode || barFocused)) {
                        val delta = PlayerControls.holdDelta(rep)
                        if (delta > 0L) seekNote = PlayerControls.seekBy(player, if (code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) delta else -delta)
                        seekMode = true; controls = true; interaction++; true
                    } else false
                android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER ->
                    if (controls && barFocused && rep == 0) { PlayerControls.togglePlay(player); interaction++; true } else false
                else -> { val handled = PlayerControls.mediaKey(player, code, seekableNow, rep) { seekNote = it }; if (handled) { controls = true; interaction++ }; handled }
            }
        }
''')
edit('initial focus', 'if (controls) exitFocus.requestFocus() else rootFocus.requestFocus()',
     'if (controls) (if (seekMode && seekableNow) seekFocus else exitFocus).requestFocus() else rootFocus.requestFocus()')
edit('key hook', 'if (e.type != KeyEventType.KeyDown) false else when(e.key) {',
     'if (e.type != KeyEventType.KeyDown) false else if (transportKey(e)) true else when(e.key) {')
edit('aspect ratio', 'modifier=Modifier.fillMaxSize(), update={if(it.player !== player) it.player=player}, onRelease',
     'modifier=Modifier.fillMaxSize(), update={ if(it.player !== player) it.player=player; it.resizeMode=PlayerOptions.aspect.resizeMode }, onRelease')
edit('skip note', 'Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { controls=!controls; interaction++ } })',
'''Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { controls=!controls; interaction++ } })
            if (seekNote.isNotEmpty()) Text(seekNote, color=Color.White, style=MaterialTheme.typography.headlineSmall, modifier=Modifier.align(Alignment.Center).background(Color(0x99000000), RoundedCornerShape(12.dp)).padding(horizontal=18.dp, vertical=10.dp))''')
edit('timeline and scrolling button row',
'                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {\n                    if(playing?.type=="live") { Button(onClick={step(-1)',
'''                SeekBar(player, seekableNow, playing?.type=="live", seekFocus, { barFocused = it }, { interaction++ }, Modifier.fillMaxWidth())
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    if(playing?.type=="live") { Button(onClick={step(-1)''')
edit('skip buttons', 'Button(onClick={if(player.isPlaying) player.pause() else player.play();interaction++}, modifier=Modifier.focusRequester(exitFocus)){Text("Play / pause")}',
'''Button(onClick={if(player.isPlaying) player.pause() else player.play();interaction++}, modifier=Modifier.focusRequester(exitFocus)){Text("Play / pause")}
                    if (seekableNow) { Button(onClick={seekNote=PlayerControls.seekBy(player,-PlayerControls.SKIP_MS);interaction++}){Text("−10s")}; Button(onClick={seekNote=PlayerControls.seekBy(player,PlayerControls.SKIP_MS);interaction++}){Text("+10s")} }''')
edit('speed and aspect buttons', 'Button(onClick={showTracks=true;interaction++}){Text("Subtitles & audio")}',
'''Button(onClick={showTracks=true;interaction++}){Text("Subtitles & audio")}
                    if (seekableNow) Button(onClick={PlayerOptions.cycleSpeed(player);interaction++}){Text("Speed ${PlayerOptions.speedLabel()}")}
                    Button(onClick={PlayerOptions.cycleAspect();interaction++}){Text("Aspect: ${PlayerOptions.aspect.label}")}''')
edit('reset speed per title', 'savePosNow(); playing=c; retryPlayback(); Library.addRecent(c)',
     'savePosNow(); PlayerOptions.setSpeed(player, 1f); playing=c; retryPlayback(); Library.addRecent(c)')

for name, old, _ in edits:
    n = s.count(old)
    if n != 1:
        sys.exit(f'STOP: anchor "{name}" matched {n} times (expected 1). Nothing changed. Send me the current MainActivity.kt.')
for name, old, new in edits:
    s = s.replace(old, new, 1)

g = gradle.read_text()
c = re.search(r'versionCode = (\d+)', g); n = re.search(r'versionName = "(\d+)\.(\d+)\.(\d+)"', g)
if not (c and n):
    sys.exit('STOP: could not read the version in build.gradle.kts. Nothing changed.')
new_code = int(c.group(1)) + 1
g = g.replace(c.group(0), f'versionCode = {new_code}', 1).replace(n.group(0), 'versionName = "0.16.0"', 1)
main.write_text(s); gradle.write_text(g)
print(f'MainActivity.kt: {len(edits)} edits applied')
print(f'build.gradle.kts: version now 0.16.0 (code {new_code})')
PY_EOF
if ! python3 /tmp/apply_v0160.py; then
  echo "Patch refused. Undoing the new branch."; rm -f app/src/main/java/com/thirks/iptv/PlayerControls.kt
  git checkout -q -- . ; git switch -q "$base"; git branch -D feature/v0.16.0-player; exit 1
fi
git add app
git status --short
git diff --cached --stat
echo "Done. Review with: git diff --cached   (nothing is committed or pushed yet)"
