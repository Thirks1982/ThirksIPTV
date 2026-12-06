package com.thirks.iptv

import android.content.Context
import com.google.gson.Gson
import java.io.File
import java.net.URL

object Store {
    private val gson = Gson()
    private lateinit var file: File
    private lateinit var atomic: android.util.AtomicFile
    private lateinit var account: android.content.SharedPreferences
    private lateinit var groups: android.content.SharedPreferences
    @Volatile var state = State()
    @Volatile var status = "Idle"
    fun init(ctx: Context) {
        groups = ctx.getSharedPreferences("groups", 0)
        file = File(ctx.filesDir, "state.json")
        atomic = android.util.AtomicFile(file)
        account = ctx.getSharedPreferences("provider_account", 0)
        state = runCatching { gson.fromJson(String(atomic.readFully(), Charsets.UTF_8), State::class.java) ?: State() }.getOrElse { State() }
        val saved = runCatching { gson.fromJson(account.getString("xtream", null), Xtream::class.java) }.getOrNull()
        if (saved != null) state = state.copy(xtream = saved)
        else state.xtream?.let { account.edit().putString("xtream", gson.toJson(it)).commit() }
        Epg.init(ctx); Library.init(ctx)
    }
    @Synchronized fun save() {
        state.xtream?.let { check(account.edit().putString("xtream", gson.toJson(it)).commit()) }
        val bytes = gson.toJson(state).toByteArray(Charsets.UTF_8)
        val out = atomic.startWrite()
        try { out.write(bytes); atomic.finishWrite(out) } catch (e: Exception) { atomic.failWrite(out); throw e }
    }
    fun client() = state.xtream?.takeIf { it.host.isNotBlank() }?.let { XtreamClient(it) }

    fun importPlaylist(url: String) {
        val text = URL(url).openStream().bufferedReader().use { it.readText() }
        state = state.copy(playlistUrl = url, channels = M3u.parse(text)); save()
    }
    /** Pulls live, movies, series and EPG from the Xtream account (run off the main thread). */
    @Synchronized fun syncXtream() {
        val c = client() ?: run { status = "Failed: add Xtream login first"; return }
        val errors = mutableListOf<String>()
        fun fetch(type: String, load: () -> List<Channel>) {
            status = "Fetching $type…"
            try { val items = load(); if (items.isEmpty() && state.channels.any { it.type == type }) error("Empty catalogue"); state = state.copy(channels = state.channels.filter { it.type != type } + items); save() }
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
