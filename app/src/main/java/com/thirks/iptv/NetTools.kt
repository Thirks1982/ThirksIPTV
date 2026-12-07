package com.thirks.iptv

import com.google.gson.JsonParser
import java.net.HttpURLConnection
import java.net.URL

/** Connection checks for the Settings screen. Nothing here sends your credentials anywhere. */
object NetTools {
    private fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 8000; readTimeout = 12000; setRequestProperty("User-Agent", "ThirksIPTV") }

    private fun why(e: Exception) = e.javaClass.simpleName + (e.message?.let { ": " + it.take(70) } ?: "")
    private fun text(url: String) = open(url).inputStream.bufferedReader().use { it.readText() }

    /** Public IP, place and network operator. A VPN shows the VPN's address and operator instead of your ISP. Tries three services. */
    fun ipInfo(): String {
        val errors = mutableListOf<String>()
        try {
            val j = JsonParser.parseString(text("https://ipinfo.io/json")).asJsonObject
            fun s(k: String) = j.get(k)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
            return "IP address: ${s("ip")}\nLocation: ${listOf(s("city"), s("region"), s("country")).filter { it.isNotBlank() }.joinToString(", ")}\nNetwork: ${s("org")}\n" +
                "If the network is your home ISP, you are not on a VPN."
        } catch (e: Exception) { errors += "ipinfo.io: " + why(e) }
        try {
            val m = text("https://www.cloudflare.com/cdn-cgi/trace").lineSequence().mapNotNull { l -> l.split("=", limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
            if (m["ip"].isNullOrBlank()) error("no address")
            return "IP address: ${m["ip"]}\nCountry: ${m["loc"].orEmpty()}\n(Checked with Cloudflare, which does not show the network operator.)"
        } catch (e: Exception) { errors += "cloudflare: " + why(e) }
        try {
            val ip = JsonParser.parseString(text("https://api.ipify.org?format=json")).asJsonObject.get("ip").asString
            return "IP address: $ip\n(Checked with ipify, which shows the address only.)"
        } catch (e: Exception) { errors += "ipify: " + why(e) }
        return "Could not check your IP address. Is the device online?\n" + errors.joinToString("\n")
    }

    /** Downloads up to 30 MB for at most 10 seconds from Cloudflare's public speed endpoint. */
    fun speedTest(): String = try {
        val t0 = System.nanoTime(); open("https://speed.cloudflare.com/__down?bytes=1000").inputStream.use { it.readBytes() }
        val latency = (System.nanoTime() - t0) / 1_000_000
        val start = System.nanoTime(); var total = 0L; val buf = ByteArray(64 * 1024)
        open("https://speed.cloudflare.com/__down?bytes=30000000").inputStream.use { ins ->
            while (true) { val n = ins.read(buf); if (n < 0) break; total += n; if (System.nanoTime() - start > 10_000_000_000L) break }
        }
        val mbps = total * 8 / 1e6 / ((System.nanoTime() - start) / 1e9)
        val provider = Store.state.xtream?.host?.takeIf { it.isNotBlank() }?.let { h ->
            runCatching { val t = System.nanoTime(); open(h).apply { requestMethod = "HEAD" }.responseCode; "\nProvider server response: ${(System.nanoTime() - t) / 1_000_000} ms" }.getOrDefault("\nProvider server: no response") }.orEmpty()
        "Download: %.1f Mbps\nLatency: %d ms%s\n%s".format(mbps, latency, provider, when {
            mbps < 5 -> "Too slow for reliable HD. Expect buffering."
            mbps < 10 -> "Fine for SD and some HD."
            mbps < 25 -> "Good for HD and Full HD."
            else -> "Plenty for 4K."
        } + "\nIf streams buffer on Fire TV, try Ethernet or 5 GHz Wi-Fi.")
    } catch (e: Exception) { "Speed test failed (${e.javaClass.simpleName}). Check your connection." }
}
