package com.thirks.iptv

import android.content.Context
import android.net.Network
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder

object ProviderStatus {
    private fun request(url: String, network: Network? = null, read: (HttpURLConnection) -> String): String {
        val target = URL(url)
        val c = (network?.openConnection(target) ?: target.openConnection()) as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = 5000
            c.readTimeout = 5000
            c.setRequestProperty("User-Agent", "ThirksIPTV/0.2")
            return read(c)
        } finally { c.disconnect() }
    }
    fun check(account: Xtream, network: Network? = null): String = try {
        val base = account.host.trim().trimEnd('/')
        val u = URI(base)
        require(u.scheme in listOf("http","https") && u.host != null && u.userInfo == null && u.rawQuery == null && u.rawFragment == null)
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        request("$base/player_api.php?username=${enc(account.user)}&password=${enc(account.pass)}", network) { c ->
            c.useCaches = false
            val code = c.responseCode
            if (code !in 200..299) {
                val outcome = if (code == 401 || code == 403) "The provider denied the account check" else "The account check failed"
                "$outcome (HTTP $code). Account status and active connections are unavailable."
            }
            else {
                val info = c.inputStream.bufferedReader().use { JsonParser.parseReader(it) }.asJsonObject.getAsJsonObject("user_info")
                fun value(k: String) = info?.get(k)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                val auth = value("auth")
                val status = value("status").lowercase().takeIf { it in listOf("active","expired","disabled","banned") } ?: "unknown"
                val active = value("active_cons").toIntOrNull()?.takeIf { it >= 0 }
                val max = value("max_connections").toIntOrNull()?.takeIf { it > 0 }
                val expiry = value("exp_date").toLongOrNull()?.takeIf { it in 1..253402300799L }?.let { java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it * 1000)) } ?: "Unknown"
                val login = when (auth) {
                    "1", "true" -> "accepted"
                    "0", "false" -> "rejected"
                    else -> "unknown"
                }
                val summary = "Account: $status · Login: $login\nExpiry: $expiry"
                val connections = if (login == "rejected") "Active connections: unavailable" else
                    "Active connections: ${active ?: "unknown"}\nConnection limit: ${max ?: "unknown"}"
                val limitReached = login != "rejected" && active != null && max != null && active >= max
                "$summary\n$connections" + if (limitReached) "\nThe provider reports that the connection limit has been reached." else ""
            }
        }
    } catch (e: Exception) { ConnectionDiagnostics.safeError(e) }
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("provider_history", Context.MODE_PRIVATE)
    fun history(ctx: Context) = prefs(ctx).getString("log", "").orEmpty()
    @Synchronized fun clear(ctx: Context) { prefs(ctx).edit().remove("log").apply() }
    fun vpn(ctx: Context): String = try {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        if (caps == null) "Unknown" else if (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) "On" else "Not detected"
    } catch (_: Exception) { "Unknown" }
    fun record(ctx: Context, account: Xtream, outcome: String): String {
        val vpnState = vpn(ctx)
        val status = check(account)
        val ip = try { request("https://api.ipify.org") { c ->
            if (c.responseCode == 200) c.inputStream.bufferedReader().use { it.readLine().orEmpty().take(64) }.takeIf { it.matches(Regex("[0-9a-fA-F:.]+")) } ?: "Unknown" else "Unknown"
        } } catch (e: Exception) { "Unknown" }
        val entry = "${java.text.DateFormat.getDateTimeInstance().format(java.util.Date())} | $outcome | VPN: $vpnState | Public IP: $ip\n$status"
        synchronized(this) {
            val old = history(ctx).split("\n\n").filter { it.isNotBlank() }
            prefs(ctx).edit().putString("log", (listOf(entry) + old).take(50).joinToString("\n\n")).apply()
        }
        return status
    }
}

@Composable
internal fun CheckProviderConnections(account: Xtream, requiresVpn: Boolean) {
    var open by remember(account) { mutableStateOf(false) }
    TvCommand(onClick = { open = true }) { Text("Check connections") }
    if (open) {
        var report by remember { mutableStateOf("Checking the saved account…") }
        LaunchedEffect(account, requiresVpn) {
            val network = if (requiresVpn) VpnGuard.verifiedNetwork() else null
            report = if (requiresVpn && network == null) {
                "Connect to a verified VPN, then run the account check again."
            } else {
                withContext(Dispatchers.IO) { ProviderStatus.check(account, network) }
            }
        }
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("Account connections") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(report)
                    Text("The provider reports a total for the whole account. It may include other devices and sessions the provider still counts.")
                }
            },
            confirmButton = { TvCommand(onClick = { open = false }) { Text("Close") } }
        )
    }
}
