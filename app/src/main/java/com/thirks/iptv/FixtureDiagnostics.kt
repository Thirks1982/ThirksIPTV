package com.thirks.iptv

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class FixtureTrace(val league: String, val request: String, val response: String,
    val failed: Boolean, val time: Long = System.currentTimeMillis()) {
    fun report(): String {
        val clock = SimpleDateFormat("dd MMM HH:mm:ss", Locale.UK).format(Date(time))
        return "$clock · $league\nRequest   $request\nResponse   $response"
    }
}

// Only retain summaries of public scoreboard calls. Never store headers, raw bodies or exception messages.
internal object FixtureLog {
    private val records = mutableListOf<FixtureTrace>()
    @Synchronized fun add(row: FixtureTrace) {
        records.add(0, row)
        if (records.size > 100) records.removeAt(records.lastIndex)
    }
    @Synchronized fun snapshot() = records.toList()
    @Synchronized fun clear() = records.clear()

    fun request(url: String): String {
        val parsed = java.net.URL(url)
        require(parsed.host == "site.api.espn.com")
        val params = parsed.query.orEmpty().split('&').filter {
            it.matches(Regex("(dates|limit|event)=[0-9-]+"))
        }.joinToString("&")
        return "GET https://site.api.espn.com" + parsed.path + if (params.isEmpty()) "" else "?$params"
    }
    fun failure(error: Throwable): String = when (error) {
        is java.net.UnknownHostException -> "DNS lookup failed"
        is javax.net.ssl.SSLException -> "TLS connection failed"
        is java.net.SocketTimeoutException -> "Request timed out"
        is java.net.ConnectException -> "Connection failed"
        else -> error.javaClass.simpleName
    }
}

@Composable
internal fun FixtureDiagnostics() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf(FixtureLog.snapshot()) }
    var group by remember { mutableStateOf("All") }
    var errors by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    val device = "${Build.MODEL} · Android API ${Build.VERSION.SDK_INT} · ${TimeZone.getDefault().id} · ${installedVersion(ctx)}"
    Text("Football · Home & Sports Centre", color = Theme.accent)
    Text(device)
    Text(SportsRequests.report())
    val age = System.currentTimeMillis()-Sports.updated
    Text(if (Sports.updated>0 && age>=0) "Shared schedule · ${age/1000}s old" else "Shared schedule · age unknown")
    Text(FootballData.quotaNotice(ctx))
    Text("Football source · ${FootballData.mode(ctx)} · " +
        if (FootballData.usesApi(ctx)) "API-Football on demand" else "API-Football disabled")
    FootballData.prefs(ctx).getString("quota",null)?.let { Text("API-Football · $it") }
    Text("Last 100 entries in this session. Responses show fixture summaries only.")
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SettingsButton(enabled = !busy && group != "Matches", onClick = {
            busy = true
            errors = false
            note = ""
            scope.launch {
                val slug = Sports.homeLeagues.entries.firstOrNull { it.value == group }?.key ?: "eng.1"
                if (group=="API-MMA") {
                    note=withContext(Dispatchers.IO) {
                        val status=UfcData.test(ctx)
                        val events=UfcData.upcoming(ctx,true)
                        status+" · "+(events?.let { "${it.size} UFC cards" } ?: "Schedule unavailable")
                    }
                } else if (group=="API-Football") {
                    note = if (!FootballData.usesApi(ctx)) "Save your key and choose Automatic or API-Football first."
                    else withContext(Dispatchers.IO) {
                        FootballData.live(ctx,true)?.let { "API-Football responded · ${it.size} live matches" }
                            ?: "Live request failed · Check the log below."
                    }
                } else withContext(Dispatchers.IO) { Sports.homeFixtures(ctx, slug, System.currentTimeMillis(), true) }
                rows = FixtureLog.snapshot()
                busy = false
            }
        }) { Text(if (group=="Matches") "Refresh from Sports Centre" else if (busy) "Checking…" else if (group=="API-MMA") "Test UFC" else if (group=="API-Football") "Test live scores" else if (group == "All") "Test Premier League" else "Test $group") }
        SettingsButton(onClick = { rows = FixtureLog.snapshot(); note = "" }) { Text("Refresh log") }
        SettingsButton(onClick = { errors = !errors }) { Text(if (errors) "Show all" else "Errors only") }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        (listOf("All", "Matches","API-Football","API-MMA") + Sports.homeLeagues.values).forEach { label ->
            SettingsChip(selected = group == label, onClick = { group = label; note = "" }, label = { Text(label) })
        }
    }
    val groups = rows.filter { (group == "All" || it.league == group || (group == "Matches" && it.league.startsWith("Match details ·"))) && (!errors || it.failed) }.groupBy { it.league }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SettingsButton(enabled = groups.isNotEmpty(), onClick = {
            val report = device + "\n\n" + groups.values.flatten().joinToString("\n\n") { it.report() }
            runCatching {
                (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("Football diagnostics", report))
            }.onSuccess { note = "Report copied" }.onFailure { note = "Clipboard unavailable" }
        }) { Text("Copy filtered report") }
        SettingsButton(onClick = { FixtureLog.clear(); rows = emptyList(); note = "" }) { Text("Clear log") }
    }
    if (note.isNotBlank()) Text(note)
    if (groups.isEmpty()) Text("No matching entries. Open a fixture in Sports Centre or test a competition.")
    groups.forEach { (name, entries) ->
        var expanded by remember(name, group) { mutableStateOf(group == name) }
        SettingsButton(onClick = { expanded = !expanded }) {
            Text("$name · ${entries.size} entries · ${entries.count { it.failed }} failed " + if (expanded) "−" else "+")
        }
        if (expanded) entries.forEach { Text(it.report(), modifier = Modifier.padding(vertical = 6.dp)) }
    }
}
