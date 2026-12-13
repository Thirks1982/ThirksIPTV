package com.thirks.iptv

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson

data class WatchProgress(val item: Channel, val pos: Long, val dur: Long, val ts: Long, val hidden: Boolean = false) {
    fun showOnHome() = !hidden && (dur <= 0 || dur - pos >= 600_000L)
}

fun fmtTime(ms: Long): String {
    val s = ms / 1000; val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

/** Recently watched, watchlist and resume positions, kept on the device. */
object Library {
    private lateinit var p: SharedPreferences
    private val gson = Gson()
    fun init(ctx: Context) { p = ctx.getSharedPreferences("library", 0) }
    fun id(c: Channel) = if (c.type == "stremio") "stremio:${c.group}:${c.streamId}" else if (c.type == "series") "series:" + c.seriesId else c.type + ":" + c.streamId.ifBlank { c.name }
    private fun read(k: String): List<Channel> = runCatching { gson.fromJson(p.getString(k, "[]"), Array<Channel>::class.java).toList() }.getOrDefault(emptyList())
    fun recent(): List<Channel> = if (::p.isInitialized) read("recent") else emptyList()
    val progressRevision = androidx.compose.runtime.mutableIntStateOf(0)
    fun hideFromContinue(c: Channel, hidden: Boolean = true) {
        val rows = progress()
        if (rows.none { id(it.item) == id(c) && it.hidden != hidden }) return
        val updated = rows.map { if (id(it.item) == id(c)) it.copy(hidden = hidden) else it }
        p.edit().putString("progress", gson.toJson(updated)).apply()
        progressRevision.intValue++
    }
    fun addRecent(c: Channel) {
        if (!::p.isInitialized || c.url.isBlank()) return
        if (c.type != "live") hideFromContinue(c, false)
        p.edit().putString("recent", gson.toJson((listOf(c) + read("recent").filter { id(it) != id(c) }).take(20))).apply()
    }
    fun watch(): List<Channel> = if (::p.isInitialized) read("watch") else emptyList()
    fun inWatch(w: List<Channel>, c: Channel) = w.any { id(it) == id(c) }
    fun toggleWatch(c: Channel) {
        val l = watch()
        p.edit().putString("watch", gson.toJson(if (inWatch(l, c)) l.filter { id(it) != id(c) } else listOf(c) + l)).apply()
    }

    /** Items you stopped part-way through, newest first. */
    fun progress(): List<WatchProgress> = if (::p.isInitialized)
        runCatching { gson.fromJson(p.getString("progress", "[]"), Array<WatchProgress>::class.java).filterNotNull() }.getOrDefault(emptyList()) else emptyList()
    /** Remembers where you got to. Under 30 seconds or fully played counts as not started or finished, so it is cleared. */
    fun savePos(c: Channel, pos: Long, dur: Long) {
        if (!::p.isInitialized || c.type == "live" || c.url.isBlank() || dur <= 0) return
        val rows = progress()
        val hidden = rows.any { id(it.item) == id(c) && it.hidden }
        val rest = rows.filter { id(it.item) != id(c) }
        val done = pos >= dur
        val list = if (pos < 30_000 || done) rest else listOf(WatchProgress(c, pos, dur, System.currentTimeMillis(), hidden)) + rest
        if (rows.filter { it.showOnHome() }.map { id(it.item) } != list.filter { it.showOnHome() }.map { id(it.item) }) progressRevision.intValue++
        p.edit().putString("progress", gson.toJson(list.sortedByDescending { it.ts }.take(30))).apply()
    }
    fun resumeFrom(c: Channel): Long = progress().firstOrNull { id(it.item) == id(c) }?.pos ?: 0L
}
