package com.thirks.iptv

import android.media.MediaPlayer
import android.media.MediaPlayer.TrackInfo
import android.media.MediaFormat
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import java.util.Locale

internal fun atmosSource(mime:String?, codecs:String?=null):Boolean =
    mime.equals("audio/eac3-joc",true) ||
        codecs.orEmpty().split(',').any { it.trim().equals("ec+3",true) }

internal data class NativeTrack(val index:Int, val type:Int, val language:String, val mime:String?, val selected:Boolean) {
    val audio get() = type==TrackInfo.MEDIA_TRACK_TYPE_AUDIO
    val readable get() = audio || type==TrackInfo.MEDIA_TRACK_TYPE_TIMEDTEXT ||
        (android.os.Build.VERSION.SDK_INT>=28 && mime in listOf("text/vtt","application/x-subrip","text/plain"))
    val label get() = listOfNotNull("Track ${index+1}", language.takeUnless { it=="und" || it.isBlank() }
        ?.let { Locale.forLanguageTag(it).displayLanguage.ifBlank { it } },
        if(atmosSource(mime)) "Dolby Atmos" else mime?.substringAfter('/')?.uppercase(Locale.ROOT)).joinToString(" · ")
}

internal fun preferredSound(tracks:List<NativeTrack>, language:String, format:String=""):NativeTrack? {
    val audio=tracks.filter { it.audio }
    val current=audio.firstOrNull { it.selected }
    val matches=audio.filter {
        language.isNotBlank() && (it.language.substringBefore('-').equals(language,true) ||
            runCatching { Locale.forLanguageTag(language).isO3Language.equals(it.language,true) }.getOrDefault(false))
    }
    val candidates = matches.ifEmpty { audio }
    val preferredFormat = candidates.filter { format.isNotBlank() && it.mime == format }
    return preferredFormat.firstOrNull { it.selected } ?: preferredFormat.firstOrNull()
        ?: candidates.firstOrNull { it.selected } ?: candidates.firstOrNull() ?: current
}

internal fun MediaPlayer.nativeTracks():List<NativeTrack> {
    val info=runCatching { trackInfo }.getOrNull() ?: return emptyList()
    val selected=mutableMapOf<Int,Int>()
    return info.mapIndexedNotNull { i,t ->
        val type=t.trackType
        if(type!=TrackInfo.MEDIA_TRACK_TYPE_AUDIO && type!=TrackInfo.MEDIA_TRACK_TYPE_TIMEDTEXT &&
            type!=TrackInfo.MEDIA_TRACK_TYPE_SUBTITLE) return@mapIndexedNotNull null
        val active=selected.getOrPut(type) { runCatching { getSelectedTrack(type) }.getOrDefault(-1) }
        NativeTrack(i,type,runCatching { t.language.orEmpty() }.getOrDefault(""),
            runCatching { t.format?.getString(MediaFormat.KEY_MIME) }.getOrNull(),i==active)
    }
}

@Composable internal fun NativeTrackPicker(tracks:List<NativeTrack>, select:(NativeTrack?)->Boolean,
    useExo:()->Unit, close:()->Unit) {
    var failed by remember { mutableStateOf(false) }
    fun choose(track:NativeTrack?) { failed=!select(track) }
    AlertDialog(onDismissRequest=close,title={ Text("Audio and subtitles") },text={
        LazyColumn {
            item { Text("Audio",color=Theme.accent) }
            if(tracks.none { it.audio }) item { Text("Android has not reported an audio track.") }
            items(tracks.filter { it.audio }) { track ->
                PaneItem(track.selected,{choose(track)}) { Text((if(track.selected) "✓  " else "")+track.label) }
            }
            item { Text("Subtitles",color=Theme.accent) }
            item { PaneItem(tracks.none { !it.audio && it.selected },{ choose(null) }) { Text("Off") } }
            items(tracks.filter { !it.audio && it.readable }) { track ->
                PaneItem(track.selected,{choose(track)}) { Text((if(track.selected) "✓  " else "")+track.label) }
            }
            if(tracks.none { !it.audio && it.readable }) item { Text("No native text captions available.") }
            item { Text(if(failed) "Android could not switch tracks. Try ExoPlayer." else
                "No sound or missing captions? Switch playback engine below.",style=MaterialTheme.typography.bodySmall) }
        }
    },dismissButton={ TextButton(onClick=useExo) { Text("Switch to ExoPlayer") } },
        confirmButton={ TextButton(onClick=close) { Text("Close") } })
}

/** Keep each failed track out of subsequent recovery attempts for this playback. */
internal fun nextNativeAudio(tracks:List<NativeTrack>, failed:Set<Int>, language:String):NativeTrack? {
    val remaining=tracks.filter { it.audio && !it.selected && it.index !in failed }
    val simple=remaining.filter { it.mime in setOf("audio/mp4a-latm","audio/mpeg","audio/opus","audio/vorbis") }
    return preferredSound(simple.ifEmpty { remaining },language)
}

internal fun audioFallbackReason(
    rejected:Boolean, hasAudio:Boolean, mime:String?, checks:Int, rendered:Boolean, muted:Boolean, live:Boolean
):String? = when {
    live || muted || !rendered -> null
    rejected -> "Native audio failed (804)"
    !hasAudio && mime.isNullOrBlank() && checks>=3 -> "Native found no audio"
    else -> null
}
