package com.thirks.iptv

import android.content.Context
import android.content.SharedPreferences

/** Local-only report: no exception messages, URLs, account values or arbitrary thread names. */
object CrashDiagnostics {
    private var prefs: SharedPreferences? = null
    private var installed = false
    @Synchronized fun install(context: Context) {
        prefs = context.applicationContext.getSharedPreferences("safe_crash_diagnostics", Context.MODE_PRIVATE)
        if (installed) return
        val previous = Thread.getDefaultUncaughtExceptionHandler() ?: return
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try { record("Uncaught exception", error) } finally { previous.uncaughtException(thread, error) }
        }
        installed = true
    }
    fun record(stage: String, error: Throwable) {
        try {
            val report = buildString {
                appendLine(stage)
                appendLine(error.javaClass.name)
                error.stackTrace.take(20).forEach { frame ->
                    appendLine("${frame.className}.${frame.methodName}:${frame.lineNumber}")
                }
                error.cause?.let { appendLine("Cause: ${it.javaClass.name}"); it.stackTrace.take(10).forEach { frame -> appendLine("${frame.className}.${frame.methodName}:${frame.lineNumber}") } }
            }
            prefs?.edit()?.putString("last", report)?.commit()
        } catch (_: Exception) { /* Never replace the original failure. */ }
    }
    fun read(): String = prefs?.getString("last", "").orEmpty()
}
