package com.thirks.iptv

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*

internal class HubState(val service:HubService) {
    var status by mutableStateOf(HubStatus())
    var message by mutableStateOf("")
    var manual by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var version by mutableIntStateOf(0)
    var now by mutableLongStateOf(System.currentTimeMillis())
    var nextAttempt=0L
    val freshness get()=when {
        status.success==0L -> "No completed refresh"
        stale(status.success,now,HUB_INTERVAL) -> "Stale"
        else -> "Updated within 7 days"
    }
    suspend fun readStatus() {
        status=withContext(Dispatchers.IO) { HubStore.status(service) }
        now=System.currentTimeMillis()
    }
}

@Composable internal fun rememberHubs(ready:Boolean):Map<String,HubState> {
    val ukOnly=Theme.hubUkOnly
    val hubs=remember(ukOnly) {
        servicesByName.mapValues { (_,service) -> HubState(if(ukOnly) service else service.copy(region="WW")) }
    }
    hubs.values.forEachIndexed { index,state -> key(state.service.key) {
        val enabled=Theme.prefs(state.service).enabled
        LaunchedEffect(ready,enabled,state.manual,CloudSync.applied) {
            if(!ready || !enabled) return@LaunchedEffect
            if(!state.manual) delay(9000L+index*3500L)
            while(isActive) {
                try {
                    if(!state.manual) WorkloadCoordinator.awaitIdle()
                    state.readStatus()
                    if(state.status.success>0 && state.now-state.status.success>175*DAY_MS) {
                        withContext(Dispatchers.IO) { HubStore.expire() }
                        state.readStatus()
                        state.version++
                    }
                    if(enabled && (state.manual || state.now>=state.nextAttempt && (stale(state.status.success,state.now,HUB_INTERVAL) ||
                        !state.service.isNetflix && stale(state.status.collectionSuccess,state.now,HUB_INTERVAL)))) {
                        if(Ratings.tmdbKey.isBlank()) state.message="Set your TMDB key in API settings."
                        else {
                            state.busy=true
                            state.message="Waiting for idle catalogue access…"
                            withContext(Dispatchers.IO) {
                                HubStore.refresh(state.service,state.manual) { label,preview ->
                                    state.message=label
                                    if(preview) { state.readStatus();state.version++ }
                                }
                            }
                            state.readStatus()
                            state.version++
                            if(state.service.isNetflix) state.message=""
                        }
                    }
                } catch(e:CancellationException) { throw e }
                catch(e:HubStore.MissingProvider) {
                    state.nextAttempt=System.currentTimeMillis()+DAY_MS
                    state.message="No verified subscription provider for ${e.media}. Cached listings retained."
                }
                catch(e:Exception) {
                    state.nextAttempt=System.currentTimeMillis()+60*60*1000L
                    state.message=if(e is HubScanFailure) hubFailure(e.step,e.error,state.status.success>0)
                        else hubFailure(state.message,e,state.status.success>0)
                    runCatching { state.readStatus() }
                } finally { state.busy=false }
                if(state.manual) { state.manual=false;return@LaunchedEffect }
                delay(300000)
            }
        }
    } }
    return hubs
}

@Composable internal fun HubSettings(hubs:Map<String,HubState>) {
    var selected by remember { mutableStateOf(netflix.name) }
    val context = LocalContext.current
    var sharing by remember { mutableStateOf(LauncherDiscovery.enabled(context)) }
    var sharingFailed by remember { mutableStateOf(false) }
    SettingsCheckRow("Share cached Hub tiles with ThirksLauncher", sharing) { enabled ->
        sharingFailed = !LauncherDiscovery.share(context, enabled)
        if (!sharingFailed) sharing = enabled
    }
    if (sharing) {
        var progress by remember { mutableStateOf(LauncherExtras.progressEnabled(context)) }
        SettingsCheckRow("Share Continue Watching with ThirksLauncher", progress) {
            LauncherExtras.shareProgress(context, it)
            progress = it
        }
        Text("ThirksLauncher also shows today’s cached fixtures without scores.", style = MaterialTheme.typography.bodySmall)
    }
    if (sharingFailed) Text("Install ThirksLauncher first, then try again.")
    SettingsCheckRow("UK only",Theme.hubUkOnly,Theme::setHubUkOnly)
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)) {
        hubs.keys.forEach { name -> SettingsChip(name==selected,{selected=name}) { Text(name) } }
    }
    key(selected) { ServiceSettings(hubs.getValue(selected)) }
}

