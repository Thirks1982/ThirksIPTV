#!/usr/bin/env bash
# ThirksIPTV v0.16.2: link tester fixes, saved aspect setting, double-tap skip. Self-contained.
# Run from anywhere inside the repo AFTER `git pull`. Applies to main, commits and pushes (the push starts the build and release).
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
git diff --quiet && git diff --cached --quiet || { echo "STOP: uncommitted changes to tracked files"; exit 1; }
git switch main && git pull --ff-only
cat > /tmp/new_PlayerControls.kt <<'KOTLIN_EOF'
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

/** Aspect survives leaving full screen and app restarts. Speed is reset to 1x for every new title. */
object PlayerOptions {
    var aspect by mutableStateOf(AspectMode.Fit)
    var speed by mutableStateOf(1f)
    private val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
    private var prefs: SharedPreferences? = null

    /** Loads the saved aspect setting once. Safe to call repeatedly. */
    fun init(ctx: Context) {
        if (prefs != null) return
        val p = ctx.applicationContext.getSharedPreferences("thirks_player_options", Context.MODE_PRIVATE)
        prefs = p
        aspect = try { AspectMode.valueOf(p.getString("aspect", null) ?: "Fit") } catch (e: Exception) { AspectMode.Fit }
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
    fun cycleAspect() {
        aspect = aspect.next()
        try { prefs?.edit()?.putString("aspect", aspect.name)?.apply() } catch (e: Exception) { CrashDiagnostics.record("Aspect preference", e) }
    }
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
cat > /tmp/new_LinkTester.kt <<'KOTLIN_EOF'
package com.thirks.iptv

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Experimental link tester. Opens other apps from a title or link so we can learn what each app really accepts.
 * "Sent" only means Android accepted the link; the person records what they actually saw, per attempt.
 */
object LinkTester {
    data class Preset(val label: String, val template: String, val tvFlags: Boolean = false)

    val presets = listOf(
        Preset("Netflix: search (web link)", "https://www.netflix.com/search?q={title}"),
        Preset("Netflix: title page by ID", "https://www.netflix.com/title/{id}"),
        Preset("Netflix: title page by ID (TV launch flags)", "https://www.netflix.com/title/{id}", tvFlags = true),
        Preset("Netflix: open the app (web link)", "https://www.netflix.com/browse")
    )

    fun stamp(): String = SimpleDateFormat("HH:mm:ss", Locale.UK).format(Date())

    fun run(ctx: Context, p: Preset, title: String, id: String): String {
        if ("{id}" in p.template && id.isBlank()) return "Enter a title ID first"
        if ("{title}" in p.template && title.isBlank()) return "Enter a title first"
        return open(ctx, p.template, title, id, p.tvFlags)
    }

    /** Fills {title} and {id} (URL-encoded) into the template and fires it as a VIEW intent. */
    fun open(ctx: Context, template: String, title: String, id: String, tvFlags: Boolean): String {
        val link = template.trim().replace("{title}", Uri.encode(title.trim())).replace("{id}", Uri.encode(id.trim()))
        val uri = Uri.parse(link)
        if (uri.scheme.isNullOrBlank()) return "Link needs a scheme such as https://"
        val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (tvFlags) { intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK); intent.putExtra("source", "30") }
        return send(ctx, intent)
    }

    private fun send(ctx: Context, intent: Intent): String = try {
        ctx.startActivity(intent); "Sent"
    } catch (e: ActivityNotFoundException) {
        "No app handles this link"
    } catch (e: Exception) {
        CrashDiagnostics.record("Link tester", e); "Failed (${e.javaClass.simpleName})"
    }

    fun report(title: String, id: String, log: List<Attempt>): String =
        "ThirksIPTV link tester\nDevice: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\nTitle: $title   ID: $id\n" +
            log.joinToString("\n") { it.line() }
}

/** One test attempt. `seen` is filled in by the person when they come back to the app. */
class Attempt(val text: String, val sent: Boolean) {
    var seen by mutableStateOf("")
    fun line(): String = if (seen.isEmpty()) text else "$text  → saw: $seen"
}

private val testerAccent = Color(0xFF38BDF8)
private val testerMuted = Color(0xFF9FB4CA)

@Composable
fun LinkTesterSection() {
    val ctx = LocalContext.current
    var title by remember { mutableStateOf("Breaking Bad") }
    var netflixId by remember { mutableStateOf("70143836") }
    var custom by remember { mutableStateOf("") }
    val log = remember { mutableStateListOf<Attempt>() }
    fun record(label: String, result: String) { log.add(Attempt("${LinkTester.stamp()}  $label: $result", result.startsWith("Sent"))) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Link tester (experimental)", color = testerAccent)
        Text("Tries opening another app from a title. \"Sent\" only means Android accepted the link. When you come back, tap what you saw under each attempt.", color = testerMuted)
        ProviderField(title, { title = it }, "Title to search")
        ProviderField(netflixId, { netflixId = it }, "Netflix title ID (optional)")
        LinkTester.presets.forEach { p -> Button(onClick = { record(p.label, LinkTester.run(ctx, p, title, netflixId)) }) { Text(p.label) } }
        ProviderField(custom, { custom = it }, "Custom link ({title} and {id} are filled in)", uri = true)
        Button(enabled = custom.isNotBlank(), onClick = { record("Custom link", LinkTester.open(ctx, custom, title, netflixId, false)) }) { Text("Open custom link") }
        log.forEach { a ->
            Column(Modifier.fillMaxWidth()) {
                Text(a.line(), color = testerMuted)
                if (a.sent && a.seen.isEmpty()) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Title page", "Search results", "App home only", "Nothing happened").forEach { seen ->
                            TextButton(onClick = { a.seen = seen }) { Text(seen) }
                        }
                    }
                }
            }
        }
        if (log.isNotEmpty()) {
            TextButton(onClick = {
                val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Link tester results", LinkTester.report(title, netflixId, log)))
            }) { Text("Copy results") }
        }
    }
}
KOTLIN_EOF
cat > /tmp/apply_v0162.py <<'PY_EOF'
"""Run from the repository root. v0.16.2: link tester fixes, saved aspect setting, double-tap skip. All-or-nothing."""
import pathlib, re, sys
base = pathlib.Path('app/src/main/java/com/thirks/iptv')
main = base / 'MainActivity.kt'; pc = base / 'PlayerControls.kt'; lt = base / 'LinkTester.kt'
gradle = pathlib.Path('app/build.gradle.kts')
new_pc = pathlib.Path('/tmp/new_PlayerControls.kt').read_text(); new_lt = pathlib.Path('/tmp/new_LinkTester.kt').read_text()
for f in (main, pc, lt, gradle):
    if not f.exists(): sys.exit(f'STOP: {f} not found. Nothing changed.')
