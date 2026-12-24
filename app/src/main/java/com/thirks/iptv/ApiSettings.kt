package com.thirks.iptv

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ApiSettings() {
    var showAvailability by remember { mutableStateOf(false) }
    var showKeys by remember { mutableStateOf(false) }
    var showPreferences by remember { mutableStateOf(false) }
    var showTests by remember { mutableStateOf(false) }

    ApiProviderTable()
    var youtube by remember { mutableStateOf(false) }
    SettingsButton(onClick={ youtube = !youtube }) { Text("YouTube") }
    if (youtube) LocalYouTube.current?.let { YouTubeSettings(it) }

    SettingsButton(onClick = { showKeys = !showKeys }) {
        Text(if (showKeys) "Hide API keys and options" else "API keys and options")
    }
    if (showKeys) {
        Text("Movies & TV shows", style = MaterialTheme.typography.titleMedium)
        MetadataApiSettings()
        Text("Sports", style = MaterialTheme.typography.titleMedium)
        FootballSettings()
        SportsKeySetting("SoccersAPI", SoccersData::configured, SoccersData::saveKey)
        SportsKeySetting("UFCalendar", UfCalendar::configured, UfCalendar::saveKey)
        SportsKeySetting("Boxerbook", Boxerbook::configured, Boxerbook::saveKey)
    }
    SettingsButton(onClick = { showAvailability = !showAvailability }) {
        Text(if (showAvailability) "Hide Where to watch settings" else "Where to watch settings")
    }
    if (showAvailability) WhereToWatchSection(Ratings.tmdbKey, Ratings.watchmodeKey)

    SettingsButton(onClick = { showPreferences = !showPreferences }) {
        Text(if (showPreferences) "Hide provider preferences" else "Provider preferences")
    }
    if (showPreferences) SportsSourcePreferences()

    SettingsButton(onClick = { showTests = !showTests }) {
        Text(if (showTests) "Hide quotas and request logs" else "Quotas and request logs")
    }
    if (showTests) SportsApiDiagnostics()
}

@Composable
private fun MetadataApiSettings() {
    var tmdb by remember { mutableStateOf(Ratings.tmdbKey) }
    var omdb by remember { mutableStateOf(Ratings.omdbKey) }
    var watchmode by remember { mutableStateOf(Ratings.watchmodeKey) }
    var notice by remember { mutableStateOf("") }

    ProviderField(tmdb, { tmdb = it; notice = "" }, "TMDB API key (v3)", password = true)
    ProviderField(omdb, { omdb = it; notice = "" }, "OMDb API key", password = true)
    ProviderField(watchmode, { watchmode = it; notice = "" }, "Watchmode API key", password = true)
    SettingsButton(onClick = {
        Ratings.tmdbKey = tmdb.trim()
        Ratings.omdbKey = omdb.trim()
        Ratings.watchmodeKey = watchmode.trim()
        notice = "API keys saved"
    }) { Text("Save API keys") }
    if (notice.isNotEmpty()) Text(notice)
}

@Composable
private fun SportsKeySetting(
    provider: String,
    isConfigured: (Context) -> Boolean,
    saveKey: (Context, String) -> Unit
) {
    val ctx = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var configured by remember(provider) { mutableStateOf(isConfigured(ctx)) }
    var editing by remember(provider) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(provider, Modifier.weight(1f))
        SettingsButton(onClick = { editing = true }) {
            Text(if (configured) "Manage key" else "Add key")
        }
    }
    if (editing) {
        var key by remember { mutableStateOf("") }
        var remove by remember { mutableStateOf(false) }
        var saving by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!saving) editing = false },
            title = { Text("$provider API key") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!remove) {
                        ProviderField(key, { key = it; failed = false }, if (configured) "Replacement key" else "API key", password = true)
                    }
                    if (configured && !saving) SettingsCheckRow("Remove saved key", remove) {
                        remove = it
                        failed = false
                    }
                    if (failed) Text("Could not save the key.")
                }
            },
            dismissButton = {
                SettingsButton(onClick = { editing = false }, enabled = !saving) { Text("Cancel") }
            },
            confirmButton = {
                SettingsButton(onClick = {
                    val value = if (remove) "" else key.trim()
                    saving = true
                    scope.launch {
                        val saved = withContext(Dispatchers.IO) {
                            try {
                                saveKey(ctx, value)
                                resetSportsProviderCaches(ctx)
                                true
                            } catch (_: Exception) {
                                false
                            }
                        }
                        saving = false
                        failed = !saved
                        if (saved) {
                            configured = value.isNotEmpty()
                            CloudSync.changed(Part.SPORTS)
                            editing = false
                        }
                    }
                }, enabled = !saving && (remove || key.isNotBlank())) {
                    Text(if (saving) "Saving…" else if (remove) "Remove key" else "Save key")
                }
            }
        )
    }
}

@Composable
private fun SportsSourcePreferences() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val current = remember { SportPolicy.read(ctx) }
    val choices = remember { mutableStateMapOf<SportField, String>() }
    var fallback by remember { mutableStateOf(current.fallback) }
    var saving by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    SettingsCheckRow("Automatic fallback", fallback) {
        if (!saving) { fallback = it; notice = "" }
    }
    SportField.entries.forEach { field ->
        val value = choices[field] ?: current.first(field)
        val options = if (field.sources.size == 1) field.sources.toList() + "Off" else field.sources.toList()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(field.label, Modifier.weight(1f))
            SettingsButton(onClick = {
                choices[field] = options[(options.indexOf(value) + 1) % options.size]
                notice = ""
            }, enabled = !saving) { Text(value) }
        }
    }
    SettingsButton(onClick = {
        saving = true
        val editor = FootballData.prefs(ctx).edit().putBoolean("fallback", fallback)
        choices.forEach { (field, value) -> editor.putString(field.key, value) }
        editor.apply()
        CloudSync.changed(Part.SPORTS)
        scope.launch {
            withContext(Dispatchers.IO) { resetSportsProviderCaches(ctx) }
            saving = false
            notice = "Provider preferences saved"
        }
    }, enabled = !saving) { Text(if (saving) "Saving…" else "Save provider preferences") }
    if (notice.isNotEmpty()) Text(notice)
}

private fun resetSportsProviderCaches(ctx: Context) {
    UfcData.clear()
    Sports.resetSchedules()
    CombatData.resetBoxing(ctx)
}

@Composable
private fun SportsApiDiagnostics() {
    val ctx = LocalContext.current
    Text(SoccersData.allowanceText(ctx))
    Text(UfCalendar.allowanceText(ctx))
    Text(Boxerbook.allowanceText(ctx))
    Text(SportsRequests.report())
    val warning = FootballData.quotaNotice(ctx)
    if (warning.isNotEmpty()) Text(warning)
    FixtureDiagnostics()
}
