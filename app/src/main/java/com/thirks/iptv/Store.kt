package com.thirks.iptv

import android.content.Context
import com.google.gson.Gson
import java.io.File
import java.net.URL

object Store {
    private val gson = Gson()
    private lateinit var file: File
    @Volatile var state = State()
    @Volatile var status = "Idle"
    fun init(ctx: Context) {
        file = File(ctx.filesDir, "state.json")
        if (file.exists()) state = runCatching { gson.fromJson(file.readText(), State::class.java) }.getOrDefault(State())
        Epg.init(ctx)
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
        try {
            status = "Fetching live channels…"; val live = c.live()
            status = "Fetching movies…"; val movies = c.movies()
            status = "Fetching series…"; val series = c.series()
            state = state.copy(channels = live + movies + series); save()
            status = "Fetching guide…"
            runCatching { Epg.load(c, live.map { it.tvgId }.filter { it.isNotEmpty() }.toSet()) }
                .onFailure { status = "Synced, but guide failed: ${it.message}"; return }
            status = "Done: ${live.size} live, ${movies.size} movies, ${series.size} series"
        } catch (e: Exception) { status = "Failed: ${e.message}" }
    }
    fun visible(type: String): List<Channel> =
        Filter.apply(state.channels.filter { it.type == type }, state.profiles.find { it.name == state.active })
}