s = main.read_text()
if 'PlayerOptions.init(' in s: sys.exit('v0.16.2 is already applied. Nothing changed.')
if 'LinkTesterSection()' not in s or 'PlayerControls.' not in s:
    sys.exit('STOP: main does not look like v0.16.1 (link tester or player controls missing). Nothing changed.')

edits = [
 ('load saved aspect', '        val seekFocus = remember { FocusRequester() }\n',
  '        val seekFocus = remember { FocusRequester() }\n        val optCtx = androidx.compose.ui.platform.LocalContext.current\n        remember { PlayerOptions.init(optCtx) }\n'),
 ('double-tap skip', 'Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { controls=!controls; interaction++ } })',
  '''Box(Modifier.fillMaxSize().pointerInput(seekableNow) {
                detectTapGestures(
                    onDoubleTap = { o ->
                        if (seekableNow) {
                            val third = size.width / 3f
                            val d = if (o.x < third) -PlayerControls.SKIP_MS else if (o.x > 2 * third) PlayerControls.SKIP_MS else 0L
                            if (d != 0L) { seekNote = PlayerControls.seekBy(player, d); controls = true; interaction++ }
                            else { PlayerControls.togglePlay(player); controls = true; interaction++ }
                        }
                    },
                    onTap = { controls = !controls; interaction++ }
                )
            })'''),
]
for name, old, _ in edits:
    n = s.count(old)
    if n != 1: sys.exit(f'STOP: anchor "{name}" matched {n} times (expected 1). Nothing changed. Send me the current MainActivity.kt.')
for name, old, new in edits: s = s.replace(old, new, 1)

g = gradle.read_text()
c = re.search(r'versionCode = (\d+)', g); n = re.search(r'versionName = "(\d+)\.(\d+)\.(\d+)"', g)
if not (c and n): sys.exit('STOP: could not read the version in build.gradle.kts. Nothing changed.')
new_name = f'{n.group(1)}.{n.group(2)}.{int(n.group(3)) + 1}'; new_code = int(c.group(1)) + 1
g = g.replace(c.group(0), f'versionCode = {new_code}', 1).replace(n.group(0), f'versionName = "{new_name}"', 1)
main.write_text(s); pc.write_text(new_pc); lt.write_text(new_lt); gradle.write_text(g)
print('MainActivity.kt: 2 edits applied; PlayerControls.kt and LinkTester.kt replaced')
print(f'build.gradle.kts: version now {new_name} (code {new_code})')
PY_EOF
if ! python3 /tmp/apply_v0162.py; then
  echo "Patch refused. Nothing was committed."; git checkout -q -- .; exit 1
fi
git add app
git diff --cached --stat
git commit -m "v0.16.2: link tester fixes, saved aspect setting, double-tap skip"
git push origin main
echo "Pushed. Watch the Actions page for the new run on main."
