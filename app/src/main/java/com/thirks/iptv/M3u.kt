package com.thirks.iptv

object M3u {
    // Match a complete attribute before considering commas inside its quoted value.
    private val field = Regex("""([\w-]+)\s*=\s*(?:"((?:\\.|[^"\\]++)*)"|'((?:\\.|[^'\\]++)*)'|([^\s,]+))|,""")
    private val escape = Regex("""\\(["'\\])""")

    fun parse(text: String): List<Channel> {
        val out = ArrayList<Channel>()
        val meta = mutableMapOf<String, String>()
        var name = ""
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("#EXTINF")) {
                meta.clear()
                name = ""
                for (match in field.findAll(line)) {
                    if (match.value == ",") {
                        name = line.substring(match.range.last + 1).trim()
                        break
                    }
                    val (key, double, single, plain) = match.destructured
                    meta[key.lowercase()] = escape.replace(double + single + plain) { it.groupValues[1] }
                }
            } else if (line.isNotEmpty() && !line.startsWith("#") && name.isNotEmpty()) {
                out += Channel(name, line, meta["group-title"] ?: "", meta["tvg-logo"] ?: "",
                    meta["tvg-id"] ?: "", meta["tvg-country"] ?: "")
                name = ""
            }
        }
        return out
    }
}
