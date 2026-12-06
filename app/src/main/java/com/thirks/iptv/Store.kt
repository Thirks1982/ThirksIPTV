package com.thirks.iptv

import android.content.Context
import com.google.gson.Gson
import java.io.File
import java.net.URL

object Store {
    private val gson = Gson()
    private lateinit var file: File
    private lateinit var groups: android.content.SharedPreferences
    @Volatile var state = State()
    @Volatile var status = "Idle"
    fun init(ctx: Context) {
        groups = ctx.getSharedPreferences("groups", 0)
        file = File(ctx.filesDir, "state.json")
        if (file.exists()) state = runCatching { gson.fromJson(file.readText(), State::class.java) }.getOrDefault(State())
        Epg.init(ctx); Library.init(ctx)
    }
    @Synchronized fun save() = file.writeText(gson.toJson(state))
    fun client() = state.xtream?.takeIf { it.host.isNotBlank() }?.let { XtreamClient(it) }

    fun importPlaylist(url: String) {
        val text = URL(url).openStream().bufferedReader().use { it.readText() }
        state = state.copy(playlistUrl = url, channels = M3u.parse(text)); save()
    }
    /** Pulls live, movies, series and EPG from the Xtream account (run off the main thread). */
    fun syncXtream() {
        val c = client() ?: run { status = "Failed: add Xtream login first"; return }
        val errors = mutableListOf<String>()
        fun fetch(type: String, load: () -> List<Channel>) {
            status = "Fetching $type…"
            try { val items = load(); state = state.copy(channels = state.channels.filter { it.type != type } + items); save() }
            catch (e: Exception) { errors.add(type) }
        }
        fetch("live", c::live); fetch("movie", c::movies); fetch("series", c::series)
        runCatching { Epg.load(c, state.channels.filter { it.type == "live" }) }.onFailure { errors.add("guide") }
        status = listOf("live", "movie", "series").joinToString(", ") { t -> "$t: ${state.channels.count { it.type == t }}" } + if (errors.isEmpty()) "" else "; failed: ${errors.joinToString()} (previous data retained)"
    }
    fun refreshEpg() {
        val c=client() ?: run { status="Connect an Xtream account first"; return }
        Epg.load(c,state.channels.filter{it.type=="live"});status=Epg.status
    }
    private fun key(type: String): String {
        val source = state.xtream?.let { it.host.trim().trimEnd('/') + "|" + it.user } ?: state.playlistUrl
        return java.security.MessageDigest.getInstance("SHA-256").digest(source.toByteArray()).joinToString("") { "%02x".format(it) } + ":" + type
    }
    fun groupOrder(type: String): List<String> = groups.getString(key(type) + ":order", "").orEmpty().split('\u0001').filter { it.isNotEmpty() }
    fun setGroupOrder(type: String, order: List<String>) { groups.edit().putString(key(type) + ":order", order.joinToString("\u0001")).apply() }
    /** Groups in your saved order, otherwise alphabetical. */
    fun allGroups(type: String): List<String> {
        val idx = groupOrder(type).withIndex().associate { it.value to it.index }
        return state.channels.filter { it.type == type }.map { it.group }.distinct().sortedWith(compareBy<String> { idx[it] ?: Int.MAX_VALUE }.thenBy { it })
    }
    fun hidden(type: String): Set<String> = groups.getStringSet(key(type), emptySet()).orEmpty().toSet()
    fun setHidden(type: String, value: Set<String>) { groups.edit().putStringSet(key(type), value).apply() }
    fun visible(type: String): List<Channel> {
        val hid = hidden(type)
        val all = state.channels.filter { it.type == type && it.group !in hid }.let { l ->
            val saved = groupOrder(type)
            if (saved.isEmpty()) l else { val idx = saved.withIndex().associate { it.value to it.index }; l.sortedBy { idx[it.group] ?: Int.MAX_VALUE } } }
        return if (type == "live") Filter.apply(all, state.profiles.find { it.name == state.active }) else all
    }
}
