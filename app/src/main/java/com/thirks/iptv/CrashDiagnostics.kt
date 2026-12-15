package com.thirks.iptv

import android.content.Context
import android.content.SharedPreferences

/** Local-only report: no exception messages, URLs, account values or arbitrary thread names. */
object CrashDiagnostics {
    private var prefs: SharedPreferences? = null
    @Volatile var mediaStage="Idle"
    @Volatile var indexStage="Idle"
    private var installed = false
    private var environment = ""
    @Synchronized fun install(context: Context) {
        prefs = context.applicationContext.getSharedPreferences("safe_crash_diagnostics", Context.MODE_PRIVATE)
        environment = "Version: " + runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() + "\nDevice: " + android.os.Build.MODEL + " | Android " + android.os.Build.VERSION.RELEASE
        if (installed) return
        val previous = Thread.getDefaultUncaughtExceptionHandler() ?: return
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try { record("Uncaught exception", error) } finally { previous.uncaughtException(thread, error) }
        }
        installed = true
    }
    @Synchronized fun record(stage: String, error: Throwable) {
        try {
            val report = buildString {
                appendLine(java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", java.util.Locale.UK).format(java.util.Date()))
                appendLine(environment)
                appendLine(stage)
                appendLine("Media $mediaStage · Catalogue $indexStage")
                val runtime=Runtime.getRuntime()
                appendLine("Heap MiB ${(runtime.totalMemory()-runtime.freeMemory())/1048576} of ${runtime.maxMemory()/1048576}")
                appendLine(error.javaClass.name)
                error.stackTrace.take(20).forEach { frame ->
                    appendLine("${frame.className}.${frame.methodName}:${frame.lineNumber}")
                }
                error.cause?.let { appendLine("Cause: ${it.javaClass.name}"); it.stackTrace.take(10).forEach { frame -> appendLine("${frame.className}.${frame.methodName}:${frame.lineNumber}") } }
            }
            val history = (listOf(report) + read().split("\n---\n").filter { it.isNotBlank() }).take(10)
            prefs?.edit()?.putString("last", history.joinToString("\n---\n"))?.commit()
        } catch (_: Exception) { /* Never replace the original failure. */ }
    }
    fun read(): String = prefs?.getString("last", "").orEmpty()
}
