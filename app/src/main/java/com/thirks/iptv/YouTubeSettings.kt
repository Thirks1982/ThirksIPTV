package com.thirks.iptv

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

// These are publisher starting points, never channel identities.
internal val videoPublishers = mapOf(
    VideoGroup.Football to mapOf(
        "Sky Sports Premier League" to "www.skysports.com", "Sky Sports Football" to "www.skysports.com",
        "TNT Sports" to "www.tntsports.co.uk", "Premier League" to "www.premierleague.com",
        "EFL" to "www.efl.com", "Oxford United" to "www.oufc.co.uk", "Manchester United" to "www.manutd.com"),
    VideoGroup.Combat to mapOf(
        "UFC" to "www.ufc.com", "UFC Europe" to "www.ufc.com", "Queensberry" to "queensberry.co.uk",
        "Matchroom Boxing" to "www.matchroomboxing.com", "DAZN Boxing" to "www.dazn.com",
        "Top Rank" to "toprank.com", "PFL" to "pflmma.com"),
    VideoGroup.Entertainment to mapOf(
        "Netflix" to "www.netflix.com", "Netflix UK & Ireland" to "www.netflix.com", "Prime Video" to "www.primevideo.com",
        "Apple TV" to "tv.apple.com", "Disney+" to "www.disneyplus.com", "BBC" to "www.bbc.co.uk",
        "HBO" to "www.hbo.com", "Paramount+" to "www.paramountplus.com", "Focus Features" to "www.focusfeatures.com",
        "Universal Pictures" to "www.universalpictures.com", "Warner Bros." to "www.warnerbros.com",
        "Sony Pictures" to "www.sonypictures.com", "Lionsgate" to "www.lionsgate.com")
)

