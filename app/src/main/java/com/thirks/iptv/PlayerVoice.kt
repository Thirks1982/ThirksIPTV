package com.thirks.iptv

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.media3.common.Player
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** One foreground session, shared by fullscreen and mini player. No audio-focus or stream changes. */
@Composable internal fun PlayerVoiceSession(
    context:Context, channel:Channel, transport:PlaybackTransport,
    playbackState:Int, canSeek:Boolean, previous:(()->Unit)?, next:(()->Unit)?,
    onSeek:(Long)->Unit
) {
    val latestTransport by rememberUpdatedState(transport)
    val latestState by rememberUpdatedState(playbackState)
    val latestSeekable by rememberUpdatedState(canSeek)
    val latestPrevious by rememberUpdatedState(previous)
    val latestNext by rememberUpdatedState(next)
    val latestSeek by rememberUpdatedState(onSeek)
    val scope=rememberCoroutineScope()
    DisposableEffect(context,channel) {
        val session=MediaSession(context,"ThirksIPTV")
        var duration=Long.MIN_VALUE
        var disposed=false
        fun publish() {
            if(disposed)return
            val t=latestTransport
            val seekable=latestSeekable && PlayerControls.voiceSeekTarget(t.currentPosition,t.duration)!=null
            val actions=PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                (if(seekable) PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND else 0L) or
                (if(latestPrevious!=null) PlaybackState.ACTION_SKIP_TO_PREVIOUS else 0L) or
                (if(latestNext!=null) PlaybackState.ACTION_SKIP_TO_NEXT else 0L)
            val state=when {
                latestState==Player.STATE_BUFFERING && t.playWhenReady -> PlaybackState.STATE_BUFFERING
                latestState==Player.STATE_ENDED -> PlaybackState.STATE_STOPPED
                t.isPlaying -> PlaybackState.STATE_PLAYING
                else -> PlaybackState.STATE_PAUSED
            }
            if(duration!=t.duration) {
                duration=t.duration
                session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE,channel.name)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION,duration.coerceAtLeast(0L)).build())
            }
            session.setPlaybackState(PlaybackState.Builder().setActions(actions)
                .setState(state,t.currentPosition.coerceAtLeast(0L),if(state==PlaybackState.STATE_PLAYING) 1f else 0f,SystemClock.elapsedRealtime()).build())
        }
        fun seek(pos:Long) {
            if(disposed)return
            if(latestSeekable) PlayerControls.voiceSeekTarget(pos,latestTransport.duration)?.let(latestSeek)
            publish()
        }
        session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
        session.setCallback(object:MediaSession.Callback(){
            override fun onPlay() { if(!disposed){latestTransport.play();publish()} }
            override fun onPause() { if(!disposed){latestTransport.pause();publish()} }
            override fun onStop() { onPause() }
            override fun onSeekTo(pos:Long) { seek(pos) }
            override fun onFastForward() { seek(latestTransport.currentPosition+PlayerControls.SKIP_MS) }
            override fun onRewind() { seek(latestTransport.currentPosition-PlayerControls.SKIP_MS) }
            override fun onSkipToPrevious() { if(!disposed)latestPrevious?.invoke() }
            override fun onSkipToNext() { if(!disposed)latestNext?.invoke() }
        },Handler(Looper.getMainLooper()))
        publish()
        session.isActive=true
        val updates=scope.launch { while(isActive){delay(1000);publish()} }
        onDispose {
            disposed=true
            updates.cancel()
            session.isActive=false
            session.setCallback(null)
            session.release()
        }
    }
}

// Keep the API 28 verifier away from boxed state constants in the large App method.
internal fun supportsVoicePlayback(state: Int): Boolean = when (state) {
    androidx.media3.common.Player.STATE_READY,
    androidx.media3.common.Player.STATE_BUFFERING,
    androidx.media3.common.Player.STATE_ENDED -> true
    else -> false
}
