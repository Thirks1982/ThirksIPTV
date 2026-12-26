package com.thirks.iptv

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Process
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel as Signal
import kotlinx.coroutines.flow.MutableStateFlow

internal enum class Refresh { Catalogue, Trending, Artwork, Sports, Guide, YouTube, Releases, Dropbox }
internal enum class Stage { Created, Library, FirstFrame, Catalogue, Settled }
internal enum class Life { Created, Started, Resumed, Paused, Stopped, Finished }

internal fun safeScreen(name: String) = when (name) {
    "Startup", "Recovery", "Home", "Live TV", "Sports Centre", "Movies", "Series", "Catch-up",
    "Title details", "Player", "Settings", "Manage Groups", "Add-ons", "Search", "Watchlist",
    "Favourites", "History", "Recordings" -> name
    else -> "Other"
}

internal fun exitLabel(fatal: Boolean, reason: Int?, life: String): String = when {
    fatal -> "Confirmed crash (uncaught JVM exception)"
    reason == ApplicationExitInfo.REASON_CRASH -> "Confirmed crash (JVM)"
    reason == ApplicationExitInfo.REASON_CRASH_NATIVE -> "Confirmed crash (native)"
    reason == ApplicationExitInfo.REASON_ANR -> "ANR"
    reason == ApplicationExitInfo.REASON_LOW_MEMORY ->
        if (life == "Stopped") "Background reclamation (low memory)" else "Low-memory termination"
    reason == ApplicationExitInfo.REASON_USER_REQUESTED || reason == ApplicationExitInfo.REASON_USER_STOPPED -> "User stop"
    reason == ApplicationExitInfo.REASON_EXIT_SELF -> "Self exit"
    reason == ApplicationExitInfo.REASON_SIGNALED -> "Signal termination (cause unknown)"
    reason != null && reason != ApplicationExitInfo.REASON_UNKNOWN -> "Unknown exit"
    life == "Finished" -> "Activity finished"
    life == "Stopped" -> "Possible normal background reclamation (unconfirmed)"
    life in listOf("Created", "Started", "Resumed") -> "Suspected unexpected termination"
    else -> "Unknown exit"
}

internal fun matchesExit(pid: Int, process: String, time: Long, expectedPid: Int,
                         expectedProcess: String, saved: Long, launched: Long) =
    pid == expectedPid && process == expectedProcess && saved > 0 && time in saved..launched

internal fun retainReports(newest: String, old: String) =
    (listOf(newest) + old.split("\n---\n").filter { it.isNotBlank() })
        .take(5).joinToString("\n---\n") { it.take(2048) }

// One process session across Activity recreation. Only closed categories and numeric
// measurements cross the persistence boundary. Never copy OS descriptions or traces.
internal fun journalDue(previous: String?, next: String, elapsed: Long) =
    previous != next || elapsed !in 0L until 25000L

internal object Terminations {
    val launched = System.currentTimeMillis()
    val reports = MutableStateFlow("")
    private val dirty = Signal<Unit>(Signal.CONFLATED)
    private val counts = IntArray(Refresh.entries.size)
    private var started = false
    private var life = Life.Created
    private var stage = Stage.Created
    private var operation = "None"
    private val pressure = ArrayDeque<String>()
    private var failure = "None"

    @Synchronized fun lifecycle(next: Life) {
        life = next
        if (next == Life.Created) {
            stage = Stage.Created
            operation = "None"
        }
        changed()
    }

    @Synchronized fun completed(next: Stage) { stage = next; changed() }
    @Synchronized fun trim(level: Int?) {
        if (pressure.size == 3) pressure.removeFirst()
        pressure.addLast("${System.currentTimeMillis()} " + (level?.let { "trim $it" } ?: "low memory"))
        changed()
    }
    @Synchronized fun homeRendered() { operation = "Content rendered"; changed() }
    @Synchronized fun failed(row: Refresh) { failure = row.name; changed() }
    @Synchronized fun activity(category: Refresh, delta: Int) {
        counts[category.ordinal] += delta
        if (category == Refresh.Trending || category == Refresh.Artwork || category == Refresh.Sports || category == Refresh.Catalogue)
            operation = "$category " + if (delta > 0) "started" else "ended"
        changed()
    }
    fun changed() { dirty.trySend(Unit) }

