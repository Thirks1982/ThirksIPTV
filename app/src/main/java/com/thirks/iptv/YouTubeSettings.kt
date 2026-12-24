package com.thirks.iptv

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalUriHandler
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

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
    fun test(url: String) {
        state.stop()
        link("No YouTube app or browser available",url)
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
    SettingsButton(onClick={ test("https://www.youtube.com/") }) { Text("Test YouTube link") }
    SettingsButton(enabled=available,onClick={ state.action=VideoRequest.Refresh }) { Text("Verify publishers and refresh") }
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
    Text("Channels · ${o.channels.count { it.enabled }} on · ${o.channels.size}/50 saved")
    Text("Refresh checks preset IDs with YouTube and enables matches. Removed and switched-off channels stay off. Test links open YouTube outside the app and stop any IPTV preview.")
    var selected by remember { mutableStateOf("") }
    for ((group,publishers) in videoPublishers) {
        val heading = if (group==VideoGroup.Entertainment) "Movies and TV" else group.name
        Text(heading,style=MaterialTheme.typography.titleMedium)
        for (entry in o.channels.filter { it.group==group }) {
            val label = o.labels[entry.id] ?: entry.id
            val preset = publishers.firstOrNull { it.id==entry.id || it.name==label }
            SettingsButton(onClick={ selected=if (selected==entry.id) "" else entry.id }) {
                Text(label + if (entry.enabled) " · On" else " · Off")
            }
            if (selected != entry.id) continue
            Text(entry.id)
            SettingsButton(onClick={ test(youtubeChannelLink(entry.id)) }) { Text("Test YouTube link") }
            SettingsButton(enabled=idle,onClick={
                state.save(o.copy(channels=o.channels.map { if (it==entry) it.copy(enabled=!it.enabled) else it }))
            }) { Text(if (entry.enabled) "Disable" else "Enable") }
            SettingsButton(enabled=idle,onClick={
                selected=""
                state.save(o.copy(channels=o.channels-entry,labels=o.labels-entry.id,
                    removed=o.removed + listOfNotNull(preset?.name)))
            }) { Text("Remove") }
        }
        for (publisher in publishers) {
            val name = publisher.name
            if (name in o.removed || name in o.labels.values || o.channels.any { it.id==publisher.id }) continue
            val pending = when {
                publisher.id.isEmpty() -> "ID unconfirmed · Off"
                publisher.id in state.unmatched -> "Check failed · Off"
                else -> "Check on refresh"
            }
            SettingsButton(onClick={ selected=if (selected==name) "" else name }) { Text("$name · $pending") }
            if (selected != name) continue
            Text(publisher.id.ifEmpty { "Unconfirmed handle · ${publisher.handle}" })
            SettingsButton(onClick={ test(publisher.link) }) { Text("Test YouTube link") }
            SettingsButton(onClick={ link(publisher.site,"https://${publisher.site}/") }) { Text("Publisher · ${publisher.site}") }
            if (publisher.id.isNotEmpty()) {
                SettingsButton(enabled=available && o.channels.size<50,onClick={
                    state.action=VideoRequest.Refresh
                }) { Text("Verify publishers and refresh") }
            }
            if (publisher.id.isEmpty() || publisher.id in state.unmatched) {
                Text("Check the publisher’s official link before confirming this channel.")
                SettingsButton(enabled=available && o.channels.size<50,onClick={
                    state.action=VideoRequest.Verify(publisher.id,group,name,if (publisher.id.isEmpty()) publisher.handle else "")
                    selected=""
                }) { Text("I checked the link · Verify and enable") }
            }
            SettingsButton(enabled=idle,onClick={ selected=""; state.save(o.copy(removed=o.removed+name)) }) { Text("Remove") }
        }
        val custom = "Add $heading channel"
        SettingsButton(onClick={ selected=if (selected==custom) "" else custom }) { Text(custom) }
        if (selected==custom) key(custom) {
            var id by remember { mutableStateOf("") }
            var handle by remember { mutableStateOf("") }
            ProviderField(handle,{handle=it.trim().trimEnd('/').substringAfterLast('/')},"YouTube @handle or enter ID below")
            ProviderField(id,{id=it.trim().trimEnd('/').substringAfterLast('/')},"Channel ID (optional with handle)")
            val validHandle = handlePattern.matches(handle)
            val validId = channelIdPattern.matches(id)
            val valid = (validHandle && (id.isEmpty() || validId)) || (handle.isEmpty() && validId)
            SettingsButton(enabled=valid,onClick={ test(youtubeChannelLink(id.ifEmpty { handle })) }) { Text("Test YouTube link") }
            SettingsButton(enabled=available && o.channels.size<50 && valid,onClick={
                state.action=VideoRequest.Verify(id,group,handle.ifBlank { id },handle)
                selected=""
            }) { Text("I checked the publisher link · Verify ID and enable") }
        }
    }
    if (o.removed.isNotEmpty()) SettingsButton(enabled=idle,onClick={ state.save(o.copy(removed=emptySet())) }) { Text("Restore publishers") }
}
