package com.thirks.iptv

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.util.Locale

private data class ProviderProbe(val name: String, val sample: String, val run: suspend () -> String)

@Composable
internal fun ApiProviderTable() {
    val ctx = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf<String?>(null) }
    val results = remember { mutableStateMapOf<String,String>() }
    val probes = remember(ctx) { providerProbes(ctx) }
    Text("Provider tests",style=MaterialTheme.typography.titleMedium)
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Text("Provider / sample data",Modifier.weight(1f),style=MaterialTheme.typography.labelMedium)
        Text("Action",style=MaterialTheme.typography.labelMedium)
    }
    for (probe in probes) {
        HorizontalDivider(color=MaterialTheme.colorScheme.onSurface.copy(alpha=.15f))
        Row(Modifier.fillMaxWidth().padding(vertical=3.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(probe.name,style=MaterialTheme.typography.titleSmall)
                Text(results[probe.name] ?: probe.sample,style=MaterialTheme.typography.bodySmall)
            }
            SettingsButton(onClick={
                running = probe.name
                scope.launch {
                    try {
                        results[probe.name] = timedProviderCheck(20000) { probe.run() }
                            ?: "No response within 20 seconds, or the request failed."
                    } finally { running = null }
                }
            },enabled=running==null) { Text(if (running==probe.name) "Testing…" else "Test") }
        }
    }
}

private fun providerProbes(ctx: Context): List<ProviderProbe> {
    val region = Locale.getDefault().country.ifBlank { "GB" }.uppercase(Locale.ROOT)
    val film = WhereToWatch.TitleHit(603,"movie","The Matrix")
    fun listingSample(rows:List<EventBroadcast>) = rows.distinctBy { it.service to it.territory }.take(3)
        .joinToString(", ") { "${it.service} (${it.territory})" }
    fun broadcastsFrom(source:String,kind:String):String {
        val now = System.currentTimeMillis()
        val match = Sports.cachedCentre(ctx).filter { it.kind==kind && it.home.isNotBlank() && it.away.isNotBlank() }
            .minByOrNull { kotlin.math.abs(it.start-now) }
        if (match==null) return "No cached $kind event. Open Sports Centre and refresh fixtures."
        val rows = SportsMetadata.broadcaster(ctx,match,source,refresh=true)
        return "${match.title} · ${rows.size} broadcaster listings" +
            if (rows.isEmpty()) " · No broadcaster data returned for this sample" else " · ${listingSample(rows)}"
    }
    return listOf(
        ProviderProbe("TMDB / JustWatch","The Matrix · $region streaming providers") {
            val key = Ratings.tmdbKey
            if (key.isBlank()) "Add a TMDB key to test." else {
                val result = WhereToWatch.availability(key,film,region)
                val names = result.data?.let { it.subscription + it.free + it.rent + it.buy }?.distinct()
                if (names==null) "Availability lookup failed. Check key, quota and connectivity."
                else "The Matrix · $region · ${names.size} providers" + if(names.isEmpty()) "" else " · ${names.take(4).joinToString()}"
            }
        },
        ProviderProbe("Watchmode","The Matrix · $region streaming sources") {
            val key = Ratings.watchmodeKey
            if (key.isBlank()) "Add a Watchmode key to test." else {
                val rows = WhereToWatch.watchmode(key,film,region).data
                if (rows==null) "Source lookup failed. Check key, quota and connectivity."
                else "The Matrix · $region · ${rows.size} sources" +
                    if(rows.isEmpty()) "" else " · ${rows.map { it.name }.distinct().take(4).joinToString()}"
            }
        },
        ProviderProbe("OMDb","The Matrix · title, year and IMDb rating") { Ratings.omdbSample() },
        ProviderProbe(ESPN,"Premier League table and cached event broadcasters") {
            val rows = Sports.espnStandings("eng.1")
            if (rows.isEmpty()) "No Premier League standings returned."
            else "Premier League · ${rows.size} teams · ${rows.take(3).joinToString { "${it.pos}. ${it.team}" }}\n" +
                broadcastsFrom(ESPN,"football")
        },
        ProviderProbe(DB,"Broadcasters for a nearby cached football match") { broadcastsFrom(DB,"football") },
        ProviderProbe(FOOT,"Account plan and sample live fixtures") { FootballData.sample(ctx) },
        ProviderProbe(MMA,"Subscription and a sample fight") { UfcData.sample(ctx) },
        ProviderProbe(SOCCER,"Today's broadcast schedule and channel names") { SoccersData.broadcastSample(ctx) },
        ProviderProbe(UFCAL,"UFC rankings and a sample event's broadcaster listings") {
            if (!UfCalendar.configured(ctx)) "Add a UFCalendar key to test." else {
                val rows = UfCalendar.rankings(ctx)?.rows("divisions").orEmpty()
                val divisions = rows.map { it.child("division").field("name").ifBlank { it.field("division") } }.filter { it.isNotBlank() }
                "${rows.size} ranking divisions" + (if(divisions.isEmpty()) "" else " · ${divisions.take(3).joinToString()}") +
                    "\n" + broadcastsFrom(UFCAL,"ufc")
            }
        },
        ProviderProbe(BOXER,"Upcoming cards and sample broadcaster listings") {
            if (!Boxerbook.configured(ctx)) "Add a Boxerbook key to test." else {
                val cards = Boxerbook.schedule(ctx,refresh=true)
                val example = cards.firstOrNull { !it.broadcasts.isNullOrEmpty() } ?: cards.firstOrNull()
                "${cards.size} upcoming cards" + (example?.let {
                    val broadcasts = it.broadcasts.orEmpty()
                    " · ${it.title} · ${broadcasts.size} broadcasters" +
                        if (broadcasts.isEmpty()) "" else " · ${listingSample(broadcasts)}"
                } ?: " · No schedule data returned")
            }
        }
    )
}
