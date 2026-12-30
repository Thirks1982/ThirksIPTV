package com.thirks.iptv

import android.content.Context
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** Survives a process exit during initialisation, including failures outside the JVM. */
internal class StartupRecovery(ctx:Context) {
    private val prefs=ctx.getSharedPreferences("startup_recovery",Context.MODE_PRIVATE)
    private val version=installedVersion(ctx)
    val previousStage=prefs.getString("stage",null)?.takeIf { prefs.getString("launching",null)==version }
    fun stage(name:String) { prefs.edit().putString("stage",name).apply() }
    val interrupted=prefs.getString("launching",null)==version

    fun begin() {
        // Write before loading the catalogue or constructing the player.
        prefs.edit().putString("launching",version).putString("stage","Initialising").commit()
    }
    fun complete() {
        prefs.edit().remove("launching").remove("stage").apply()
    }
}

@Composable internal fun StartupRecoveryScreen(reason:String="The last launch was interrupted.",retry:(Boolean)->Unit) {
    var updates by remember { mutableStateOf(false) }
    val focus=remember { FocusRequester() }
    val context=androidx.compose.ui.platform.LocalContext.current
    val reports by Terminations.reports.collectAsState()
    val report = remember(reports) {
        listOf(reports, CrashDiagnostics.read()).map { it.substringBefore("\n---\n") }
            .filter { it.isNotBlank() }.joinToString("\n---\n")
    }
    LaunchedEffect(Unit) { CrashDiagnostics.screen="Recovery"; Terminations.changed(); CrashDiagnostics.event("Recovery") }
    MaterialTheme(colorScheme=darkColorScheme()) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(28.dp),
                verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Text("ThirksIPTV recovery · ${installedVersion(context)}",style=MaterialTheme.typography.headlineSmall)
                Text("$reason Your library and preferences are still saved.")
                Button(onClick={retry(false)},modifier=Modifier.focusRequester(focus)) { Text("Try Home again") }
                Button(onClick={retry(true)}) { Text("Open Settings instead") }
                Button(onClick={updates=!updates}) { Text(if(updates) "Hide updates" else "Updates") }
                if(updates) AppUpdatesScreen()
                Text("Saved diagnostics · may include earlier versions",style=MaterialTheme.typography.titleMedium)
                if(report.isNotBlank()) Button(onClick={
                    val clipboard=context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("ThirksIPTV diagnostic", report))
                }) { Text("Copy diagnostic") }
                report.ifBlank { "No error was recorded." }.lines().chunked(5).forEach {
                    Text(it.joinToString("\n"),Modifier.focusable(),style=MaterialTheme.typography.bodyMedium)
                }
            }
        }
        LaunchedEffect(Unit) { delay(100); runCatching { focus.requestFocus() } }
    }
}
