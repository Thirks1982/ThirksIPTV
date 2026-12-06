package com.thirks.iptv

object Filter {
    private fun value(c: Channel, f: String) = when (f) {
        "group" -> c.group; "country" -> c.country; "id" -> c.tvgId; "type" -> c.type; else -> c.name }
    /** Include rules: must match one. Exclude rules: any match removes. Applies to live, movies and series. */
    fun apply(all: List<Channel>, p: Profile?): List<Channel> {
        if (p == null) return all
        fun rx(r: Rule) = r to runCatching { Regex(r.pattern) }.getOrNull()
        val inc = p.rules.filter { it.mode == "include" }.map(::rx)
        val exc = p.rules.filter { it.mode == "exclude" }.map(::rx)
        return all.filter { c ->
            (inc.isEmpty() || inc.any { (r, x) -> x?.containsMatchIn(value(c, r.field)) == true }) &&
            exc.none { (r, x) -> x?.containsMatchIn(value(c, r.field)) == true }
        }
    }
}