    @Synchronized private fun snapshot(): Pair<Life, String> {
        val active = Refresh.entries.filter { counts[it.ordinal] > 0 }
        return life to "Screen ${safeScreen(CrashDiagnostics.screen)} · $life · startup $stage\n" +
            "Home $operation · active $active · last row failure $failure\nPressure $pressure"
    }

    @Synchronized fun start(app: Context) {
        if (started) return
        started = true
        CoroutineScope(Dispatchers.IO).launch {
            try { journal(app) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Diagnostics must not prevent startup. */ }
        }
        changed()
    }

    private suspend fun journal(app: Context) {
        val prefs = app.getSharedPreferences("termination_history", 0)
        val info = app.packageManager.getPackageInfo(app.packageName, 0)
        val environment = "Version ${info.versionName} (${info.versionCode}) · ${Build.MODEL} · Android ${Build.VERSION.RELEASE} API ${Build.VERSION.SDK_INT}"
        val saved = prefs.getLong("saved", 0)
        var history = prefs.getString("reports", "").orEmpty()
        if (saved > 0) {
            val pid = prefs.getInt("pid", -1)
            val fatal = app.getSharedPreferences("safe_crash_diagnostics", 0).getLong("fatal", -1) ==
                prefs.getLong("launch", 0)
            val exit = if (Build.VERSION.SDK_INT >= 30) systemExit(app, pid, saved) else null
            val label = exitLabel(fatal, exit?.first, prefs.getString("life", "").orEmpty())
            val report = "$label · ${exit?.second ?: "no matching OS record"}\n" + prefs.getString("snapshot", "")
            history = retainReports(report, history)
        }
        reports.value = history
        val memory = ArrayDeque<String>()
        var lastDetail: String? = null
        var writtenAt = 0L
        for (signal in dirty) {
            val now = System.currentTimeMillis()
            val (state, detail) = snapshot()
            if (!journalDue(lastDetail, detail, now - writtenAt)) continue
            lastDetail = detail
            writtenAt = now
            if (memory.size == 3) memory.removeFirst()
            memory.addLast("$now ${DeviceMemory.describe().substringAfter("Java MiB")}")
            val body = "$environment\nSession $launched · PID ${Process.myPid()} · saved $now\n$detail\nJava MiB / native\n${memory.joinToString("\n")}"
            // Rotate history and replace the previous session in one disk transaction.
            prefs.edit().putString("reports", history).putLong("launch", launched)
                .putLong("saved", now).putInt("pid", Process.myPid()).putString("life", state.name)
                .putString("snapshot", body.take(1600)).commit()
            delay(1000)
        }
    }

    @android.annotation.TargetApi(30)
    private fun systemExit(app: Context, pid: Int, saved: Long): Pair<Int, String>? = try {
        val manager = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        manager.getHistoricalProcessExitReasons(null, pid, 8).firstOrNull {
            matchesExit(it.pid, it.processName, it.timestamp, pid, app.applicationInfo.processName, saved, launched)
        }?.let { it.reason to "OS reason ${it.reason}, status ${it.status}, time ${it.timestamp}, PSS ${it.pss} KiB" }
    } catch (_: RuntimeException) { null }
}

internal inline fun <T> refreshing(category: Refresh, block: () -> T): T {
    Terminations.activity(category, 1)
    return try { block() } finally { Terminations.activity(category, -1) }
}

internal inline fun <T> homeRow(category: Refresh, fallback: T, block: () -> T): T =
    try { block() }
    catch (e: CancellationException) { throw e }
    catch (_: Exception) { Terminations.failed(category); fallback }
