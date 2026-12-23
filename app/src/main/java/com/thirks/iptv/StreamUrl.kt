package com.thirks.iptv

import java.net.URI
import java.net.URLEncoder

/** Resolve only recognised Xtream media paths; leave M3U, add-ons and catch-up untouched. */
object StreamUrl {
    internal fun segment(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    fun build(account: Xtream, kind: String, id: String, extension: String): String {
        require(kind in setOf("live", "movie", "series"))
        require(id.matches(Regex("[0-9]+")) && extension.matches(Regex("[A-Za-z0-9]+")))
        val base = account.host.trim().trimEnd('/')
        val uri = URI(base)
        require(uri.scheme in setOf("http", "https") && uri.host != null && uri.rawQuery == null && uri.rawFragment == null && uri.userInfo == null)
        return "$base/$kind/${segment(account.user)}/${segment(account.pass)}/$id.$extension"
    }
    internal fun matchesAccount(url: String, account: Xtream): Boolean {
        val base = account.host.trim().trimEnd('/')
        val credentials = "${segment(account.user)}/${segment(account.pass)}"
        return listOf("live", "movie", "series", "timeshift").any { url.startsWith("$base/$it/$credentials/") } ||
            url.startsWith("$base/timeshift/${account.user}/${account.pass}/")
    }

    fun canChangeFormat(channel:Channel?, account:Xtream?):Boolean {
        if(channel?.type!="live" || account==null || channel.streamId.isBlank()) return false
        return runCatching { resolve(channel,account,"m3u8") != resolve(channel,account,"ts") }.getOrDefault(false)
    }
    fun resolve(channel: Channel, account: Xtream?, liveFormat: String = "auto"): String {
        if (account == null || channel.streamId.isBlank()) return channel.url
        val kind = when (channel.type) { "live" -> "live"; "movie" -> "movie"; "episode" -> "series"; else -> return channel.url }
        val base = account.host.trim().trimEnd('/')
        val prefix = "$base/$kind/"
        // Never send current credentials to another host or reinterpret a catch-up URL.
        if (!channel.url.startsWith(prefix)) return channel.url
        val tail = channel.url.substringAfterLast('/')
        val extension = tail.substringAfterLast('.', "")
        require(tail.substringBeforeLast('.') == channel.streamId) { "Stream ID mismatch" }
        return build(account, kind, channel.streamId, if (kind == "live" && liveFormat in setOf("ts", "m3u8")) liveFormat else extension)
    }
}
