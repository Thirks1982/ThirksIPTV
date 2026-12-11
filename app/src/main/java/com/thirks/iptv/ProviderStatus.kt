package com.thirks.iptv

import android.content.Context
import com.google.gson.JsonParser
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder

object ProviderStatus {
    private fun request(url: String, read: (HttpURLConnection) -> String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = 5000
            c.readTimeout = 5000
            c.setRequestProperty("User-Agent", "ThirksIPTV/0.2")
            return read(c)
        } finally { c.disconnect() }
    }
    fun check(account: Xtream): String = try {
        val base = account.host.trim().trimEnd('/')
        val u = URI(base)
        require(u.scheme in listOf("http","https") && u.host != null && u.userInfo == null && u.rawQuery == null && u.rawFragment == null)
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        request("$base/player_api.php?username=${enc(account.user)}&password=${enc(account.pass)}") { c ->
            val code = c.responseCode
            if (code !in 200..299) "Provider API: HTTP $code"
            else {
                val info = c.inputStream.bufferedReader().use { JsonParser.parseReader(it) }.asJsonObject.getAsJsonObject("user_info")
                fun value(k: String) = info?.get(k)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                val auth = value("auth")
                val status = value("status").lowercase().takeIf { it in listOf("active","expired","disabled","banned") } ?: "unknown"
                val active = value("active_cons").toIntOrNull()
                val max = value("max_connections").toIntOrNull()
                val expiry = value("exp_date").toLongOrNull()?.takeIf { it in 1..253402300799L }?.let { java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it * 1000)) } ?: "Unknown"
                val hint = when {
                    auth in listOf("0","false") -> "Authentication rejected"
                    status in listOf("expired","disabled","banned") -> "Account $status"
                    active != null && max != null && max > 0 && active >= max -> "Reported connection limit reached (may include this stream)"
                    else -> "Connection limit not confirmed"
                }
                "Account: $status | Auth: ${if (auth in listOf("1","true")) "accepted" else if (auth in listOf("0","false")) "rejected" else "unknown"}\nConnections: ${active ?: "?"} / ${max ?: "?"}\nExpiry: $expiry\n$hint"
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
