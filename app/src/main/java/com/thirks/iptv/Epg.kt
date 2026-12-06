package com.thirks.iptv

import android.content.Context
import android.util.Xml
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

object Epg {
    private val gson = Gson()
    private lateinit var file: File
    @Volatile private var data: Map<String, List<Prog>> = emptyMap()
    fun init(ctx: Context) {
        file = File(ctx.filesDir, "epg.json")
        if (file.exists()) runCatching {
            data = gson.fromJson(file.readText(), object : TypeToken<Map<String, List<Prog>>>() {}.type) }
    }
    fun forChannel(id: String): List<Prog> = data[id].orEmpty()
    fun now(id: String, t: Long = System.currentTimeMillis()) = forChannel(id).firstOrNull { it.start <= t && t < it.stop }
    fun next(id: String, t: Long = System.currentTimeMillis()) = forChannel(id).firstOrNull { it.start > t }

    /** Streams the XMLTV file, keeping only wanted channels, from 3 days ago to 2 days ahead. */
    fun load(c: XtreamClient, wanted: Set<String>) {
        val fmt = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)
        fun t(s: String?) = runCatching { fmt.parse(s!!)!!.time }.getOrDefault(0L)
        val from = System.currentTimeMillis() - 3 * 86400000L; val to = System.currentTimeMillis() + 2 * 86400000L
        val out = HashMap<String, MutableList<Prog>>()
        c.epgStream().use { ins ->
            val p = Xml.newPullParser(); p.setInput(ins, null)
            var ev = p.eventType; var tag = ""; var ch = ""; var st = 0L; var en = 0L; var title = ""; var desc = ""
            while (ev != XmlPullParser.END_DOCUMENT) {
                when (ev) {
                    XmlPullParser.START_TAG -> { tag = p.name
                        if (tag == "programme") { ch = p.getAttributeValue(null, "channel") ?: ""
                            st = t(p.getAttributeValue(null, "start")); en = t(p.getAttributeValue(null, "stop")); title = ""; desc = "" } }
                    XmlPullParser.TEXT -> if (tag == "title") title += p.text else if (tag == "desc") desc += p.text
                    XmlPullParser.END_TAG -> { if (p.name == "programme" && ch in wanted && en > from && st < to)
                        out.getOrPut(ch) { ArrayList() }.add(Prog(st, en, title.trim(), desc.trim().take(240))); tag = "" }
                }
                ev = p.next()
            }
        }
        data = out.mapValues { e -> e.value.sortedBy { it.start } }
        file.writeText(gson.toJson(data))
    }
}
