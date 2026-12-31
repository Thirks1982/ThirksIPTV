package com.thirks.iptv

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.common.Player

import java.util.Locale

private data class TrackChoice(val label: String, val selected: Boolean, val pick: () -> Unit)

/** Subtitle and audio track chooser for whatever is playing. Uses the tracks the stream itself carries. */
@Composable fun TrackPicker(player: ExoPlayer, selectedText: (String) -> Unit = {},
    selectedAudio: (String?) -> Unit = {}, onDismiss: () -> Unit) {
    var rev by remember { mutableStateOf(0) }
    DisposableEffect(player) {
        val watcher=object:Player.Listener {
            override fun onEvents(player:Player,events:Player.Events) {
                if(events.containsAny(Player.EVENT_TRACKS_CHANGED,Player.EVENT_TRACK_SELECTION_PARAMETERS_CHANGED)) rev++
            }
        }
        player.addListener(watcher)
        onDispose { player.removeListener(watcher) }
    }
    fun label(g: Tracks.Group, i: Int): String {
        val f = g.getTrackFormat(i)
        val lang = f.language?.let { l -> Locale.forLanguageTag(l).displayLanguage.takeIf { it.isNotBlank() } ?: l }
        return listOfNotNull(f.label?.takeIf { it.isNotBlank() }, lang, if (g.type == C.TRACK_TYPE_AUDIO && f.channelCount > 0) "${f.channelCount}ch" else null,
            f.sampleMimeType?.substringAfter('/')?.uppercase()).distinct().joinToString(" · ").ifBlank { "Track ${i + 1}" }
    }
    fun choose(g: Tracks.Group?, i: Int, type: Int) {
        val b = player.trackSelectionParameters.buildUpon()
        if (g == null) b.setTrackTypeDisabled(type, true) else b.setTrackTypeDisabled(type, false).setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i))
        player.trackSelectionParameters = b.build()
        if (type == C.TRACK_TYPE_TEXT) selectedText(if (g == null) "" else g.getTrackFormat(i).language ?: AUTO_TEXT)
        if (type == C.TRACK_TYPE_AUDIO && g != null) selectedAudio(g.getTrackFormat(i).language)
    }
    val groups = remember(player,rev) { player.currentTracks.groups.toList() }
    val textOff = remember(player,rev) { C.TRACK_TYPE_TEXT in player.trackSelectionParameters.disabledTrackTypes }
    val text = groups.filter { it.type == C.TRACK_TYPE_TEXT && it.isSupported }
    val audio = groups.filter { it.type == C.TRACK_TYPE_AUDIO && it.isSupported }
    val subs = listOf(TrackChoice("Off", textOff || text.none { it.isSelected }) { choose(null, 0, C.TRACK_TYPE_TEXT) }) +
        text.flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) }.map { i -> TrackChoice(label(g, i), !textOff && g.isTrackSelected(i)) { choose(g, i, C.TRACK_TYPE_TEXT) } } }
    val sound = audio.flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) }.map { i -> TrackChoice(label(g, i), g.isTrackSelected(i)) { choose(g, i, C.TRACK_TYPE_AUDIO) } } }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Subtitles and audio") },
        text = {
            LazyColumn {
                item { Text("SUBTITLES", color = Color(0xFF38BDF8), style = MaterialTheme.typography.labelSmall) }
                if (text.isEmpty()) item { Text("This stream has no subtitle tracks.", color = Color(0xFF9FB4CA)) }
                items(subs) { c -> PaneItem(c.selected, c.pick) { Text((if (c.selected) "✓  " else "") + c.label, color = Color.White) } }
                item { Text("AUDIO", color = Color(0xFF38BDF8), style = MaterialTheme.typography.labelSmall) }
                if (sound.isEmpty()) item { Text("No alternative audio tracks.", color = Color(0xFF9FB4CA)) }
                items(sound) { c -> PaneItem(c.selected, c.pick) { Text((if (c.selected) "✓  " else "") + c.label, color = Color.White) } }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } })
}
