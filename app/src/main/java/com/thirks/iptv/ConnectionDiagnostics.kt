package com.thirks.iptv

import com.google.gson.JsonParser
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder

/** Read-only checks. Never include server addresses, credentials, response bodies or exception messages. */
object ConnectionDiagnostics {
    fun safeError(e: Throwable): String = when (e) {
        is java.net.UnknownHostException -> "DNS lookup failed"
        is java.net.SocketTimeoutException -> "Connection/read timed out"
        is javax.net.ssl.SSLException -> "TLS connection failed"
        is java.net.ConnectException -> "Connection failed"
        is java.io.IOException -> "Network or HTTP error"
        is com.google.gson.JsonParseException -> "Invalid JSON response"
        else -> "Unexpected response or local error"
    }
    fun run(entered: Xtream, saved: Xtream?, lastPlayback: String): String {
        val lines = mutableListOf("ThirksIPTV 0.6.7 connection diagnostics")
        fun yes(v: Boolean) = if (v) "Yes" else "No"
        lines += "Username present: ${yes(entered.user.isNotEmpty())}"
        lines += "Password present: ${yes(entered.pass.isNotEmpty())}"
        lines += "Password entirely masking characters: ${yes(entered.pass.isNotEmpty() && entered.pass.all { it in "*\u2022\u25cf" })}"
        lines += "Saved account exists: ${yes(saved != null)}"
        lines += "Entered server matches saved: ${yes(saved?.host?.trimEnd('/') == entered.host.trimEnd('/'))}"
        lines += "Entered username matches saved: ${yes(saved?.user == entered.user)}"
        lines += "Entered password matches saved: ${yes(saved?.pass == entered.pass)}"
        lines += "Last playback: $lastPlayback"
        val base = entered.host.trim().trimEnd('/')
        val uri = runCatching { URI(base) }.getOrNull()
        if (uri == null || uri.scheme !in setOf("http", "https") || uri.host == null || uri.rawQuery != null || uri.rawFragment != null || uri.userInfo != null) {
            lines += "Server URL: invalid; expected HTTP(S) base URL"
            return lines.joinToString("\n")
        }
        lines += "Server URL: valid (${uri.scheme})"
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        val auth = "username=${enc(entered.user)}&password=${enc(entered.pass)}"
        fun probe(label: String, action: String?, agent: String?, account: Boolean = false): Boolean {
            var c: HttpURLConnection? = null
            try {
                val conn = URL("$base/player_api.php?$auth" + (action?.let { "&action=$it" } ?: "")).openConnection() as HttpURLConnection
                c = conn
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 10000; conn.readTimeout = 15000
                if (agent != null) conn.setRequestProperty("User-Agent", agent)
                val code = conn.responseCode
                lines += "$label: HTTP $code"
                if (code in 300..399) {
                    lines += "$label: redirect returned (not followed for safety)"
                    return false
                }
                if (code !in 200..299) return false
                if (account) {
                    val root = conn.inputStream.bufferedReader().use { JsonParser.parseReader(it) }
                    val info = root.takeIf { it.isJsonObject }?.asJsonObject?.get("user_info")?.takeIf { it.isJsonObject }?.asJsonObject
                    fun value(k: String) = info?.get(k)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                    val accepted = value("auth") in setOf("1", "true")
                    lines += "$label authentication accepted: ${yes(accepted)}"
                    val status = value("status").lowercase()
                    lines += "Account status: ${if (status in setOf("active", "expired", "disabled", "banned")) status else "unknown"}"
                    lines += "Active connections: ${value("active_cons").toIntOrNull() ?: "unknown"}"
                    lines += "Maximum connections: ${value("max_connections").toIntOrNull() ?: "unknown"}"
                    return accepted
                }
                // Read only the first non-whitespace byte, not the entire large catalogue.
                val first = conn.inputStream.buffered().use { input -> var b = input.read(); while (b in listOf(9,10,13,32)) b = input.read(); b }
                lines += "$label response starts with JSON array: ${yes(first == 91)}"
                return first == 91
            } catch (e: Exception) { lines += "$label: ${safeError(e)}"; return false }
            finally { c?.disconnect() }
        }
        val accepted = probe("Authentication (catalogue client)", null, "ThirksIPTV/0.2", true)
        if (accepted) {
            probe("Live categories", "get_live_categories", "ThirksIPTV/0.2")
            probe("Live streams", "get_live_streams", "ThirksIPTV/0.2")
            probe("Movie categories", "get_vod_categories", "ThirksIPTV/0.2")
            probe("Movies", "get_vod_streams", "ThirksIPTV/0.2")
            probe("Series categories", "get_series_categories", "ThirksIPTV/0.2")
            probe("Series", "get_series", "ThirksIPTV/0.2")
        } else lines += "Catalogue probes skipped: authentication not confirmed"
        lines += "No stream opened; playback result is from the actual player. No account or cache changes made."
        return lines.joinToString("\n")
    }
}
