package com.thirks.iptv

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import kotlinx.coroutines.delay

@Composable
fun VlcScreen(channel: Channel, onClose: () -> Unit, onExo: (Long) -> Unit, onStep: (Int) -> Unit) {
    val ctx = LocalContext.current
    var status by remember(channel.url) { mutableStateOf("Opening stream…") }
    var position by remember(channel.url) { mutableStateOf(0L) }
    var duration by remember(channel.url) { mutableStateOf(0L) }
    var running by remember(channel.url) { mutableStateOf(false) }
    var controls by remember { mutableStateOf(true) }
    var interaction by remember { mutableStateOf(0) }
    var attempt by remember(channel.url) { mutableStateOf(0) }
    var initialPosition by remember(channel.url) { mutableStateOf(if(channel.type=="live") 0L else Library.resumeFrom(channel)) }
    val session = remember(channel.url, attempt) {
        runCatching {
            val lib = LibVLC(ctx.applicationContext, arrayListOf("--network-caching=1500"))
            try { lib to MediaPlayer(lib) } catch(t: Throwable) { lib.release(); throw t }
        }.getOrNull()
    }
    val player = session?.second
    val focus = remember { FocusRequester() }
    val root = remember { FocusRequester() }
    var started by remember(channel.url,attempt) { mutableStateOf(false) }
    fun save() {
        if (channel.type!="live" && duration>0) runCatching { Library.savePos(channel,position,duration) }
    }
    fun close() { save(); onClose() }
    fun toggle() { player?.let { if(it.isPlaying) it.pause() else it.play() }; interaction++ }
    fun seek(delta: Long) {
        if(channel.type!="live" && duration>0 && player?.isSeekable==true) player.time=(position+delta).coerceIn(0L,duration)
        interaction++
    }
    BackHandler { close() }
    DisposableEffect(session) {
        onDispose {
            save()
            if(session!=null) {
                runCatching { session.second.setEventListener(null) }
                runCatching { session.second.stop() }
                runCatching { session.second.detachViews() }
                runCatching { session.second.release() }
                runCatching { session.first.release() }
            }
        }
    }
    LaunchedEffect(player) {
        while(player!=null) {
            position=runCatching { player.time.coerceAtLeast(0L) }.getOrDefault(position)
            duration=runCatching { player.length.coerceAtLeast(0L) }.getOrDefault(duration)
            running=runCatching { player.isPlaying }.getOrDefault(false)
            delay(500)
        }
    }
    LaunchedEffect(controls,interaction,running,status) {
        if(controls && running && status=="Playing") { delay(5000); controls=false }
    }
    LaunchedEffect(controls) { delay(150); runCatching { if(controls) focus.requestFocus() else root.requestFocus() } }
    Box(Modifier.fillMaxSize().background(Color.Black).focusRequester(root).onPreviewKeyEvent { e ->
        if(e.type!=KeyEventType.KeyDown) false else when(e.nativeKeyEvent.keyCode) {
            android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { toggle(); controls=true; true }
            android.view.KeyEvent.KEYCODE_MEDIA_PLAY -> { player?.play(); true }
            android.view.KeyEvent.KEYCODE_MEDIA_PAUSE -> { player?.pause(); true }
            android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { seek(10000); controls=true; true }
            android.view.KeyEvent.KEYCODE_MEDIA_REWIND -> { seek(-10000); controls=true; true }
            android.view.KeyEvent.KEYCODE_MENU -> { controls=!controls; interaction++; true }
            android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER -> if(!controls) { controls=true; interaction++; true } else { interaction++; false }
            else -> { if(controls) interaction++; false }
        }
    }.focusable()) {
        if(session!=null && player!=null) {
            key(session) {
                AndroidView(factory={ c ->
                    VLCVideoLayout(c).also { view ->
                        try {
                            player.attachViews(view,null,false,false)
                            player.setEventListener { event ->
                                when(event.type) {
                                    MediaPlayer.Event.Opening -> status="Opening stream…"
                                    MediaPlayer.Event.Buffering -> status="Buffering"
                                    MediaPlayer.Event.Playing -> { status="Playing"; if(!started) { started=true; if(initialPosition>0 && player.isSeekable) player.time=initialPosition } }
                                    MediaPlayer.Event.Paused -> status="Paused"
                                    MediaPlayer.Event.EncounteredError -> { status="LibVLC playback error"; controls=true }
                                    MediaPlayer.Event.EndReached -> { status="Playback ended"; controls=true }
                                }
                            }
                            val url=StreamUrl.resolve(channel,Store.state.xtream)
                            val media=Media(session.first, Uri.parse(url))
                            try { media.setHWDecoderEnabled(true,false); player.media=media } finally { media.release() }
                            player.play()
                        } catch(e: Exception) { status="LibVLC setup failed (${e.javaClass.simpleName})"; controls=true }
                    }
                },modifier=Modifier.fillMaxSize())
            }
        } else Text("LibVLC unavailable on this device",color=Color.White,modifier=Modifier.align(Alignment.Center))
        if(controls || session==null) Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xDD091321)).padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(channel.name,color=Color.White,style=MaterialTheme.typography.titleLarge)
            Text("LibVLC · $status · ${PlayerControls.clock(position)}"+if(duration>0) " / ${PlayerControls.clock(duration)}" else "",color=Color.White)
            if(duration>0 && channel.type!="live") LinearProgressIndicator(progress={(position.toFloat()/duration).coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth())
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                VlcButton(if(running) "Pause" else "Play",Modifier.focusRequester(focus)) { toggle() }
                if(channel.type=="live") { VlcButton("Previous") { save(); onStep(-1) }; VlcButton("Next") { save(); onStep(1) } }
                else { VlcButton("−10s") { seek(-10000) }; VlcButton("+10s") { seek(10000) } }
                VlcButton("Retry") { save(); initialPosition=position; attempt++ }
                VlcButton("Use ExoPlayer") { save(); onExo(position) }
                VlcButton("Close") { close() }
            }
        }
        if(!controls) Text("LibVLC",color=Color.White,modifier=Modifier.align(Alignment.TopEnd).padding(8.dp))
    }
}
@Composable private fun VlcButton(label:String,modifier:Modifier=Modifier,action:()->Unit) {
    var focused by remember { mutableStateOf(false) }
    Button(onClick=action,modifier=modifier.onFocusChanged { focused=it.hasFocus },colors=ButtonDefaults.buttonColors(containerColor=if(focused) Color.White else Color(0xFF263648),contentColor=if(focused) Color.Black else Color.White)) {
        Text(label,color=if(focused) Color.Black else Color.White)
    }
}
