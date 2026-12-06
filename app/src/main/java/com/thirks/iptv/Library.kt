package com.thirks.iptv

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson

/** Recently watched and watchlist, kept on the device. */
object Library {
    private lateinit var p: SharedPreferences
    private val gson = Gson()
    fun init(ctx: Context) { p = ctx.getSharedPreferences("library", 0) }
    fun id(c: Channel) = if (c.type == "series") "series:" + c.seriesId else c.type + ":" + c.streamId.ifBlank { c.name }
    private fun read(k: String): List<Channel> = runCatching { gson.fromJson(p.getString(k, "[]"), Array<Channel>::class.java).toList() }.getOrDefault(emptyList())
    fun recent(): List<Channel> = if (::p.isInitialized) read("recent") else emptyList()
    fun addRecent(c: Channel) {
        if (!::p.isInitialized || c.url.isBlank()) return
        p.edit().putString("recent", gson.toJson((listOf(c) + read("recent").filter { id(it) != id(c) }).take(20))).apply()
    }
    fun watch(): List<Channel> = if (::p.isInitialized) read("watch") else emptyList()
    fun inWatch(w: List<Channel>, c: Channel) = w.any { id(it) == id(c) }
    fun toggleWatch(c: Channel) {
        val l = watch()
        p.edit().putString("watch", gson.toJson(if (inWatch(l, c)) l.filter { id(it) != id(c) } else listOf(c) + l)).apply()
    }
}
