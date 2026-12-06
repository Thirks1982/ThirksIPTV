package com.thirks.iptv

object M3u {
    private val attr = Regex("""([\w-]+)="([^"]*)"""")
    fun parse(text: String): List<Channel> {
        val out = ArrayList<Channel>(); var meta: Map<String, String> = emptyMap(); var name = ""
        for (raw in text.lineSequence()) {
            val l = raw.trim()
            if (l.startsWith("#EXTINF")) {
                meta = attr.findAll(l).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                name = l.substringAfterLast(",").trim()
            } else if (l.isNotEmpty() && !l.startsWith("#") && name.isNotEmpty()) {
                out += Channel(name, l, meta["group-title"] ?: "", meta["tvg-logo"] ?: "",
                    meta["tvg-id"] ?: "", meta["tvg-country"] ?: "")
                name = ""; meta = emptyMap()
            }
        }
        return out
    }
}
