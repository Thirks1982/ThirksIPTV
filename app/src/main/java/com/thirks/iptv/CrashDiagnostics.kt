package com.thirks.iptv

import android.content.Context
import android.content.SharedPreferences

/** Do not store arbitrary network/library messages. ART verifier errors refer to
 * packaged classes and bytecode. Redact sensitive values even on this path. */
internal fun diagnosticMessage(error:Throwable):String {
    val text=error.message?.take(16384) ?: return ""
    if(error !is VerifyError && error !is LinkageError && error !is OutOfMemoryError)
        return "[message withheld]"
    if(Regex("""(?i)private[ _-]?key|bearer\s|password|username|api[_-]?key|token|authorization|secret|cookie|[a-z0-9+/]{42,}=""").containsMatchIn(text))
        return "[sensitive message withheld]"
    return text.replace(Regex("""(?i)\b[a-z][a-z0-9+.-]*://\S+|\b(?:\d{1,3}\.){3}\d{1,3}\b|\b[a-fA-F0-9:]*:[a-fA-F0-9:]+:\w+"""),"[redacted]")
        .replace(Regex("""/data/app/[^\s)]*"""),"[installed app]")
}

object CrashDiagnostics {
    private var prefs: SharedPreferences? = null
    @Volatile var mediaStage="Idle"
    @Volatile var indexStage="Idle"
    @Volatile var screen="Startup"
    @Volatile var playback="Idle"
    @Volatile var probing=false
    private val events=java.util.ArrayDeque<String>()
    private var installed = false
    private var environment = ""
    @Synchronized internal fun event(label:String) {
        if(events.size>=16) events.removeFirst()
        events.addLast("${android.os.SystemClock.elapsedRealtime()/1000}s $label")
        DeviceMemory.sample()
    }
    @Synchronized fun install(context: Context) {
        prefs = context.applicationContext.getSharedPreferences("safe_crash_diagnostics", Context.MODE_PRIVATE)
        val info=runCatching { context.packageManager.getPackageInfo(context.packageName,0) }.getOrNull()
        environment = "Version ${info?.versionName} · build ${info?.versionCode}\nDevice ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE} · API ${android.os.Build.VERSION.SDK_INT}"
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
                appendLine("$stage · $screen")
                appendLine("Playback $playback · $mediaStage · Probe $probing · Catalogue $indexStage")
                appendLine(DeviceMemory.describe())
                appendLine(events.joinToString(" → "))
                var problem:Throwable?=error
                for(depth in 0..4) {
                    val cause=problem ?: break
                    if(depth>0) append("Cause · ")
                    appendLine(cause.javaClass.name)
                    appendLine(diagnosticMessage(cause))
                    cause.stackTrace.take(if(depth==0) 24 else 10).forEach { frame ->
                        appendLine("${frame.className}.${frame.methodName}:${frame.lineNumber}")
                    }
                    problem=cause.cause
                }
            }.take(32768)
            val history = (listOf(report) + read().split("\n---\n").filter { it.isNotBlank() }).take(6)
            val editor = prefs?.edit()
            if (stage == "Uncaught exception") editor?.putLong("fatal", Terminations.launched)
            editor?.putString("last", history.joinToString("\n---\n").take(65536))?.commit()
        } catch (_: Throwable) { /* Never replace the original failure. */ }
    }
    fun read(): String = prefs?.getString("last", "").orEmpty()
}
