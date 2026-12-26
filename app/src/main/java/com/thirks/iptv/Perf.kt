package com.thirks.iptv

import android.os.SystemClock
import android.os.Trace
import android.util.Log

/** Only fixed metric names and numbers leave the process. Enabled for an explicit ADB run. */
internal object Perf {
    private const val TAG = "ThirksPerf"
    val enabled get() = Log.isLoggable(TAG, Log.DEBUG)
    fun input(event: android.view.KeyEvent) {
        if (event.action != android.view.KeyEvent.ACTION_DOWN || !enabled) return
        val sent = event.eventTime
        android.view.Choreographer.getInstance().postFrameCallback {
            mark("input_frame_ms", SystemClock.uptimeMillis() - sent)
        }
    }
    fun mark(metric: String, value: Long = 1) {
        if (!enabled) return
        Trace.beginSection("Thirks.$metric")
        try { Log.d(TAG, "$metric=$value") } finally { Trace.endSection() }
    }
    private var playStart = 0L
    private var framed = false
    fun playing() {
        if (!enabled) return
        playStart = SystemClock.elapsedRealtime()
        framed = false
    }
    fun frame() {
        if (!enabled || framed || playStart == 0L) return
        framed = true
        mark("play_frame_ms", SystemClock.elapsedRealtime() - playStart)
    }
    fun buffering() { if (framed) mark("rebuffer") }
}
