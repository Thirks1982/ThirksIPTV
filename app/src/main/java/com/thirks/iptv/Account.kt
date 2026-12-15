package com.thirks.iptv

import com.google.gson.JsonParser
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Xtream account details (status, expiry, connections). Nothing here includes credentials. */
object Account {
    fun fetch(x: Xtream,timeout:Int?=null): Map<String, String> {
        val u = "${x.host.trim().trimEnd('/')}/player_api.php?username=${URLEncoder.encode(x.user, "UTF-8")}&password=${URLEncoder.encode(x.pass, "UTF-8")}"
        val c = URL(u).openConnection() as HttpURLConnection; c.connectTimeout = timeout ?: 10000; c.readTimeout = timeout ?: 15000
        val info = try {
            c.inputStream.bufferedReader().use { JsonParser.parseString(it.readText()) }.asJsonObject.getAsJsonObject("user_info") ?: error("No account info")
        } finally { c.disconnect() }
        fun s(k: String) = info.get(k)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val out = LinkedHashMap<String, String>()
        out["Status"] = s("status").ifBlank { "Unknown" }
        val exp = s("exp_date").toLongOrNull()
        out["Expires"] = if (exp == null || exp == 0L) "Never / unlimited" else {
            val ms = exp * 1000; val days = (ms - System.currentTimeMillis()) / 86400000L
            SimpleDateFormat("d MMM yyyy", Locale.UK).format(Date(ms)) + if (ms > System.currentTimeMillis()) " · $days days left" else " · expired" }
        val max = s("max_connections")
        if (max.toIntOrNull()!=null && s("active_cons").toIntOrNull()!=null) out["Connections"] = "${s("active_cons").ifBlank { "0" }} of $max in use"
        if (s("is_trial") == "1") out["Trial"] = "Yes"
        return out
    }
}