@Composable
internal fun YouTubeSettings(state: YouTubeState) {
    if (!state.ready) return
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    val o = state.options
    val idle = !state.busy && state.action == null
    var draft by remember { mutableStateOf("") }
    var quota by remember(o.limit) { mutableStateOf(o.limit.toString()) }
    fun link(label: String, url: String) {
        runCatching { uri.openUri(url) }.onFailure { state.status = "$label · $url" }
    }
    Text("YouTube Data API v3 · By enabling, you agree to YouTube’s Terms of Service. Google receives the device’s IP, key and channel/video requests. Playback may use cookies. No YouTube account access.")
    Text("Videos and artwork stay on this device for up to 28 days. Channel choices, schedules and display settings follow Dropbox Services and Home sync. Remove the key to disable and clear local videos.")
    SettingsButton(onClick={ link("YouTube Terms","https://www.youtube.com/t/terms") }) { Text("YouTube Terms of Service") }
    SettingsButton(onClick={ link("Google Privacy","https://policies.google.com/privacy") }) { Text("Google Privacy Policy") }
    ProviderField(draft,{draft=it},if (state.saved) "Replace encrypted key ••••" else "YouTube API key",password=true)
    SettingsButton(enabled=idle && draft.isNotBlank(),onClick={
        val value = draft
        draft = ""
        scope.launch { state.credential(value) }
    }) { Text("Save key · switches off") }
    SettingsButton(enabled=idle && state.saved,onClick={ scope.launch { state.credential(null) } }) {
        Text(if (state.enabled) "YouTube · On" else "YouTube · Off")
    }
    if (state.saved) SettingsButton(enabled=idle,onClick={ draft=""; scope.launch { state.credential(null,true) } }) {
        Text("Remove key and clear cache")
    }
    val available = idle && state.available && state.enabled && draft.isEmpty()
    if (!state.available) Text("Stop playback to test or refresh YouTube.")
    SettingsButton(enabled=available,onClick={ state.action=VideoRequest.Test }) { Text("Test connection") }
    SettingsButton(enabled=available,onClick={ state.action=VideoRequest.Refresh }) { Text("Refresh enabled channels") }
    SettingsButton(enabled=idle,onClick={ scope.launch { state.deleteCache() } }) { Text("Delete cached videos and artwork") }
    Text(if (state.busy) "Working…" else if (!idle) "Queued until idle" else state.status)
    Text("Estimated today on this device · Routine ${state.used}/${o.limit} · Search 0 (unused) · Pacific time")
    Text(quotaStatus(state.used,o.limit))
    ProviderField(quota,{quota=it.filter(Char::isDigit).take(7)},"Daily routine quota")
    SettingsButton(enabled=idle && (quota.toIntOrNull() ?: 0) in 1..1000000,
        onClick={state.save(o.copy(limit=quota.toInt()))}) { Text("Save quota") }
    fun stamp(value: Long?) = when {
        value == null -> "Off"
        value == 0L -> "When idle"
        else -> DateFormat.getDateTimeInstance().format(Date(value))
    }
    for (movies in listOf(false,true)) {
        val hours = o.hours(movies)
        val cycles = listOf(0,6,12,24,84,168)
        SettingsButton(enabled=idle,onClick={
            val next = cycles[(cycles.indexOf(hours)+1)%cycles.size]
            state.save(if (movies) o.copy(entertainmentHours=next) else o.copy(sportsHours=next))
        }) { Text((if (movies) "Movies & TV" else "Sports") + if (hours==0) " · Manual" else " · Every ${hours}h") }
        Text("Last · ${state.last[movies]?.takeIf { it > 0 }?.let(::stamp) ?: "Never"}   Next · ${stamp(state.next(movies))}")
    }
    SettingsCheckRow("Protect sports videos · Hide scores also applies",o.protect) {
        if (idle) state.save(o.copy(protect=it))
    }
    Text("Channels · ${o.channels.size}/50 · Verify the publisher’s official YouTube link before adding.")
    var selected by remember { mutableStateOf("") }
    for ((group,publishers) in videoPublishers) {
        val heading = if (group==VideoGroup.Entertainment) "Movies and TV" else group.name
        Text(heading,style=MaterialTheme.typography.titleMedium)
        for (entry in o.channels.filter { it.group==group }) {
            Row(Modifier.fillMaxWidth()) {
                SettingsButton(enabled=idle,onClick={
                    state.save(o.copy(channels=o.channels.map { if (it==entry) it.copy(enabled=!it.enabled) else it }))
                }) { Text((o.labels[entry.id] ?: entry.id) + if (entry.enabled) " · On" else " · Off") }
                SettingsButton(enabled=idle,onClick={
                    state.save(o.copy(channels=o.channels-entry,labels=o.labels-entry.id,
                        removed=o.removed + listOfNotNull(o.labels[entry.id]?.takeIf { it in publishers })))
                }) { Text("Remove") }
            }
            Text(entry.id)
        }
        val custom = "Add $heading channel"
        for (name in publishers.keys.filter { it !in o.removed && it !in o.labels.values } + custom) {
            SettingsButton(enabled=idle,onClick={ selected=if (selected==name) "" else name }) {
                Text(if (name==custom) custom else "$name · Unverified · Off")
            }
            if (selected != name) continue
            key(name) {
                var id by remember { mutableStateOf("") }
                var handle by remember { mutableStateOf("") }
                publishers[name]?.let { site ->
                    SettingsButton(onClick={ link(site,"https://$site/") }) { Text("Publisher · $site") }
                    SettingsButton(enabled=idle,onClick={ state.save(o.copy(removed=o.removed+name)) }) { Text("Remove suggestion") }
                }
                ProviderField(handle,{handle=it.trim().trimEnd('/').substringAfterLast('/')},
                    if (name==custom) "YouTube @handle or enter ID below" else "Publisher’s YouTube @handle")
                ProviderField(id,{id=it.trim().trimEnd('/').substringAfterLast('/')},"Channel ID (optional with handle)")
                val validHandle = handlePattern.matches(handle)
                val validId = channelIdPattern.matches(id)
                val valid = (validHandle && (id.isEmpty() || validId)) || (name==custom && handle.isEmpty() && validId)
                SettingsButton(enabled=available && o.channels.size<50 && valid,onClick={
                    state.action=VideoRequest.Verify(id,group,if(name==custom) id else name,handle)
                    selected=""
                }) { Text("I checked the publisher link · Verify ID and enable") }
            }
        }
    }
    if (o.removed.isNotEmpty()) SettingsButton(enabled=idle,onClick={ state.save(o.copy(removed=emptySet())) }) { Text("Restore suggestions") }
}