@Composable private fun ServiceSettings(state:HubState) {
    val prefs=Theme.prefs(state.service)
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    var importStatus by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { runCatching { state.readStatus() } }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri!=null) scope.launch {
            importStatus="Reading UK chart…"
            try {
                withContext(Dispatchers.IO) {
                    val chart=checkNotNull(ctx.contentResolver.openInputStream(uri)).bufferedReader().use {
                        ukChart(it,LocalDate.now(ukZone))
                    }
                    HubStore.importChart(netflix,chart)
                }
                state.readStatus()
                state.version++
                importStatus="UK chart imported"
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) { importStatus="Use the official country TSV with a complete UK week. Previous chart retained." }
        }
    }
    Text(state.service.name,style=MaterialTheme.typography.titleMedium)
    SettingsCheckRow("Show in Streaming Hub and refresh weekly",prefs.enabled) { Theme.saveHub(state.service,prefs.copy(enabled=it)) }
    SettingsButton({ state.manual=true },enabled=prefs.enabled && !state.busy && !state.manual) { Text("Refresh catalogue and collections") }
    val s=state.status
    val last=if(s.success==0L) "Never" else Instant.ofEpochMilli(s.success).atZone(ukZone).format(DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm"))
    Text("Last success · $last · ${state.freshness}\nJustWatch via TMDB · ${s.count} titles · ${s.unknown} unknown",style=MaterialTheme.typography.bodySmall)
    if(s.staged>0) Text("${s.staged} downloaded · awaiting complete catalogue",style=MaterialTheme.typography.bodySmall)
    if(state.message.isNotBlank()) Text(state.message,color=Theme.accent)
    if(state.service.isNetflix) {
        var week by remember { mutableStateOf(s.week) }
        LaunchedEffect(state.version) { week=withContext(Dispatchers.IO) { HubStore.status(netflix).week } }
        Text(if(week.isBlank()) "Netflix UK weekly charts · no import" else "Week ending $week"+if(LocalDate.parse(week).plusDays(7)<LocalDate.now(ukZone)) " · stale" else "")
        SettingsButton({ runCatching { picker.launch(arrayOf("*/*")) }.onFailure { importStatus="No document picker installed" } },enabled=!state.busy) {
            Text("Import Netflix country TSV")
        }
        if(importStatus.isNotEmpty()) Text(importStatus)
        Text("Use Netflix Top 10 → Download → all-weeks-countries.tsv. Weekly import is manual. Only unambiguous matches appear. Originals, future UK releases and exact episode coverage are unverified and hidden.",style=MaterialTheme.typography.bodySmall)
    } else Text(if(state.service.worldwide)
        "Worldwide combines catalogue samples from multiple markets with collection evidence. Where to Watch shows local subscription, channel and purchase options."
        else "UK catalogue and collections use verified UK availability. Where to Watch shows offer types.",style=MaterialTheme.typography.bodySmall)
    Text("Categories",style=MaterialTheme.typography.titleMedium)
    prefs.order.forEachIndexed { index,row -> key(row) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp),verticalAlignment=Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                SettingsCheckRow(row.label,row !in prefs.hidden) { show ->
                    Theme.saveHub(state.service,prefs.copy(hidden=if(show) prefs.hidden-row else prefs.hidden+row))
                }
            }
            SettingsButton({ Theme.saveHub(state.service,prefs.move(row,-1)) },enabled=index>0) { Text("↑") }
            SettingsButton({ Theme.saveHub(state.service,prefs.move(row,1)) },enabled=index<prefs.order.lastIndex) { Text("↓") }
        }
    } }
    androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.tmdb_credit),"TMDB",Modifier.width(96.dp))
    Text("This application uses TMDB and the TMDB APIs but is not endorsed, certified, or otherwise approved by TMDB.",style=MaterialTheme.typography.bodySmall)
}
