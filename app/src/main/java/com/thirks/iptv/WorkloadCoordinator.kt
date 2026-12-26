package com.thirks.iptv

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

internal enum class Mode { Startup, InteractiveBrowsing, ActivePlayback, IdleForeground, Background }
internal enum class Pressure { Normal, Moderate, Low, Critical }

internal fun pressure(level: Int) = when {
    level >= 80 || level in 15..19 -> Pressure.Critical
    level >= 60 || level in 10..14 -> Pressure.Low
    level >= 5 -> Pressure.Moderate
    else -> Pressure.Normal
}

internal data class WorkState(
    val foreground: Boolean = false, val ready: Boolean = false,
    val playing: Boolean = false, val fullscreen: Boolean = false,
    val input: Long = -30000, val constrainedUntil: Long = 0,
    val constraint: Pressure = Pressure.Normal, val running: Int = 0, val next: Long = 0
) {
    fun mode(now: Long) = when {
        !foreground -> Mode.Background
        !ready -> Mode.Startup
        playing -> Mode.ActivePlayback
        now - input < 15000 -> Mode.InteractiveBrowsing
        else -> Mode.IdleForeground
    }

    // Return null for a state change, otherwise the delay before another admission.
    fun waitMs(now: Long, queued: Long, workers: Int): Long? {
        val mode = mode(now)
        if (mode == Mode.Background || mode == Mode.Startup || fullscreen) return null
        val pressure = if (now < constrainedUntil) constraint else Pressure.Normal
        if (pressure == Pressure.Critical) return constrainedUntil - now
        val limit = if (playing || pressure >= Pressure.Low) 1 else minOf(2, workers)
        if (running >= limit) return null
        val settle = minOf(input + 1000, queued + 30000)
        return maxOf(0L, next - now, settle - now)
    }
}

// Admission only. A caller's LaunchedEffect owns cancellation and refresh cadence.
// Playback, protection checks, durable sync, active alerts and jobs never wait here.
internal object WorkloadCoordinator {
    private val state = MutableStateFlow(WorkState())
    private fun now() = SystemClock.elapsedRealtime()
    fun input() = state.update { it.copy(input = now()) }
    fun navigating() = now() - state.value.input < 1000
    fun screen(foreground: Boolean, ready: Boolean, playing: Boolean, full: Boolean) =
        state.update { it.copy(foreground = foreground, ready = ready, playing = playing, fullscreen = full) }
    fun trim(level: Int) = state.update {
        it.copy(constraint = pressure(level), constrainedUntil = now() + 30000)
    }
    fun canPrefetch(): Boolean {
        val time = now()
        val current = state.value
        return current.foreground && current.ready && !current.playing && !current.fullscreen &&
            time >= current.constrainedUntil && time - current.input >= 1000
    }

    suspend fun <T> ordinary(block: suspend () -> T): T {
        val queued = now()
        while (true) {
            val before = state.value
            val time = now()
            val wait = before.waitMs(time, queued, DeviceMemory.budget.workers)
            when {
                wait == null -> state.first { it != before }
                wait > 0 -> withTimeoutOrNull(wait) { state.first { it != before } }
                else -> {
                    val gap = if (before.playing || time < before.constrainedUntil) 1000 else 300
                    if (!state.compareAndSet(before, before.copy(running = before.running + 1, next = time + gap))) continue
                    try { return block() } finally { state.update { it.copy(running = it.running - 1) } }
                }
            }
        }
    }
}
