package com.thirks.iptv

import android.app.*
import android.app.job.*
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.google.gson.Gson
import kotlinx.coroutines.*

internal data class AlertState(val fixture: SportEvent, val lineups: Boolean = false)

internal fun alertMessage(previous: AlertState, next: AlertState): String {
    val e = next.fixture
    val before = previous.fixture
    return when {
        e.phase == "post" && before.phase != "post" -> "Full time · ${e.score}"
        e.phase == "in" && e.score.isNotBlank() && e.score != before.score && e.score != "0 - 0" ->
            listOf(e.score, e.scorers.orEmpty().lastOrNull().orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ")
        e.phase == "in" && before.phase != "in" -> "Kick-off · ${e.score}"
        next.lineups && !previous.lineups -> "Line-ups available"
        else -> ""
    }
}

internal object FootballAlerts {
    private const val JOB = 8307
    private const val CHANNEL = "football_updates"
    private val gson = Gson()
    private val lock = kotlinx.coroutines.sync.Mutex()
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("fixture_alerts",0)
    fun key(e: SportEvent) = e.matchId ?: e.id
    fun list(ctx: Context) = prefs(ctx).all.values.mapNotNull {
        runCatching { gson.fromJson(it as String, AlertState::class.java) }.getOrNull()
    }.sortedBy { it.fixture.start }
    fun enabled(ctx: Context, e: SportEvent) = prefs(ctx).contains(key(e))
    @Synchronized fun toggle(ctx: Context, e: SportEvent) {
        val store = prefs(ctx)
        if (enabled(ctx,e)) store.edit().remove(key(e)).apply()
        else store.edit().putString(key(e),gson.toJson(AlertState(e.copy(id=key(e))))).apply()
        val jobs = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        if (store.all.isEmpty()) jobs.cancel(JOB) else if (jobs.allPendingJobs.none { it.id == JOB }) {
            jobs.schedule(JobInfo.Builder(JOB, ComponentName(ctx, FootballJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(900000L).build())
        }
    }
    private fun notify(ctx: Context, event: SportEvent, message: String, foreground: Boolean) {
        val title = event.home + " v " + event.away
        if (foreground) android.os.Handler(android.os.Looper.getMainLooper()).post {
            Toast.makeText(ctx, "$title · $message",Toast.LENGTH_LONG).show()
        }
        if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
            != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val manager = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL,"Football updates",NotificationManager.IMPORTANCE_HIGH))
            Notification.Builder(ctx, CHANNEL)
        } else Notification.Builder(ctx)
        manager.notify(key(event).hashCode(),builder.setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title).setContentText(message).setAutoCancel(true).build())
    }
    suspend fun poll(ctx: Context, foreground: Boolean) {
        if (!lock.tryLock()) return
        try {
            for (old in list(ctx)) {
                val e = old.fixture
                val now = System.currentTimeMillis()
                if (now < e.start - 90 * 60000L) continue
                if (now > e.start + 5 * 3600000L) {
                    prefs(ctx).edit().remove(key(e)).apply()
                    continue
                }
                val stamp = FootballData.prefs(ctx)
                val last = "poll_" + key(e)
                val interval = if (now < e.start - 600000L) 900000L else FootballData.interval(ctx)
                if (now - stamp.getLong(last,0L) < interval) continue
                stamp.edit().putLong(last,now).apply()
                val result = runCatching { Sports.liveMatch(ctx,e,false) }.getOrNull() ?: continue
                val fresh = result.first
                if (fresh.savedAt != null) continue
                val next = AlertState(fresh.copy(id=e.id,matchId=e.matchId), old.lineups || result.second?.lineups?.isNotEmpty() == true)
                synchronized(this) {
                    if (enabled(ctx,e)) {
                        val message = alertMessage(old,next)
                        if (message.isNotBlank()) runCatching { notify(ctx,fresh,message,foreground) }
                        if (fresh.phase == "post") {
                            prefs(ctx).edit().remove(key(e)).apply()
                            stamp.edit().remove(last).apply()
                        } else prefs(ctx).edit().putString(key(e),gson.toJson(next)).apply()
                    }
                }
            }
            if (prefs(ctx).all.isEmpty()) (ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler).cancel(JOB)
        } finally { lock.unlock() }
    }
}

class FootballJob : JobService() {
    private var task: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        task = CoroutineScope(Dispatchers.IO).launch {
            runCatching { FootballAlerts.poll(applicationContext,false) }
            if (isActive) jobFinished(params,false)
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean { task?.cancel(); return true }
}

@Composable internal fun AlertMonitor() {
    val ctx = LocalContext.current.applicationContext
    val prefs = remember(ctx) { ctx.getSharedPreferences("fixture_alerts",0) }
    var enabled by remember(prefs) { mutableStateOf(false) }
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { store, _ ->
            enabled = store.all.isNotEmpty()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        enabled = prefs.all.isNotEmpty()
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val active = enabled && MovieProbe.foreground.value
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        while (isActive) {
            withContext(Dispatchers.IO) {
                try { FootballAlerts.poll(ctx,true) }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { Terminations.failed(Refresh.Sports) }
            }
            delay(30000)
        }
    }
}

@Composable internal fun NotifyButton(e: SportEvent) {
    val ctx = LocalContext.current
    val key = FootballAlerts.key(e)
    if (e.kind != "football" || Sports.finished(e,System.currentTimeMillis()) ||
        !(key.startsWith("espn:") || key.startsWith("api:"))) return
    var on by remember(key) { mutableStateOf(FootballAlerts.enabled(ctx,e)) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (!it) Toast.makeText(ctx,"Only in-app alerts are enabled",Toast.LENGTH_LONG).show()
    }
    TvCommand(onClick = {
        FootballAlerts.toggle(ctx,e)
        on = FootballAlerts.enabled(ctx,e)
        if (on && Build.VERSION.SDK_INT >= 33) permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }) { Text(if (on) "✓ Alerts on" else "Notify me") }
}

@Composable internal fun AlertList() {
    val ctx = LocalContext.current
    var alerts by remember { mutableStateOf(FootballAlerts.list(ctx)) }
    Text("Match alerts · ${alerts.size}",color=Theme.accent)
    Text("Line-ups, kick-off, scores and full time. Background checks run about every 15 minutes when allowed by your device.")
    alerts.forEach { row ->
        SettingsButton(onClick = {
            if (FootballAlerts.enabled(ctx,row.fixture)) FootballAlerts.toggle(ctx,row.fixture)
            alerts = FootballAlerts.list(ctx)
        }) { Text("Stop · " + row.fixture.title) }
    }
}
